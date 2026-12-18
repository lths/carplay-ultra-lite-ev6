package ioniq6.cpclimate;

import static ioniq6.cpclimate.CallPopupPolicy.Decision.*;

public final class CallPopupPolicyTest {
    private static final String IPHONE = "12:34:56:78:9A:BC", OTHER = "12:34:56:78:9A:BD";

    public static void main(String[] args) throws Exception {
        String target = "com.hkmc.bluetooth", screen = "com.android.phone.InCallScreen";
        String action = "android.bluetooth.intent.action.INCOMING_CALL";
        check("automatic package-scoped launch", CallPopupPolicy.automatic(action, target, true, false, null, null));
        check("resolved automatic call screen", CallPopupPolicy.automatic(action, target, true, false, target, screen));
        check("manual call-control launch passes through", !CallPopupPolicy.automatic(action, target, false, false, target, screen));
        check("camera-related launch passes through", !CallPopupPolicy.automatic(action, target, true, true, target, screen));
        check("other Bluetooth actions pass through", !CallPopupPolicy.automatic("android.bluetooth.intent.action.CALL", target, true, false, target, screen));
        check("another app passes through", !CallPopupPolicy.automatic(action, "another.app", true, false, null, null));
        check("another screen passes through", !CallPopupPolicy.automatic(action, target, true, false, target, "AnotherScreen"));
        check("ringing on the projected phone can wait", CallPopupPolicy.canWait(true, true, IPHONE, IPHONE, 4, true));
        check("waiting call can wait", CallPopupPolicy.canWait(true, true, IPHONE, IPHONE, 5, true));
        check("another phone launches Kia right away", !CallPopupPolicy.canWait(true, true, IPHONE, OTHER, 4, true));
        check("Kia retains Bluetooth audio calls", !CallPopupPolicy.canWait(true, true, IPHONE, IPHONE, 4, false));
        check("Kia retains an already active hands-free call", !CallPopupPolicy.canWait(true, true, IPHONE, IPHONE, 2, true));
        check("CarPlay must be in front", !CallPopupPolicy.canWait(false, true, IPHONE, IPHONE, 4, true));
        check("CarPlay must be connected", !CallPopupPolicy.canWait(true, false, IPHONE, IPHONE, 4, true));
        check("empty phone identities cannot match", !CallPopupPolicy.canWait(true, true, "", "", 4, true));
        check("confirmed call stays on CarPlay", result(true, true, true, IPHONE, IPHONE.toLowerCase(java.util.Locale.ROOT), 4, 1, true) == KEEP_CARPLAY);
        check("only the DiPO controller confirms an immediate takeover", CallPopupPolicy.carPlayOwnsCall(1));
        for (int owner : new int[]{-1, 0, 2, 99, Integer.MAX_VALUE}) {
            check("no immediate suppression for owner " + owner, !CallPopupPolicy.carPlayOwnsCall(owner));
            check("Kia fallback after waiting for owner " + owner,
                    result(true, true, true, IPHONE, IPHONE, 4, owner, true) == SHOW_KIA);
        }
        check("call answered during grace period stays on CarPlay", result(true, true, true, IPHONE, IPHONE, 2, 1, true) == KEEP_CARPLAY);
        check("timeout with no CarPlay confirmation uses Kia", result(true, true, true, IPHONE, IPHONE, 4, 0, true) == SHOW_KIA);
        check("unknown CarPlay state uses Kia", result(true, true, true, IPHONE, IPHONE, 4, -1, true) == SHOW_KIA);
        check("unknown hands-free state uses Kia", result(true, true, true, IPHONE, IPHONE, null, 1, true) == SHOW_KIA);
        check("withdrawn call does not reopen Kia", result(true, true, true, IPHONE, IPHONE, 0, 1, true) == CALL_ENDED);
        check("rejected call does not reopen Kia", result(true, true, true, IPHONE, IPHONE, -1, 0, true) == CALL_ENDED);
        check("late Bluetooth audio fallback uses Kia", result(true, true, true, IPHONE, IPHONE, 2, 1, false) == SHOW_KIA);
        check("Wi-Fi drop while waiting uses Kia", result(true, true, false, IPHONE, null, 4, 0, true) == SHOW_KIA);
        check("leaving CarPlay while waiting uses Kia", result(true, false, true, IPHONE, IPHONE, 4, 1, true) == SHOW_KIA);
        check("disabling the filter while waiting uses Kia", result(false, true, true, IPHONE, IPHONE, 4, 1, true) == SHOW_KIA);
        check("projection changing to another phone uses Kia", result(true, true, true, IPHONE, OTHER, 4, 1, true) == SHOW_KIA);
        check("discard the old launch after the hands-free phone changes", result(true, true, true, OTHER, IPHONE, 4, 1, true) == CALL_ENDED);
        CallPopupPolicy.Session active = new CallPopupPolicy.Session(IPHONE);
        active.confirmed = true;
        check("one missing status allows a bounded resample",
                active.watch.update(IPHONE, IPHONE, null, true, IPHONE, 1, false) == KEEP_CARPLAY);
        check("recheck both ownership and identity after a gap",
                active.allowRepeat(true, IPHONE, IPHONE, 2, true, 1)
                && !active.allowRepeat(true, IPHONE, IPHONE, 2, true, 0)
                && !active.allowRepeat(true, IPHONE, OTHER, 2, true, 1));
        check("recovered status re-arms one resample", active.watch.update(IPHONE, IPHONE, 2, true, IPHONE, 1, false) == KEEP_CARPLAY
                && active.watch.unavailable() == KEEP_CARPLAY && active.watch.unavailable() == CALL_ENDED);
        check("confirmed hangup prevails over missing identity",
                new CallPopupPolicy.Watch().update(IPHONE, null, 0, true, IPHONE, 1, false) == CALL_ENDED);
        answerTransition();
        history(new java.io.File(args[0]));
    }

