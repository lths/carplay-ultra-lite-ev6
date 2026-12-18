package ioniq6.cpclimate;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.SocketTimeoutException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;

/**
 * One vehicle state data stream (lane 0, or 1 for high priority): the port the native SETUP
 * handler gave the phone, the keys it saved, every message the phone sends logged and handed to
 * the VehicleState both lanes share (M3), and its answers sent back as async "cmnd" packages on
 * the lane they belong to (LIVI iap_tunnel.rs duplex). A "sync" package also gets an empty reply.
 *
 * Package: size (4, big-endian, header included), kind (4), 8 zero bytes, message type (4),
 * reply token (8), 4 zero bytes, then the body. Based on LIVI by Lasse Heitgres (https://github.com/f-io/LIVI).
 */
final class VsChannel extends Thread {
    static final int PORT = 7130;
    static final int HEADER = 32;
    static final int MAX_PACKAGE = 4 * 1024 * 1024;
    static final int SYNC = 0x73796e63, ASYNC = 0x6173796e, REPLY = 0x72706c79;
    static final int COMMAND = 0x636d6e64;
    static final long SESSION_PAIRING_MS = 5000;
    /** the real car (CarClimate), attached to each session's VehicleState; null in tests without one */
    static volatile VehicleState.Car car;
    static final int MAX_LOGGED = 200;

    /** where the log goes: CpClimate's ModContext on the car, stdout in tests */
    interface Log {
        void log(String m);
    }

    final int lane;
    final File dir;
    final Log out;
    final VehicleState[] state;
    final VsChannel[] lanes;
    final SessionStreams streams;
    private final java.util.Set<Socket> pending = new java.util.HashSet<>();
    private long sequence, promoted;
    private volatile Socket current;
    private Writer writer;
    private byte[] laneSeed;
    static volatile boolean liveAreas;

    private void areaLane(byte[] seed) {
        if (lane != 0 || !liveAreas) return;
        File marker = new File(dir, "cpc-area-live");
        marker.delete();
        if (seed != null) try (java.io.FileOutputStream stream = new java.io.FileOutputStream(marker)) {
            stream.write(seed);
        } catch (java.io.IOException failure) { marker.delete(); }
    }
    private String link = "unknown";
    private VehicleState writerOwner;
    volatile ServerSocket server;

    /** the open connection's sending half; one at a time, as the cipher counts its frames */
    static final class Writer {
        final OutputStream os;
        final ChaChaPoly cipher;
        final Socket sock;

        Writer(Socket sock, OutputStream os, ChaChaPoly cipher) {
            this.sock = sock;
            this.os = os;
            this.cipher = cipher;
        }

        synchronized void send(byte[] p) throws java.io.IOException {
            os.write(cipher.seal(p));
        }
    }

    /**
     * state[0] is the VehicleState both lanes share (a new one for each CarPlay session, set by
     * whoever starts the session); lanes[n] is the channel of lane n, for answers on the other lane.
     */
    VsChannel(int lane, File dir, Log out, VehicleState[] state, VsChannel[] lanes) {
        super("cp-climate-vs" + lane);
        this.lane = lane;
        this.dir = dir;
        this.out = out;
        this.state = state;
        this.lanes = lanes;
        VsChannel sibling = lanes[1 - lane];
        streams = sibling == null ? new SessionStreams() : sibling.streams;
        setDaemon(true);
    }

    /** true while the phone is connected on this lane */
    // Called under the common state lock, before replacing the idle vehicle description.
    boolean connecting() {
        return !pending.isEmpty() || isOpen() || new File(dir, "cpc-vs-" + lane + ".key").exists();
    }

    synchronized boolean isOpen() {
        return writer != null && writer.sock == current && !current.isClosed();
    }

    private synchronized boolean isOpenFor(VehicleState owner) {
        return isOpen() && writerOwner == owner;
    }

    /** sends one message to the phone on this lane; false if the lane has no connection */
    boolean send(VehicleState owner, byte[] message) {
        Writer w;
        synchronized (this) {
            w = isOpen() && writerOwner == owner ? writer : null;
        }
        if (w == null || !owns(state, owner)) return false;
        try {
            w.send(pack(ASYNC, COMMAND, 0, message));
            return true;
        } catch (Exception e) {
            out.log("VS" + lane + " send failed: " + e);
            close(w.sock);
            return false;
        }
    }

    /** answers go on their own lane, or on the other one if that is all that's open (as LIVI does) */
    boolean deliver(VehicleState owner, List<VehicleState.Out> answers) {
        if (!owns(state, owner)) return false;
        if (answers.isEmpty()) {
            for (VsChannel channel : lanes) if (channel != null && channel.isOpenFor(owner)) return true;
            return false;
        }
        boolean complete = true;
        for (VehicleState.Out a : answers) {
            VsChannel to = lanes[a.lane], other = lanes[1 - a.lane];
            if ((to == null || !to.send(owner, a.message)) && (other == null || !other.send(owner, a.message))) {
                complete = false;
                out.log("VS no stream left to answer on");
            }
        }
        return complete && owns(state, owner);
    }

