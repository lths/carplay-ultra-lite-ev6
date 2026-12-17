package ioniq6.cpclimate;

import hmgapi.hook.ModContext;

/** Supplies the theme to Wireless's identity serializer when the owner selects that provider. */
final class SharedTheme {
    private static final String API = "hmgapi.mods.wireless.api.CarPlayIdentification";
    static final String ASSET_ID = "44C9FA31EC";
    static final long ASSET_VERSION = 985;
    static final String SDK_VERSION = "19.0";
    private volatile boolean registered;

    boolean registered() { return registered; }

    synchronized void apply(ModContext mod, boolean enabled) {
        boolean want = enabled && mod.settingBoolean("carplay_ultra", true)
                && ThemeNative.shared(mod);
        if (want) {
            String reason = ThemeNative.conflict(mod, true);
            if (reason != null) {
                mod.log("VEH shared theme withheld: " + reason);
                want = false;
            }
        }
        if (want == registered) return;
        try {
            Object provider = mod.use("wireless-carplay-aa", "carplay-identification");
            if (provider == null) throw new IllegalStateException("Wireless identity service unavailable");
            update(provider, mod.id, want);
            registered = want;
            mod.log("VEH shared CarPlay theme " + (want ? "registered" : "withdrawn"));
        } catch (Exception | LinkageError failure) {
            mod.error("Shared CarPlay theme could not be " + (want ? "registered" : "withdrawn"), failure);
        }
    }

    static void update(Object provider, String modId, boolean register) throws ReflectiveOperationException {
        // The provider owns these types. Older Wireless versions can still run the legacy theme path.
        ClassLoader loader = provider.getClass().getClassLoader();
        Class<?> api = Class.forName(API, false, loader);
        if (register) {
            Class<?> theme = Class.forName(API + "$ThemeIdentity", false, loader);
            Object asset = theme.getConstructor(String.class, long.class, String.class).newInstance(ASSET_ID, ASSET_VERSION, SDK_VERSION);
            api.getMethod("registerTheme", String.class, theme).invoke(provider, modId, asset);
        } else {
            api.getMethod("removeTheme", String.class).invoke(provider, modId);
        }
    }
}
