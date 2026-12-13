package ioniq6.cpclimate;

import java.io.*;
import java.util.*;

/** Read-only display data shared by the DiPO worker, dashboard and widget. */
final class EvData {
    static final int REQUEST = 0x45563631;
    static final long MAX_AGE = 12000;
    final long at;
    long owner; // DiPO process only, never transmitted
    final Map<String,String> fields = new LinkedHashMap<>();
    ChargingData.Sample charge = new ChargingData.Sample();

    EvData(long at) { this.at = at; }
    boolean fresh(long now) { return at >= 0 && now >= at && now - at < MAX_AGE; }
    String text(String key) {
        String value = fields.get(key);
        return value == null || value.isEmpty() ? VehicleReading.NONE : value;
    }
    void put(String key, Object value) { if (value != null) fields.put(key, value.toString()); }
    double number(String key) {
        try { return Double.parseDouble(text(key)); }
        catch (NumberFormatException bad) { return Double.NaN; }
    }
    void reading(String key, double value, double low, double high) {
        if (value >= low && value <= high) put(key, value);
    }
    static String format(String pattern, Object... args) { return String.format(Locale.US, pattern, args); }
    String quantity(String key, String unit) {
        double n = number(key);
        return Double.isNaN(n) || Double.isInfinite(n) ? VehicleReading.NONE : format("%.1f %s", n, unit);
    }
    // CVEV Gen 2 reports half-percent counts. Match the EV app's range check before rounding.
    void chargeTargets(int slow, int quick) {
        chargeTarget("SLOW", slow);
        chargeTarget("QUICK", quick);
    }
    private void chargeTarget(String key, int raw) {
        if (raw >= 100 && raw <= 200) put(key, Math.round(raw * .5f));
        else fields.remove(key);
    }
    String targets() { return percent("SLOW") + " / " + percent("QUICK"); }

    static double capacity(int raw) {
        int wh = raw * 2;
        for (int profile : new int[]{58000, 77400, 84000})
            if (raw > 0 && raw <= 50000 && Math.abs(wh - profile) <= 1000) return profile / 1000.0;
        return Double.NaN;
    }
    static double arrival(double soc, double rangeKm, double remainingKm) {
        if (!(soc > 0 && soc <= 100 && rangeKm > 0 && rangeKm <= 1500 && remainingKm >= 0 && remainingKm <= 5000))
            return Double.NaN;
        return soc * (1 - remainingKm / rangeKm);
    }
    int integer(String key) {
        double n = number(key);
        return n == (int)n ? (int)n : -1;
    }
    String percent(String key) { return integer(key) < 0 ? VehicleReading.NONE : integer(key) + "%"; }
    void encodeCharge() {
        put("state", charge.state.name());
        put("connector", charge.connector);
        put("evseReady", charge.evseReady);
        if (charge.state == ChargingData.State.CHARGING) {
            put("kw", charge.power);
            put("minutes", charge.minutes);
        }
    }
    void write(DataOutputStream out) throws IOException {
        out.writeInt(REQUEST);
        out.writeLong(at);
        out.writeInt(fields.size());
        for (Map.Entry<String,String> e : fields.entrySet()) {
            out.writeUTF(e.getKey());
            out.writeUTF(e.getValue());
        }
    }
    static EvData read(DataInputStream in) throws IOException {
        if (in.readInt() != REQUEST) throw new IOException("EV data version");
        EvData data = new EvData(in.readLong());
        int n = in.readInt();
        if (n < 0 || n > 64) throw new IOException("EV field count");
        for (int i = 0; i < n; i++) {
            String key = in.readUTF(), value = in.readUTF();
            if (key.length() > 32 || value.length() > 4096 || data.fields.put(key, value) != null)
                throw new IOException("EV field size or duplicate");
        }
        try { data.charge.state = ChargingData.State.valueOf(data.text("state")); }
        catch (IllegalArgumentException unknown) { data.charge.state = ChargingData.State.UNKNOWN; }
        data.charge.connector = data.fields.get("connector");
        String ready = data.text("evseReady");
        if ("true".equals(ready) || "false".equals(ready)) data.charge.evseReady = Boolean.valueOf(ready);
        data.charge.power = ChargingData.power(data.number("kw"), "kw");
        data.charge.minutes = ChargingData.minutes(data.number("minutes"), "minutes");
        return data;
    }
}