    static VehicleState current(VehicleState[] state) {
        synchronized (state) { return state[0]; }
    }

    static boolean owns(VehicleState[] state, VehicleState owner) {
        return owner != null && current(state) == owner;
    }

    // A state may be retained for pairing. Only authenticated writers can authorize work.
    static boolean live(VehicleState[] state, VehicleState owner) {
        synchronized (state) {
            if (owner == null || state[0] != owner || owner.transport == null) return false;
            for (VsChannel lane : owner.transport)
                if (lane != null && lane.isOpenFor(owner)) return true;
            return false;
        }
    }

    void endSession() {
        synchronized (state) {
            state[0] = null;
            streams.end();
            for (VsChannel channel : lanes) if (channel != null) channel.closeCurrent();
        }
    }

    private synchronized void closeCurrent() {
        areaLane(null);
        for (Socket socket : pending) close(socket);
        pending.clear();
        promoted = 0;
        if (current != null) close(current);
        current = null;
        writer = null;
        writerOwner = null;
    }

    /**
     * The initial connections may race. A reconnect on one lane also keeps the state of a
     * surviving sibling until the projection actually ends.
     */
    VehicleState startSession() {
        long now = System.nanoTime() / 1000000L;
        // one decision for both lanes, under the shared state's lock: the phone opens them within
        // milliseconds, so whichever comes second joins the session the first one started
        synchronized (state) {
            VehicleState current = state[0];
            VsChannel other = lanes[1 - lane];
            if (current != null && (now - current.startedAt < SESSION_PAIRING_MS
                    || isOpenFor(current) || other != null && other.isOpenFor(current))) {
                out.log("VS" + lane + " joins the session's vehicle state");
                return current;
            }
            VehiclePage page = VehicleState.page;
            VehicleState vs = new VehicleState(out, page == null ? null : page.forSession());
            vs.transport = lanes;
            vs.car = car;
            vs.startedAt = now;
            state[0] = vs;
            out.log("VS" + lane + " new session: fresh vehicle state");
            return vs;
        }
    }

    @Override
    public void run() {
        try {
            ServerSocket s = new ServerSocket();
            s.setReuseAddress(true);
            s.bind(new InetSocketAddress(PORT + lane));
            server = s;
            out.log("VS" + lane + " listening on port " + (PORT + lane));
            while (true) {
                final Socket sock = s.accept();
                final long ticket;
                synchronized (state) {
                    if (pending.size() >= 4) { close(sock); continue; }
                    pending.add(sock);
                    ticket = ++sequence;
                }
                new Thread("cp-climate-vs" + lane + "-conn") {
                    @Override
                    public void run() {
                        serve(sock, ticket);
                    }
                }.start();
            }
        } catch (Throwable t) {
            out.log("VS" + lane + " listener stopped: " + t);
        }
    }

    static String transport(String name) {
        if (name == null) return "unknown";
        if (name.matches("ncm[0-9]+")) return "USB";
        if (name.matches("wlan[0-9]+")) return "wireless";
        return "unknown";
    }

    private static String transport(Socket socket) {
        try {
            java.net.NetworkInterface link = java.net.NetworkInterface.getByInetAddress(socket.getLocalAddress());
            return transport(link == null ? null : link.getName());
        } catch (java.net.SocketException | RuntimeException ignored) {
            return "unknown";
        }
    }

    // Serialize ownership changes with endSession, but never wait for network input under this lock.
    synchronized byte[] seedFor(VehicleState owner) {
        return isOpenFor(owner) && laneSeed != null ? laneSeed.clone() : null;
    }

    synchronized String linkFor(VehicleState owner) { return isOpenFor(owner) ? link : "unknown"; }

    synchronized void attach(Writer next, VehicleState owner) {
        if (current != null) close(current);
        current = next.sock;
        writer = next;
        writerOwner = owner;
    }

    void detach(Socket sock) {
        synchronized (state) {
            pending.remove(sock);
            VehicleState removed = null;
            synchronized (this) {
                if (current == sock) {
                    removed = writerOwner;
                    areaLane(null);
                    current = null;
                    writer = null;
                    writerOwner = null;
                }
            }
            // Never resurrect a batch on a rapid reconnect, even within the pairing window.
            if (removed != null && state[0] == removed && !live(state, removed)) state[0] = null;
        }
    }

    private VehicleState promote(Writer next, long ticket, byte[] keys, boolean passive) {
        String link = transport(next.sock);
        synchronized (state) {
            Socket socket = next.sock;
            if (!pending.contains(socket) || ticket <= promoted || !streams.valid(lane, keys, socket)) return null;
            if (passive) {
                // The second lane can be receive-only. It must never displace an established stream.
                VsChannel sibling = lanes[1 - lane];
                if (current != null || sibling == null || !sibling.isOpenFor(state[0])
                        || !streams.matches(socket)) return null;
            } else if (!streams.authenticated(socket)) return null;
            VehicleState owner = startSession();
            synchronized (this) {
                attach(next, owner);
                this.link = link;
                if (lane == 0) { laneSeed = java.util.Arrays.copyOf(keys, 8); areaLane(laneSeed); }
            }
            state.notifyAll();
            pending.remove(socket);
            promoted = ticket;
            out.log("VS" + lane + " transport ready link=" + link);
            return owner;
        }
    }

