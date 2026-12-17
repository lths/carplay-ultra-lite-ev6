package ioniq6.cpclimate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/** CAF schema fixes adapted from joshuaauger/carplay-ultra-lite-gen5w v1.1.15 (GPL-3.0-or-later).
 * The EV6 supplies the runtime layout and uses its own command and feedback paths. */
final class VehicleDescription {
    static volatile boolean seatCooling, wheelHeat, passengerVents, rearTemperature;
    static VehicleModel vehicle = VehicleModel.detect("CVEV");
    static long rearPower(int side) { return 577L + 5 * side; }
    // Frozen before the first /info response. Bit 0 is left, bit 1 is right.
    static volatile int frontMask = 3, rearMask;
    static final long REAR_LEFT = 1034, REAR_RIGHT = 1038;

    static final class Trim {
        final int front, rear;
        final boolean wheel, pending;
        Trim(int front, int rear, boolean wheel, boolean pending) {
            this.front = front;
            this.rear = rear;
            this.wheel = wheel;
            this.pending = pending;
        }
        boolean changed() { return frontMask != front || rearMask != rear || wheelHeat != wheel; }
        void publish() { frontMask = front; rearMask = rear; wheelHeat = wheel; }
        interface Writer { boolean save(); }
        boolean replace(Writer write) {
            if (!changed()) return true;
            Trim previous = new Trim(frontMask, rearMask, wheelHeat, false);
            publish();
            if (write.save()) return true;
            previous.publish();
            return false;
        }
    }

    static int wheelIndicator(int first, int second) {
        if (first < 0 || second < 0 || first > 1 || second > 1) return -1;
        return first == 1 || second == 1 ? 1 : 0;
    }

    static boolean cooling(long level) {
        int side = level == ClimateMap.DRIVER_SEAT_LEVEL ? 1 : level == ClimateMap.PASSENGER_SEAT_LEVEL ? 2 : 0;
        return seatCooling && (frontMask & side) != 0;
    }

    static boolean rear(int index) { return (rearMask & (1 << index)) != 0; }

    // 260507 SteeringWheelHeatOptionType: -1 unknown, 0 absent, 1 installed, 2 reserved, 3 invalid.
    static boolean wheelOption(int option) { return option == 1 || option == -1; }

    static boolean wheelChange(int reported, int target) {
        return (reported == 0 || reported == 1) && (target == 0 || target == 1) && target != reported;
    }

    static int frontOptions(boolean automatic, int driver, int passenger) {
        // An unavailable service at boot leaves the configured layout alone. Writes always require live option 6.
        return !automatic ? 3 : (driver == 6 || driver < 0 ? 1 : 0) | (passenger == 6 || passenger < 0 ? 2 : 0);
    }
    static final long WHEEL_SERVICE = 571, WHEEL_LEVEL = 572;
    static final long COOLING_MIN = -4;
    private static final long RADIO_ACCESSORY = 4096, NOW_PLAYING_ACCESSORY = 4352;
    private static final long NOW_PLAYING_SERVICE = 4353, NOW_PLAYING_SOURCE = 4354;

    static boolean isRadioIid(long iid) {
        return iid >= RADIO_ACCESSORY && iid < NOW_PLAYING_ACCESSORY;
    }

    static boolean isTunerCommand(long iid) {
        return iid >= 4364 && iid <= 4366; // tune by ID, tune by frequency, change source
    }

    static boolean isUnavailableIid(long iid) {
        return isRadioIid(iid) || (iid >= 2316 && iid <= 2319); // unused independent music volume service
    }

