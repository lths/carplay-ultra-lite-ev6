package ioniq6.cpclimate;

import java.io.*;

/** Atomic append records shared with hooks.c. One fresh file per receiver process.
 * S and E are Java start/end, 0..7 is SETUP with the event port in network order.
 * C marks a new service and X cancels it. A port is never proof of a new service. */
final class Negotiation {
    static final String NAME = "cpc-setup-neg";

    static boolean reset(File dir, VsChannel.Log log) {
        File file = new File(dir, NAME), tmp = new File(dir, NAME + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(new byte[]{'D', 0, 0}); }
            if (!tmp.renameTo(file)) throw new IOException("rename failed");
            return true;
        } catch (IOException | SecurityException failure) {
            log.log("VEH SETUP reset failed " + failure.getClass().getSimpleName());
            try { file.delete(); } catch (SecurityException ignored) { }
            return false;
        }
    }

    static void boundary(File dir, boolean start, VsChannel.Log log) {
        marker(dir, start ? 'S' : 'E', log);
    }

    static void marker(File dir, char kind, VsChannel.Log log) {
        File file = new File(dir, NAME);
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write(new byte[]{(byte)kind, 0, 0});
        } catch (IOException | SecurityException failed) {
            log.log("VEH SETUP boundary unavailable");
            try { file.delete(); } catch (SecurityException ignored) { }
        }
    }

    // Mirror negotiated_options in hooks.c. Keep a replacement isolated until teardown.
    static int options(File dir) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new FileInputStream(new File(dir, NAME))))) {
            if (in.read() != 'D' || in.readUnsignedShort() != 0) return -2;
            int mask = -1, port = -1, offered = -1, offeredPort = -1;
            boolean active = false, pending = false;
            for (int i = 1; i <= 16384; i++) {
                int kind = in.read();
                if (kind < 0) return mask;
                int next = in.readUnsignedShort();
                if (kind == 'C' && next == 0) {
                    pending = active;
                    offered = offeredPort = -1;
                } else if (kind == 'X' && next == 0) {
                    pending = false;
                    if (!active) mask = port = -1;
                } else if (kind == 'S' && next == 0) {
                    active = true;
                    pending = false;
                } else if (kind == 'E' && next == 0) {
                    active = false;
                    mask = pending ? offered : -1;
                    port = pending ? offeredPort : -1;
                    pending = false;
                } else if (kind >= '0' && kind <= '7') {
                    if (pending) {
                        offered = kind - '0';
                        offeredPort = next;
                    } else if (active && mask >= 0 && (next == 0 || next != port)) {
                        mask = 0; // ambiguous renegotiation cannot enable extras
                    } else {
                        mask = kind - '0';
                        port = next;
                    }
                } else return -2;
            }
        } catch (IOException | SecurityException ignored) { }
        return -2;
    }

    static String describe(File dir) {
        int mask = options(dir);
        if (mask < 0) return mask == -1 ? "discovery" : "unknown";
        return "uiSync=" + ((mask & 1) != 0) + " videoPlayback=" + ((mask & 2) != 0)
                + " viewAreas=" + ((mask & 4) != 0);
    }
}
