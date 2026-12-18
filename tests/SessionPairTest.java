package ioniq6.cpclimate;

import java.io.File;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * Host test: the iPhone opens both vehicle state lanes within milliseconds; both must answer from
 * one VehicleState (two fresh ones left the phone's subscriptions on a state the car no longer fed:
 * CarPlay froze at its initial 70 °F and default vents, 2026-11-08).
 * usage: SessionPairTest <dir>
 */
public class SessionPairTest {
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        VsChannel.Log quiet = new VsChannel.Log() {
            @Override
            public void log(String msg) {
            }
        };
        int fails = 0;
        for (int round = 0; round < 500; round++) {
            final VehicleState[] state = new VehicleState[1];
            VsChannel[] lanes = new VsChannel[2];
            for (int lane = 0; lane < 2; lane++) lanes[lane] = new VsChannel(lane, dir, quiet, state, lanes);
            final CountDownLatch go = new CountDownLatch(1);
            final VehicleState[] seen = new VehicleState[2];
            Thread[] t = new Thread[2];
            for (int lane = 0; lane < 2; lane++) {
                final VsChannel ch = lanes[lane];
                final int l = lane;
                t[lane] = new Thread() {
                    @Override
                    public void run() {
                        try {
                            go.await();
                        } catch (InterruptedException e) {
                            return;
                        }
                        ch.startSession();
                        seen[l] = state[0];
                    }
                };
                t[lane].start();
            }
            go.countDown();
            for (Thread x : t) x.join();
            if (seen[0] == null || seen[0] != seen[1] || state[0] != seen[0]) fails++;
        }
        System.out.println((fails == 0 ? "ok   " : "FAIL ") + "both lanes share one vehicle state in 500 simultaneous starts (" + fails + " split)");
        final VehicleState[] state = new VehicleState[1];
        VsChannel[] lanes = new VsChannel[2];
        for (int lane = 0; lane < 2; lane++) lanes[lane] = new VsChannel(lane, dir, quiet, state, lanes);
        lanes[0].startSession();
        VehicleState first = state[0];
        first.startedAt -= VsChannel.SESSION_PAIRING_MS + 1;
        lanes[1].startSession();
        boolean fresh = state[0] != first;
        System.out.println((fresh ? "ok   " : "FAIL ") + "without a surviving lane, a connection after the pairing window starts fresh");
        if (!fresh) fails++;
        SessionCommandQueue<String> commands = new SessionCommandQueue<>(state);
        VehicleState second = VsChannel.current(state);
        boolean queued = !commands.offer(second, Collections.singletonList("offline"));
        java.net.Socket left = new java.net.Socket(), right = new java.net.Socket();
        lanes[0].attach(new VsChannel.Writer(left, null, null), second);
        lanes[1].attach(new VsChannel.Writer(right, null, null), second);
        queued &= commands.offer(second, java.util.Arrays.asList("first", "second"));
        SessionCommandQueue.Batch<String> batch = commands.take();
        boolean timed = batch.commands.size() == 2 && batch.inTime(batch.queuedAt)
                && !batch.inTime(batch.queuedAt + 5000000000L);
        System.out.println((timed ? "ok   " : "FAIL ") + "a slow first command exhausts the second command's deadline");
        if (!timed) fails++;
        lanes[0].detach(left);
        queued &= batch.valid(state);
        lanes[1].detach(right);
        left.close(); right.close();
        VehicleState third = lanes[0].startSession();
        boolean discarded = !batch.valid(state) && third != second
                && !commands.offer(second, Collections.singletonList("late"))
                && !commands.offer(third, Collections.singletonList("offline"))
                && SessionCommandQueue.fresh(0, 4999999999L) && !SessionCommandQueue.fresh(0, 5000000000L);
        System.out.println((queued && discarded ? "ok   " : "FAIL ") + "last lane invalidates work and surviving sibling preserves it");
        if (!queued || !discarded) fails++;
        boolean offline = !lanes[0].deliver(third, java.util.Collections.<VehicleState.Out>emptyList());
        System.out.println((offline ? "ok   " : "FAIL ") + "an idle panel loses readiness when both lanes are closed");
        if (!offline) fails++;
        java.io.File lease = new java.io.File(dir, ProjectionFeedback.VOLUME);
        ProjectionFeedback.publish(lease, 5000L);
        boolean expires = ProjectionFeedback.current(lease, 5001L)
                && !ProjectionFeedback.current(lease, 5000L + ProjectionFeedback.MAX_AGE_MS)
                && !ProjectionFeedback.current(lease, 4999L);
        System.out.println((expires ? "ok   " : "FAIL ") + "stale or invalid live-panel feedback preserves the stock UI");
        if (!expires) fails++;
        reconnectDuringWrite(dir, quiet, false);
        reconnectDuringWrite(dir, quiet, true);
        System.out.println(fails == 0 ? "ALL OK" : "FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    private static void reconnectDuringWrite(File dir, VsChannel.Log quiet, boolean toggle) throws Exception {
        VehiclePage previous = VehicleState.page;
        VehiclePage page = new VehiclePage().button("car", "open", "Open", "car")
                .toggle("car", "lights", "Lights", "lightbulb", false);
        VehicleState.page = page;
        try {
            VehicleState[] state = new VehicleState[1];
            VsChannel[] lanes = new VsChannel[2];
            lanes[0] = new VsChannel(0, dir, quiet, state, lanes);
            VehicleState old = lanes[0].startSession();
            old.startedAt -= VsChannel.SESSION_PAIRING_MS + 1;
            CountDownLatch inCallback = new CountDownLatch(1);
            page.listener = new VehiclePage.Listener() {
                private void checkOwner(VehicleState owner) {
                    inCallback.countDown();
                    if (VsChannel.owns(state, owner)) throw new AssertionError("stale action accepted");
                }
                public void pressed(VehicleState owner, String id) { checkOwner(owner); }
                public void switched(VehicleState owner, String id, boolean on) { checkOwner(owner); }
            };
            long iid = page.item(toggle ? "lights" : "open").valueIid();
            Object value = toggle ? Boolean.TRUE : Long.valueOf(VehiclePage.PERFORM);
            FutureTask<Object> write = new FutureTask<>(() ->
                    page.phoneWrote(old, Collections.singletonMap(iid, value)).get(iid));
            FutureTask<VehicleState> reconnect = new FutureTask<>(() -> {
                // Hold the session lock until the old callback needs it, then install the new page.
                synchronized (state) {
                    Thread writer = new Thread(write, "old page write");
                    writer.setDaemon(true);
                    writer.start();
                    if (!inCallback.await(2, TimeUnit.SECONDS)) throw new AssertionError("missing callback");
                    return lanes[0].startSession();
                }
            });
            Thread reader = new Thread(reconnect, "reconnect");
            reader.setDaemon(true);
            reader.start();
            if (reconnect.get(5, TimeUnit.SECONDS) == old) throw new AssertionError("session was reused");
            Object reply = write.get(2, TimeUnit.SECONDS);
            if (!toggle && !Long.valueOf(VehiclePage.READY).equals(reply)) throw new AssertionError("button not reset");
            System.out.println("ok   reconnect during " + (toggle ? "switch" : "button") + " callback rejects stale action");
        } finally {
            VehicleState.page = previous;
        }
    }
}
