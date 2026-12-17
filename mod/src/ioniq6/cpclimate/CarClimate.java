package ioniq6.cpclimate;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import java.io.File;

import java.util.List;
import java.util.Map;

/**
 * M4: the car's climate on CarPlay, both ways. Once a second (while the phone is on a vehicle
 * state stream) it reads DATCService's voice-control status flags and BCMService's seat heat
 * states, adds the temperatures DATCService's callback reports, and hands the result
 * (ClimateMap) to the session's VehicleState, which tells the phone what changed. What the phone
 * writes comes back as phoneWrote and goes to the car, in order, on a thread of its own, as
 * the commands ClimateMap.commands chooses (the ones tested on the car on 2026-11-07).
 */
final class CarClimate extends Thread implements VehicleState.Car {
    static volatile CarClimate instance;
    static final String DATC = "com.hkmc.micom.datc", DATC_IFACE = "com.hkmc.datc.IDATCService";
    static final String LISTENER_IFACE = "com.hkmc.datc.IDATCListener";
    static final String USM = "com.hkmc.micom.usm", USM_IFACE = "com.hkmc.usm.IUSMService";
    /** DATCService listener call (layout checked before registering) */
    static int ON_TEMPERATURES = 0x1;
    static final int F_FAN = 5, F_MODE = 6, F_AUTO = 8, F_AC = 9, F_DEFROST = 10, F_INTAKE = 11, F_ON = 12;
    static final int F_DRIVER_F = 2, F_PASSENGER_RAW = 29, F_SYNC = 22;
    static final long PERIOD_MS = 1000;
    /** the rear defroster: its state from BCMService's listener, set through VRService (1 on, 0 off; READY only) */
    static final String BCM = "com.hkmc.micom.bcm", BCM_IFACE = "com.hkmc.bcm.IBCMService";
    static final String BCM_LISTENER_IFACE = "com.hkmc.bcm.IBCMListener";
    static final String VR_SERVICE = "com.hkmc.vr", VR_IFACE = "com.hkmc.vr.IVRService";
    /** BCMService listener calls (layout checked before registering) */
    static int BCM_LAST_CALL = 0x37;
    static int ON_TELE_HEATING = 0x14, ON_DIGITAL_KEY_DATA = 0x25, ON_MODEM_INFO = 0x27;
    static final int ON_DOORS = CarApi.code(BCM_LISTENER_IFACE, "onDoorAllStateChanged", "(IIIIIIIIII)V");
    /** the rear_defrost setting (CpClimate) */
    static volatile boolean rearDefrost;

    /** the car's calls, looked up by name and signature in its framework (CarApi); -1: not on this firmware */
    static final int txRegisterDatc = CarApi.code(CarApi.DATC, "registerDATCListener", "(Lcom/hkmc/datc/IDATCListener;Landroid/os/IBinder;)V");
    static final int txUnit = CarApi.code(CarApi.DATC, "getTemperatureUnit", "()I");
    static final int txDriverOnly = CarApi.code(CarApi.DATC, "getDriverOnlyValue", "()I");
    static final int txGetStatus = CarApi.code(CarApi.DATC, "getVRClimateStatus", "(I)F");
    static final int txSetStatus = CarApi.code(CarApi.DATC, "setVRClimateStatus", "(III)V");
    static final int txSetFront = CarApi.code(CarApi.DATC, "setFrontClimateControl", "(II)V");
    static final int txDriverSeat = CarApi.code(CarApi.USM, "getFrontSeatHeat_DrvState", "()I");
    static final int txPassengerSeat = CarApi.code(CarApi.USM, "getFrontSeatHeat_AstState", "()I");
    static final int txSetDriverSeat = CarApi.code(CarApi.USM, "setFrontSeatHeatDrvStep", "(I)V");
    static final int txSetPassengerSeat = CarApi.code(CarApi.USM, "setFrontSeatHeatAstStep", "(I)V");
    static final int txRear = CarApi.code(CarApi.VR, "set_RrDefogger_Cmd_AVN", "(I)V");
    static final int txRegisterBcm = CarApi.code(CarApi.BCM, "registerBCMListener", "(Lcom/hkmc/bcm/IBCMListener;Landroid/os/IBinder;)V");
    static final int txBodyDriverSeat = CarApi.code(CarApi.BCM, "getDrvSeatHeatState", "()I");
    static final int txBodyPassengerSeat = CarApi.code(CarApi.BCM, "getAstSeatHeatState", "()I");
    static final int txDriverSeatOption = CarApi.code(CarApi.BCM, "getDrvSeatHeatOption", "()I");
    static final int txPassengerSeatOption = CarApi.code(CarApi.BCM, "getAstSeatHeatOption", "()I");
    static final int txWheelOption = CarApi.code(CarApi.BCM, "getStrgWhlHeatingOpt", "()I");
    static final int txWheel = CarApi.code(CarApi.VR, "set_StrgWhlHeated_Cmd_AVN", "(I)V");
    /** the listeners are answered by hand, so prefer the original verified layouts */
    static boolean datcListenerOk = CarApi.DATC_LISTENER_PRINT.equals(CarApi.fingerprint(CarApi.DATC_LISTENER));
    static boolean bcmListenerOk = CarApi.BCM_LISTENER_PRINT.equals(CarApi.fingerprint(CarApi.BCM_LISTENER));
    // Set once on the application thread, before creating either Binder callback.
    static void resolveListeners(VsChannel.Log log) {
        if (!datcListenerOk) {
            ListenerLayout layout = ListenerLayout.resolve(LISTENER_IFACE, false);
            if (layout != null) {
                ON_TEMPERATURES = layout.temperatures;
                datcListenerOk = true;
            }
        }
        if (!bcmListenerOk) {
            ListenerLayout layout = ListenerLayout.resolve(BCM_LISTENER_IFACE, true);
            if (layout != null) {
                ON_TELE_HEATING = layout.heating;
                ON_DIGITAL_KEY_DATA = layout.digitalKey;
                ON_MODEM_INFO = layout.modem;
                BCM_LAST_CALL = layout.last;
                bcmListenerOk = true;
            }
        }
        log.log("CAR compatible listeners DATC=" + datcListenerOk + " BCM=" + bcmListenerOk);
    }

