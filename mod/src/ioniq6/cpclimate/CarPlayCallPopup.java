package ioniq6.cpclimate;

import android.bluetooth.BluetoothDevice;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import hmgapi.hook.Hooks;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import hmgapi.hook.Points;

import java.lang.reflect.Method;
import java.util.List;

/** Delays only the stock Bluetooth app's automatic, package-scoped incoming-call launch. */
final class CarPlayCallPopup {
    private static final String APP = CallPopupPolicy.BLUETOOTH_APP;
    private static final String STOCK = "/system/app/HKMC_BtPhoneContacts.odex";
    private static final String STOCK_MD5 = "df6bcf3b1da59a9f6b9910710484b3bc";
    static final String SETTING = "carplay_keep_call_screen";
    private static final long WAIT_MS = 450;

    private final ModContext mod;
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Method phoneApp, hfpManager, hfpPhone, hfpCalls, hfpService, callStatus;
    private final Method connectedDevices, hfpAudioState, projectionPhone, clearStart, clearRequestedStart;
    private CallPopupPolicy.Session current;
    private final CallScreenLog history;
    private boolean replaying;
    private int reports;

    static void install(ModContext mod, LoadedApp app) {
        if (!APP.equals(app.packageName) || !APP.equals(app.processName) || app.context == null
                || !mod.enabled() || !mod.settingBoolean(SETTING, true) || !CarApi.ev6Target(IntakeLearning.product())) return;
        try {
            if (!STOCK_MD5.equals(ModContext.md5(STOCK))) {
                mod.log("CALLUI stock Bluetooth app differs; leaving call screens to Kia");
                return;
            }
            CarPlayCallPopup popup = new CarPlayCallPopup(mod, app);
            Hooks.findAndHookMethod("android.app.ContextImpl", app.classLoader, "startActivity", Intent.class, Bundle.class,
                    new MethodHook() {
                        @Override
                        protected void beforeHookedMethod(Param p) { popup.beforeLaunch(p); }
                    });
            mod.log("CALLUI watching automatic incoming-call screens");
        } catch (Throwable error) {
            mod.log("CALLUI unavailable: " + error.getClass().getSimpleName());
        }
    }

    private CarPlayCallPopup(ModContext mod, LoadedApp loaded) throws Exception {
        this.mod = mod;
        app = loaded.context;
        java.io.File files = null;
        try { files = app.getFilesDir(); } catch (RuntimeException ignored) {}
        history = new CallScreenLog(files);
        ClassLoader loader = loaded.classLoader;
        // Verified against the CVEV USA 260507 stock app and framework. Read the app's existing HFP client.
        Class<?> phone = Class.forName("com.android.phone.utils.PhoneApp", false, loader);
        Class<?> hfp = Class.forName("com.android.phone.services.BTHFPManager", false, loader);
        Class<?> utils = Class.forName("com.android.phone.utils.PhoneUtils", false, loader);
        phoneApp = phone.getMethod("ie");
        hfpManager = phone.getMethod("jo");
        hfpPhone = hfp.getMethod("tw");
        hfpCalls = hfp.getMethod("um");
        hfpService = hfp.getMethod("tl");
        callStatus = hfpCalls.getReturnType().getMethod("GetRepresentCallStatus");
        connectedDevices = hfpService.getReturnType().getMethod("getConnectedDevices");
        hfpAudioState = hfpService.getReturnType().getMethod("getAudioState", BluetoothDevice.class);
        projectionPhone = Class.forName("android.phoneprojection.PPManager", false, loader).getMethod("getCPConnectedBTAddress");
        clearStart = utils.getMethod("ce", boolean.class);
        clearRequestedStart = phone.getMethod("aE", boolean.class);
    }

    private boolean enabled() { return mod.enabled() && mod.settingBoolean(SETTING, true); }

    private static boolean automatic(Intent intent) {
        if (intent == null || !APP.equals(intent.getPackage())) return false;
        ComponentName component = intent.getComponent();
        return CallPopupPolicy.automatic(intent.getAction(), intent.getPackage(), intent.hasExtra(Intent.EXTRA_PHONE_NUMBER),
                intent.hasExtra("camera_off"), component == null ? null : component.getPackageName(),
                component == null ? null : component.getClassName());
    }

