package ioniq6.cpclimate;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ConditioningTest {
    private static final class Controller implements Conditioning.Command {
        final List<String> actions = new ArrayList<String>();
        String status = "ok off";

        public String send(String action) throws IOException {
            actions.add(action);
            if ("status".equals(action)) return status;
            return "ok " + action;
        }

        boolean received(String... expected) {
            boolean match = actions.equals(Arrays.asList(expected));
            actions.clear();
            return match;
        }
    }

    private static void check(String label, boolean passed) {
        if (!passed) throw new AssertionError(label);
        System.out.println("ok   " + label);
    }

    public static void main(String[] args) throws IOException {
        Controller c = new Controller();
        check("status only queries the HMG-API service", "ok off".equals(Conditioning.answer(Conditioning.STATUS, c))
                && c.received("status"));
        check("start submits one guarded manual request with no warm override", "ok start".equals(Conditioning.answer(Conditioning.START, c))
                && c.received("status", "start"));
        check("stop without an owned request does not send a command", "No CarPlay request to stop".equals(Conditioning.answer(Conditioning.STOP, c))
                && c.received("status"));
        c.status = "ok waiting (cp-climate)";
        check("a duplicate start keeps the existing request", "CarPlay conditioning already requested".equals(Conditioning.answer(Conditioning.START, c))
                && c.received("status"));
        check("an owned pending request can be stopped", "ok stop".equals(Conditioning.answer(Conditioning.STOP, c))
                && c.received("status", "stop"));
        c.status = "ok active (egmp-aa-ev)";
        check("another mod's request is left alone", "Conditioning is managed by another app".equals(Conditioning.answer(Conditioning.STOP, c))
                && "Conditioning is managed by another app".equals(Conditioning.answer(Conditioning.START, c)) && c.received("status", "status"));
        c.status = "ok active";
        check("a running request with no owner is left alone", Conditioning.UNAVAILABLE.equals(Conditioning.answer(Conditioning.START, c))
                && Conditioning.UNAVAILABLE.equals(Conditioning.answer(Conditioning.STOP, c)) && c.received("status", "status"));
        c.status = "unknown reply";
        check("unrecognized ownership withholds start and stop", Conditioning.UNAVAILABLE.equals(Conditioning.answer(Conditioning.STOP, c))
                && Conditioning.UNAVAILABLE.equals(Conditioning.answer(Conditioning.START, c)) && c.received("status", "status"));
        check("unrecognized wire requests never call HMG-API", !Conditioning.answer(99, c).startsWith("ok") && c.received());
        check("a timed-out request is reported and no longer selected", "Timed out".equals(Conditioning.status("ok timed_out").label())
                && !Conditioning.status("ok timed_out").ours());
        check("warm refusal is shown without an override instruction", "refused: pack is warm".equals(
                Conditioning.refusal("refused: pack is warm; add \"warm\" to send it anyway")));
    }
}
