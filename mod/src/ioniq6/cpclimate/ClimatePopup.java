package ioniq6.cpclimate;

import android.app.Notification;
import android.os.UserHandle;
import java.io.File;
import hmgapi.hook.Hooks;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;

/** Optional stock notification filter adapted from Geijoh's Santa Fe branch (GPL-3.0-or-later). */
final class ClimatePopup {
    private static final String APP = "com.hkmc.telematics.service.apps.climate";

    static boolean matches(Object tag, Object id) {
        return Integer.valueOf(15).equals(id)
                && ("ClimateNotification".equals(tag) || "ClimateNotification_SmartVent".equals(tag));
    }

    static void install(final ModContext mod, final LoadedApp app) {
        if (!APP.equals(app.packageName) || app.context == null || !mod.enabled()
                || !mod.settingBoolean("carplay_no_climate_popup", false) || !CarApi.ev6Target(IntakeLearning.product())) return;
        File feedback = new File("/data/data/" + VolumeKeys.DIPO + "/files", ProjectionFeedback.CLIMATE);
        MethodHook hook = new MethodHook() {
            private boolean logged;

            @Override
            protected void beforeHookedMethod(Param p) {
                try {
                    if (!matches(p.args[0], p.args[1]) || !mod.enabled() || !VolumeKeys.carPlayInFront(app.context)
                            || !ProjectionFeedback.current(feedback, android.os.SystemClock.elapsedRealtime())) return;
                    p.setResult(null);
                    if (!logged) {
                        logged = true;
                        mod.log("CAR duplicate climate popup suppressed over CarPlay");
                    }
                } catch (Throwable unavailable) { /* Leave the stock popup alone when foreground is unknown. */ }
            }
        };
        install(mod, app, hook, "notify", String.class, int.class, Notification.class);
        install(mod, app, hook, "notifyAsUser", String.class, int.class, Notification.class, UserHandle.class);
    }

    private static void install(ModContext mod, LoadedApp app, MethodHook hook, String method, Class<?>... args) {
        try {
            Object[] signature = new Object[args.length + 1];
            System.arraycopy(args, 0, signature, 0, args.length);
            signature[args.length] = hook;
            Hooks.findAndHookMethod("android.app.NotificationManager", app.classLoader, method, signature);
        } catch (Throwable t) {
            mod.log("CAR climate popup hook unavailable for " + method + ": " + t.getClass().getSimpleName());
        }
    }
}
