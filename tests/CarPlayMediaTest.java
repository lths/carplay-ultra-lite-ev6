package ioniq6.cpclimate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/** Startup Home is a single foreground-only key; media actions always require an explicit press. */
public final class CarPlayMediaTest {
    static int fails;
    static void check(String what, boolean ok) {
        if (!ok) fails++;
        System.out.println((ok ? "ok   " : "FAIL ") + what);
    }

    public enum Consumer { Play, Pause, PlayOrPause, ScanNextTrack, ScanPreviousTrack, ACHome }

    public static final class Receiver {
        final List<String> calls = new ArrayList<String>();
        boolean failDown;
        public String requestUI(String url) {
            calls.add(url);
            return "Submitted";
        }
        public String onConsumer(Consumer button, boolean down) {
            calls.add(button.name() + (down ? " down" : " up"));
            if (down && failDown) throw new IllegalStateException("test key failure");
            return "Submitted";
        }
    }

    public enum ToggleOnly { PlayOrPause }
    public static final class UnsupportedReceiver {
        public void onConsumer(ToggleOnly button, boolean down) { throw new AssertionError("must not toggle"); }
    }

    public static final class NoUiReceiver {
        final List<String> calls = new ArrayList<String>();
        public void onConsumer(Consumer button, boolean down) { calls.add(button.name() + (down ? " down" : " up")); }
    }

    static final class Timer implements CarPlayMedia.Later {
        long now, sequence;
        static final class Task {
            long when, sequence;
            Runnable run;
        }
        final PriorityQueue<Task> work = new PriorityQueue<Task>(11, new Comparator<Task>() {
            public int compare(Task a, Task b) {
                int at = Long.compare(a.when, b.when);
                return at != 0 ? at : Long.compare(a.sequence, b.sequence);
            }
        });
        public void post(Runnable run, long delayMs) {
            Task t = new Task();
            t.when = now + delayMs;
            t.sequence = ++sequence;
            t.run = run;
            work.add(t);
        }
        void advance(long ms) {
            long until = now + ms;
            int count = 0;
            while (!work.isEmpty() && work.peek().when <= until) {
                if (++count > 100) throw new AssertionError("unbounded command loop");
                Task t = work.remove();
                now = t.when;
                t.run.run();
            }
            now = until;
        }
    }

    static final class Fixture {
        final Timer timer = new Timer();
        final Receiver receiver = new Receiver();
        final List<String> logs = new ArrayList<String>();
        final CarPlayMedia media = new CarPlayMedia(timer, new VsChannel.Log() {
            public void log(String message) { logs.add(message); }
        });
        boolean calls(String... expected) { return receiver.calls.equals(Arrays.asList(expected)); }
    }

