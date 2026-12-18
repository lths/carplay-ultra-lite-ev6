package ioniq6.cpclimate;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.IBinder;
import android.os.Parcel;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * The car's page in CarPlay's Vehicle app (VehiclePage), filled from the car and acted on:
 *
 * - Live readings, every few seconds while the phone is on a vehicle state stream: battery level, range and
 *   odometer from the HSCAN service's getters (tm_hscan_service; the ones the EV routing mod and ev-calib read),
 *   shown in the unit the car is set to. Getters only: no listener is registered and nothing is written, and
 *   HMG-API's own vehicle readings are not used (its vehicle service crashes system_server on the Ioniq 6).
 *   The calls are looked up by name and signature (CarApi) in com.hkmc.ext.hcan.jar; one this firmware doesn't
 *   have leaves its line at a dash. The charging and tyre status getters are read and logged only, until what
 *   their values mean has been seen on the car.
 * - Buttons that open a screen on the head unit: the car's home screen, the HMG-API app, NEMESIS Manager, the
 *   ambient light app, and the car's EV and vehicle settings screens.
 * - The ambient light effect's switch (Light Vibes): DiPO can't write another app's settings, so the request
 *   goes to a file that the mod's root service (svc/helper.sh) applies, and the state comes back the same way.
 * - Battery preconditioning can use the mod's HMG-API service or Launchpad. The charging panel shows the
 *   actual conditioning indicator independently of the selected controller's request state.
 */
final class CarVehicle extends Thread implements VehiclePage.Listener {
    static final String HSCAN = CarApi.HSCAN_SERVICE, HSCAN_IFACE = CarApi.HSCAN;
    static final String HSCAN_JAR = CarApi.HSCAN_JAR;
    static final String USM = "com.hkmc.micom.usm";
    static final long PERIOD_MS = 5000;
    static final String LIGHTS_REQUEST = "cpc-lights-req", LIGHTS_STATE = "cpc-lights-state";
    static final String S_CAR = "Vehicle", S_LIGHTS = "Ambient light", S_OPEN = "Head unit";
    static final String S_COMFORT = "Comfort", S_CHARGING = "Charging", S_BODY = "Body";
    static volatile boolean tireCodes;
    static final String TRIP = "Trip and Energy", TIRES = "Tire status codes";
    static final String[] CORNERS = {"Front left", "Front right", "Rear left", "Rear right"};
    static final String[][] ENERGY_ROWS = {
            {"trip_time", "Time observed", "clock"}, {"used", "Net use · estimate", "bolt"},
            {"drive", "Driving · estimate", "car"}, {"hvacKwh", "Cabin · estimate", "fan"},
            {"otherKwh", "Pack and accessories · estimate", "bolt"}, {"capacity", "Battery profile", "battery.100"},
            {"climate_w", "Cabin power", "fan"}, {"pack_w", "Battery thermal power", "thermometer.medium"},
            {"other_w", "Accessory power", "bolt"}
    };
    static final String OPEN_DASHBOARD = "open_dashboard";
    static final String DASHBOARD_COMPONENT = "ioniq6.cpclimate.dashboard/ioniq6.cpclimate.DashboardActivity";
    // Reserve the removed Radio/resume slot so subsequent readings and shortcuts keep their IIDs.
    static final String[] LEGACY_ROWS = { "open_home", "battery", "precondition", "range", "odometer", "lights",
            "open_lights", "open_hmgapi", "open_nemesis", null, "open_ev", "open_vehicle_settings", "version", OPEN_DASHBOARD };
    static final String[] COMFORT_ROWS = { "wheel_heat", "wheel_heat_status", "driver_seat_status", "driver_vent_low", "driver_vent_medium",
            "driver_vent_high", "driver_seat_off", "passenger_seat_status", "passenger_vent_low", "passenger_vent_medium",
            "passenger_vent_high", "passenger_seat_off", "intake_status", "recirc_air", "fresh_air", "fresh_air_setup" };
    static final String[] CHARGING_ROWS = { "charge_status", "charge_battery", "charge_range", "charge_connection", "charge_power", "charge_remaining", "charge_conditioning", "charge_data", "charge_port_open", "charge_port_close", "charge_port_request", "precondition_status" };
    /** a screen a button opens: its id, label, symbol, then package[/class] candidates, first one installed wins */
    static final String[][] SCREENS = {
            { "open_hmgapi", "HMG-API", "puzzlepiece.extension", "hmgapi.app/.MainActivity" },
            { "open_nemesis", "NEMESIS Manager", "shippingbox", "com.nemesis.manager/.MainActivity" },
            { "open_ev", "EV", "bolt.car", "com.hkmc.daudio.app.ev3" },
            { "open_vehicle_settings", "Vehicle settings", "gearshape", "com.android.vehiclesettings" },
    };
    static final String[] LIGHT_APPS = { "org.gen5w.ambientsound", "lightvibes.app" };
    /** Launchpad: its current package, then the one older releases used */
    static final String[] LAUNCHPAD_APPS = { "com.paytondev.launchpad", "com.paytondev.precondition" };
    static final String LAUNCHPAD_SERVICE = "com.paytondev.launchpad.PreconditioningService";
    static final String PRECONDITION_START = "com.paytondev.launchpad.PRECONDITION_START";
    static final String PRECONDITION_STOP = "com.paytondev.launchpad.PRECONDITION_STOP";
    static final String PRECOND_STATE = "cpc-precond-state";
    static final String HEV = "com.hkmc.micom.hev", HEV_IFACE = "com.hkmc.hev.IHEVService";
    static final String BCM = "com.hkmc.micom.bcm";
    /** how long the switch keeps what was just pressed, while Launchpad and the root service catch up */
    static final long PRECOND_HOLD_MS = 8000;
    static final long LIGHTS_HOLD_MS = 4000;

