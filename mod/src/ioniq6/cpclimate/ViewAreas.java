package ioniq6.cpclimate;

import java.io.*;
import java.util.Arrays;
import java.util.Timer;
import java.util.TimerTask;

/** Optional fixed-index requests on the current normal vehicle lane. The native half constructs
 * the command, never forwarding user data or an arbitrary request body. */
final class ViewAreas {
    static volatile int mode;
    static final int FEATURE = 4;
    static final String REQUEST = "cpc-area-request", REPLY = "cpc-area-reply";
    private static final Timer timer = new Timer("cp-area", true);
    private static long sequence;
    private static VehicleState current;
    private static String result;
    private static int full;

    static synchronized String status(VehicleState owner) {
        return current == owner && result != null ? result : "No request";
    }

    static synchronized void clear(File dir) {
        ++sequence;
        current = null;
        result = null;
        new File(dir, REQUEST).delete();
        new File(dir, REPLY).delete();
    }

    static int index(int mode, int edge, String id) {
        if (mode < 3 || mode > 4 || edge < 0 || edge > 1) return -1;
        if ("dock_bottom".equals(id)) return 0;
        if ("dock_side".equals(id)) return 1;
        if ("dock_split".equals(id) && mode == 4) return 2 + edge;
        return -1;
    }

    static synchronized void request(File dir, VsChannel lane, VehicleState owner, String id, VsChannel.Log log) {
        if (current != owner) {
            clear(dir);
            current = owner;
            full = "2".equals(CarVehicle.firstLine(new File(dir, "cpc-dock"))) ? 1 : 0;
        }
        int area = index(mode, full, id);
        if (area >= 0) send(dir, lane, owner, area, log);
    }

    private static void send(File dir, VsChannel lane, VehicleState owner, int area, VsChannel.Log log) {
        int mask = Negotiation.options(dir);
        byte[] seed = lane.seedFor(owner);
        if (mask < 0 || (mask & FEATURE) == 0 || seed == null) {
            result = "View areas unavailable";
            return;
        }
        final long ticket = ++sequence;
        byte[] command = new byte[17];
        System.arraycopy(seed, 0, command, 0, 8);
        for (int i = 0; i < 8; ++i) command[i+8] = (byte)(ticket >>> (i*8));
        command[16] = (byte)area;
        try {
            new File(dir, REPLY).delete();
            VideoMessages.publish(dir, REQUEST, command);
        } catch (IOException | SecurityException failed) {
            result = "Layout unavailable";
            return;
        }
        result = "Waiting for receiver";
        timer.schedule(new TimerTask() {
            @Override public void run() {
                synchronized (ViewAreas.class) {
                    if (sequence != ticket) return;
                    new File(dir, REQUEST).delete();
                    if (!Arrays.equals(seed, lane.seedFor(owner))) return;
                    boolean sent = false;
                    try (DataInputStream in = new DataInputStream(new FileInputStream(new File(dir, REPLY)))) {
                        byte[] echo = new byte[command.length];
                        in.readFully(echo);
                        sent = Arrays.equals(echo, command) && in.read() == -1;
                    } catch (IOException | SecurityException unavailable) { }
                    if (sent && area < 2) full = area;
                    result = sent ? (area >= 2 ? "Split preview requested" : area == 1 ? "Side requested" : "Bottom requested")
                            : "Receiver did not confirm";
                    log.log("VEH layout " + result);
                }
            }
        }, 1500L);
        if (area >= 2) timer.schedule(new TimerTask() {
            @Override public void run() {
                synchronized (ViewAreas.class) {
                    if (ticket == sequence && Arrays.equals(seed, lane.seedFor(owner))) send(dir, lane, owner, full, log);
                }
            }
        }, 15000L);
    }
}
