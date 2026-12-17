package ioniq6.cpclimate;

import android.os.IBinder;
import android.os.Parcel;
import java.util.Map;

/** Rear seat heat via the EV6's two-step heater option and named BCM/USM methods. */
final class RearSeatHeat {
    private static final int TWO_STEP = 1, OFF = 2, LOW = 6, HIGH = 8;
    private static final Side[] SIDES = { new Side("left", "RL"), new Side("right", "RR") };

    private static final class Side {
        final String id, label;
        final int option, state, setter, usmOption, usmState;

        Side(String side, String bcm) {
            id = "rear_" + side;
            label = "Rear " + side;
            String usm = Character.toUpperCase(side.charAt(0)) + side.substring(1);
            option = CarApi.code(CarApi.BCM, "get" + bcm + "SeatHeatOption", "()I");
            state = CarApi.code(CarApi.BCM, "get" + bcm + "SeatHeatState", "()I");
            usmOption = CarApi.code(CarApi.USM, "getRearSeatHeat_" + usm + "Option", "()I");
            usmState = CarApi.code(CarApi.USM, "getRearSeatHeat_" + usm + "State", "()I");
            setter = CarApi.code(CarApi.USM, "setRearSeatHeat" + usm + "Step", "(I)V");
        }

        int liveStep() throws Exception {
            IBinder body = CarClimate.service(CarClimate.BCM);
            if (setter < 0) return -1;
            int installed = CarClimate.readInt(body, CarApi.BCM, option);
            if (installed == -1 && usmOption >= 0)
                installed = CarClimate.seat(CarClimate.service(CarClimate.USM), usmOption);
            if (installed != TWO_STEP) return -1;
            int raw = CarClimate.readInt(body, CarApi.BCM, state);
            return raw == -1 && usmState >= 0 ? CarClimate.seat(CarClimate.service(CarClimate.USM), usmState) : raw;
        }
    }

    static int readStep(int side) {
        try { return SIDES[side].liveStep(); }
        catch (Exception unavailable) { return -1; }
    }

    static int detected() {
        int mask = 0;
        for (int i = 0; i < SIDES.length; i++) if (ClimateMap.rearLevel(readStep(i)) >= 0) mask |= 1 << i;
        return mask;
    }

    static void describe(VehiclePage page, String section) {
        long iid = VehiclePage.BASE + 0x1200;
        for (Side side : SIDES) {
            page.line(section, side.id + "_heat_status", side.label + " seat heat", "carseat.left");
            for (String level : new String[] { "low", "high", "off" })
                page.button(section, side.id + "_heat_" + level, side.label + " seat heat " + level, "carseat.left");
        }
        for (Side side : SIDES) {
            for (String ending : new String[] { "status", "low", "high", "off" }) {
                page.pinItem(side.id + "_heat_" + ending, iid);
                iid += VehiclePage.STEP;
            }
        }
    }

    static String status(int step) {
        return step == OFF ? "Off" : step == LOW ? "Low" : step == HIGH ? "High" : VehiclePage.NONE;
    }

    static void read(Map<String, Object> values) {
        for (Side side : SIDES) {
            int step;
            try { step = side.liveStep(); }
            catch (Exception unavailable) { step = -1; }
            values.put(side.id + "_heat_status", status(step));
        }
    }

    interface Active { boolean current(); }

    static void press(String id, VsChannel.Log out, VideoContext video, long session) throws Exception {
        for (Side side : SIDES) {
            int step = id.equals(side.id + "_heat_low") ? LOW : id.equals(side.id + "_heat_high") ? HIGH
                    : id.equals(side.id + "_heat_off") ? OFF : -1;
            if (step >= 0) request(side, step, out, () -> session != 0 && video.sessionId() == session);
        }
    }

    static boolean nativeRequest(int index, int step, VsChannel.Log out, Active active) throws Exception {
        return index >= 0 && index < SIDES.length && VehicleDescription.rear(index)
                && request(SIDES[index], step, out, active);
    }

    private static boolean request(Side side, int step, VsChannel.Log out, Active active) throws Exception {
        if (ClimateMap.rearLevel(step) < 0 || !active.current()) return false;
        int current = side.liveStep();
        if (ClimateMap.rearLevel(current) < 0) {
            out.log("CAR " + side.id + " withheld: two-step heater or live state unavailable");
            return false;
        }
        if (current == step) return false;
        IBinder usm = CarClimate.service(CarClimate.USM);
        if (usm == null) return false;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(CarClimate.USM_IFACE);
            data.writeInt(step);
            if (!active.current()) return false;
            if (!usm.transact(side.setter, data, reply, 0)) throw new IllegalStateException("USM rejected rear seat heat");
            reply.readException();
            out.log("CAR " + side.id + " heat requested " + status(step));
            return true;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