    final Context context;
    final File dir;
    final VehicleState[] state;
    final VsChannel[] lanes;
    final VsChannel.Log out;
    private final VideoContext video;
    private final boolean hmgConditioning;
    private final boolean rearHeat;
    final VehiclePage page = new VehiclePage();
    private final Map<String, Intent> screens = new LinkedHashMap<String, Intent>();
    private final ArrayBlockingQueue<Runnable> work = new ArrayBlockingQueue<Runnable>(16);
    private boolean lights;
    private Intent launchpad;
    private volatile long precondAskedAt, lightsAskedAt;
    private volatile boolean precondAskedOn;
    private volatile ConditioningRequest lastConditioningRequest;
    private String lastConditioningStatus;
    private int txCondIndicator = -1, txHevStatus = -1;
    private int txSpeed = -1, txParkingBrake = -1;
    private int txOdometer = -1, txRange = -1, txSoc = -1, txChargeStatus = -1, txChargeFinish = -1, txChargeTime = -1, txUnit = -1;
    private final int[] txTyres = { -1, -1, -1, -1 };
    private final VehicleEvents events = new VehicleEvents();
    private final ChargePort chargePort = new ChargePort();
    private volatile VehicleState chargeOwner;
    private IBinder hscan;
    private int failures;

    private static final class ConditioningRequest {
        final long session, at;
        final String reply;

        ConditioningRequest(long session, long at, String reply) {
            this.session = session;
            this.at = at;
            this.reply = reply;
        }
    }

    /**
     * Setting drive_log (a test aid): more of the car's getters, read with the others every 5 s while CarPlay is
     * connected and written to DRIVE_LOG in DiPO's files folder when a value changed. Getters only, found by name
     * and descriptor; none takes anything but the one byte HSCAN's unit-less calls take (0). For working out what
     * the car reports on the move (tyre states need the wheels to have turned) before any of it becomes a row.
     */
    static volatile boolean driveLog;
    static final String DRIVE_LOG = "cpc-drive.log";
    static final long DRIVE_LOG_MAX = 4L << 20;
    /** service, interface, method, descriptor */
    static final String[][] DRIVE_PROBES = {
            { HSCAN, HSCAN_IFACE, "getCarSpeed", "(B)F" }, { HSCAN, HSCAN_IFACE, "getGearPosition", "()I" },
            { HSCAN, HSCAN_IFACE, "getGearType", "()I" }, { HSCAN, HSCAN_IFACE, "realTimeAbleDriveDistance", "()I" },
            { HSCAN, HSCAN_IFACE, "ableDistanceCaseAirConOff", "()F" }, { HSCAN, HSCAN_IFACE, "getDistanceEmptyInfo", "()I" },
            { HSCAN, HSCAN_IFACE, "driveLineEleConsum", "()F" }, { HSCAN, HSCAN_IFACE, "airConEleConsum", "()I" },
            { HSCAN, HSCAN_IFACE, "electricConsum", "()I" }, { HSCAN, HSCAN_IFACE, "heaterEleConsum", "()I" },
            { HSCAN, HSCAN_IFACE, "getBatSoc", "()I" }, { HSCAN, HSCAN_IFACE, "getStartOdometer", "(B)F" },
            { HSCAN, HSCAN_IFACE, "getSpeedUnit", "()I" }, { HSCAN, HSCAN_IFACE, "getTripUnit", "()B" },
            { HSCAN, HSCAN_IFACE, "getChargeMode", "()I" }, { HSCAN, HSCAN_IFACE, "quickRemainChargeTime", "()J" },
            { HSCAN, HSCAN_IFACE, "remainChargeTime", "()J" }, { HSCAN, HSCAN_IFACE, "getStandardModeCharge", "()I" },
            { HSCAN, HSCAN_IFACE, "getFastModeCharge", "()I" }, { HSCAN, HSCAN_IFACE, "get_BAT_AuxBattOpt", "()B" },
            { BCM, CarApi.BCM, "getSpeed_MPHUnit", "()F" }, { BCM, CarApi.BCM, "getSpeed_KMHUnit", "()F" },
            { BCM, CarApi.BCM, "getDriveTime", "()J" }, { BCM, CarApi.BCM, "getIGNStatus", "()Z" },
            { BCM, CarApi.BCM, "getDrvWdwOpenState", "()I" }, { BCM, CarApi.BCM, "getAstWdwOpenState", "()I" },
            { BCM, CarApi.BCM, "getRLWdwOpenState", "()I" }, { BCM, CarApi.BCM, "getRRWdwOpenState", "()I" },
            { BCM, CarApi.BCM, "getEpbStatus", "()I" }, { BCM, CarApi.BCM, "getBatSocSegment", "()I" },
            { BCM, CarApi.BCM, "getSocStatus", "()I" }, { BCM, CarApi.BCM, "getHsOpnClsState", "()I" },
            { BCM, CarApi.BCM, "getVehicleSlopeState", "()I" }, { BCM, CarApi.BCM, "getSunRoofOpnSta", "()I" },
            { USM, CarApi.USM, "getTireAirPressure", "()I" },
    };
    private final int[] driveTx = new int[DRIVE_PROBES.length];
    private String driveLast;

    /**
     * The page's fixed schema. The legacy have argument no longer removes optional rows: their IDs must
     * match tools/MkVspi.java even when an optional app is absent. Actions still use the installed-app lookup.
     */
    static VehiclePage describe(VehiclePage page, String model, java.util.Set<String> have, boolean lightsOn) {
        return describe(page, model, have, lightsOn, false);
    }