    private void beforeLaunch(MethodHook.Param p) {
        if (Looper.myLooper() != main.getLooper() || replaying || !(p.thisObject instanceof Context)) return;
        try {
            Intent intent = (Intent) p.args[0];
            if (!automatic(intent)) {
                if (intent != null && "android.bluetooth.intent.action.INCOMING_CALL".equals(intent.getAction())) {
                    current = null;
                    report("manual or camera launch allowed");
                }
                return;
            }
            String top = foreground();
            if (!enabled() || !VolumeKeys.DIPO.equals(top)) {
                current = null;
                report("Kia launch allowed top=" + screen(top));
                return;
            }
            Snapshot state = read();
            if (current != null && current.allowRepeat(state.connected, state.carPlayPhone, state.handsFreePhone,
                    state.handsFreeCall, state.bluetoothAudioOff, state.carPlayCall)) {
                if (current.confirmed) clearStartFlags(state.phoneApp);
                p.setResult(null);
                report((current.confirmed ? "blocked active repeat " : "repeat pending ") + state.describe());
                return;
            }
            current = null;
            if (!CallPopupPolicy.canWait(true, state.connected, state.carPlayPhone, state.handsFreePhone,
                    state.handsFreeCall == null ? Integer.MIN_VALUE : state.handsFreeCall, state.bluetoothAudioOff)) {
                report("Kia launch allowed " + state.describe());
                return;
            }
            CallPopupPolicy.Session session = new CallPopupPolicy.Session(state.handsFreePhone);
            Context context = (Context) p.thisObject;
            Intent saved = new Intent(intent);
            Bundle options = p.args[1] == null ? null : new Bundle((Bundle) p.args[1]);
            if (CallPopupPolicy.carPlayOwnsCall(state.carPlayCall)) {
                keep(session, context, saved, options, state);
                p.setResult(null);
            } else if (main.postDelayed(() -> finish(session, context, saved, options), WAIT_MS)) {
                current = session;
                p.setResult(null);
                report("waiting for ownership " + state.describe());
            }
        } catch (Throwable error) {
            current = null;
            report("Kia launch allowed: " + error.getClass().getSimpleName());
        }
    }

    private void finish(CallPopupPolicy.Session session, Context context, Intent intent, Bundle options) {
        if (current != session || session.confirmed) return;
        current = null;
        try {
            Snapshot state = read();
            CallPopupPolicy.Decision decision = CallPopupPolicy.decide(enabled(), VolumeKeys.carPlayInFront(app),
                    state.connected, session.phone, state.handsFreePhone, state.carPlayPhone,
                    state.handsFreeCall, state.carPlayCall, state.bluetoothAudioOff);
            if (decision == CallPopupPolicy.Decision.KEEP_CARPLAY) {
                keep(session, context, intent, options, state);
                return;
            }
            if (decision == CallPopupPolicy.Decision.CALL_ENDED) {
                if (state.handsFreePhone == null || CallPopupPolicy.samePhone(session.phone, state.handsFreePhone))
                    clearStartFlags(state.phoneApp);
                report("call ended before launch");
                return;
            }
            report("using Kia fallback " + state.describe());
        } catch (Throwable error) {
            current = null;
            report("using Kia fallback: " + error.getClass().getSimpleName());
        }
        launch(context, intent, options);
    }

    private void keep(CallPopupPolicy.Session session, Context context, Intent intent, Bundle options, Snapshot initial)
            throws Exception {
        clearStartFlags(initial.phoneApp);
        session.confirmed = true;
        current = session;
        report("kept incoming call on CarPlay " + initial.describe());
        if (!main.postDelayed(new Runnable() {
            private String previous = "carplay " + initial.describe();

            @Override public void run() {
                if (current != session) return;
                try {
                    if (!enabled()) {
                        current = null;
                        return;
                    }
                    Snapshot state = read();
                    CallPopupPolicy.Decision action = session.watch.update(session.phone, state.handsFreePhone,
                            state.handsFreeCall, state.connected, state.carPlayPhone, state.carPlayCall,
                            state.bluetoothAudioActive);
                    String top = foreground();
                    String sample = screen(top) + " " + state.describe();
                    if (action != CallPopupPolicy.Decision.KEEP_CARPLAY) {
                        current = null;
                        report("tracking ended " + action + " top=" + sample);
                        if (action == CallPopupPolicy.Decision.SHOW_KIA && (VolumeKeys.DIPO.equals(top)
                                || (!state.connected && "com.android.launcher3".equals(top)))) {
                            report("hands-free fallback after projection loss");
                            launch(context, intent, options);
                        }
                        return;
                    }
                    if (!previous.equals(sample)) {
                        report("tracking top=" + sample);
                        previous = sample;
                    }
                    if (!main.postDelayed(this, session.watch.awaitingEvidence() ? 350 : 1200)) current = null;
                } catch (Throwable unavailable) {
                    if (current == session && session.watch.unavailable() == CallPopupPolicy.Decision.KEEP_CARPLAY
                            && main.postDelayed(this, 350)) {
                        report("call status unavailable, resampling");
                        return;
                    }
                    current = null;
                    report("call tracking stopped");
                }
            }
        }, 800)) throw new IllegalStateException("call monitor unavailable");
    }

