package ioniq6.cpclimate;

import hmgapi.hook.LoadedApp;
import hmgapi.hook.ModContext;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.Iterator;
import org.json.JSONObject;

/** The supplied Universal theme JNI bridge is valid only on the fc7 iAP2 build. */
final class ThemeNative {
    private static final String LIB = "libiap2session.so";
    private static native int arm(byte[] identity);

    static boolean standalone(ModContext m) {
        return new File(m.dir, "wired-only").isFile() && m.settingBoolean("theme_native", false);
    }

    static boolean shared(ModContext m) {
        return !new File(m.dir, "wired-only").isFile() && m.settingBoolean("shared_carplay_theme", false);
    }

    // Only public HMG state. A missing state file never authorizes the native bridge.
    static String conflict(ModContext m, boolean shared) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/data/hmgapi/public/state.json"))) {
            StringBuilder text = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) != -1) {
                if (text.length() + n > 1048576) return "oversize public state";
                text.append(buf, 0, n);
            }
            JSONObject root = new JSONObject(text.toString()), mods = root.getJSONObject("mods");
            JSONObject projection = root.optJSONObject("projection");
            String owner = projection == null ? "" : projection.optString("cp_identification_by", "");
            String wireless = "wireless-carplay-aa";
            if (!owner.isEmpty() && !owner.equals(m.id) && !(shared && owner.equals(wireless))) return owner;
            for (Iterator<?> keys = mods.keys(); keys.hasNext(); ) {
                String id = (String) keys.next();
                JSONObject peer = mods.getJSONObject(id);
                if (!peer.getBoolean("enabled")) continue;
                JSONObject settings = peer.optJSONObject("settings");
                boolean identity = settings == null || !settings.has("shared_identity") || settings.getBoolean("shared_identity");
                if (conflictsWith(id, peer.optString("version"), identity, shared)) return id;
            }
            return null;
        } catch (Exception unreadable) {
            // Shared registration still arbitrates through Wireless itself during early zygote startup.
            return shared ? null : "public state unavailable";
        }
    }

    static boolean conflictsWith(String id, String version, boolean identity, boolean shared) {
        if (id.equals("wireless-carplay-aa")) return !shared || !identity;
        return id.contains("ev-routing") && (!shared || !compatibleRouting(version));
    }

    private static boolean compatibleRouting(String version) {
        return version.matches("0\\.([5-9]|[1-9][0-9]+)\\..*|[1-9][0-9]*\\..*");
    }

    static void install(final ModContext m, LoadedApp app) {
        if (!m.enabled() || !m.settingBoolean("carplay_ultra", true)
                || !standalone(m)) return;
        String reason = conflict(m, false);
        if (reason != null) { m.log("VEH standalone theme withheld: " + reason); return; }
        if (!"fc7cb675b46a44bd893a1edc054c5e71".equals(ModContext.md5("/system/lib/" + LIB))) {
            m.log("VEH standalone theme withheld: unsupported iAP2 build");
            return;
        }
        if (!CarApi.EV6_CORE.equals(ModContext.md5("/system/lib/libCarPlayCore.so"))) {
            m.log("VEH standalone theme withheld: unsupported CarPlayCore");
            return;
        }
        m.nativePatch(app, LIB);
        Thread worker = new Thread(() -> {
            File file = new File(m.dir, "lib/libcpultheme.so");
            String identity = SharedTheme.ASSET_ID + ":" + SharedTheme.ASSET_VERSION + ":" + SharedTheme.SDK_VERSION;
            try {
                boolean loaded = false;
                for (int i = 0; i < 60 && m.enabled(); i++) {
                    if (file.canRead() && mapped()) {
                        if (conflict(m, false) != null) { m.log("VEH theme owner changed"); return; }
                        if (!loaded) { System.load(file.getAbsolutePath()); loaded = true; }
                        int code = arm(identity.getBytes("US-ASCII"));
                        if (code != -17) {
                            m.log("VEH standalone theme " + (code == 0 || code == 1 ? "armed"
                                    : code == -21 ? "already owned" : "unavailable code=" + code));
                            if ((code == 0 || code == 1) && CarPlayStart.requested(m))
                                CarPlayStart.monitor(m);
                            return;
                        }
                    }
                    Thread.sleep(2000);
                }
                m.log("VEH standalone theme timed out or disabled");
            } catch (Exception | LinkageError failure) {
                m.error("Standalone CarPlay theme unavailable", failure);
            }
        }, "cp-theme");
        worker.setDaemon(true);
        worker.start();
    }

    private static boolean mapped() throws Exception {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/maps"))) {
            String line;
            while ((line = reader.readLine()) != null) if (line.endsWith("/" + LIB)) return true;
            return false;
        }
    }
}