    static VehiclePage describe(VehiclePage page, String model, java.util.Set<String> have, boolean lightsOn, boolean rearHeat) {
        page.sectionName(S_CAR, model);
        page.tile(S_CHARGING, "powerplug").tile(S_COMFORT, "fan").tile(TRIP, "bolt.car");
        // Keep the complete schema even when an optional app is absent. Removing rows changes the iids
        // the phone cached at connect, putting e.g. odometer values under the range label.
        page.button(S_CAR, "open_home", "Car home screen", "house");
        page.line(S_CAR, "battery", "Battery", "battery.100");
        page.toggle(S_CAR, "precondition", "Battery preconditioning", "thermometer.medium", false);
        page.line(S_CAR, "range", "Range", "gauge");
        page.line(S_CAR, "odometer", "Odometer", "speedometer");
        page.toggle(S_LIGHTS, "lights", "Lights follow the music", "light.max", lightsOn);
        page.button(S_LIGHTS, "open_lights", "Light Vibes", "slider.horizontal.3");
        for (String[] s : SCREENS)
            page.button(S_OPEN, s[0], s[1], s[2]);
        page.button(S_OPEN, OPEN_DASHBOARD, "EV6 Dashboard", "display");
        page.line(S_OPEN, "version", "CarPlay Ultra-Lite", "info.circle");
        page.toggle(S_COMFORT, "wheel_heat", "Steering wheel heat", "steeringwheel", false);
        page.line(S_COMFORT, "wheel_heat_status", "Steering wheel status", "steeringwheel");
        for (String seat : new String[] { "driver", "passenger" }) {
            String title = "driver".equals(seat) ? "Driver" : "Passenger";
            page.line(S_COMFORT, seat + "_seat_status", title + " seat", "carseat.left");
            for (String level : new String[] { "low", "medium", "high" })
                page.button(S_COMFORT, seat + "_vent_" + level, title + " ventilation " + level, "fan");
            page.button(S_COMFORT, seat + "_seat_off", title + " seat heat / ventilation off", "power");
        }
        page.line(S_COMFORT, "intake_status", "Air intake", "fan");
        page.button(S_COMFORT, "recirc_air", "Recirculate cabin air", "arrow.triangle.2.circlepath");
        page.button(S_COMFORT, "fresh_air", "Use fresh outside air", "wind");
        page.line(S_COMFORT, "fresh_air_setup", "Fresh-air control", "info.circle");
        String[][] charging = { { "charge_status", "Charging status", "bolt.car" }, { "charge_battery", "Battery charge", "battery.100" },
                { "charge_range", "Range", "gauge" }, { "charge_connection", "Connection", "powerplug" },
                { "charge_power", "Charging power", "bolt" }, { "charge_remaining", "Time remaining", "clock" },
                { "charge_conditioning", "Battery conditioning", "thermometer.medium" }, { "charge_data", "Charging data", "info.circle" } };
        for (String[] row : charging) page.line(S_CHARGING, row[0], row[1], row[2]);
        page.button(S_CHARGING, "charge_port_open", "Open charge port", "powerplug");
        page.button(S_CHARGING, "charge_port_close", "Close charge port", "powerplug");
        page.line(S_CHARGING, "charge_port_request", "Charge-port request", "info.circle");
        page.line(S_CHARGING, "precondition_status", "Preconditioning request", "thermometer.medium");
        String[][] body = { { "doors", "Doors", "car" }, { "locks", "Door locks", "lock" },
                { "trunk", "Trunk", "shippingbox" }, { "park_brake", "Parking brake", "parkingsign" },
                { "speed", "Speed", "speedometer" } };
        for (String[] row : body) page.line(S_BODY, row[0], row[1], row[2]);
        String[][] metrics = { { "aux_battery", "12V battery", "battery.100" }, { "trip", "Observed trip", "gauge" },
                { "trip_eff", "Estimated efficiency", "bolt" }, { "targets", "AC / DC targets", "powerplug" },
                { "charge_added", "Estimated energy added", "bolt" } };
        for (int i = 0; i < metrics.length; i++)
            page.line(i == 0 ? S_BODY : i < 3 ? TRIP : S_CHARGING, metrics[i][0], metrics[i][1], metrics[i][2]);
        for (String[] row : ENERGY_ROWS) page.line(TRIP, row[0], row[1], row[2]);
        page.line(S_OPEN, "connection", "CarPlay connection", "iphone");
        page.button(S_OPEN, "open_connections", "Switch phone or connection", "iphone");
        if (tireCodes) for (int i = 0; i < CORNERS.length; ++i)
            page.line(TIRES, "tire_" + i, CORNERS[i] + " · raw status", "car");
        if (ViewAreas.mode >= 3) {
            page.button(S_OPEN, "dock_bottom", "Bottom dock with climate", "display");
            page.button(S_OPEN, "dock_side", "Side dock", "display");
            if (ViewAreas.mode == 4) page.button(S_OPEN, "dock_split", "Preview split for 15 s", "display");
            page.line(S_OPEN, "layout_result", "Layout request", "info.circle");
        }
        if (rearHeat) RearSeatHeat.describe(page, S_COMFORT);
        page.pinSection(S_CAR, VehiclePage.BASE).pinSection(S_LIGHTS, VehiclePage.BASE + 16)
                .pinSection(S_OPEN, VehiclePage.BASE + 32).pinSection(S_COMFORT, VehiclePage.BASE + 0x1000)
                .pinSection(S_CHARGING, VehiclePage.BASE + 0x2000);
        for (int i = 0; i < LEGACY_ROWS.length; i++)
            if (LEGACY_ROWS[i] != null) page.pinItem(LEGACY_ROWS[i], 20576L + 16L * i);
        for (int i = 0; i < COMFORT_ROWS.length; i++) page.pinItem(COMFORT_ROWS[i], VehiclePage.BASE + 0x1100 + 16L * i);
        for (int i = 0; i < CHARGING_ROWS.length; i++) page.pinItem(CHARGING_ROWS[i], VehiclePage.BASE + 0x2100 + 16L * i);
        page.pinSection(S_BODY, VehiclePage.BASE + 0x3000);
        page.pinSection(TRIP, VehiclePage.BASE + 0x4000);
        for (int i = 0; i < ENERGY_ROWS.length; i++)
            page.pinItem(ENERGY_ROWS[i][0], VehiclePage.BASE + 0x4100 + 16L * i);
        if (tireCodes) {
            page.pinSection(TIRES, VehiclePage.BASE + 0x6000);
            for (int i = 0; i < CORNERS.length; i++) page.pinItem("tire_" + i, VehiclePage.BASE + 0x6100 + 16L * i);
        }
        String[] options = { "connection", "open_connections", "dock_bottom", "dock_side", "dock_split", "layout_result" };
        for (int i = 0; i < options.length; ++i)
            if (page.item(options[i]) != null) page.pinItem(options[i], VehiclePage.BASE + 0x7000 + 16L * i);
        for (int i = 0; i < metrics.length; i++) page.pinItem(metrics[i][0], VehiclePage.BASE + 0x3200 + 16L * i);
        for (int i = 0; i < body.length; i++) page.pinItem(body[i][0], VehiclePage.BASE + 0x3100 + 16L * i);
        return page;
    }

