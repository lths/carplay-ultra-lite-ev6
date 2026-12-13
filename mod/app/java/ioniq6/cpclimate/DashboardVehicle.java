package ioniq6.cpclimate;

import android.content.Context;
import android.os.SystemClock;
import hmgapi.client.HmgApi;

import java.io.IOException;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;

final class DashboardVehicle {
    static final int MEDIA = 14, NAVIGATION = 13, VOLUME_MAX = 45;
    static final String[] PANEL = {"hv.soc", "battery12v.soc", "hv.conditioning_active", "conditioning.state"};
    private static final String DATC = "com.hkmc.micom.datc", USM = "com.hkmc.micom.usm";
    private final HmgApi api = HmgApi.connect().timeout(2400);
    private final boolean target = CarApi.ev6Target(CarApi.product());
    private final int getVolume = CarApi.code(CarApi.AUDIO, "getVolume", "(II)I");
    private final int setVolume = CarApi.code(CarApi.AUDIO, "setVolume", "(III)V");
    private final int getUnit = CarApi.code(CarApi.DATC, "getTemperatureUnit", "()I");
    private final int getDriverOnly = CarApi.code(CarApi.DATC, "getDriverOnlyValue", "()I");
    private final int getFlag = CarApi.code(CarApi.DATC, "getVRClimateStatus", "(I)F");
    private final boolean flagsKnown = CarApi.climateFlagMismatches().isEmpty();
    private final int getRange = CarApi.code(CarApi.hscanLoader(), CarApi.HSCAN, "ableDriveDistance", "(B)I");
    private final int getDistanceUnit = CarApi.code(CarApi.USM, "getDistanceSpeedUnit", "()I");
    private ChargingReader charging;
    private long temperatureAt = -1;
    private double minimum = Double.NaN;

    static final class Snapshot {
        Map<String, String> readings = Collections.emptyMap();
        String driver = VehicleReading.NONE, passenger = VehicleReading.NONE, range = VehicleReading.NONE;
        int media = -1, navigation = -1, fan = -1;
        double minimum = Double.NaN;
        EvData data = new EvData(-1);
        String soc() { return percent(data.fields.containsKey("soc") ? data.text("soc") : readings.get("hv.soc")); }
        String aux() { return percent(data.fields.containsKey("aux") ? data.text("aux") : readings.get("battery12v.soc")); }
        ChargingData.Sample charge;
        boolean canSetVolume, conditioningEnabled;
    }

    Snapshot read(Context context, boolean refreshCharging) {
        Snapshot s = new Snapshot();
        EvData shared = target ? DashboardMediaLink.snapshot(context) : null;
        boolean complete = shared != null && shared.fields.containsKey("soc") && shared.fields.containsKey("aux");
        try {
            s.readings = complete ? api.vehicle("gear.park", "hv.conditioning_active", "conditioning.state",
                    "seat_state.driver", "seat_state.passenger", "seat_state.rear_left", "seat_state.rear_right", "wheel_heat")
                    : api.vehicle("hv.soc", "battery12v.soc", "gear.park", "hv.conditioning_active", "conditioning.state",
                    "seat_state.driver", "seat_state.passenger", "seat_state.rear_left", "seat_state.rear_right", "wheel_heat");
        } catch (Exception unavailable) { /* Show unavailable readings. */ }
        try { s.conditioningEnabled = api.settings().optBoolean(Conditioning.SETTING, false); }
        catch (Exception unavailable) { /* Disabled unless confirmed. */ }
        if (!target) return s;
        s.media = volume(MEDIA);
        s.navigation = volume(NAVIGATION);
        s.canSetVolume = setVolume >= 0;
        readTemperatures(s);
        long now = SystemClock.elapsedRealtime();
        if (temperatureAt < 0 || now - temperatureAt >= 5000) {
            temperatureAt = now;
            minimum = Double.NaN;
            try {
                int c = Integer.parseInt(api.vehicle("hv.battery_temp_min").get("hv.battery_temp_min"));
                if (c >= -40 && c <= 60) minimum = c;
            } catch (Exception unavailable) { /* Optional on older builds. */ }
        }
        now = SystemClock.elapsedRealtime();
        if (now - temperatureAt < EvData.MAX_AGE) s.minimum = minimum;
        if (shared != null && shared.fresh(now)) {
            s.data = shared;
            s.charge = shared.charge;
            if (shared.integer("unit") >= 0)
                s.range = VehicleReading.distance(shared.number("range"), shared.integer("unit") == 1);
            return s;
        }
        try {
            int km = OemBinder.exchange(CarApi.HSCAN_SERVICE, CarApi.HSCAN, getRange, true, 0);
            int unit = OemBinder.exchange(USM, CarApi.USM, getDistanceUnit, true);
            if (km >= 0 && km <= 1000 && (unit == 0 || unit == 1)) s.range = VehicleReading.distance(km, unit == 1);
        } catch (Exception unavailable) { /* Keep the readout unknown. */ }
        if (refreshCharging) {
            if (charging == null) {
                String power = "unverified", time = "unverified";
                try {
                    org.json.JSONObject settings = api.settings();
                    power = settings.optString("charging_power_unit", power);
                    time = settings.optString("charging_time_unit", time);
                } catch (Exception unavailable) { /* The charging reader only displays verified units. */ }
                charging = new ChargingReader(message -> {}, power, time);
            }
            s.charge = charging.sample();
            if (s.charge.state != ChargingData.State.CHARGING) {
                s.charge.power = null;
                s.charge.minutes = null;
            }
        }
        return s;
    }

