package ioniq6.cpclimate;

import java.io.File;
import java.nio.file.Files;
import java.util.*;
import static ioniq6.cpclimate.ForkImprovementsTest.*;

public final class ComfortTest {
    private static void verify(String message, boolean pass) {
        if (!pass) throw new AssertionError(message);
        System.out.println("ok " + message);
    }

    public static void main(String[] args) throws Exception {
        VehicleDescription.seatCooling = VehicleDescription.wheelHeat = true;
        VehicleDescription.frontMask = VehicleDescription.frontOptions(true, 6, 1);
        verify("manual layout and delayed option feedback", VehicleDescription.frontOptions(false, 1, 1) == 3
                && VehicleDescription.frontOptions(true, -1, -1) == 3);
        verify("known wheel options, reserved and invalid readings", VehicleDescription.wheelOption(1)
                && !VehicleDescription.wheelOption(0) && !VehicleDescription.wheelOption(2)
                && !VehicleDescription.wheelOption(3) && VehicleDescription.wheelOption(-1));
        verify("one equipped front seat", VehicleDescription.frontMask == 1);
        VehicleDescription.rearTemperature = true;
        String driverVersion = null;
        for (int mask = 0; mask <= 3; mask++) {
            VehicleDescription.rearMask = mask;
            for (boolean passenger : new boolean[]{false, true}) {
                VehicleDescription.passengerVents = passenger;
                VehicleState vs = new VehicleState(SILENT);
                List<?> acc = accessories(vs);
                Object live = VehicleState.get(VehicleState.get(request(vs, "configRequest", null), "values"), "accessories");
                verify("unique IDs, rear mask " + mask + ", passenger=" + passenger, ids(acc, new HashSet<>()));
                for (long id : new long[]{552, 562}) {
                    String key = passenger ? "seat_front_right" : "seat_front_left";
                    verify("vent " + id + " consistent", key.equals(find(acc, id).get("initialValue"))
                            && key.equals(find(live, id).get("initialValue")) && key.equals(vs.values.get(id)));
                }
                String version = (String) find(acc, 512).get("version");
                if (!passenger) driverVersion = version;
                else verify("vent change updates schema version", !version.equals(driverVersion));
                verify("Kia labels", "Kia EV6".equals(vs.values.get(263L)) && "Kia Navigation".equals(vs.values.get(274L))
                        && "Kia".equals(vs.values.get(275L)) && "Kia EV6".equals(vs.values.get(2308L)));
                verify("front trim", Long.valueOf(-4).equals(find(acc, 1026).get("minimumValue"))
                        && Long.valueOf(0).equals(find(acc, 1030).get("minimumValue")));
                for (int i = 0; i < 2; i++) {
                    long id = 1034 + i * 4;
                    boolean present = (mask & (1 << i)) != 0;
                    long target = 578 + 5 * i;
                    verify("rear mirror presence " + target, (find(acc, target) != null) == present
                            && (find(live, target) != null) == present);
                    if (present) {
                        verify("read-only rear setpoint", Boolean.FALSE.equals(find(acc, target).get("writable"))
                                && Boolean.FALSE.equals(find(live, target - 1).get("oemWritable"))
                                && commands(one(target, 24.0), vs.values).equals("[]"));
                        ClimateMap.Reading climate = new ClimateMap.Reading();
                        climate.on = 1; climate.unit = ClimateMap.CELSIUS; climate.driverF = 22; climate.mode = 6;
                        Map<Long,Object> feedback = ClimateMap.toCarPlay(climate);
                        verify("driver setpoint and automatic vents", feedback.get(target).equals(feedback.get(520L))
                                && Boolean.TRUE.equals(feedback.get(target - 1)) && Boolean.TRUE.equals(feedback.get(550L)));
                    }
                    verify("rear presence " + id, (find(acc, id) != null) == present && (find(live, id) != null) == present);
                    if (present) verify("rear heat only", Long.valueOf(0).equals(find(acc, id).get("minimumValue"))
                            && Long.valueOf(2).equals(find(acc, id).get("maximumValue")));
                }
            }
        }
        VehicleDescription.rearTemperature = false;
        VehicleDescription.rearMask = 0;
        VehicleState disabled = new VehicleState(SILENT);
        List<String> ignored = new ArrayList<>();
        disabled.car = (owner, written, now) -> ignored.add(commands(written, now));
        request(disabled, "writeRequest", VehicleState.dict(1034L, 1L, 1039L, true));
        verify("cached heater controls cannot send when disabled", ignored.isEmpty());
        VehicleDescription.rearMask = 3;
        VehicleState state = new VehicleState(SILENT);
        Map<Long,Object> levels = new HashMap<>();
        levels.put(1034L, 2L);
        levels.put(1035L, false);
        levels.put(1038L, 1L);
        verify("separate rear commands, OFF wins", commands(levels, state.values).equals("[rearSeat(0, 2), rearSeat(1, 6)]"));
        verify("rear high and unsupported levels", commands(one(1034, 2L), state.values).equals("[rearSeat(0, 8)]")
                && commands(one(1038, 3L), state.values).equals("[]"));
        List<String> sent = new ArrayList<>();
        state.car = (owner, written, now) -> sent.add(commands(written, now));
        request(state, "writeRequest", VehicleState.dict(1034L, 1L, 1038L, 2L));
        verify("native seat writes reach both heater commands", sent.size() == 1
                && sent.get(0).contains("rearSeat(0, 6)") && sent.get(0).contains("rearSeat(1, 8)"));
        ClimateMap.Reading r = new ClimateMap.Reading();
        r.rearLeft = 8; r.rearRight = 7;
        Map<Long,Object> v = ClimateMap.toCarPlay(r);
        verify("live rear feedback skips unknown step", Long.valueOf(2).equals(v.get(1034L)) && !v.containsKey(1038L));
        verify("wheel requires known state and a change", !VehicleDescription.wheelChange(-1,1)
                && !VehicleDescription.wheelChange(1,1) && VehicleDescription.wheelChange(1,0)
                && VehicleDescription.wheelChange(0,1) && !VehicleDescription.wheelChange(1,2));
        File dir = new File(args[0]);
        ClimateMemory memory = new ClimateMemory(dir);
        r.on = 1; r.driverF = 23; r.sync = 1; r.passengerRaw = 18; r.unit = ClimateMap.CELSIUS;
        r.auto = 0; r.fan = 5;
        ClimateMap.toCarPlay(r);
        memory.save();
        ClimateMap.lastDriver = ClimateMap.lastPassenger = null;
        ClimateMap.manualFan = 0;
        new ClimateMemory(dir).load();
        r.on = 0; r.driverF = 17;
        v = ClimateMap.toCarPlay(r);
        verify("off-state display restores both temperatures", Double.valueOf(23).equals(v.get(520L))
                && Double.valueOf(23).equals(v.get(534L)));
        r.on = 1; r.auto = 1; r.driverF = 21; r.fan = 9;
        v = ClimateMap.toCarPlay(r);
        verify("live reading wins and AUTO preserves manual fan", Double.valueOf(21).equals(v.get(520L))
                && ClimateMap.manualFan == 4);
        verify("fan restore defaults off", commands(one(530,false),v).equals("[vr(8, 0, 0)]"));
        ClimateMap.restoreFan = true;
        Map<Long, Object> explicit = one(530, false);
        explicit.put(525L, 2L);
        verify("explicit fan change wins over memory", !commands(explicit, v).contains("vr(5, 5, 0)"));
        verify("explicit AUTO-off restores manual fan", commands(one(530,false),v).equals("[vr(8, 0, 0), vr(5, 5, 0)]"));
        v.put(514L, false);
        verify("off climate never starts from memory", commands(one(530,false),v).equals("[vr(8, 0, 0)]"));
        Files.write(new File(dir, "cpc-climate-memory").toPath(), "v1 NaN 99 12".getBytes("UTF-8"));
        new ClimateMemory(dir).load();
        verify("invalid storage cannot replace confirmed data", ClimateMap.manualFan == 4 && ClimateMap.lastDriver == 21.0);
    }
}