    static void tripValues(Map<String, Object> fresh, EvData data) {
        int seconds = data.integer("seconds");
        fresh.put("trip_time", seconds >= 0 && data.number("tripKm") >= 0
                ? EvData.format("%d h %02d min", seconds / 3600, seconds / 60 % 60) : VehiclePage.NONE);
        for (String key : new String[]{"used", "drive", "hvacKwh", "otherKwh", "capacity"}) {
            double value = data.number(key);
            fresh.put(key, value >= 0 && value <= 100
                    ? EvData.format("capacity".equals(key) ? "%.1f kWh" : "~%.2f kWh", value) : VehiclePage.NONE);
        }
        for (String key : new String[]{"climate", "pack", "other"}) {
            double watts = data.number(key);
            fresh.put(key + "_w", watts >= 0 && watts <= 30000 ? EvData.format("%.2f kW", watts / 1000) : VehiclePage.NONE);
        }
    }

    /** The provider owns switching. Report only what a live vehicle lane confirms. */
    static final class Connection {
        private long openedAt = -1, session;
        private String previous;
        synchronized void selecting(long owner, String transport, long now) {
            session = owner;
            previous = transport;
            openedAt = now;
        }
        synchronized String label(long owner, String transport, boolean usbAvailable, long now) {
            String state = "wireless".equals(transport) && usbAvailable ? "wireless · USB available" : transport;
            if (openedAt < 0) return state;
            if (now < openedAt || now - openedAt >= 60000) {
                openedAt = -1;
                return state;
            }
            if (!"unknown".equals(transport) && (session != owner || !transport.equals(previous))) {
                openedAt = -1;
                return transport + " · reconnected";
            }
            return state + " · awaiting selection";
        }
    }

    private final Connection connection = new Connection();
    private String transport(VehicleState vs) {
        String link = lanes[0].linkFor(vs);
        return "unknown".equals(link) ? lanes[1].linkFor(vs) : link;
    }

    static String tireCode(int code, boolean park) {
        return park && code >= 0 && code < 255 ? "Code " + code : VehiclePage.NONE;
    }

    private boolean parked() {
        long start = android.os.SystemClock.elapsedRealtime();
        try {
            int code = CarApi.code(ParkedVideo.IFACE, "getGearPStatus", "()I");
            return code >= 0 && CarClimate.readInt(CarClimate.service(ParkedVideo.SERVICE), ParkedVideo.IFACE, code) == 1
                    && ChargePort.fresh(start, android.os.SystemClock.elapsedRealtime());
        } catch (Exception unavailable) { return false; }
    }

    /** IBCMListener sends four unlock states, four door states, then trunk and hood. */
    static void bodyValues(Map<String, Object> values, int[] doors, int brake, float speedKmh, boolean miles) {
        String doorText = VehiclePage.NONE, lockText = VehiclePage.NONE, trunk = VehiclePage.NONE;
        if (doors != null && doors.length == 10) {
            String[] positions = { "front left", "front right", "rear left", "rear right" };
            StringBuilder open = new StringBuilder();
            boolean knownDoors = true, knownLocks = true;
            int unlocked = 0;
            for (int i = 0; i < positions.length; i++) {
                if (doors[i] == 1) unlocked++;
                else if (doors[i] != 0) knownLocks = false;
                if (doors[i + 4] == 1) {
                    if (open.length() > 0) open.append(", ");
                    open.append(positions[i]);
                } else if (doors[i + 4] != 0) knownDoors = false;
            }
            if (knownLocks) lockText = unlocked == 0 ? "Locked" : unlocked == 4 ? "Unlocked" : unlocked + " unlocked";
            if (knownDoors) doorText = open.length() == 0 ? "Closed" : "Open: " + open;
            if (doors[8] == 1) trunk = "Open";
            else if (doors[8] == 0) trunk = "Closed";
        }
        values.put("doors", doorText);
        values.put("locks", lockText);
        values.put("trunk", trunk);
        values.put("park_brake", brake == 2 ? "On" : brake == 1 ? "Off" : VehiclePage.NONE);
        values.put("speed", speedKmh >= 0 && !Float.isInfinite(speedKmh)
                ? Math.round(miles ? speedKmh / 1.609344 : speedKmh) + (miles ? " mph" : " km/h") : VehiclePage.NONE);
    }

    static List<String> ids(VehiclePage page) {
        List<String> l = new java.util.ArrayList<String>();
        for (VehiclePage.Item it : page.items()) l.add(it.id);
        return l;
    }

    /** the car's model, from the firmware's product code (ro.build.product), for the car's section of the page */
    static String model(String product) {
        return VehicleModel.detect(product).model;
    }