    @SuppressWarnings("unchecked")
    static byte[] apply(byte[] bytes, Map<Long, Object> values, Map<Long, String> names,
            java.util.Set<Long> writable, java.util.Set<Long> shared) {
        List<Object> accessories = (List<Object>) OpackCodec.decode(bytes);
        Map<Object, Object> seat = null, climate = null, zone = null;
        for (Iterator<Object> it = accessories.iterator(); it.hasNext(); ) {
            Map<?, ?> accessory = (Map<?, ?>) it.next();
            // This receiver has no vehicle tuner backend to advertise to the phone.
            if (Long.valueOf(RADIO_ACCESSORY).equals(accessory.get("iid"))) {
                it.remove();
                continue;
            }
            for (Iterator<?> services = ((List<?>) accessory.get("services")).iterator(); services.hasNext(); ) {
                Map<Object, Object> service = (Map<Object, Object>) services.next();
                long serviceIid = OpackCodec.asLong(service.get("iid"));
                if (serviceIid == 2316) {
                    services.remove();
                    continue;
                }
                if (serviceIid == 513) climate = service;
                if (serviceIid == 518) zone = service;
                if (serviceIid == NOW_PLAYING_SERVICE) {
                    List<?> controls = (List<?>) service.get("controls");
                    for (Iterator<?> commands = controls.iterator(); commands.hasNext(); ) {
                        Map<?, ?> command = (Map<?, ?>) commands.next();
                        if (isTunerCommand(OpackCodec.asLong(command.get("iid")))) commands.remove();
                    }
                }
                for (Object c : (List<?>) service.get("characteristics")) {
                    Map<Object, Object> ch = (Map<Object, Object>) c;
                    long iid = OpackCodec.asLong(ch.get("iid"));
                    if (passengerVents && (iid == 552 || iid == 562)) ch.put("initialValue", "seat_front_right");
                    if (iid == 263 || iid == 2308) ch.put("initialValue", vehicle.make + " " + vehicle.model);
                    if (iid == 274) ch.put("initialValue", vehicle.make + " Navigation");
                    if (iid == 275) ch.put("initialValue", vehicle.make);
                    if (iid == NOW_PLAYING_SOURCE) ch.put("initialValue", "");
                    if (iid == ClimateMap.DRIVER_SEAT_LEVEL) seat = ch;
                    if (cooling(iid))
                        ch.put("minimumValue", COOLING_MIN);
                }
            }
        }
        if (climate == null || seat == null) throw new IllegalStateException("missing climate/seat templates");
        List<Object> cabin = (List<Object>) climate.get("characteristics");
        Map<Object, Object> compressor = null;
        for (Object c : cabin) if (Long.valueOf(ClimateMap.COMPRESSOR).equals(((Map<?, ?>) c).get("iid"))) compressor = (Map<Object, Object>) c;
        if (compressor == null) throw new IllegalStateException("missing cabin power template");
        Map<Object, Object> power = new LinkedHashMap<Object, Object>(compressor);
        power.put("iid", ClimateMap.HVAC_ON);
        power.put("type", 0x31000002L);
        power.put("initialValue", false);
        cabin.add(0, power);
        names.put(ClimateMap.HVAC_ON, "hvacOn");
        if (rearTemperature && rearMask != 0) {
            if (zone == null) throw new IllegalStateException("missing driver zone");
            for (Object a : accessories) {
                Map<?, ?> accessory = (Map<?, ?>) a;
                if (!Long.valueOf(512).equals(accessory.get("iid"))) continue;
                List<Object> services = (List<Object>) accessory.get("services");
                for (int side = 0; side < 2; side++) if (rear(side)) {
                    long id = rearPower(side);
                    List<Object> fields = new ArrayList<>();
                    String suffix = side == 0 ? "left" : "right";
                    for (Object original : (List<?>) zone.get("characteristics")) {
                        Map<Object, Object> field = new LinkedHashMap<>((Map<?, ?>) original);
                        long offset = OpackCodec.asLong(field.get("iid")) - ClimateMap.DRIVER_ON;
                        if (offset == 2) continue; // No rear cabin sensor. Mirror only the requested setpoint.
                        if (offset == 3) field.put("initialValue", "seat_2ndRow_" + suffix);
                        else if (offset != 0 && offset != 1) throw new IllegalStateException("unexpected driver zone");
                        field.put("iid", id + offset);
                        field.put("writable", false);
                        field.put("oemWritable", false);
                        fields.add(field);
                    }
                    services.add(VehicleState.dict("iid", id - 1, "type", zone.get("type"), "characteristics", fields));
                    names.put(id, "rear_" + suffix + "_power");
                    names.put(id + 1, "rear_" + suffix + "_target");
                }
            }
        }
        if (wheelHeat) {
            Map<Object, Object> wheel = new LinkedHashMap<Object, Object>(seat);
            wheel.put("iid", WHEEL_LEVEL);
            wheel.put("minimumValue", 0L);
            wheel.put("maximumValue", 1L);
            wheel.put("stepValue", 1L);
            wheel.put("initialValue", 0L);
            for (Object a : accessories) if (Long.valueOf(512).equals(((Map<?, ?>) a).get("iid")))
                ((List<Object>) ((Map<?, ?>) a).get("services")).add(VehicleState.dict("iid", WHEEL_SERVICE,
                        "type", 0x11000003L, "characteristics", new ArrayList<Object>(Arrays.asList((Object) wheel))));
            names.put(WHEEL_LEVEL, "steeringWheelHeatingLevel");
        }
        for (Object a : accessories) {
            Map<?, ?> accessory = (Map<?, ?>) a;
            if (!Long.valueOf(1024).equals(accessory.get("iid"))) continue;
            List<Object> services = (List<Object>) accessory.get("services");
            for (int i = 0; i < 2; i++) if (rear(i)) {
                long level = i == 0 ? REAR_LEFT : REAR_RIGHT;
                String side = i == 0 ? "left" : "right";
                Map<?, ?> template = (Map<?, ?>) services.get(i);
                List<Object> fields = new ArrayList<>();
                for (Object original : (List<?>) template.get("characteristics")) {
                    Map<Object, Object> field = new LinkedHashMap<>((Map<?, ?>) original);
                    long offset = OpackCodec.asLong(field.get("iid")) - OpackCodec.asLong(template.get("iid"));
                    field.put("iid", level - 1 + offset);
                    if (offset == 1) {
                        field.put("minimumValue", 0L);
                        field.put("maximumValue", 2L);
                        field.put("initialValue", 0L);
                    } else if (offset == 2) field.put("initialValue", false);
                    else if (offset == 3) field.put("initialValue", "seat_2ndRow_" + side);
                    else throw new IllegalStateException("unexpected seat template");
                    fields.add(field);
                }
                services.add(VehicleState.dict("iid", level - 1, "type", template.get("type"), "characteristics", fields));
                names.put(level, "rear_" + side + "_heat_level");
                names.put(level + 1, "rear_" + side + "_heat_on");
            }
        }
        // The final schema supplies defaults and permissions, including the newly added power/wheel values.
        for (Object a : accessories) {
            Map<Object, Object> accessory = (Map<Object, Object>) a;
            List<Object> services = (List<Object>) accessory.get("services");
            for (Object s : services) for (Object c : (List<Object>) ((Map<?, ?>) s).get("characteristics")) {
                Map<?, ?> ch = (Map<?, ?>) c;
                long iid = OpackCodec.asLong(ch.get("iid"));
                if (ch.containsKey("initialValue")) values.put(iid, ch.get("initialValue"));
                if (Boolean.TRUE.equals(ch.get("writable"))) { writable.add(iid); shared.add(iid); }
            }
            // A changed accessory needs a changed version for the phone's cached schema.
            // Ignore live defaults: a battery/temperature update must not invalidate its schema.
            CRC32 crc = new CRC32();
            crc.update(OpackCodec.encode(schema(services)));
            accessory.put("version", "1." + crc.getValue());
        }
        return OpackCodec.encode(accessories);
    }

    private static Object schema(Object value) {
        if (value instanceof Map) {
            Map<Object, Object> result = new LinkedHashMap<Object, Object>();
            Map<?, ?> map = (Map<?, ?>) value;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if ("initialValue".equals(e.getKey()) && Boolean.TRUE.equals(map.get("mutable"))) continue;
                result.put(e.getKey(), schema(e.getValue()));
            }
            return result;
        }
        if (value instanceof List) {
            List<Object> result = new ArrayList<Object>();
            for (Object x : (List<?>) value) result.add(schema(x));
            return result;
        }
        return value;
    }
}
