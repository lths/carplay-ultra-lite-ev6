package ioniq6.cpclimate;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import static ioniq6.cpclimate.EvData.format;

/** Observed segments only. Gaps never add distance, charging time or energy to the next segment. */
final class EnergyJournal {
    static final long GAP = 30000;
    private static final int LIMIT = 24;
    private final File file;
    private final ArrayList<String> history = new ArrayList<>();
    private final ArrayList<Integer> aux = new ArrayList<>();
    private final TreeMap<Integer,Double> curve = new TreeMap<>();
    private long last = -1, auxAt = -1, saved = -1, start, wall;
    private double firstSoc, firstKm, distance, energy, used, climateWh, otherWh, packWh;
    private boolean charging, low, dirty, auxComplete, collecting;
    private int lowCount;
    private EvData previous;
    private String active = "";

    EnergyJournal(File file) {
        this.file = file;
        if (file == null || !file.isFile() || file.length() > 32768) return;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != EvData.REQUEST) return;
            int n = in.readUnsignedByte();
            if (n > LIMIT) return;
            for (int i = 0; i < n; i++) history.add(in.readUTF());
            int count = in.readUnsignedByte();
            if (count > 96) throw new IOException();
            for (int i = 0; i < count; i++) aux.add(in.readUnsignedByte());
            count = in.readUnsignedByte();
            if (count > 101) throw new IOException();
            for (int i = 0; i < count; i++) curve.put(in.readUnsignedByte(), in.readDouble());
        } catch (IOException bad) { history.clear(); aux.clear(); curve.clear(); }
    }

    private void close() {
        if (!active.isEmpty()) {
            history.add(0, active);
            if (history.size() > LIMIT) history.remove(LIMIT);
            dirty = true;
        }
        active = "";
        previous = null;
    }

    void idle() { close(); last = -1; save(); }

    void observe(EvData d, long wallMs) {
        long dt = d.at - last;
        if (last < 0 || dt <= 0 || dt > GAP) { close(); lowCount = 0; }
        last = d.at;
        double battery = d.number("aux");
        if (battery >= 0 && battery <= 100) {
            if (auxAt < 0 || d.at - auxAt >= 60000 || d.at < auxAt) {
                auxAt = d.at;
                if (aux.size() == 96) aux.remove(0);
                aux.add((int)battery);
                dirty = true;
            }
            if (battery >= 50) low = false;
            lowCount = battery <= 40 ? lowCount + 1 : 0;
            if (!low && lowCount >= 2) { low = true; d.put("alert", "1"); }
            if (low) d.put("low", "1");
        } else lowCount = 0;
        double km = d.number("odo"), soc = d.number("soc");
        boolean plug = d.charge.state == ChargingData.State.CHARGING;
        // An undecoded state can still supply a trip via the odometer. Never count it as charge.
        if (previous != null) {
            double delta = km - previous.number("odo");
            if (charging != plug || (!plug && !(delta >= 0 && delta <= .25 + dt / 12000.0))
                    || (!plug && Double.isNaN(firstSoc) && soc >= 0)) close();
        }
        if (previous == null) {
            charging = plug;
            start = d.at;
            wall = wallMs;
            firstSoc = soc;
            firstKm = km;
            distance = energy = climateWh = otherWh = packWh = 0;
            used = Double.NaN;
            collecting = !plug && km >= 0;
            auxComplete = d.number("climate") >= 0 && d.number("other") >= 0 && d.number("pack") >= 0;
            if (plug) { curve.clear(); dirty = true; }
        }
        if (plug) {
            if (soc >= 0 && soc <= 100 && d.charge.power != null)
                curve.put((int)Math.floor(soc), d.charge.power);
            if (previous != null) {
                Double a = previous.charge.power, b = d.charge.power;
                if (a != null && b != null) energy += (a + b) * .5 * dt / 3600000.0;
                else energy = Double.NaN;
            }
            used = energy;
            if (Double.isNaN(used)) used = (soc - firstSoc) * d.number("capacity") / 100;
            if (used >= 0) d.put("added", used);
        } else if (previous != null && collecting) {
            distance = km - firstKm;
            d.reading("tripKm", distance, 0, 10000);
            used = Double.NaN;
            if (distance > 0 && firstSoc - soc >= .5) {
                used = (firstSoc - soc) * d.number("capacity") / 100;
                d.reading("used", used, 0, 100);
                if (distance >= 1) d.reading("eff", distance / used, .1, 30);
            }
            double hours = dt / 3600000.0;
            if (d.number("climate") >= 0 && d.number("other") >= 0 && d.number("pack") >= 0) {
                climateWh += d.number("climate") * hours;
                otherWh += d.number("other") * hours;
                packWh += d.number("pack") * hours;
            } else auxComplete = false;
            if (auxComplete && used > 0) {
                d.reading("drive", used - (climateWh + otherWh + packWh) / 1000, 0, 100);
                d.put("hvacKwh", climateWh / 1000);
                d.put("otherKwh", (otherWh + packWh) / 1000);
            }
        }
        previous = d;
        long elapsed = (d.at - start) / 1000;
        d.put("seconds", elapsed);
        if ((plug && elapsed > 0) || (!plug && distance >= .1)) {
            String stamp = new SimpleDateFormat("MMM d HH:mm", Locale.US).format(new Date(wall));
            String type = plug ? "Charge" : format("Trip  %.1f km", distance);
            String duration = elapsed < 60 ? elapsed + " s" : (elapsed / 60) + " min";
            active = format("%s   %s   %s   %s", stamp, type, duration,
                    used >= 0 ? format("~%.2f kWh", used) : "—");
            dirty = true;
        }
        StringBuilder lines = new StringBuilder();
        if (!active.isEmpty()) lines.append(active).append("  ·  current\n");
        for (String row : history) lines.append(row).append('\n');
        d.put("history", lines.toString().trim());
        StringBuilder trace = new StringBuilder();
        for (Map.Entry<Integer,Double> p : curve.entrySet())
            trace.append(p.getKey()).append(',').append(format("%.2f", p.getValue())).append(' ');
        d.put("curve", trace.toString().trim());
        StringBuilder volts = new StringBuilder();
        for (int i = 0; i < aux.size(); i++) volts.append(i).append(',').append(aux.get(i)).append(' ');
        d.put("trend", volts.toString().trim());
        if (dirty && (saved < 0 || d.at - saved >= 60000)) save();
    }

    private void save() {
        if (!dirty || file == null) return;
        saved = last;
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try {
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
                out.writeInt(EvData.REQUEST);
                int count = Math.min(LIMIT, history.size() + (active.isEmpty() ? 0 : 1));
                out.writeByte(count);
                if (!active.isEmpty()) { out.writeUTF(active); count--; }
                for (int i = 0; i < count; i++) out.writeUTF(history.get(i));
                out.writeByte(aux.size());
                for (int n : aux) out.writeByte(n);
                out.writeByte(curve.size());
                for (Map.Entry<Integer,Double> p : curve.entrySet()) {
                    out.writeByte(p.getKey()); out.writeDouble(p.getValue());
                }
            }
            if (tmp.renameTo(file)) dirty = false;
        } catch (IOException unavailable) { tmp.delete(); }
    }
}