    private static void answerTransition() {
        CallPopupPolicy.Session call = new CallPopupPolicy.Session(IPHONE);
        check("ringing repeat shares the ownership deadline", call.repeat(true, IPHONE, IPHONE, 4, true));
        check("answer repeat before deadline stays pending", call.repeat(true, IPHONE, IPHONE, 2, true));
        check("unconfirmed Bluetooth audio passes through", !call.repeat(true, IPHONE, IPHONE, 2, false));
        check("pending answer still needs controller confirmation",
                result(true, true, true, IPHONE, IPHONE, 2, 0, true) == SHOW_KIA);
        call.confirmed = true;
        check("same iPhone gets no second screen after answer",
                call.repeat(true, IPHONE, IPHONE.toLowerCase(java.util.Locale.ROOT), 2, true));
        check("new ringing or waiting call gets its own check",
                !call.repeat(true, IPHONE, IPHONE, 4, true) && !call.repeat(true, IPHONE, IPHONE, 5, true));
        check("unrelated or missing phone cannot reuse ownership", !call.repeat(true, OTHER, OTHER, 2, true)
                && !call.repeat(true, IPHONE, OTHER, 2, true) && !call.repeat(true, OTHER, IPHONE, 2, true)
                && !call.repeat(true, null, IPHONE, 2, true) && !call.repeat(true, IPHONE, null, 2, true));
        check("disconnect passes through", !call.repeat(false, IPHONE, IPHONE, 2, true));
        for (Integer state : new Integer[]{0, -1, 1, 3, null})
            check("no suppression for state " + state, !call.repeat(true, IPHONE, IPHONE, state, true));
        check("brief owner gap at answer keeps CarPlay",
                call.watch.update(IPHONE, IPHONE, 2, true, IPHONE, 0, false) == KEEP_CARPLAY);
        check("first handoff sample starts debounce",
                call.watch.update(IPHONE, IPHONE, 2, true, IPHONE, 0, true) == KEEP_CARPLAY);
        check("repeat during handoff preserves the original watch", call.repeat(true, IPHONE, IPHONE, 2, false));
        check("confirmed handoff still opens Kia after repeat",
                call.watch.update(IPHONE, IPHONE, 2, true, IPHONE, 0, true) == SHOW_KIA);
    }

    private static void history(java.io.File dir) throws Exception {
        java.io.File log = new java.io.File(dir, CallScreenLog.NAME);
        java.io.File older = new java.io.File(dir, CallScreenLog.NAME + ".1");
        CallScreenLog.append(dir, 1000, "kept incoming call on CarPlay");
        CallScreenLog.append(dir, 2000, "blocked active repeat");
        check("screen decisions append across opens", java.nio.file.Files.readAllLines(log.toPath()).size() == 2);
        for (int i = 0; i < 1000; i++)
            CallScreenLog.append(dir, 3000 + i, "tracking top=carplay bluetoothAudioActive=false");
        check("journal rotation stays bounded", older.length() > 0 && older.length() <= CallScreenLog.LIMIT
                && log.length() > 0 && log.length() <= CallScreenLog.LIMIT);
        check("latest event survives rotation", java.nio.file.Files.readAllLines(log.toPath()).get(0)
                .endsWith("tracking top=carplay bluetoothAudioActive=false"));
    }

    private static CallPopupPolicy.Decision result(boolean enabled, boolean visible, boolean connected,
            String hfp, String projection, Integer hfpCall, int cpCall, boolean audioOff) {
        return CallPopupPolicy.decide(enabled, visible, connected, IPHONE, hfp, projection, hfpCall, cpCall, audioOff);
    }

    private static void check(String name, boolean passed) {
        if (!passed) throw new AssertionError(name);
        System.out.println("ok " + name);
    }
}
