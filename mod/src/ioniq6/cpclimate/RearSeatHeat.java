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
        final int option, state, setter;

        Side(String side, String bcm) {
            id = "rear_" + side;
            label = "Rear " + side;
            String usm = Character.toUpperCase(side.charAt(0)) + side.substring(1);
            option = CarApi.code(CarApi.BCM, "get" + bcm + "SeatHeatOption", "()I");
            state = CarApi.code(CarApi.BCM, "get" + bcm + "SeatHeatState", "()I");
            setter = CarApi.code(CarApi.USM, "setRearSeatHeat" + usm + "Step", "(I)V");
        }

        int liveStep() throws Exception {
            IBinder body = CarClimate.service(CarClimate.BCM);
            if (setter < 0 || CarClimate.readInt(body, CarApi.BCM, option) != TWO_STEP) return -1;
            return CarClimate.readInt(body, CarApi.BCM, state);
        }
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

    static void press(String id, VsChannel.Log out, VideoContext video, long session) throws Exception {
        for (Side side : SIDES) {
            int step = id.equals(side.id + "_heat_low") ? LOW : id.equals(side.id + "_heat_high") ? HIGH
                    : id.equals(side.id + "_heat_off") ? OFF : -1;
            if (step < 0) continue;
            int current = side.liveStep();
            if (current != OFF && current != LOW && current != HIGH) {
                out.log("CAR " + id + " withheld: two-step heater or live state unavailable");
                return;
            }
            if (current == step) return;
            IBinder usm = CarClimate.service(CarClimate.USM);
            if (usm == null || video.sessionId() != session) return;
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(CarClimate.USM_IFACE);
                data.writeInt(step);
                if (!usm.transact(side.setter, data, reply, 0)) throw new IllegalStateException("USM rejected rear seat heat");
                reply.readException();
                out.log("CAR " + id + " requested");
            } finally {
                data.recycle();
                reply.recycle();
            }
            return;
        }
    }
}