    private void serve(Socket sock, long ticket) {
        long started = System.nanoTime();
        String outcome = "closed";
        int logged = 0;
        try {
            byte[] keys = streams.takeKeys(dir, lane, sock);
            if (keys == null) {
                outcome = "keys_unavailable";
                return;
            }
            byte[] rd = new byte[32], wr = new byte[32];
            System.arraycopy(keys, 8, rd, 0, 32);
            System.arraycopy(keys, 40, wr, 0, 32);
            ChaChaPoly cipher = new ChaChaPoly(rd, wr);
            InputStream in = sock.getInputStream();
            OutputStream os = sock.getOutputStream();
            Writer w = new Writer(sock, os, cipher);
            VehicleState owner = null;
            sock.setSoTimeout(250);
            byte[] sealed = new byte[64 * 1024];
            int have = 0;
            ByteArrayOutputStream plain = new ByteArrayOutputStream();
            while (true) {
                if (have == sealed.length) sealed = java.util.Arrays.copyOf(sealed, sealed.length * 2);
                if (owner == null && (System.nanoTime() - started) / 1000000L >= SessionStreams.WAIT_MS) {
                    outcome = "setup_timeout";
                    return;
                }
                int n;
                try {
                    n = in.read(sealed, have, sealed.length - have);
                } catch (SocketTimeoutException waiting) {
                    if (owner == null && have == 0 && plain.size() == 0 && streams.matches(sock)) {
                        owner = promote(w, ticket, keys, true);
                        if (owner != null) sock.setSoTimeout(0);
                    }
                    continue;
                }
                if (n < 0) break;
                have += n;
                int used = cipher.open(sealed, have, plain);
                if (used < 0) {
                    outcome = "authentication_failed";
                    return;
                }
                System.arraycopy(sealed, used, sealed, 0, have - used);
                have -= used;
                byte[] p = plain.toByteArray();
                int at = 0;
                while (p.length - at >= HEADER) {
                    int size = be32(p, at);
                    if (size < HEADER || size > MAX_PACKAGE) {
                        outcome = "invalid_package";
                        return;
                    }
                    if (p.length - at < size) break;
                    int kind = be32(p, at + 4), type = be32(p, at + 16);
                    long token = (long) be32(p, at + 20) << 32 | (be32(p, at + 24) & 0xffffffffL);
                    byte[] body = java.util.Arrays.copyOfRange(p, at + HEADER, at + size);
                    if (owner == null) {
                        if (kind != SYNC && kind != ASYNC && kind != REPLY) { outcome = "invalid_header"; return; }
                        owner = promote(w, ticket, keys, false);
                        if (owner != null) sock.setSoTimeout(0);
                    }
                    if (sock != current || !owns(state, owner)) {
                        outcome = "replaced";
                        return;
                    }
                    if (kind == SYNC) w.send(pack(REPLY, 0, token, new byte[0]));
                    String logPrefix = logged++ < MAX_LOGGED ? "VS" + lane + " " + tag(kind) + "/" + tag(type) + " " + body.length + " B" : null;
                    if (kind != REPLY) deliver(owner, owner.handle(lane, body, logPrefix));
                    else if (logPrefix != null) out.log(logPrefix); // replies need no decode just for logging
                    at += size;
                }
                plain.reset();
                plain.write(p, at, p.length - at);
            }
            outcome = "peer_closed";
        } catch (Throwable t) {
            outcome = t.getClass().getSimpleName();
        } finally {
            detach(sock);
            close(sock);
            out.log("VS" + lane + " transport ended reason=" + outcome + " messages=" + logged
                    + " durationMs=" + (System.nanoTime() - started) / 1000000L);
        }
    }

    static byte[] pack(int kind, int type, long token, byte[] body) {
        byte[] p = new byte[HEADER + body.length];
        put32(p, 0, p.length);
        put32(p, 4, kind);
        put32(p, 16, type);
        put32(p, 20, (int) (token >>> 32));
        put32(p, 24, (int) token);
        System.arraycopy(body, 0, p, HEADER, body.length);
        return p;
    }

    static String tag(int v) {
        char[] c = { (char) (v >>> 24 & 0xff), (char) (v >>> 16 & 0xff), (char) (v >>> 8 & 0xff), (char) (v & 0xff) };
        for (char x : c) if (x < 0x20 || x > 0x7e) return Integer.toHexString(v);
        return new String(c);
    }

    static int be32(byte[] b, int at) {
        return (b[at] & 0xff) << 24 | (b[at + 1] & 0xff) << 16 | (b[at + 2] & 0xff) << 8 | (b[at + 3] & 0xff);
    }

    static void put32(byte[] b, int at, int v) {
        b[at] = (byte) (v >>> 24); b[at + 1] = (byte) (v >>> 16); b[at + 2] = (byte) (v >>> 8); b[at + 3] = (byte) v;
    }

    static void close(Socket s) {
        try {
            s.close();
        } catch (Exception e) {
            // already closed
        }
    }
}