    public static void main(String[] args) {
        Fixture f = new Fixture();
        f.media.started(f.receiver, null);
        check("connection schedules no UI or audio actions", f.calls() && f.timer.work.isEmpty());
        f.media.started(f.receiver, null);
        f.timer.advance(60000);
        check("duplicate starts and elapsed startup time never request Now Playing or Play", f.calls() && f.timer.work.isEmpty());
        f.media.ended(f.receiver);
        f.media.started(f.receiver, null);
        f.timer.advance(60000);
        check("reconnection does not resume audio or navigate", f.calls() && f.timer.work.isEmpty());

        f = new Fixture();
        boolean[] foreground = { false };
        f.media.started(f.receiver, () -> foreground[0]);
        f.timer.advance(1000);
        check("Home waits for projection to come to the foreground", f.calls());
        foreground[0] = true;
        f.media.started(f.receiver, () -> true);
        f.timer.advance(10000);
        check("startup sends one paired Home key and nothing else", f.calls("ACHome down", "ACHome up"));

        f = new Fixture();
        foreground[0] = false;
        f.media.started(f.receiver, () -> foreground[0]);
        f.timer.advance(10000);
        check("Home remains pending when projection was connected in the background", f.calls());
        foreground[0] = true;
        f.timer.advance(2500);
        check("first opening after the old startup window still requests Home once", f.calls("ACHome down", "ACHome up")
                && f.timer.work.isEmpty());

        f = new Fixture();
        f.media.started(f.receiver, () -> true);
        f.media.ended(f.receiver);
        f.media.started(f.receiver, null);
        f.timer.advance(10000);
        check("a queued startup Home key cannot enter a replacement session", f.calls());

        f = new Fixture();
        f.media.started(new UnsupportedReceiver(), () -> true);
        check("a receiver without Home leaves the startup view alone", f.timer.work.isEmpty()
                && f.logs.contains("MEDIA startup Home unavailable: DiPO has no named Home consumer control"));

        for (String[] action : new String[][] { { "play", "Play" }, { "pause", "Pause" }, { "nextItem", "ScanNextTrack" }, { "previousItem", "ScanPreviousTrack" } }) {
            f = new Fixture();
            f.media.started(f.receiver, null);
            f.media.pressed(action[0], null);
            f.timer.advance(1000);
            check("explicit " + action[0] + " sends a paired key without opening Now Playing", f.calls(action[1] + " down", action[1] + " up"));
        }

        for (String action : new String[] { "changeMediaSource", "tuneToIdentifier", "tuneToFrequency" }) {
            f = new Fixture();
            f.media.started(f.receiver, null);
            f.media.pressed(action, VehicleState.dict("identifier", "FM"));
            f.timer.advance(60000);
            check("Radio " + action + " does not open Now Playing or start phone audio", f.calls() && f.timer.work.isEmpty());
        }

        f = new Fixture();
        f.media.started(f.receiver, null);
        f.media.pressed("play", null);
        f.media.ended(f.receiver);
        f.timer.advance(1000);
        check("disconnect cancels queued explicit button actions", f.calls());

        f = new Fixture();
        f.media.started(f.receiver, null);
        f.media.pressed("play", null);
        f.timer.advance(0);
        f.media.ended(f.receiver);
        f.media.started(f.receiver, null);
        f.timer.advance(1000);
        check("old button release cannot enter a replacement session", f.calls("Play down"));

        f = new Fixture();
        Receiver old = new Receiver();
        f.media.started(old, null);
        f.media.started(f.receiver, null);
        f.media.ended(old);
        f.media.pressed("pause", null);
        f.timer.advance(1000);
        check("a stale disconnect cannot detach the new session", old.calls.isEmpty() && f.calls("Pause down", "Pause up"));

        f = new Fixture();
        f.media.started(new UnsupportedReceiver(), null);
        f.media.pressed("play", null);
        f.timer.advance(1000);
        boolean unavailable = false;
        for (String line : f.logs) unavailable |= line.startsWith("MEDIA Play unavailable:");
        check("missing explicit Play is reported without using a toggle", unavailable);

        f = new Fixture();
        NoUiReceiver noUi = new NoUiReceiver();
        f.media.started(noUi, null);
        f.media.pressed("play", null);
        f.timer.advance(1000);
        check("manual media controls do not require a UI API", noUi.calls.equals(Arrays.asList("Play down", "Play up")));

        f = new Fixture();
        f.receiver.failDown = true;
        f.media.started(f.receiver, null);
        f.media.pressed("play", null);
        f.timer.advance(60000);
        check("a failed manual key press is released once without retries", f.calls("Play down", "Play up"));

        f = new Fixture();
        DashboardMediaProtocol.Action next = DashboardMediaProtocol.Action.NEXT;
        DashboardMediaProtocol.Action previous = DashboardMediaProtocol.Action.PREVIOUS;
        check("dashboard buttons start disabled", !f.media.status().has(next) && !f.media.press(0, next));
        f.media.started(f.receiver, null);
        DashboardMediaProtocol.State session = f.media.status();
        check("dashboard advertises the four named controls",
                session.session != 0 && session.enabled == DashboardMediaProtocol.Action.ALL);
        check("a dashboard press is accepted for the current session only",
                !f.media.press(session.session ^ 1, next) && f.media.press(session.session, next));
        check("a second dashboard press cannot overlap a held key", !f.media.press(session.session, previous));
        f.timer.advance(CarPlayMedia.RELEASE_DELAY_MS);
        check("dashboard sends paired Next keys", f.calls("ScanNextTrack down", "ScanNextTrack up"));
        for (DashboardMediaProtocol.Action action : new DashboardMediaProtocol.Action[]{
                previous, DashboardMediaProtocol.Action.PLAY, DashboardMediaProtocol.Action.PAUSE}) {
            f.receiver.calls.clear();
            boolean accepted = f.media.press(session.session, action);
            f.timer.advance(CarPlayMedia.RELEASE_DELAY_MS);
            check("dashboard " + action + " sends one paired key",
                    accepted && f.calls(action.consumer + " down", action.consumer + " up"));
        }
        f.receiver.calls.clear();
        f.media.press(session.session, previous);
        f.media.ended(f.receiver);
        f.media.started(f.receiver, null);
        check("reconnecting to the same receiver changes the dashboard session key",
                f.media.status().session != session.session && !f.media.press(session.session, next));
        f.timer.advance(1000);
        check("queued dashboard work cannot enter the replacement connection", f.calls());
        f.media.started(new UnsupportedReceiver(), null);
        check("a toggle-only receiver leaves explicit dashboard Play and Pause disabled",
                f.media.status().enabled == 0 && !f.media.press(f.media.status().session, DashboardMediaProtocol.Action.PLAY));
        if (fails != 0) throw new AssertionError(fails + " failed");
    }
}
