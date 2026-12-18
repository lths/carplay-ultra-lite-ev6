package ioniq6.cpclimate;

import java.io.*;
import static ioniq6.cpclimate.CallPopupPolicy.Decision.*;

/** Deterministic synthetic head-unit data. No access to Android, the car, or captured logs. */
public final class Ev6SimulationTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    static void near(double actual, double expected) {
        check(Math.abs(actual - expected) < .00001, "got " + actual + " expected " + expected);
    }

    static EvData frame(long time, double odo, double battery, int aux, boolean charging, Double kw) {
        EvData d = new EvData(time);
        d.reading("odo", odo, 0, 2000000);
        d.reading("soc", battery, .1, 100);
        d.reading("aux", aux, 0, 100);
        d.put("capacity", EvData.capacity(38700));
        d.put("climate", 1200);
        d.put("pack", 300);
        d.put("other", 500);
        d.charge.state = charging ? ChargingData.State.CHARGING : ChargingData.State.IDLE;
        d.charge.power = kw;
        d.encodeCharge();
        return d;
    }

    static void wire() throws Exception {
        EvData d = frame(10, 1234, 50, 85, true, 101.5);
        check(d.fresh(10) && d.fresh(12009) && !d.fresh(12010) && !d.fresh(9), "freshness boundaries");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        d.chargeTargets(180, 200);
        check("90% / 100%".equals(d.targets()), "EV6 Gen 2 slow/quick target counts");
        d.write(new DataOutputStream(bytes));
        EvData copy = EvData.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        check(copy.fields.equals(d.fields) && copy.at == 10 && copy.charge.state == ChargingData.State.CHARGING, "wire fields");
        near(copy.charge.power, 101.5);
        check("90% / 100%".equals(copy.targets()), "dashboard and Vehicle share the decoded targets");
        d.chargeTargets(100, 179);
        check("50% / 90%".equals(d.targets()), "lower limit and OEM half-step rounding");
        d.chargeTargets(99, 201);
        check("— / —".equals(d.targets()), "invalid targets clear old values");
        d.chargeTargets(-1, 160);
        check("— / 80%".equals(d.targets()), "unavailable AC cannot hide valid DC");
        d.chargeTargets(120, 255);
        check("60% / —".equals(d.targets()), "invalid DC cannot hide valid AC");
        check(copy.charge.minutes == null && copy.integer("unit") == -1, "absent units remain unknown");
        for (int size : new int[]{-1, 65, 2}) {
            bytes.reset();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(EvData.REQUEST); out.writeLong(0); out.writeInt(size);
            for (int i = 0; i < 2; i++) { out.writeUTF("soc"); out.writeUTF("50"); }
            try {
                EvData.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
                throw new AssertionError("malformed data accepted");
            } catch (IOException expected) { }
        }
        near(EvData.arrival(75, 300, 100), 50);
        check(EvData.arrival(70, 200, 300) < 0 && Double.isNaN(EvData.arrival(50, 0, 20)), "range guard");
        check(Double.isNaN(EvData.capacity(1234)) && Double.isNaN(EvData.capacity(39201)), "profile mismatch");
        near(EvData.capacity(29000), 58);
        near(EvData.capacity(42000), 84);
        check(ChargingData.state("NONE_CHARGING") == ChargingData.State.IDLE, "EV6 enum");
    }

    static void drive(File file) throws Exception {
        EnergyJournal journal = new EnergyJournal(file);
        EvData first = frame(0, 1000, 80, 40, false, null);
        journal.observe(first, 0);
        check(!first.fields.containsKey("low"), "debounce first low reading");
        EvData second = frame(5000, 1000.1, 80, 38, false, null);
        journal.observe(second, 5000);
        check(second.fields.containsKey("alert") && second.fields.containsKey("low"), "12V alert");
        EvData trip = null;
        for (int i = 2; i <= 24; i++) {
            trip = frame(i * 5000L, 1000 + i * .1, 80 - i / 24.0, 39, false, null);
            journal.observe(trip, trip.at);
            check(!trip.fields.containsKey("alert"), "12V duplicate");
            if (i < 12) check(!trip.fields.containsKey("used"), "SOC noise");
        }
        near(trip.number("tripKm"), 2.4);
        near(trip.number("used"), .774);
        near(trip.number("eff"), 2.4 / .774);
        near(trip.number("drive"), .774 - 2.0 / 30);
        near(trip.number("hvacKwh"), .04);
        near(trip.number("otherKwh"), .8 / 30);
        EvData gap = frame(155000, 1020, 75, 55, false, null);
        journal.observe(gap, gap.at);
        check(!gap.fields.containsKey("tripKm") && !gap.fields.containsKey("low"), "sleep gap and rearm");
        EvData charge = frame(160000, 1020, 75, 38, true, 90.0);
        journal.observe(charge, charge.at);
        EvData end = frame(180000, 1020, 76, 39, true, 100.0);
        journal.observe(end, end.at);
        near(end.number("added"), 95.0 / 180);
        check(end.fields.containsKey("alert") && end.text("curve").equals("75,90.00 76,100.00"), "curve and second low");
        journal.idle();
        EnergyJournal reopened = new EnergyJournal(file);
        EvData restart = frame(200000, 1020, 76, 90, false, null);
        reopened.observe(restart, restart.at);
        check(restart.text("history").contains("Trip  2.4 km") && restart.text("history").contains("Charge")
                && restart.text("trend").contains("0,40") && restart.text("curve").equals(end.text("curve")), "history survives restart");
        for (int i = 0; i < 110; i++) {
            long at = 300000 + i * 65000L;
            reopened.observe(frame(at, 1020, 76, 90, true, null), at);
            EvData sample = frame(at + 5000, 1020, 76.5, 90, true, null);
            reopened.observe(sample, sample.at);
            near(sample.number("added"), .387);
        }
        reopened.idle();
        EvData bounded = frame(9000000, 1020, 80, 90, false, null);
        new EnergyJournal(file).observe(bounded, bounded.at);
        check(bounded.text("history").split("\n").length == 24 && bounded.text("trend").split(" ").length == 96, "retention");
        try (FileOutputStream out = new FileOutputStream(file)) { out.write(8); }
        EvData corrupt = frame(0, 1020, 80, 90, false, null);
        new EnergyJournal(file).observe(corrupt, 0);
        check(corrupt.text("history").equals("—"), "damaged file");
    }

    static void reconnect() {
        ProjectionHealth h = new ProjectionHealth();
        VideoContext v = new VideoContext(() -> 0, () -> "com.daudio.app.dipo");
        // Replay the 230 ms timeout-to-disconnect window from ev6.17.
        h.reset(1);
        ProjectionHealth.Attempt delayed = h.event(1, 975, 1);
        ProjectionHealth.Attempt immediate = h.event(1, 1000, 4);
        check(delayed.delayMs == 100 && immediate.delayMs == 0, "timeout takes priority");
        check(!h.take(delayed, 1075, true), "superseded callback");
        check(h.take(immediate, 1080, true) && !h.take(immediate, 1081, true), "single request before teardown");
        check(h.report().contains("keyframes=1"), "request counted");
        h.event(1, 1080, -1);
        h.event(1, 1100, 0);
        h.event(1, 1400, 3);
        check(h.outcome(immediate, 5079) == null && h.outcome(delayed, 5080) == null, "correct request and window");
        String outcome = h.outcome(immediate, 5080);
        check(outcome.contains("counterResetMs=20 furtherErrors=1 picture=unverified")
                && h.outcome(immediate, 5081) == null, "bounded decoder observation");
        ProjectionHealth.Attempt replaced = h.event(1, 12000, 4);
        check(h.take(replaced, 12001, true), "start observation before replacement");
        h.reset(0);
        h.reset(2);
        check(h.outcome(replaced, 16001) == null, "replacement drops observation");
        ProjectionHealth.Attempt quiet = h.event(2, 0, 4);
        check(h.take(quiet, 0, true) && h.outcome(quiet, 4000).contains("counterResetMs=unknown"), "quiet is not recovery");
        h.reset(2);
        check(!h.take(h.event(2, 0, 4), 2501, true), "expired callback");
        ProjectionHealth.Attempt stale = null;
        for (int i = 1; i <= 500; i++) {
            v.session(true);
            long id = v.sessionId();
            h.reset(id);
            ProjectionHealth.Attempt timeout = h.event(id, 0, 4);
            check(id == i && !h.take(stale, 1, true), "stale callback");
            check(timeout.delayMs == 0 && h.event(id, 1, 2) == null && h.event(id, 2, 4) == null, "coalesced timeout");
            check(!h.take(timeout, 10, false), "hidden");
            ProjectionHealth.Attempt decode = h.event(id, 500, 3);
            h.event(id, 520, 0);
            check(!h.take(decode, 600, true), "recovered");
            timeout = h.event(id, 1000, 4);
            h.event(id, 1020, -1);
            check(!h.take(timeout, 1040, true) && h.event(id, 1500, 4) == null, "stock request");
            for (int n = 0; n < 3; n++) {
                long at = 12000 + n * 11000;
                decode = h.event(id, at, 1);
                check(h.take(decode, at + decode.delayMs, v.carPlayVisible()), "visible recovery");
                check(h.event(id, at + 401, 4) == null, "cooldown");
            }
            check(h.event(id, 48000, 4) == null && h.event(id, 72099, 4) == null, "rolling budget");
            stale = h.event(id, 72100, 4);
            check(stale != null, "budget released");
            v.session(false);
            h.reset(0);
            check(!h.take(stale, 72200, true) && h.event(id, 72200, 1) == null, "disconnected session");
        }
        CallPopupPolicy.Watch w = new CallPopupPolicy.Watch();
        check(w.update("p", "P", 4, true, "p", 1, false) == KEEP_CARPLAY, "ring");
        for (int i = 0; i < 3; i++)
            check(w.update("p", "p", 2, true, "p", 0, false) == KEEP_CARPLAY, "owner gap with no audio handover");
        check(w.update("p", "p", 2, false, null, -1, false) == KEEP_CARPLAY, "short loss");
        check(w.update("p", "p", 2, true, "p", 1, false) == KEEP_CARPLAY, "return");
        check(w.update("p", "p", 2, false, null, -1, true) == KEEP_CARPLAY, "debounce");
        check(w.update("p", "p", 2, false, null, -1, true) == SHOW_KIA, "handover");
        w = new CallPopupPolicy.Watch();
        check(w.update("p", "p", 2, true, "p", 0, true) == KEEP_CARPLAY &&
                w.update("p", "p", 2, true, "p", 0, true) == SHOW_KIA, "Bluetooth took over the connected phone");
        check(w.update("p", "x", 2, false, null, -1, true) == CALL_ENDED, "different phone");
        check(w.update("p", "p", 0, false, null, -1, true) == CALL_ENDED, "hung up");
    }

    public static void main(String[] args) throws Exception {
        wire();
        drive(new File(args[0], "synthetic-energy"));
        reconnect();
        System.out.println("ok   EV6 trip, charge curve, 12V alerts, telemetry, call handover and 500 reconnects");
    }
}
