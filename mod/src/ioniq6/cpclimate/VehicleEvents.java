package ioniq6.cpclimate;

import java.util.*;

/** Debounced real events; gaps and unknown readings never imply completion, disconnection or recovery. */
final class VehicleEvents {
    static volatile boolean enabled = true;
    static final long GAP_MS = 30000;
    static final class Event {
        final String label, detail, symbol;
        final int severity;
        Event(String label, String detail, String symbol, int severity) { this.label = label; this.detail = detail; this.symbol = symbol; this.severity = severity; }
    }
    private long chargeAt = -1, conditionAt = -1, chargeSeen = -1, conditionSeen = -1;
    private long session;
    ChargingData.State last = ChargingData.State.UNKNOWN, candidate = ChargingData.State.UNKNOWN;
    int candidateCount, conditioning = -1, conditioningCandidate = -1, conditioningCount;
    boolean lowWarned, criticalWarned;

    void session(long id) {
        if (id != session) chargeAt = conditionAt = chargeSeen = conditionSeen = -1;
        session = id;
    }

    List<Event> update(long now, double soc, ChargingData.State state, int condition) {
        return update(now, soc, state, now, condition);
    }

    List<Event> update(long at, double soc, ChargingData.State state, long indicatorAt, int condition) {
        List<Event> events = new ArrayList<Event>();
        boolean sample = at > chargeSeen;
        if (sample) chargeSeen = at;
        boolean known = state != ChargingData.State.UNKNOWN;
        boolean gap = chargeAt < 0 || at - chargeAt > GAP_MS;
        if (sample && known) chargeAt = at;
        if (sample && known && gap) { last = candidate = state; candidateCount = 0; }
        if (sample && known && !gap) {
            candidateCount = candidate == state ? candidateCount + 1 : 1; candidate = state;
            if (candidateCount >= 2 && state != last) {
                if (last == ChargingData.State.UNKNOWN) { last = state; }
                else if (state == ChargingData.State.CHARGING) events.add(new Event("Charging started", "The car reports active charging.", "bolt.car", 0));
                else if (state == ChargingData.State.COMPLETE) events.add(new Event("Charging complete", "The car reports charging complete.", "battery.100", 0));
                else if (state == ChargingData.State.FAULT) events.add(new Event("Charging fault", "Check the charger and Kia's EV screen.", "exclamationmark.triangle", 1));
                else if (last == ChargingData.State.CHARGING) events.add(new Event("Charging stopped", "The car no longer reports active charging.", "bolt.slash", 0));
                last = state;
            }
        } else if (sample && !known) { candidate = state; candidateCount = 0; }
        if (sample && !Double.isNaN(soc) && !Double.isInfinite(soc) && soc >= 0 && soc <= 100) {
            if (soc >= 22) lowWarned = false;
            if (soc >= 12) criticalWarned = false;
            if (state != ChargingData.State.CHARGING) {
                if (soc <= 10 && !criticalWarned) { events.add(new Event("Battery very low", "Battery charge is " + (int) Math.floor(soc) + "%.", "battery.0", 2)); criticalWarned = lowWarned = true; }
                else if (soc <= 20 && !lowWarned) { events.add(new Event("Battery low", "Battery charge is " + (int) Math.floor(soc) + "%.", "battery.25", 1)); lowWarned = true; }
            }
        }
        if (indicatorAt <= conditionSeen) return events;
        conditionSeen = indicatorAt;
        if (condition == 0 || condition == 1) {
            boolean first = conditionAt < 0 || indicatorAt - conditionAt > GAP_MS;
            conditionAt = indicatorAt;
            if (first) {
                conditioning = conditioningCandidate = condition;
                conditioningCount = 0;
                return events;
            }
            conditioningCount = conditioningCandidate == condition ? conditioningCount + 1 : 1; conditioningCandidate = condition;
            if (conditioningCount >= 2 && condition != conditioning) {
                if (conditioning >= 0) events.add(new Event(condition == 1 ? "Battery conditioning active" : "Battery conditioning stopped",
                        condition == 1 ? "The car confirms battery conditioning is active." : "The car no longer reports active battery conditioning.", "thermometer.medium", 0));
                conditioning = condition;
            }
        } else { conditioningCandidate = -1; conditioningCount = 0; }
        return events;
    }
}