    static final List<String> climateFlagMismatches = CarApi.climateFlagMismatches();
    static final boolean climateFlagsOk = climateFlagMismatches.isEmpty();

    final VehicleState[] state;
    final VsChannel[] lanes;
    final VsChannel.Log out;
    final File dir;
    final IntakeLearner intake;
    private final ClimateMemory memory;
    private final VideoContext projection;

    static final int driverOptionUsm = CarApi.code(CarApi.USM, "getFrontSeatHeat_DrvOption", "()I");
    static final int passengerOptionUsm = CarApi.code(CarApi.USM, "getFrontSeatHeat_AstOption", "()I");
    static final int wheelOptionUsm = CarApi.code(CarApi.USM, "getSWRC_SteeringwheelHeatingOpt", "()I");
    static final int wheelFirst = CarApi.code(CarApi.USM, "getSWRC_SteeringwheelHeatIndStep1", "()I");
    static final int wheelSecond = CarApi.code(CarApi.USM, "getSWRC_SteeringwheelHeatIndStep2", "()I");
    static final int wheelSwitch = CarApi.code(CarApi.USM, "setSWRC_SteeringwheelWarmerSet", "(I)V");
    static boolean useUsm;

    private static int frontOption(IBinder body, IBinder usm, boolean driver) {
        int value = readInt(body, BCM_IFACE, driver ? txDriverSeatOption : txPassengerSeatOption);
        return value == -1 ? seat(usm, driver ? driverOptionUsm : passengerOptionUsm) : value;
    }

    static VehicleDescription.Trim inspectTrim(boolean automatic, boolean rear, boolean wheelEnabled, VsChannel.Log log) {
        int driver = -1, passenger = -1, wheel = -1;
        if (automatic || useUsm) {
            try {
                IBinder body = service(BCM), usm = service(USM);
                driver = frontOption(body, usm, true);
                passenger = frontOption(body, usm, false);
                wheel = useUsm ? seat(usm, wheelOptionUsm) : readInt(body, BCM_IFACE, txWheelOption);
            } catch (Exception unavailable) { log.log("CAR trim options pending"); }
        }
        boolean ready = useUsm ? wheel == 1 && wheelSwitch > 0 && wheelFirst > 0 && wheelSecond > 0
                : !automatic || VehicleDescription.wheelOption(wheel) && bcmListenerOk && txRegisterBcm > 0 && txWheel > 0;
        int mask = rear ? RearSeatHeat.detected() : 0;
        boolean pending = automatic && (driver < 0 || passenger < 0) || wheelEnabled && (automatic || useUsm) && wheel < 0
                || rear && mask != 3;
        log.log("CAR trim automatic=" + automatic + " frontOptions=" + driver + "/" + passenger
                + " wheelOption=" + wheel + " rearMask=" + mask + " wheel=" + (wheelEnabled && ready));
        return new VehicleDescription.Trim(VehicleDescription.frontOptions(automatic, driver, passenger),
                mask, wheelEnabled && ready, pending);
    }
    final String product = IntakeLearning.product();
    final int frontIntake = IntakeLearning.frontSelector();
    private volatile int intakeState = -1;
    private IBinder datc;
    private final Temperatures temps = new Temperatures();
    private int failures;
    private volatile int unit = -1;
    private final SessionCommandQueue<ClimateMap.Command> commands;
    private final Body body = new Body();
    private final Binder bodyToken = new Binder();
    private volatile IBinder bcm;
    private long retryBodyAt;
    private volatile int driverSeatState = -1, passengerSeatState = -1, driverSeatOption = -1, passengerSeatOption = -1;
    private volatile long seatReadAt;
    private String lastSeatFeedback;

