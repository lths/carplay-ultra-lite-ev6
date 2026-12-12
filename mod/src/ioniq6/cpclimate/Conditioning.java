package ioniq6.cpclimate;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fixed requests over the local link to the mod's HMG-API service. */
final class Conditioning {
    static final String MOD = "cp-climate", SETTING = "hmg_conditioning";
    static final String SOCKET = "cp-climate.conditioning", DIPO_PROCESS = "com.daudio.app.dipo";
    static final int SYSTEM_UID = 1000;
    static final int STATUS = 1, START = 2, STOP = 3;
    static final String UNAVAILABLE = "HMG-API conditioning unavailable";
    private static final Pattern REPLY = Pattern.compile("ok (off|requested|waiting|active|stopping|ended|timed_out)(?: \\(([^()]+)\\))?");

    interface Command { String send(String action) throws IOException; }

    static final class Status {
        final String state, owner;

        Status(String state, String owner) { this.state = state; this.owner = owner; }

        boolean running() {
            return "requested".equals(state) || "waiting".equals(state) || "active".equals(state);
        }

        boolean ours() { return MOD.equals(owner) && running(); }

        String label() {
            switch (state) {
                case "requested": return "Requested, awaiting feedback";
                case "waiting": return "Waiting for battery conditioning";
                case "active": return "Active";
                case "stopping": return "Stopping";
                case "ended": return "Ended by the car";
                case "timed_out": return "Timed out";
                default: return "Off";
            }
        }
    }

    static Status status(String reply) {
        Matcher match = REPLY.matcher(reply == null ? "" : reply.trim());
        return match.matches() ? new Status(match.group(1), match.group(2)) : null;
    }

    static String answer(int request, Command command) throws IOException {
        if (request != STATUS && request != START && request != STOP) return "Unknown conditioning request";
        String reply = command.send("status");
        if (request == STATUS) return reply;
        Status current = status(reply);
        if (current == null) return UNAVAILABLE;
        if (current.running() && current.owner == null) return UNAVAILABLE;
        if (current.owner != null && !MOD.equals(current.owner)) return "Conditioning is managed by another app";
        if (request == STOP) {
            return current.ours() ? command.send("stop") : "No CarPlay request to stop";
        }
        return current.ours() ? "CarPlay conditioning already requested" : command.send("start");
    }

    static String refusal(String message) {
        if (message == null || !message.startsWith("refused: ")) return UNAVAILABLE;
        String text = message.replace('\n', ' ').replace('\r', ' ').trim();
        int override = text.indexOf("; add \"warm\"");
        if (override >= 0) text = text.substring(0, override);
        return text.length() > 135 ? text.substring(0, 132) + "..." : text;
    }

    static boolean peer(int uid, int pid, String process) {
        return ProcessIdentity.matches(uid, pid, SYSTEM_UID, process);
    }
}
