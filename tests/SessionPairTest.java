package ioniq6.cpclimate;

import java.io.File;
import java.util.concurrent.CountDownLatch;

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
        boolean queued = commands.offer(second, java.util.Collections.singletonList("first"));
        lanes[0].endSession();
        VehicleState third = lanes[0].startSession();
        boolean discarded = !commands.offer(second, java.util.Collections.singletonList("late"))
                && commands.offer(third, java.util.Collections.singletonList("new"))
                && commands.take().owner == third && !VsChannel.owns(state, second);
        System.out.println((queued && discarded ? "ok   " : "FAIL ") + "projection end invalidates queued writes before the next connection");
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
        System.out.println(fails == 0 ? "ALL OK" : "FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
