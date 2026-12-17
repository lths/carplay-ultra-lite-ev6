package ioniq6.cpclimate;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Peer and SETUP material shared only for the lifetime of one projection. */
final class SessionStreams {
    static final int WAIT_MS = 15000;
    private InetAddress phone;
    private final Set<Socket> auxiliary = new HashSet<>();
    private final byte[][] keys = new byte[4][];

    static boolean clearAtStartup(File dir) {
        boolean ok = true;
        for (int lane = 0; lane < 4; lane++) {
            for (String suffix : new String[]{".key", ".key.read"}) {
                File f = new File(dir, "cpc-vs-" + lane + suffix);
                if (f.exists() && !f.delete()) ok = false;
            }
        }
        return ok;
    }

    // Native writes a complete SETUP before opening the stream. Claim the file by renaming it.
    // A later SETUP can then publish its own file without an old disconnect deleting it.
    synchronized byte[] takeKeys(File dir, int lane, Socket socket) throws IOException {
        if (socket.isClosed()) return null;
        File source = new File(dir, "cpc-vs-" + lane + ".key");
        if (source.exists()) {
            File claimed = new File(dir, source.getName() + ".read");
            if (source.length() != 72 || !source.renameTo(claimed)) return null;
            try (DataInputStream in = new DataInputStream(new FileInputStream(claimed))) {
                byte[] next = new byte[72];
                in.readFully(next);
                if (keys[lane] != null) Arrays.fill(keys[lane], (byte) 0);
                keys[lane] = next;
            } finally {
                if (!claimed.delete()) throw new IOException("SETUP cleanup failed");
            }
        }
        return keys[lane] == null ? null : keys[lane].clone();
    }

    synchronized boolean valid(int lane, byte[] key, Socket socket) {
        return !socket.isClosed() && key != null && Arrays.equals(keys[lane], key);
    }

    synchronized boolean matches(Socket socket) {
        return phone != null && phone.equals(socket.getInetAddress());
    }

    synchronized boolean authenticated(Socket socket) {
        if (socket.isClosed() || (phone != null && !matches(socket))) return false;
        phone = socket.getInetAddress();
        notifyAll();
        return true;
    }

    synchronized boolean reserve(Socket socket) {
        return auxiliary.size() < 8 && (phone == null || matches(socket)) && auxiliary.add(socket);
    }

    synchronized boolean awaitPhone(Socket socket) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT_MS * 1000000L;
        while (phone == null && auxiliary.contains(socket)) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return false;
            wait(Math.max(1, remaining / 1000000L));
        }
        return auxiliary.contains(socket) && matches(socket);
    }

    synchronized void release(Socket socket) { auxiliary.remove(socket); }

    synchronized void end() {
        phone = null;
        for (Socket socket : auxiliary) VsChannel.close(socket);
        auxiliary.clear();
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] != null) Arrays.fill(keys[i], (byte) 0);
            keys[i] = null;
        }
        notifyAll();
    }
}