    /**
     * BCMService's listener, answered exactly as the stock com.hkmc.bcm.IBCMListener.Stub (automotive.jar,
     * CEEV 260507) does: 55 calls (1-0x37), all plain reads and writeNoException, except onDigitalKeyDataChanged
     * (0x25) and onModemInfoChanged (0x27), whose byte[] is an out parameter: the length is read and an array of
     * that length must go back, or system_server's proxy throws "bad array lengths" and the unit reboots (what
     * HMG-API's vehicle listener did, see the boot loop of 2026-11-07). Nothing here may throw back into
     * system_server. onRemoteTeleHeatingStatusChanged (0x14) is (mStWheelHeatState, mDefoggerState), sent on
     * every change and once at registration.
     */
    static final class Body extends Binder {
        volatile int defogger = -1, wheel = -1;
        volatile int[] doors;

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(BCM_LISTENER_IFACE);
                return true;
            }
            if (code < FIRST_CALL_TRANSACTION || code > BCM_LAST_CALL) return false;
            boolean array = code == ON_DIGITAL_KEY_DATA || code == ON_MODEM_INFO;
            byte[] back = null;
            try {
                data.enforceInterface(BCM_LISTENER_IFACE);
                if (array) {
                    int n = data.readInt();
                    back = n < 0 ? null : new byte[n];
                } else if (code == ON_TELE_HEATING) {
                    int w = data.readInt();
                    int d = data.readInt();
                    wheel = w;
                    defogger = d;
                } else if (code == ON_DOORS) {
                    doors = null;
                    if (data.dataAvail() == 10 * 4) {
                        int[] reading = new int[10];
                        for (int i = 0; i < reading.length; i++) reading[i] = data.readInt();
                        doors = reading;
                    }
                }
            } catch (Throwable t) {
                // a call we can't read: answer it all the same
            }
            if (reply != null) {
                reply.writeNoException();
                if (array) reply.writeByteArray(back);
            }
            return true;
        }
    }

    int[] doorStates() {
        IBinder registered = bcm;
        return registered != null && registered.isBinderAlive() ? body.doors : null;
    }

    /** DATCService's temperature callback (synchronous: every call is answered at once) */
    static final class Temperatures extends Binder {
        volatile float driverC = Float.NaN, passengerC = Float.NaN, passengerF = Float.NaN;
        volatile int driverState = -1, passengerState = -1;

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(LISTENER_IFACE);
                return true;
            }
            try {
                if (code == ON_TEMPERATURES) {
                    data.enforceInterface(LISTENER_IFACE);
                    float dc = data.readFloat();
                    int ds = data.readInt();
                    data.readFloat();
                    data.readInt();
                    float pc = data.readFloat();
                    int ps = data.readInt();
                    float pf = data.readFloat();
                    driverC = dc;
                    passengerF = pf;
                    driverState = ds;
                    passengerC = pc;
                    passengerState = ps;
                }
            } catch (Throwable t) {
                // a callback we can't read: keep the last values
            }
            if (reply != null) reply.writeNoException();
            return true;
        }
    }

    CarClimate(VehicleState[] state, VsChannel[] lanes, VsChannel.Log out, File dir, android.content.Context context, VideoContext projection) {
        super("cp-climate-car");
        this.state = state;
        commands = new SessionCommandQueue<ClimateMap.Command>(state);
        this.lanes = lanes;
        this.out = out;
        this.dir = dir;
        this.projection = projection;
        memory = new ClimateMemory(dir);
        memory.load();
        intake = new IntakeLearner(context, dir, out, new IntakeLearner.Session() {
            public boolean active() { return lanes[0].isOpen() || lanes[1].isOpen(); }
        });
        intake.start();
        setDaemon(true);
        instance = this;
    }

    /** Explicit Vehicle-page ventilation controls, using the same documented USM step as the stock climate app. */
    boolean comfortPressed(VehicleState owner, String id) {
        if ("fresh_air".equals(id) || "recirc_air".equals(id)) {
            queue(owner, new ClimateMap.Command(ClimateMap.INTAKE, "recirc_air".equals(id) ? 1 : 0, 0, 0));
            return true;
        }
        boolean driver = id.startsWith("driver_"), passenger = id.startsWith("passenger_");
        if (!driver && !passenger) return false;
        boolean off = id.endsWith("_seat_off");
        int step = off ? 2 : id.endsWith("_vent_low") ? 3 : id.endsWith("_vent_medium") ? 4 : id.endsWith("_vent_high") ? 5 : -1;
        if (step < 0) return false;
        int raw = driver ? driverSeatState : passengerSeatState;
        int option = driver ? driverSeatOption : passengerSeatOption;
        if (!seatFeedbackFresh() || !ClimateMap.seatStateKnown(raw) || (!off && option != 6)) {
            out.log("CAR " + id + " withheld: seat state " + raw + ", option " + option + " (ventilation requires option 6)");
            return true;
        }
        queue(owner, new ClimateMap.Command(ClimateMap.SEAT, driver ? ClimateMap.SET_DRIVER_SEAT : ClimateMap.SET_PASSENGER_SEAT, step, 0));
        return true;
    }

    void wheelHeat(VehicleState owner, boolean on) {
        int live = wheelState();
        if ((!useUsm && txWheel < 0) || (live != 0 && live != 1)) {
            out.log("CAR wheel heat withheld: method or live state unavailable");
            return;
        }
        queue(owner, new ClimateMap.Command(ClimateMap.WHEEL, on ? 1 : 0, 0, 0));
    }

    private void queue(VehicleState owner, ClimateMap.Command command) {
        if (!commands.offer(owner, java.util.Collections.singletonList(command)))
            out.log("CAR command withheld: session ended or queue full");
    }

    Map<String, Object> comfortValues() {
        Map<String, Object> values = new java.util.LinkedHashMap<String, Object>();
        values.put("driver_seat_status", ClimateMap.seatText(seatFeedbackFresh() ? driverSeatState : -1) + (driverSeatOption == 6 ? "" : " (ventilation unavailable)"));
        values.put("passenger_seat_status", ClimateMap.seatText(seatFeedbackFresh() ? passengerSeatState : -1) + (passengerSeatOption == 6 ? "" : " (ventilation unavailable)"));
        int live = wheelState();
        values.put("wheel_heat_status", live == 0 ? "Off" : live == 1 ? "On" : "State unavailable (control withheld)");
        if (live == 0 || live == 1) values.put("wheel_heat", live == 1);
        values.put("intake_status", intakeState == 1 ? "Recirculating" : intakeState == 2 ? "Fresh air" : "State unavailable");
        values.put("fresh_air_setup", FreshAirProfile.read(dir, product, frontIntake) != null ? "Kia command learned"
                : intake.status);
        return values;
    }

    boolean seatFeedbackFresh() {
        long age = System.currentTimeMillis() - seatReadAt;
        return seatReadAt > 0 && age >= 0 && age <= 3 * PERIOD_MS;
    }

    @Override
    public void phoneWrote(VehicleState owner, Map<Long, Object> written, Map<Long, Object> now) {
        List<ClimateMap.Command> list = ClimateMap.commands(written, now, unit);
        if (!rearDefrost) {
            for (java.util.Iterator<ClimateMap.Command> i = list.iterator(); i.hasNext(); )
                if (i.next().kind == ClimateMap.REAR) i.remove();
        }
        CarAudio audio = CarAudio.instance;
        if (audio != null) audio.phoneWrote(owner, written);
        if (!list.isEmpty() && !commands.offer(owner, list)) out.log("CAR climate write withheld: session ended or queue full");
    }

    /** sends the queued commands, one at a time */
    void startSender() {
        Thread t = new Thread("cp-climate-car-send") {
            @Override
            public void run() {
                while (true) {
                    SessionCommandQueue.Batch<ClimateMap.Command> batch;
                    try {
                        batch = commands.take();
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (!batch.fresh()) continue;
                    for (ClimateMap.Command c : batch.commands) {
                        if (!VsChannel.owns(state, batch.owner)) break;
                        try {
                            if (send(c, batch.owner)) out.log("CAR sent " + c);
                        } catch (Throwable t) {
                            out.log("CAR " + c + " failed: " + t);
                        }
                    }
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    /** sends a command; false if nothing needed sending */
    boolean send(ClimateMap.Command c, VehicleState owner) throws Exception {
        if (!VsChannel.owns(state, owner)) return false;
        if (c.kind == ClimateMap.INTAKE) {
            if (!climateFlagsOk) throw new IllegalStateException("intake flags not verified");
            if (c.a == 1) return send(new ClimateMap.Command(ClimateMap.VR, F_INTAKE, 1, 0), owner);
            int current = IntakeLearning.read();
            if (current == 2) return false;
            if (current != 1) throw new IllegalStateException("fresh-air control needs live intake feedback");
            FreshAirProfile profile = FreshAirProfile.read(dir, product, frontIntake);
            if (profile == null) {
                announce("Fresh-air setup", "In Kia's touchscreen climate screen, turn recirculation OFF, then ON, then OFF, waiting three seconds at each step.");
                throw new IllegalStateException("fresh-air command not learned from Kia's screen yet");
            }
            out.log("CAR fresh-air replay " + profile.command);
            boolean sent = send(profile.command, owner);
            if (!sent) return false;
            int consecutive = 0;
            for (int n = 0; sent && n < 16; n++) {
                Thread.sleep(250);
                if (!VsChannel.owns(state, owner)) return true;
                consecutive = IntakeLearning.read() == 2 ? consecutive + 1 : 0;
                if (consecutive == 2) { out.log("CAR fresh-air feedback confirmed"); return true; }
            }
            // No repeated attempts or alternate enums: invalidate a command which did not reproduce the result.
            FreshAirProfile.forget(dir);
            announce("Fresh air not confirmed", "Use Kia's climate screen to turn recirculation off. Repeat OFF, ON, OFF with three seconds between steps before retrying CarPlay.");
            out.log("CAR fresh-air profile invalidated: requested result was not confirmed");
            return sent;
        }
        if (c.kind == ClimateMap.REAR) return pressRear(c.a, owner);
        if (c.kind == ClimateMap.WHEEL) return pressWheel(c.a, owner);
        if (c.kind == ClimateMap.REAR_SEAT) {
            long session = projection.sessionId();
            return RearSeatHeat.nativeRequest(c.a, c.b, out, () -> session != 0 && projection.sessionId() == session
                    && VsChannel.owns(state, owner) && (lanes[0].isOpen() || lanes[1].isOpen()));
        }
        if (c.kind == ClimateMap.SEAT && (!seatFeedbackFresh()
                || !ClimateMap.seatStateKnown(c.a == ClimateMap.SET_DRIVER_SEAT ? driverSeatState : passengerSeatState)))
            throw new IllegalStateException("seat command withheld until live body-controller feedback is known");
        if (c.kind == ClimateMap.SEAT && c.b >= 3 && c.b <= 5
                && (c.a == ClimateMap.SET_DRIVER_SEAT ? driverSeatOption : passengerSeatOption) != 6)
            throw new IllegalStateException("ventilation withheld: seat option 6 not confirmed");
        if ((c.kind == ClimateMap.VR || c.kind == ClimateMap.FRONT)
                && (!climateFlagsOk || (unit != ClimateMap.CELSIUS && unit != ClimateMap.FAHRENHEIT)))
            throw new IllegalStateException("climate command withheld: flag layout or temperature unit is not verified");
        int code = c.kind == ClimateMap.SEAT
                ? (c.a == ClimateMap.SET_DRIVER_SEAT ? txSetDriverSeat : c.a == ClimateMap.SET_PASSENGER_SEAT ? txSetPassengerSeat : -1)
                : c.kind == ClimateMap.VR ? txSetStatus : txSetFront;
        if (code < 0) throw new IllegalStateException("this firmware has no such call");
        IBinder b = service(c.kind == ClimateMap.SEAT ? USM : DATC);
        if (b == null) throw new IllegalStateException("no service");
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(c.kind == ClimateMap.SEAT ? USM_IFACE : DATC_IFACE);
            if (c.kind == ClimateMap.SEAT) {
                data.writeInt(c.b);
            } else {
                data.writeInt(c.a);
                data.writeInt(c.b);
                if (c.kind == ClimateMap.VR) data.writeInt(c.c);
            }
            if (!VsChannel.owns(state, owner)) return false;
            if (!b.transact(code, data, reply, 0)) throw new IllegalStateException("vehicle service rejected transaction " + code);
            reply.readException();
        } finally {
            data.recycle();
            reply.recycle();
        }
        return true;
    }

    private long lastIntakeNotice;
    File popupFeedback;

    private void publishPopupFeedback(VehicleState owner, boolean ready) {
        if (popupFeedback == null) return;
        synchronized (state) {
            if (!VsChannel.owns(state, owner)) return;
            try {
                if (ready) ProjectionFeedback.publish(popupFeedback, android.os.SystemClock.elapsedRealtime());
                else popupFeedback.delete();
            } catch (java.io.IOException unavailable) {
                popupFeedback.delete(); // The optional filter must fall back to the stock notification.
            }
        }
    }

    void announce(String label, String description) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (!VehicleEvents.enabled || now - lastIntakeNotice < 30000 && lastIntakeNotice != 0) return;
        lastIntakeNotice = now;
        VehicleState.post(label, description, "fan", 0);
        VehicleState vs = VsChannel.current(state);
        if (vs != null) lanes[1].deliver(vs, vs.posted());
    }

    private long nextSwitchAt;
    private volatile int usmWheel = -1;
    private int wheelState() { return useUsm ? usmWheel : body.wheel; }

    private static int readWheel(IBinder usm) {
        if (wheelSwitch <= 0 || seat(usm, wheelOptionUsm) != 1) return -1;
        return VehicleDescription.wheelIndicator(seat(usm, wheelFirst), seat(usm, wheelSecond));
    }

    private static void switchWheel(IBinder usm, int pressed) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(USM_IFACE);
            data.writeInt(pressed);
            if (!usm.transact(wheelSwitch, data, reply, 0)) throw new IllegalStateException("USM switch rejected");
            reply.readException();
        } finally { data.recycle(); reply.recycle(); }
    }

    boolean pressWheel(int on, VehicleState owner) throws Exception {
        if (useUsm) {
            IBinder usm = service(USM);
            if (!VehicleDescription.wheelChange(readWheel(usm), on) || !VsChannel.owns(state, owner)) return false;
            long now = android.os.SystemClock.elapsedRealtime();
            if (now < nextSwitchAt) return false;
            nextSwitchAt = now + 8000;
            try {
                switchWheel(usm, 1);
                Thread.sleep(200);
            } finally {
                // Always release the momentary switch, even after a disconnect or interruption.
                switchWheel(usm, 0);
            }
            return true;
        }
        if (txWheel < 0 || (on != 0 && on != 1)) throw new IllegalStateException("wheel heat unavailable");
        IBinder vr = service(VR_SERVICE);
        if (vr == null) throw new IllegalStateException("no " + VR_SERVICE);
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(VR_IFACE);
            data.writeInt(on);
            if (!VsChannel.owns(state, owner)) return false;
            IBinder registered = bcm;
            if (registered == null || !registered.isBinderAlive() || !VehicleDescription.wheelChange(body.wheel, on)) {
                out.log("CAR wheel heat withheld: state unknown or already at target");
                return false;
            }
            if (!vr.transact(txWheel, data, reply, 0)) throw new IllegalStateException("wheel transaction rejected");
            reply.readException();
            return true;
        } finally { data.recycle(); reply.recycle(); }
    }

    /**
     * the car's rear defroster: VRService set_RrDefogger_Cmd_AVN puts its value straight on the CAN signal
     * C_RrDefoggerCmdAVN, 1 on and 0 off (what the stock voice handler sends; tested 2026-11-08: 0 turned it off in
     * 90 ms). Not a toggle, so it is safe to send whatever the car's state; READY only.
     */
    boolean pressRear(int want, VehicleState owner) throws Exception {
        if (txRear < 0) throw new IllegalStateException("this firmware has no set_RrDefogger_Cmd_AVN(int)");
        IBinder vr = service(VR_SERVICE);
        if (vr == null) throw new IllegalStateException("no " + VR_SERVICE);
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(VR_IFACE);
            data.writeInt(want == 1 ? 1 : 0);
            if (!VsChannel.owns(state, owner)) return false;
            if (!vr.transact(txRear, data, reply, 0)) throw new IllegalStateException("rear defogger transaction rejected");
            reply.readException();
        } finally {
            data.recycle();
            reply.recycle();
        }
        return true;
    }

    /** Registers only the previously verified BCM listener, for rear-defrost, wheel and door feedback. */
    void watchBody() {
        if (bcm != null && bcm.isBinderAlive()) return;
        if (bcm != null) {
            bcm = null;
            body.wheel = body.defogger = -1;
            body.doors = null;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < retryBodyAt) return;
        retryBodyAt = now + 10000;
        if (!bcmListenerOk || txRegisterBcm < 0) {
            retryBodyAt = Long.MAX_VALUE;
            out.log("CAR body listener left out: " + (bcmListenerOk ? "no registerBCMListener" : "IBCMListener differs from the one cp-climate answers")
                    + "; the rear window button still works, without the car's state");
            return;
        }
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            IBinder b = service(BCM);
            if (b == null) throw new IllegalStateException("no " + BCM);
            data.writeInterfaceToken(BCM_IFACE);
            data.writeStrongBinder(body);
            data.writeStrongBinder(bodyToken);
            if (!b.transact(txRegisterBcm, data, reply, 0)) throw new IllegalStateException("BCM rejected listener");
            reply.readException();
            bcm = b;
            out.log("CAR body listener registered, rear defroster " + body.defogger);
        } catch (Throwable t) {
            out.log("CAR body listener not registered: " + t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    @Override
    public void run() {
        out.log("CAR reader and sender started; " + calls());
        if (!climateFlagsOk) out.log("CAR DATC controls disabled: " + climateFlagMismatches);
        startSender();
        String last = null;
        while (true) {
            try {
                Thread.sleep(PERIOD_MS);
                VehicleState vs = VsChannel.current(state);
                if (vs == null || !(lanes[0].isOpen() || lanes[1].isOpen())) continue;
                ClimateMap.Reading r = read();
                if (r == null) continue;
                Map<Long, Object> values = ClimateMap.toCarPlay(r);
                if (r.on == 1) memory.save();
                String seen = values.toString();
                if (!seen.equals(last)) {
                    out.log("CAR " + describe(r));
                    last = seen;
                }
                boolean delivered = lanes[1].deliver(vs, vs.fromCar(values));
                publishPopupFeedback(vs, delivered && r.on == 1 && values.containsKey(VehicleState.DRIVER_TARGET)
                        && vs.follows(VehicleState.DRIVER_TARGET));
                failures = 0;
            } catch (Throwable t) {
                datc = null;
                if (failures++ < 5) out.log("CAR read failed: " + t);
            }
        }
    }

    /** which of the car's calls this firmware has, and whether they are the Ioniq 6's (CEEV 260507) numbers */
    static String calls() {
        int[] got = { txRegisterDatc, txUnit, txDriverOnly, txGetStatus, txSetStatus, txSetFront,
                txDriverSeat, txPassengerSeat, txSetDriverSeat, txSetPassengerSeat, txRear, txRegisterBcm };
        int[] ioniq6 = { 0x1, 0x3, 0x27, 0x29, 0x28, 0x41, 0x247, 0x248, 0xd5, 0xd6, 0xf, 0x1 };
        StringBuilder s = new StringBuilder("car calls");
        boolean same = true;
        for (int i = 0; i < got.length; i++) {
            s.append(i == 0 ? " " : ",").append(got[i] < 0 ? "missing" : Integer.toHexString(got[i]));
            same &= got[i] == ioniq6[i];
        }
        return s.append(same ? " (as the Ioniq 6's)" : " (NOT the Ioniq 6's numbers)")
                .append("; DATC listener ").append(datcListenerOk ? "verified" : "differs, not registered")
                .append(", BCM listener ").append(bcmListenerOk ? "verified" : "differs, not registered")
                .append("; climate flags ").append(climateFlagsOk ? "verified" : "differ, DATC disabled").toString();
    }

    ClimateMap.Reading read() throws Exception {
        if (txGetStatus < 0 || !climateFlagsOk) return null;
        if (datc == null) {
            datc = service(DATC);
            if (datc == null) return null;
            if (datcListenerOk && txRegisterDatc >= 0) register(datc);
        }
        ClimateMap.Reading r = new ClimateMap.Reading();
        r.unit = unit = temperatureUnit();
        if (unit != ClimateMap.CELSIUS && unit != ClimateMap.FAHRENHEIT)
            throw new IllegalStateException("unrecognized temperature unit " + unit);
        r.on = status(F_ON);
        r.auto = status(F_AUTO);
        r.ac = status(F_AC);
        r.defrost = status(F_DEFROST);
        r.intake = status(F_INTAKE);
        intakeState = r.intake == 1 ? 1 : r.intake == 2 ? 2 : -1;
        intake.feedback(intakeState);
        r.fan = status(F_FAN);
        r.mode = status(F_MODE);
        r.driverF = status(F_DRIVER_F);
        r.passengerRaw = status(F_PASSENGER_RAW);
        r.sync = status(F_SYNC);
        r.driverOnly = driverOnly();
        r.driverC = temps.driverC;
        r.driverState = temps.driverState;
        r.passengerC = temps.passengerC;
        r.passengerF = temps.passengerF;
        r.passengerState = temps.passengerState;
        IBinder bodyService = service(BCM), usm = service(USM);
        int bd = readInt(bodyService, BCM_IFACE, txBodyDriverSeat), bp = readInt(bodyService, BCM_IFACE, txBodyPassengerSeat);
        int ud = seat(usm, txDriverSeat), up = seat(usm, txPassengerSeat);
        r.driverSeat = driverSeatState = ClimateMap.seatFeedback(bd, ud);
        r.passengerSeat = passengerSeatState = ClimateMap.seatFeedback(bp, up);
        driverSeatOption = frontOption(bodyService, usm, true);
        passengerSeatOption = frontOption(bodyService, usm, false);
        if (useUsm) usmWheel = readWheel(usm);
        if (VehicleDescription.rear(0)) r.rearLeft = RearSeatHeat.readStep(0);
        if (VehicleDescription.rear(1)) r.rearRight = RearSeatHeat.readStep(1);
        seatReadAt = System.currentTimeMillis();
        String feedback = "BCM " + bd + "/" + bp + ", USM " + ud + "/" + up + ", options " + driverSeatOption + "/" + passengerSeatOption
                + ", wheel " + wheelState();
        if (!feedback.equals(lastSeatFeedback)) { out.log("CAR seat feedback " + feedback); lastSeatFeedback = feedback; }
        if (rearDefrost || useUsm || txWheel >= 0 || ON_DOORS >= IBinder.FIRST_CALL_TRANSACTION) {
            watchBody();
            r.wheel = wheelState();
            if (rearDefrost) r.rearDefog = body.defogger;
        }
        return r;
    }

    void register(IBinder b) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DATC_IFACE);
            data.writeStrongBinder(temps);
            data.writeStrongBinder(new Binder());
            b.transact(txRegisterDatc, data, reply, 0);
            reply.readException();
            out.log("CAR temperature listener registered");
        } catch (Throwable t) {
            out.log("CAR temperature listener not registered: " + t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    int driverOnly() {
        if (txDriverOnly < 0) return -1;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DATC_IFACE);
            datc.transact(txDriverOnly, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } catch (Throwable t) {
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    int temperatureUnit() throws Exception {
        if (txUnit < 0) return -1;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DATC_IFACE);
            datc.transact(txUnit, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    float status(int flag) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DATC_IFACE);
            data.writeInt(flag);
            datc.transact(txGetStatus, data, reply, 0);
            reply.readException();
            return reply.readFloat();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static int seat(IBinder usm, int code) {
        return readInt(usm, USM_IFACE, code);
    }

    static int readInt(IBinder binder, String iface, int code) {
        if (binder == null || code < 0) return -1;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(iface);
            if (!binder.transact(code, data, reply, 0)) return -1;
            reply.readException();
            return reply.readInt();
        } catch (Throwable t) {
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static IBinder service(String name) throws Exception {
        return OemBinder.service(name);
    }

    static String describe(ClimateMap.Reading r) {
        return "on " + (int) r.on + " auto " + (int) r.auto + " ac " + (int) r.ac + " defrost " + (int) r.defrost
                + " intake " + (int) r.intake + " sync " + (int) r.sync + " driverOnly " + r.driverOnly + " unit " + r.unit + " fan " + (int) r.fan + " mode " + (int) r.mode + " driver " + r.driverF
                + "F/" + r.driverC + "C (" + Integer.toHexString(r.driverState) + ") passenger raw " + r.passengerRaw + " "
                + r.passengerC + "C/" + r.passengerF + "F (" + Integer.toHexString(r.passengerState) + ") seats " + r.driverSeat + "/" + r.passengerSeat
                + " rear defroster " + r.rearDefog;
    }
}