    /** the car's section is named after the model the head unit reports */
    CarVehicle(Context context, File dir, VehicleState[] state, VsChannel[] lanes, VsChannel.Log out, String version,
            VideoContext video, boolean hmgConditioning, boolean rearHeat) {
        super("cp-climate-vehicle");
        this.context = context;
        this.dir = dir;
        this.state = state;
        this.lanes = lanes;
        this.out = out;
        this.video = video;
        this.hmgConditioning = hmgConditioning;
        this.rearHeat = rearHeat;
        setDaemon(true);
        String product = "";
        try {
            product = (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "ro.build.product");
        } catch (Throwable t) {
            // no model: the section keeps its plain name
        }
        // what this unit has, then the rows in their fixed order
        java.util.Set<String> have = new java.util.HashSet<String>();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        if (resolves(home)) {
            screens.put("open_home", home);
            have.add("open_home");
        }
        if (!hmgConditioning) for (String p : LAUNCHPAD_APPS) {
            Intent s = new Intent().setClassName(p, LAUNCHPAD_SERVICE);
            if (launchpad == null && resolvesService(s)) {
                launchpad = s;
                have.add("precondition");
            }
        }
        Intent lightApp = null;
        for (String p : LIGHT_APPS) if (lightApp == null) lightApp = launch(p);
        if (lightApp != null) {
            lights = true;
            screens.put("open_lights", lightApp);
            have.add("lights");
        }
        for (String[] s : SCREENS) {
            Intent i = null;
            for (int k = 3; k < s.length && i == null; k++) i = launch(s[k]);
            if (i == null) continue;
            screens.put(s[0], i);
            have.add(s[0]);
        }
        Intent connections = launch("com.daudio.app.phoneprojection/com.daudio.app.phoneprojection.settings.ui.DeviceConnectionSettings");
        if (connections != null) screens.put("open_connections", connections);
        describe(page, model(product), have, !"0".equals(firstLine(new File(dir, LIGHTS_STATE))), rearHeat);
        // the phone takes the page from the description sent when CarPlay connects (the native part's
        // vehicleStateProtocolInfo, written at build time with every row): a unit without one of them differs
        List<String> full = ids(describe(new VehiclePage(), model(product), null, true, rearHeat)), mine = ids(page);
        if (!full.equals(mine)) out.log("VEH this unit's rows " + mine + " differ from the " + full.size() + " described at connect");
        Map<String, Object> v = new LinkedHashMap<String, Object>();
        v.put("version", version);
        v.put("precondition_status", hmgConditioning ? "Waiting for HMG-API status"
                : launchpad == null ? "Install Precondition or select HMG-API" : "Precondition app");
        page.update(v);
        page.listener = this;
        out.log("VEH page: " + screens.keySet() + (lights ? ", light switch" : ", no light app")
                + (hmgConditioning ? ", preconditioning through HMG-API"
                : launchpad != null ? ", preconditioning through " + launchpad.getComponent().getPackageName() : ", no Launchpad"));
    }

    // ---- what the phone does (called under VehicleState's lock: only queue) ----

    @Override
    public void pressed(final VehicleState owner, final String id) {
        final long session = video.sessionId();
        if (session == 0 || !VsChannel.live(state, owner)) return;
        CarClimate climate = CarClimate.instance;
        if (climate != null && climate.comfortPressed(owner, id)) return;
        queueAction(owner, session, new Action() {
            @Override
            public void run(ChargePort.Active active) {
                if (id.startsWith("dock_") || "open_connections".equals(id)) {
                    if (!parked() || !active.current() || !video.carPlayVisible() || VideoUi.borrowed()) {
                        out.log("VEH display change withheld, requires Park and foreground projection");
                        return;
                    }
                    if (id.startsWith("dock_")) {
                        ViewAreas.request(dir, lanes[0], owner, id, out);
                        return;
                    }
                }
                if (rearHeat && id.startsWith("rear_") && id.contains("_heat_")) {
                    try { RearSeatHeat.press(id, out, active::current); }
                    catch (Exception t) { out.log("CAR " + id + " failed: " + t.getClass().getSimpleName()); }
                    return;
                }
                if ("charge_port_open".equals(id) || "charge_port_close".equals(id)) {
                    String result = chargePort.request("charge_port_close".equals(id), active);
                    chargeOwner = owner;
                    out.log("VEH charge-port " + result);
                    return;
                }
                // HMG-API can finish installing the APK after DiPO started. Look for it on each tap.
                boolean dashboard = OPEN_DASHBOARD.equals(id);
                Intent i = dashboard ? launch(DASHBOARD_COMPONENT) : screens.get(id);
                if (i == null) {
                    if ("open_connections".equals(id)) out.log("VEH connection settings unavailable");
                    if (dashboard) {
                        out.log("VEH EV6 Dashboard activity unavailable");
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                                android.widget.Toast.makeText(context, "EV6 Dashboard unavailable on the head unit",
                                        android.widget.Toast.LENGTH_SHORT).show());
                    }
                    return;
                }
                if (!active.current()) return;
                VideoContext.Opening opening = video.opening(id, i.getComponent() == null ? i.getPackage() : i.getComponent().getPackageName());
                try {
                    String before = "open_connections".equals(id) ? transport(owner) : null;
                    if (!active.current()) return;
                    context.startActivity(new Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    if (before != null) connection.selecting(session, before, android.os.SystemClock.elapsedRealtime());
                    video.opened(opening, true);
                    out.log("VEH opened " + id);
                } catch (Throwable t) {
                    video.opened(opening, false);
                    out.log("VEH " + id + " didn't open: " + t);
                }
            }
        });
    }

    @Override
    public void switched(final VehicleState owner, final String id, final boolean on) {
        final long session = video.sessionId();
        if ("wheel_heat".equals(id)) {
            CarClimate climate = CarClimate.instance;
            if (climate != null) climate.wheelHeat(owner, on);
            return;
        }
        if ("precondition".equals(id)) {
            if (hmgConditioning) {
                requestHmgConditioning(owner, session, on);
                return;
            }
            queueAction(owner, session, new Action() {
                @Override
                public void run(ChargePort.Active active) {
                    if (launchpad == null) return;
                    precondAskedAt = System.currentTimeMillis();
                    precondAskedOn = on;
                    try {
                        // Launchpad decides: Start does nothing unless the car is READY, conditioning is enabled
                        // in its EV settings and nothing runs yet; Stop only ends a request Launchpad made
                        context.startService(new Intent(launchpad).setAction(on ? PRECONDITION_START : PRECONDITION_STOP));
                        out.log("VEH preconditioning " + (on ? "start" : "stop") + " asked of Launchpad");
                    } catch (Throwable t) {
                        out.log("VEH Launchpad didn't take the " + (on ? "start" : "stop") + ": " + t);
                    }
                }
            });
            return;
        }
        if (!"lights".equals(id)) return;
        queueAction(owner, session, new Action() {
            @Override
            public void run(ChargePort.Active active) {
                lightsAskedAt = System.currentTimeMillis();
                File request = new File(dir, LIGHTS_REQUEST);
                try {
                    FileWriter w = new FileWriter(request);
                    w.write(on ? "1\n" : "0\n");
                    w.close();
                    request.setReadable(true, false);
                    out.log("VEH lights " + (on ? "on" : "off") + " asked");
                } catch (Throwable t) {
                    out.log("VEH lights request not written: " + t);
                }
            }
        });
    }

    private interface Action { void run(ChargePort.Active active); }

