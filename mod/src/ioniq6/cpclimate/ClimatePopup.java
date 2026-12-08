package ioniq6.cpclimate;

import android.app.Notification;
import android.os.UserHandle;
import hmgapi.hook.Hooks;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;

/**
 * Setting carplay_no_climate_popup (off by default): the stock climate app's pop-up is not posted while CarPlay
 * is on the screen, where CarPlay shows the change itself. The pop-up is a notification the app posts (tag
 * ClimateNotification or ClimateNotification_SmartVent, id 15; seen on a Santa Fe TM23, firmware 260903); the
 * app itself only skips it while its own screens are in front. Everywhere else it is posted as always.
 */
final class ClimatePopup {
    static final String APP = "com.hkmc.telematics.service.apps.climate";

    static boolean climate(Object tag, Object id) {
        return tag instanceof String && ((String) tag).startsWith("ClimateNotification") && Integer.valueOf(15).equals(id);
    }

    static void install(final ModContext mod, final LoadedApp app) {
        if (!APP.equals(app.packageName) || !mod.settingBoolean("carplay_no_climate_popup", false)) return;
        MethodHook hook = new MethodHook() {
            private int logged;

            @Override
            protected void beforeHookedMethod(Param p) {
                try {
                    if (!climate(p.args[0], p.args[1]) || !VolumeKeys.carPlayInFront(app.context)) return;
                    p.setResult(null);
                    if (logged++ < 8) mod.log("CLIMATE POPUP not shown over CarPlay (" + p.args[0] + ")");
                } catch (Throwable t) {
                    // the car shows its pop-up as always
                    if (logged++ < 8) mod.log("CLIMATE POPUP left to the car: " + t);
                }
            }
        };
        int hooked = 0;
        try { Hooks.findAndHookMethod("android.app.NotificationManager", app.classLoader, "notify", String.class, int.class, Notification.class, hook); hooked++; }
        catch (Throwable t) { mod.log("CLIMATE POPUP notify unavailable: " + t); }
        try { Hooks.findAndHookMethod("android.app.NotificationManager", app.classLoader, "notifyAsUser", String.class, int.class, Notification.class, UserHandle.class, hook); hooked++; }
        catch (Throwable t) { mod.log("CLIMATE POPUP notifyAsUser unavailable: " + t); }
        mod.log("CLIMATE POPUP watching " + hooked + " of 2 calls in " + app.packageName);
    }
}