    private String foreground() {
        try { return VolumeKeys.foregroundPackage(app); }
        catch (RuntimeException unavailable) { return null; }
    }

    private static String screen(String top) {
        if (VolumeKeys.DIPO.equals(top)) return "carplay";
        if (APP.equals(top)) return "kia";
        if ("com.android.launcher3".equals(top)) return "launcher";
        return top == null ? "unknown" : "other";
    }

    private void launch(Context context, Intent intent, Bundle options) {
        replaying = true;
        try {
            context.startActivity(intent, options);
            report("Kia incoming-call fallback opened");
        } catch (RuntimeException unavailable) {
            report("Kia fallback launch failed: " + unavailable.getClass().getSimpleName());
        } finally {
            replaying = false;
        }
    }

    private void clearStartFlags(Object phone) throws Exception {
        // Clear only the notifier's UI launch flags so the stock screen can open on a later fallback.
        clearStart.invoke(null, false);
        clearRequestedStart.invoke(phone, false);
    }

    private Snapshot read() throws Exception {
        Snapshot state = new Snapshot();
        state.phoneApp = phoneApp.invoke(null);
        Object hfp = hfpManager.invoke(state.phoneApp);
        Object calls = hfpCalls.invoke(hfp);
        state.handsFreeCall = calls == null ? null : (Integer) callStatus.invoke(calls);
        BluetoothDevice device = (BluetoothDevice) hfpPhone.invoke(hfp);
        Object service = hfpService.invoke(hfp);
        if (service != null && device != null) {
            List<?> devices = (List<?>) connectedDevices.invoke(service);
            if (devices != null && devices.size() == 1 && device.equals(devices.get(0))) {
                state.handsFreePhone = device.getAddress();
                AudioManager audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
                Object link = hfpAudioState.invoke(service, device);
                boolean sco = audio != null && audio.isBluetoothScoOn();
                state.bluetoothAudioOff = audio != null && !sco && Integer.valueOf(0).equals(link);
                state.bluetoothAudioActive = sco || Integer.valueOf(2).equals(link);
            }
        }
        Object dipo = app.getSystemService("dipo");
        state.connected = dipo != null && Integer.valueOf(1).equals(Points.call(null, "framework.dipo_manager.current_stat", dipo));
        if (state.connected) {
            Object mode = Points.call(null, "framework.dipo_manager.current_mode", dipo);
            Object call = mode == null ? null : Points.call(null, "framework.dipo_mode.phone_call", mode);
            if (call instanceof Integer) state.carPlayCall = (Integer) call;
            Object pp = app.getSystemService("phoneprojection");
            if (pp != null) state.carPlayPhone = (String) projectionPhone.invoke(pp);
        }
        return state;
    }

    private void report(String message) {
        history.record(message);
        if (reports++ < 48) {
            try { mod.log("CALLUI " + message); } catch (RuntimeException ignored) {}
        }
    }

    private static final class Snapshot {
        Object phoneApp;
        String handsFreePhone, carPlayPhone;
        Integer handsFreeCall;
        int carPlayCall;
        boolean connected, bluetoothAudioOff, bluetoothAudioActive;

        String describe() {
            return "projection=" + connected + " samePhone=" + CallPopupPolicy.samePhone(carPlayPhone, handsFreePhone)
                    + " hfpState=" + handsFreeCall + " carPlayState=" + carPlayCall + " bluetoothAudioOff=" + bluetoothAudioOff
                    + " bluetoothAudioActive=" + bluetoothAudioActive;
        }
    }
}