    private void queueAction(VehicleState owner, long session, Action action) {
        long queuedAt = System.nanoTime();
        ChargePort.Active active = () -> session != 0 && video.sessionId() == session
                && VsChannel.live(state, owner) && SessionCommandQueue.fresh(queuedAt, System.nanoTime());
        if (!active.current()) return;
        if (!work.offer(() -> {
            if (active.current()) action.run(active);
        })) out.log("VEH action withheld: queue full");
    }

    private void requestHmgConditioning(VehicleState owner, long session, boolean on) {
        queueAction(owner, session, active -> {
            String result = ConditioningClient.request(on ? Conditioning.START : Conditioning.STOP, active);
            out.log("VEH preconditioning " + (on ? "start: " : "stop: ") + result);
            String shown = "ok conditioning started".equals(result) ? "Start accepted"
                    : "ok conditioning stopped".equals(result) ? "Stop accepted" : result;
            lastConditioningRequest = new ConditioningRequest(session, android.os.SystemClock.elapsedRealtime(), shown);
        });
    }

    private void readHmgConditioning(Map<String, Object> fresh, long session) {
        Conditioning.Status status = Conditioning.status(ConditioningClient.request(Conditioning.STATUS));
        String label = status == null ? Conditioning.UNAVAILABLE : status.label();
        if (status != null && status.running() && !status.ours()) label += " (another controller)";
        if (!label.equals(lastConditioningStatus)) {
            out.log("VEH preconditioning status: " + label);
            lastConditioningStatus = label;
        }
        ConditioningRequest request = lastConditioningRequest;
        if (request != null && request.session == session && android.os.SystemClock.elapsedRealtime() - request.at < 15000)
            label += " · " + request.reply;
        fresh.put("precondition_status", label);
        fresh.put("precondition", status != null && status.ours());
    }