    private void readTemperatures(Snapshot s) {
        if (!flagsKnown) return;
        try {
            int unit = OemBinder.exchange(DATC, CarApi.DATC, getUnit, true);
            if (unit != 1 && unit != 2) return;
            float on = flag(12);
            if (on == 0) {
                s.fan = 0;
                s.driver = s.passenger = "Off";
                return;
            }
            if (on != 1) return;
            try {
                float fan = flag(5);
                if (fan >= 0 && fan <= 9 && fan == (int)fan) s.fan = fan > 1 ? (int)fan - 1 : (int)fan;
            } catch (Exception unavailable) { /* Fan feedback is optional. */ }
            float driver = flag(2);
            s.driver = temperature(driver, unit == 1);
            int driverOnly = getDriverOnly < 0 ? -1 : OemBinder.exchange(DATC, CarApi.DATC, getDriverOnly, true);
            if (driverOnly == 1) s.passenger = "Off";
            else if (flag(22) == 1) s.passenger = s.driver;
            else {
                float raw = flag(29);
                if (raw > 0) {
                    float celsius = raw / 2 + 14;
                    s.passenger = temperature(unit == 1 ? celsius : Math.round(celsius * 1.8 + 32), unit == 1);
                }
            }
        } catch (Exception unavailable) { /* The app can still display HMG-API readings. */ }
    }

    private float flag(int selector) throws Exception {
        // Parcel stores an AIDL float as 32 bits, the same width as its int read.
        return Float.intBitsToFloat(OemBinder.exchange(DATC, CarApi.DATC, getFlag, true, selector));
    }

    private static String temperature(float value, boolean celsius) {
        if (!(value >= (celsius ? 14 : 57) && value <= (celsius ? 32 : 90))) return VehicleReading.NONE;
        return String.format(Locale.US, value == (int) value ? "%.0f°%s" : "%.1f°%s", value, celsius ? "C" : "F");
    }

    private int volume(int stream) {
        try {
            int v = OemBinder.exchange(CarApi.AUDIO_SERVICE, CarApi.AUDIO, getVolume, true, stream, 0);
            if (v >= 0 && v <= VOLUME_MAX) return v;
        } catch (Exception unavailable) { /* The APK's service access depends on firmware. */ }
        return -1;
    }

    String adjust(int stream, int direction) throws Exception {
        int current = volume(stream);
        if (current < 0 || setVolume < 0) return "CarPlay volume unavailable";
        int next = Math.max(0, Math.min(VOLUME_MAX, current + direction));
        if (next != current) OemBinder.exchange(CarApi.AUDIO_SERVICE, CarApi.AUDIO, setVolume, false, stream, next, 0);
        return null;
    }

    String command(String command, String... arguments) throws IOException {
        if (!Conditioning.MOD.equals(api.mod())) return "HMG-API access unavailable";
        return reply(api.command(command, arguments));
    }

    String ambient(String action, String value) throws IOException {
        if (!Conditioning.MOD.equals(api.mod())) return "HMG-API access unavailable";
        api.command("ambient_light", "owner_change", "release");
        return reply(api.command("ambient_light", action, value));
    }

    String conditioning(boolean start) throws IOException {
        if (!Conditioning.MOD.equals(api.mod()) || !api.settings().optBoolean(Conditioning.SETTING, false)) {
            return "Enable HMG-API battery conditioning in CarPlay Ultra-Lite settings.";
        }
        String result = Conditioning.answer(start ? Conditioning.START : Conditioning.STOP,
                action -> api.command("conditioning", action));
        Conditioning.Status status = Conditioning.status(result);
        return status == null ? reply(result) : status.label();
    }

    private static String reply(String result) {
        if (result == null) return "Vehicle service unavailable";
        return result.replace('\r', ' ').replace('\n', ' ').trim();
    }

    static String percent(String value) {
        if (value != null) try {
            float number = Float.parseFloat(value);
            if (number >= 0 && number <= 100) return (int) Math.floor(number) + "%";
        } catch (NumberFormatException unavailable) { }
        return VehicleReading.NONE;
    }

    static String conditioningLabel(Map<String, String> readings) {
        if ("1".equals(readings.get("hv.conditioning_active"))) return "Conditioning active";
        String state = readings.get("conditioning.state");
        if (state == null || "-".equals(state)) return "Conditioning —";
        return "Conditioning " + state.replace('_', ' ');
    }
}
