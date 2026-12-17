package ioniq6.cpclimate;

import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Exercise the real listeners with synthetic SETUP credentials on loopback. */
public final class StreamHandoffTest {
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("ok " + name);
    }

    static boolean until(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (!condition.getAsBoolean() && System.nanoTime() < end) Thread.sleep(10);
        return condition.getAsBoolean();
    }

    static Socket connect(int lane) throws Exception {
        Socket s = new Socket("127.0.0.1", VsChannel.PORT + lane);
        s.setSoTimeout(3000);
        return s;
    }

    static final class Phone {
        final Socket socket;
        final ChaChaPoly cipher;
        Phone(int lane, byte[] keys) throws Exception {
            socket = connect(lane);
            cipher = new ChaChaPoly(Arrays.copyOfRange(keys, 40, 72), Arrays.copyOfRange(keys, 8, 40));
        }
        void ping(int token) throws Exception {
            byte[] data = VsChannel.pack(VsChannel.SYNC, 0, token, new byte[0]);
            socket.getOutputStream().write(cipher.seal(data));
            byte[] wire = new byte[VsChannel.HEADER + 18];
            new DataInputStream(socket.getInputStream()).readFully(wire);
            ByteArrayOutputStream plain = new ByteArrayOutputStream();
            if (cipher.open(wire, wire.length, plain) != wire.length
                    || VsChannel.be32(plain.toByteArray(), 24) != token) throw new AssertionError("reply " + token);
        }
    }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory(new File(args[0]).toPath(), "handoff").toFile();
        File setup = new File(dir, "cpc-vs-0.key");
        File next = new File(dir, "cpc-vs-1.key");
        byte[] keys = new byte[72];
        new java.util.Random(12).nextBytes(keys);
        Files.write(setup.toPath(), keys);
        check("startup discards stale SETUP", SessionStreams.clearAtStartup(dir) && !setup.exists());
        VehicleState[] state = new VehicleState[1];
        VsChannel[] lanes = new VsChannel[2];
        for (int i = 0; i < 2; i++) {
            lanes[i] = new VsChannel(i, dir, message -> {}, state, lanes);
            lanes[i].start();
        }
        check("both listeners started", until(() -> lanes[0].server != null && lanes[1].server != null));
        Files.write(setup.toPath(), keys);
        Files.write(next.toPath(), keys);
        Socket waiting = connect(1);
        Phone first = new Phone(0, keys);
        first.ping(1);
        VehicleState initial = VsChannel.current(state);
        check("receive-only sibling can arrive first", until(lanes[1]::isOpen) && initial != null);
        waiting.close();
        check("closed sibling retires", until(() -> !lanes[1].isOpen()));
        waiting = connect(1);
        check("silent sibling can rejoin without displacing a live stream", until(lanes[1]::isOpen)
                && VsChannel.current(state) == initial);
        check("used files consumed", !setup.exists() && !next.exists());
        Socket silent = connect(0);
        Phone bad = new Phone(0, new byte[72]);
        bad.socket.getOutputStream().write(bad.cipher.seal(new byte[32]));
        check("failed validation closes candidate", bad.socket.getInputStream().read() == -1);
        first.ping(2);
        check("silent and invalid replacements preserve original session", VsChannel.current(state) == initial);
        byte[] updated = keys.clone();
        updated[9]++;
        Files.write(setup.toPath(), updated);
        Phone second = new Phone(0, updated);
        second.ping(3);
        check("validated takeover closes old connection", first.socket.getInputStream().read() == -1);
        check("surviving sibling keeps subscriptions", VsChannel.current(state) == initial);
        Files.write(next.toPath(), updated);
        lanes[0].endSession();
        check("teardown closes pending and active lanes", silent.getInputStream().read() == -1
                && waiting.getInputStream().read() == -1 && second.socket.getInputStream().read() == -1);
        check("next SETUP survives old cleanup", next.exists() && VsChannel.current(state) == null);
        try (Socket s = connect(0)) {
            check("old key unavailable after teardown", s.getInputStream().read() == -1);
        }
        Phone high = new Phone(1, updated);
        high.ping(4);
        check("high lane can authenticate first", VsChannel.current(state) != initial && lanes[1].isOpen());
        lanes[0].endSession();
        for (VsChannel ch : lanes) ch.server.close();
        for (Socket s : new Socket[]{waiting, first.socket, silent, bad.socket, second.socket, high.socket}) s.close();
    }
}