    void startWorker() {
        Thread t = new Thread("cp-climate-vehicle-do") {
            @Override
            public void run() {
                while (true) {
                    try {
                        work.take().run();
                    } catch (InterruptedException e) {
                        return;
                    } catch (Throwable t) {
                        out.log("VEH action failed: " + t);
                    }
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    // ---- the readings ----

    @Override
    public void run() {
        lookUp();
        ChargingReader charging = null;
        boolean auxWarned = false;
        startWorker();
        java.util.Timer expiry = new java.util.Timer("cp-vehicle-expiry", true);
        VehicleState previous = null;
        long firstSample = -1;
        String last = null;
        while (true) {
            try {
                final VehicleState vs;
                synchronized (state) {
                    if (state[0] == previous || !VsChannel.live(state, state[0]) || state[0].paged == null) state.wait(PERIOD_MS);
                    vs = state[0];
                    if (!VsChannel.live(state, vs) || vs.paged == null) continue;
                }
                if (previous != vs) {
                    events.session(0);
                    previous = vs;
                    firstSample = android.os.SystemClock.elapsedRealtime();
                    VehicleHub.refresh();
                }
                long session = video.sessionId();
                if (session == 0) continue;
                Map<String, Object> fresh = new LinkedHashMap<String, Object>();
                long started = android.os.SystemClock.elapsedRealtime();
                EvData ev = VehicleHub.snapshot(false);
                // Both lanes may have changed within a single DiPO projection.
                if (ev != null && ev.at < firstSample) ev = null;
                int distanceUnit = ev == null ? intCall(USM, CarApi.USM, txUnit, -1) : ev.integer("unit");
                boolean miles = distanceUnit == 1, unitKnown = miles || distanceUnit == 0;
                float soc = ev == null ? floatCall(txSoc) : (float)ev.number("soc");
                int range = !unitKnown ? -1 : ev == null ? hscanInt(txRange, true) : ev.integer("range");
                float odometer = ev == null ? floatCall(txOdometer, true) : (float)ev.number("odo");
                fresh.put("battery", VehiclePage.percent(soc));
                fresh.put("range", VehiclePage.distance(range, miles));
                fresh.put("odometer", unitKnown ? VehiclePage.distance(Math.floor(odometer), miles) : VehiclePage.NONE);
                EvData data = ev == null ? new EvData(-1) : ev;
                fresh.put("aux_battery", data.percent("aux"));
                fresh.put("trip", unitKnown ? VehiclePage.distance(data.number("tripKm"), miles) : VehiclePage.NONE);
                double efficiency = data.number("eff");
                fresh.put("trip_eff", !unitKnown || Double.isNaN(efficiency) ? VehiclePage.NONE :
                        miles ? EvData.format("~%.1f mi/kWh", efficiency / VehicleReading.KM_PER_MILE)
                                : EvData.format("~%.1f km/kWh", efficiency));
                tripValues(fresh, data);
                String link = transport(vs);
                fresh.put("connection", connection.label(session, link, "wireless".equals(link)
                        && CarPlayStart.usbAvailable(), android.os.SystemClock.elapsedRealtime()));
                if (ViewAreas.mode >= 3) fresh.put("layout_result", ViewAreas.status(vs));
                int[] codes = {-1, -1, -1, -1};
                boolean showCodes = tireCodes && parked();
                for (int i = 0; i < codes.length; ++i) {
                    try { codes[i] = hscanInt(txTyres[i], false); } catch (Exception unavailable) { /* optional */ }
                    if (tireCodes) fresh.put("tire_" + i, tireCode(codes[i], showCodes));
                }
                fresh.put("targets", data.targets());
                fresh.put("charge_added", data.quantity("added", "kWh"));
                CarClimate climate = CarClimate.instance;
                if (climate != null) fresh.putAll(climate.comfortValues());
                int brake = intCall(ParkedVideo.SERVICE, ParkedVideo.IFACE, txParkingBrake, -1);
                float speed = Float.NaN;
                if (distanceUnit == 0 || distanceUnit == 1) {
                    try { speed = ev == null ? floatCall(txSpeed, true) : (float)ev.number("speed"); }
                    catch (Exception unavailable) { /* The reading stays unknown. */ }
                }
                bodyValues(fresh, climate == null ? null : climate.doorStates(), brake, speed, miles);
                if (rearHeat) RearSeatHeat.read(fresh);
                if (lights) {
                    String s = firstLine(new File(dir, LIGHTS_STATE));
                    // what was just pressed stands until the root service has applied it and reported back
                    if (s != null && !new File(dir, LIGHTS_REQUEST).exists() && System.currentTimeMillis() - lightsAskedAt > LIGHTS_HOLD_MS)
                        fresh.put("lights", "1".equals(s));
                } else fresh.put("lights", false);
                String precond = "";
                long indicatorAt = android.os.SystemClock.elapsedRealtime();
                int indicator = intCall(BCM, CarApi.BCM, txCondIndicator, -1);
                if (hmgConditioning) {
                    readHmgConditioning(fresh, session);
                } else if (launchpad != null) {
                    String owned = firstLine(new File(dir, PRECOND_STATE));
                    fresh.put("precondition", preconditionShown(indicator, "1".equals(owned),
                            System.currentTimeMillis() - precondAskedAt, precondAskedOn));
                    precond = " | conditioning indicator " + indicator + " launchpad " + owned + " enabled "
                            + intCall(HEV, HEV_IFACE, txHevStatus, -1, 94) + " ready " + intCall(HEV, HEV_IFACE, txHevStatus, -1, 44);
                } else fresh.put("precondition", false);
                if (ev == null && charging == null)
                    charging = new ChargingReader(out::log, ChargingReader.configuredPowerUnit, ChargingReader.configuredTimeUnit);
                long chargeAt = ev == null ? android.os.SystemClock.elapsedRealtime() : ev.at;
                ChargingData.Sample energy = ev == null ? charging.sample() : ev.charge;
                fresh.putAll(ChargingData.values(energy, soc, range, miles, indicator));
                fresh.put("charge_port_request", vs == chargeOwner ? chargePort.status : "No request");
                // A read started on the previous connection must not confirm a transition in the next one.
                long sampleAt = Math.min(started, chargeAt);
                if (session == 0 || video.sessionId() != session || !VsChannel.live(state, vs)
                        || android.os.SystemClock.elapsedRealtime() - sampleAt >= EvData.MAX_AGE) continue;
                events.session(session);
                List<VehicleEvents.Event> changes = events.update(chargeAt, soc, energy.state, indicatorAt, indicator);
                if (data.number("aux") >= 50) auxWarned = false;
                if (!auxWarned && data.fields.containsKey("low") && data.number("aux") <= 40) {
                    auxWarned = true;
                    changes.add(new VehicleEvents.Event("12V battery low", "Reported charge " + data.percent("aux"),
                            "battery.25", 1));
                }
                if (VehicleEvents.enabled && !changes.isEmpty()) {
                    for (VehicleEvents.Event event : changes) {
                        VehicleState.post(event.label, event.detail, event.symbol, event.severity);
                        out.log("VEH notification " + event.label);
                    }
                    lanes[1].deliver(vs, vs.posted());
                }
                final long stamp = sampleAt;
                List<VehicleState.Out> updates;
                synchronized (vs) {
                    vs.readingAt = stamp;
                    updates = vs.fromCar(vs.paged.update(fresh));
                }
                expiry.schedule(new java.util.TimerTask() {
                    @Override public void run() {
                        if (!VsChannel.live(state, vs)) return;
                        List<VehicleState.Out> stale;
                        synchronized (vs) {
                            if (vs.readingAt != stamp) return;
                            stale = vs.fromCar(vs.paged.expire());
                        }
                        if (!stale.isEmpty()) lanes[1].deliver(vs, stale);
                    }
                }, Math.max(1L, EvData.MAX_AGE - (android.os.SystemClock.elapsedRealtime() - stamp)));
                if (!updates.isEmpty()) lanes[1].deliver(vs, updates);
                String seen = "soc " + soc + " range " + range + " km odometer " + odometer + " km unit " + (miles ? "mi" : "km")
                        + " | charging status " + energy.rawStatus + " finish " + energy.rawFinish
                        + " time " + energy.rawTime + " | tyres " + java.util.Arrays.toString(codes) + precond;
                if (!seen.equals(last)) {
                    out.log("VEH " + seen);
                    last = seen;
                }
                if (driveLog) driveLog(seen);
                failures = 0;
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                hscan = null;
                if (failures++ < 5) out.log("VEH read failed: " + t);
            }
        }
    }

    /** the HSCAN calls by name; its interface isn't on the boot class path, so from its own jar */
    private void lookUp() {
        ClassLoader cl = CarApi.hscanLoader();
        int[] tx = hscanCalls(cl);
        txOdometer = tx[0];
        txRange = tx[1];
        txSoc = tx[2];
        txChargeStatus = tx[3];
        txChargeFinish = tx[4];
        txChargeTime = tx[5];
        System.arraycopy(tx, 6, txTyres, 0, 4);
        txUnit = CarApi.code(CarApi.USM, "getDistanceSpeedUnit", "()I");
        txSpeed = CarApi.code(cl, HSCAN_IFACE, "getCarSpeed", "(B)F");
        txParkingBrake = CarApi.code(ParkedVideo.IFACE, "getEPBStatus", "()I");
        txCondIndicator = CarApi.code(CarApi.BCM, "getBattCondIndSta", "()I");
        txHevStatus = CarApi.code(HEV_IFACE, "getHEVStatus", "(I)I");
        out.log("VEH car calls " + calls() + ", conditioning " + txCondIndicator + "/" + txHevStatus);
        for (String candidate : CarApi.chargingInventory()) out.log("VEH charging candidate " + candidate);
        if (driveLog) {
            int found = 0;
            for (int i = 0; i < DRIVE_PROBES.length; i++) {
                String[] p = DRIVE_PROBES[i];
                driveTx[i] = HSCAN.equals(p[0]) ? CarApi.code(cl, p[1], p[2], p[3]) : CarApi.code(p[1], p[2], p[3]);
                if (driveTx[i] >= 0) found++;
            }
            out.log("VEH drive log on: " + found + " of " + DRIVE_PROBES.length + " getters found, to files/" + DRIVE_LOG);
        }
    }

    /** one getter's answer as text: a float for F, else the number; "x" if the call failed, "-" if it isn't there */
    private String probe(int i) {
        if (driveTx[i] < 0) return "-";
        String[] p = DRIVE_PROBES[i];
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            IBinder b = HSCAN.equals(p[0]) ? hscan() : CarClimate.service(p[0]);
            if (b == null) return "x";
            data.writeInterfaceToken(p[1]);
            if (p[3].startsWith("(B)")) data.writeByte((byte) 0);
            b.transact(driveTx[i], data, reply, 0);
            reply.readException();
            if (p[3].endsWith("F")) return String.valueOf(reply.readFloat());
            if (p[3].endsWith("J")) return String.valueOf(reply.readLong());
            return String.valueOf(reply.readInt());
        } catch (Throwable t) {
            return "x";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** the drive log's line: the usual readings, then every probe as name=value; written only when it changed */
    private void driveLog(String seen) {
        StringBuilder b = new StringBuilder(seen);
        for (int i = 0; i < DRIVE_PROBES.length; i++) b.append(' ').append(DRIVE_PROBES[i][2]).append('=').append(probe(i));
        String line = b.toString();
        if (line.equals(driveLast)) return;
        driveLast = line;
        File f = new File(dir, DRIVE_LOG);
        if (f.length() > DRIVE_LOG_MAX) return;
        try {
            FileWriter w = new FileWriter(f, true);
            try {
                w.write(new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + " " + line + "\n");
            } finally {
                w.close();
            }
        } catch (Throwable t) {
            if (failures++ < 5) out.log("VEH drive log not written: " + t);
        }
    }

    /**
     * Whether the preconditioning switch shows on: what was just pressed, for a few seconds while Launchpad and
     * the root service catch up; after that, on while Launchpad holds a request (pending or active) or the car
     * reports conditioning (indicator 1, which also covers conditioning the car started for a navigation route).
     */
    static boolean preconditionShown(int indicator, boolean launchpadRequested, long sinceAskedMs, boolean askedOn) {
        if (sinceAskedMs >= 0 && sinceAskedMs < PRECOND_HOLD_MS) return askedOn;
        return indicator == 1 || launchpadRequested;
    }

    /** odometer, range, battery level, charging status, finish and time, then the four tyres; -1 for one not there */
    static final String[][] HSCAN_CALLS = CarApi.HSCAN_CALLS;
    static final int[] HSCAN_IONIQ6 = { 1, 73, 74, 86, 83, 150, 176, 177, 178, 179 };

    static int[] hscanCalls(ClassLoader cl) {
        int[] tx = new int[HSCAN_CALLS.length];
        for (int i = 0; i < tx.length; i++) tx[i] = CarApi.code(cl, HSCAN_IFACE, HSCAN_CALLS[i][0], HSCAN_CALLS[i][1]);
        return tx;
    }

    /** the calls found, and whether they are the Ioniq 6's (CEEV 260507) numbers */
    String calls() {
        int[] got = { txOdometer, txRange, txSoc, txChargeStatus, txChargeFinish, txChargeTime, txTyres[0], txTyres[1], txTyres[2], txTyres[3] };
        int[] ioniq6 = HSCAN_IONIQ6;
        StringBuilder s = new StringBuilder();
        boolean same = true;
        for (int i = 0; i < got.length; i++) {
            s.append(i > 0 ? "," : "").append(got[i]);
            same &= got[i] == ioniq6[i];
        }
        return s + (same ? " (as the Ioniq 6's)" : " (not the Ioniq 6's)") + ", unit " + txUnit;
    }

    private float floatCall(int code) throws Exception {
        return floatCall(code, false);
    }

    /** an HSCAN getter answering a float; withByte: it takes one byte argument, 0 (as ev-calib passes) */
    private float floatCall(int code, boolean withByte) throws Exception {
        if (code < 0) return Float.NaN;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(HSCAN_IFACE);
            if (withByte) data.writeByte((byte) 0);
            if (!hscan().transact(code, data, reply, 0)) return Float.NaN;
            reply.readException();
            return reply.readFloat();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** an HSCAN getter answering an int or byte; -1 if this firmware has no such call */
    private int hscanInt(int code, boolean withByte) throws Exception {
        if (code < 0) return -1;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(HSCAN_IFACE);
            if (withByte) data.writeByte((byte) 0);
            if (!hscan().transact(code, data, reply, 0)) return -1;
            reply.readException();
            return reply.dataAvail() >= 4 ? reply.readInt() : -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private IBinder hscan() throws Exception {
        if (hscan == null) hscan = CarClimate.service(HSCAN);
        if (hscan == null) throw new IllegalStateException("no " + HSCAN);
        return hscan;
    }

    /** a getter taking int arguments (none or more) on another service; fallback if it isn't there or fails */
    private int intCall(String service, String iface, int code, int fallback, int... args) {
        if (code < 0) return fallback;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            IBinder b = CarClimate.service(service);
            if (b == null) return fallback;
            data.writeInterfaceToken(iface);
            for (int a : args) data.writeInt(a);
            b.transact(code, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } catch (Throwable t) {
            return fallback;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    // ---- the head unit's screens ----

    private boolean resolvesService(Intent i) {
        try {
            return context != null && context.getPackageManager().resolveService(i, 0) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean resolves(Intent i) {
        try {
            return context != null && context.getPackageManager().resolveActivity(i, 0) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** an intent opening "package" (its main activity) or "package/class"; null if this unit doesn't have it */
    private Intent launch(String target) {
        if (context == null) return null;
        try {
            int slash = target.indexOf('/');
            if (slash > 0) {
                String pkg = target.substring(0, slash), cls = target.substring(slash + 1);
                Intent i = new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(pkg, cls.startsWith(".") ? pkg + cls : cls));
                return resolves(i) ? i : null;
            }
            Intent i = context.getPackageManager().getLaunchIntentForPackage(target);
            if (i != null) return i;
            // the car's own apps have no launcher category: the stock home screen lists them itself
            List<ResolveInfo> mains = context.getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).setPackage(target), 0);
            if (mains == null || mains.isEmpty()) return null;
            ResolveInfo r = mains.get(0);
            return new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(r.activityInfo.packageName, r.activityInfo.name));
        } catch (Throwable t) {
            return null;
        }
    }

    static String firstLine(File f) {
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            try {
                String s = r.readLine();
                return s == null ? null : s.trim();
            } finally {
                r.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }
}
