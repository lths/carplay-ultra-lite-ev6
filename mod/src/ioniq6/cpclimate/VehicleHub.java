package ioniq6.cpclimate;

import android.os.SystemClock;
import java.io.File;
import java.util.*;

/** A single DiPO worker owns the slow EV getters. Consumers only see completed snapshots. */
final class VehicleHub extends Thread {
    static volatile VehicleHub instance;
    private final VideoContext video;
    private final VsChannel.Log log;
    private final File dir;
    private final boolean persist;
    private volatile EvData latest;
    private volatile long demand;
    private final Object sleepLock = new Object();
    private boolean resample;

    static void refresh() {
        VehicleHub hub = instance;
        if (hub == null) return;
        synchronized (hub.sleepLock) {
            hub.resample = true;
            hub.sleepLock.notifyAll();
        }
    }
    private int failures;
    private final Map<String,Integer> flags = new HashMap<>();
    private final ClassLoader hscan = CarApi.hscanLoader();
    private final int unit = CarApi.code(CarApi.USM, "getDistanceSpeedUnit", "()I");
    private final int generation = CarApi.code(CarApi.HEV, "getCanDBGenerationInfo", "()I");
    private final int hev = CarApi.code(CarApi.HEV, "getHEVStatus", "(I)I");
    private final int odo = code("getOdometer","(B)F"), range = code("ableDriveDistance","(B)I");
    private final int battery = code("remainBatteryPercentage","()F"), aux = code("getBatSoc","()I");
    private final int speed = code("getCarSpeed","(B)F");
    private ChargingReader charger;

    VehicleHub(VideoContext video, File dir, boolean persist, VsChannel.Log log) {
        super("cp-climate-ev");
        this.video = video;
        this.log = log;
        this.dir = dir;
        this.persist = persist;
        setDaemon(true);
    }

    private int code(String name, String desc) { return CarApi.code(hscan, CarApi.HSCAN, name, desc); }

    static EvData snapshot(boolean request) {
        VehicleHub hub = instance;
        if (hub == null) return null;
        long now = SystemClock.elapsedRealtime();
        if (request) hub.demand = now + 10000;
        EvData data = hub.latest;
        return data != null && data.owner == hub.video.sessionId() && data.fresh(now) ? data : null;
    }

    private int get(String service, String iface, int code, int... args) {
        if (code < 0) return -1;
        try { return OemBinder.exchange(service, iface, code, true, args); }
        catch (Exception unavailable) { failures++; return -1; }
    }

    private int read(int code, int... args) { return get(CarApi.HSCAN_SERVICE, CarApi.HSCAN, code, args); }

    private int flag(String name) {
        if (!flags.containsKey(name)) {
            int id = -1;
            try { id = Class.forName("com.hkmc.hev.HEVManager$HEVFlag").getField(name).getInt(null); }
            catch (Exception | LinkageError unavailable) { }
            flags.put(name, id);
        }
        int id = flags.get(name);
        return id < 0 ? -1 : get(CarVehicle.HEV, CarApi.HEV, hev, id);
    }

    private void electric(EvData d) {
        if (get(CarVehicle.HEV, CarApi.HEV, generation) != 2) return;
        d.reading("capacity", EvData.capacity(flag("BMS_EVENERGYCAPA")), 50, 90);
        d.chargeTargets(flag("TARGET_SOC_SLOW"), flag("TARGET_SOC_QUICK"));
        // Gen 2 scales from the EV Routing 0.5.2 adapter, resolved through the firmware's named flags.
        int c = flag("DATC_CLMTPWRCNSMPTN_W"), e = flag("PWR_OTHER_ECU");
        int b = flag("DATC_BATTERYCOMPPWRCON_W"), h = flag("XEV_BATHEATPWRMONCON_W");
        if (c < 0 || c >= 65535 || e < 0 || b < 0 || h < 0 || e >= 255 || b >= 255 || h >= 255
                || c * 20.0 + e * 10 + b * 20 + h * 100 > 30000) return;
        d.put("climate", c * 20);
        d.put("other", e * 10);
        d.put("pack", b * 20 + h * 100);
    }

    private EvData sample(long now) {
        EvData d = new EvData(now);
        d.reading("soc", Float.intBitsToFloat(read(battery)), .1, 100);
        d.reading("range", read(range, 0), 0, 1500);
        d.reading("odo", Float.intBitsToFloat(read(odo, 0)), .1, 2000000);
        d.reading("speed", Float.intBitsToFloat(read(speed, 0)), 0, 320);
        d.reading("aux", read(aux), 0, 100);
        d.reading("unit", get(CarVehicle.USM, CarApi.USM, unit), 0, 1);
        try {
            if (charger == null) charger = new ChargingReader(log::log, ChargingReader.configuredPowerUnit, ChargingReader.configuredTimeUnit);
            d.charge = charger.sample();
        } catch (RuntimeException | LinkageError unavailable) { failures++; }
        d.encodeCharge();
        try { electric(d); }
        catch (RuntimeException | LinkageError unavailable) { failures++; }
        CarClimate climate = CarClimate.instance;
        int[] doors = climate == null ? null : climate.doorStates();
        if (doors != null && doors.length == 10) {
            StringBuilder bits = new StringBuilder();
            for (int n : doors) bits.append(n == 0 ? '0' : n == 1 ? '1' : '?');
            d.put("doors", bits);
        }
        d.put("status", CpClimate.health.report() + " readErrors=" + failures);
        return d;
    }

    @Override public void run() {
        if (!CarApi.ev6Target(CarApi.product())) return;
        File file = new File(dir, "ev6-energy-v1");
        if (!persist) { file.delete(); new File(dir, "ev6-energy-v1.tmp").delete(); }
        EnergyJournal journal = new EnergyJournal(persist ? file : null);
        long lastReport = -1, lastOwner = -1;
        String lastTargets = null;
        while (!isInterrupted()) {
            long now = SystemClock.elapsedRealtime();
            long session = video.sessionId();
            boolean active = session != 0 || now < demand;
            try {
                if (!active) {
                    if (latest != null) journal.idle();
                    latest = null;
                } else {
                    EvData d = sample(now);
                    d.owner = session;
                    if (session == video.sessionId() && d.fresh(SystemClock.elapsedRealtime())) {
                        journal.observe(d, System.currentTimeMillis());
                        latest = d;
                        String targets = d.targets();
                        if (lastOwner != session || !targets.equals(lastTargets)) {
                            log.log("VEH charge targets AC / DC " + targets);
                            lastTargets = targets;
                        }
                        if (lastOwner != session || lastReport < 0 || now - lastReport >= 60000) {
                            log.log("HEALTH " + d.text("status") + " soc=" + d.fields.containsKey("soc")
                                    + " charge=" + d.charge.state + " energy=" + d.fields.containsKey("capacity"));
                            lastReport = now;
                            lastOwner = session;
                        }
                    }
                }
            } catch (RuntimeException | LinkageError unavailable) {
                latest = null;
                if (++failures <= 5) log.log("HEALTH telemetry unavailable");
            }
            synchronized (sleepLock) {
                try { if (!resample) sleepLock.wait(active ? 5000 : 1000); }
                catch (InterruptedException stop) { return; }
                resample = false;
            }
        }
    }
}
