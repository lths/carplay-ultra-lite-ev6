package ioniq6.cpclimate;

import hmgapi.hook.ModContext;
import java.io.*;
import java.net.*;
import java.util.*;

/** Optional Universal 1.1.6 bridge. Only the standalone package owns the USB reply. */
final class CarPlayStart {
    private static final int USB = 1, DECLARE = 2, OWNED = -21;
    private static native int nativeArmStart(int mode, byte[] frame);
    private static native int nativeStartStatus(int field);

    static boolean requested(ModContext m) {
        return m.enabled() && m.settingBoolean("carplay_start_session", false)
                && m.settingBoolean("wired_carplay", false) && m.settingBoolean("carplay_ultra", true)
                && ThemeNative.standalone(m) && new File(m.dir, "wired-session").isFile();
    }

    static List<String> addresses(Enumeration<InetAddress> entries) {
        List<String> result = new ArrayList<>();
        String ipv4 = null;
        while (entries.hasMoreElements()) {
            InetAddress address = entries.nextElement();
            if (address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isMulticastAddress()) continue;
            String host = address.getHostAddress();
            int scope = host.indexOf('%');
            if (address instanceof Inet6Address && address.isLinkLocalAddress()) {
                if (result.size() < 4) result.add(scope < 0 ? host : host.substring(0, scope));
            } else if (address instanceof Inet4Address) ipv4 = host;
        }
        if (result.isEmpty() && ipv4 != null) result.add(ipv4);
        return result;
    }

    private static List<String> network(String name) {
        try {
            NetworkInterface net = NetworkInterface.getByName(name);
            if (net != null && net.isUp()) return addresses(net.getInetAddresses());
        } catch (SocketException | RuntimeException ignored) { }
        return Collections.emptyList();
    }

    private static List<String> usb() {
        for (int i = 0; i < 4; i++) {
            List<String> list = network("ncm" + i);
            if (!list.isEmpty()) return list;
        }
        return Collections.emptyList();
    }

    // Link availability alone is not proof of which transport the phone selected.
    static boolean usbAvailable() { return !usb().isEmpty(); }

    static String links() {
        return "usbReady=" + !usb().isEmpty() + " wlanReady=" + !network("wlan0").isEmpty();
    }

    static String[] identity(File file) {
        if (!file.isFile() || file.length() > 384) return null;
        String device = null, pi = null, source = "950.7.1";
        try (BufferedReader in = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = in.readLine()) != null) {
                int split = line.indexOf('=');
                if (split < 0) continue;
                String value = line.substring(split + 1).trim();
                if (!value.matches("[!-~]{1,96}")) return null;
                if (line.startsWith("pi=")) pi = value;
                if (line.startsWith("deviceID=")) device = value;
                if (line.startsWith("sourceVersion=")) source = value;
            }
        } catch (IOException | SecurityException unavailable) { return null; }
        return device == null || pi == null ? null : new String[]{device, pi, source};
    }

    private static byte[] parameter(int tag, byte[] value) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeShort(value.length + 4);
        out.writeShort(tag);
        out.write(value);
        return bytes.toByteArray();
    }

    private static byte[] number(int value) {
        return new byte[]{(byte)(value >>> 24), (byte)(value >>> 16), (byte)(value >>> 8), (byte)value};
    }

    private static byte[] string(String value) throws IOException {
        return (value + '\0').getBytes("UTF-8");
    }

    static byte[] frame(List<String> hosts, String[] identity) throws IOException {
        if (identity == null || hosts.isEmpty()) return null;
        ByteArrayOutputStream ips = new ByteArrayOutputStream(), theme = new ByteArrayOutputStream();
        for (String host : hosts) ips.write(string(host));
        theme.write(parameter(0, string(SharedTheme.ASSET_ID)));
        theme.write(parameter(1, number((int)SharedTheme.ASSET_VERSION)));
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(parameter(0, parameter(0, ips.toByteArray())));
        body.write(parameter(2, number(7000)));
        for (int i = 0; i < 3; i++) body.write(parameter(3 + i, string(identity[i])));
        body.write(parameter(6, string(SharedTheme.SDK_VERSION)));
        body.write(parameter(7, theme.toByteArray()));
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        result.write('@');
        result.write('@');
        int length = body.size() + 6;
        result.write(length >>> 8);
        result.write(length);
        result.write(0x43);
        result.write(0x01);
        body.writeTo(result);
        return result.toByteArray();
    }

    static String result(int code) {
        switch (code) {
            case 0: return "ok";
            case -2: return "packet creation failed";
            case -3: return "allocation failed";
            case -4: return "no matching transport";
            case -10: return "library unavailable";
            case -12: return "start request refused";
            case -15: return "lock unavailable";
            case -18: return "missing iAP2 symbol";
            case -19: return "registration unavailable";
            case -20: return "unsupported iAP2 layout";
            case OWNED: return "another provider active";
            default: return "unknown";
        }
    }

    static String status(int available, int sent, int offer, int selected, int code) {
        String offered = offer == 3 ? "USB+wireless" : offer == 1 ? "USB" : offer == 2 ? "wireless" : "unknown";
        String transport = selected == 1 ? "USB" : selected == 2 ? "wireless" : "none";
        return "VEH USB session offers=" + available + " sent=" + sent + " offered=" + offered
                + " transport=" + transport + " rc=" + code + " reason=" + result(code);
    }

    interface Bridge { int arm(int mode, byte[] frame); }

    static final class Provider {
        private final Bridge bridge;
        private final VsChannel.Log log;
        private boolean declared;
        private byte[] active;
        private int failures;

        Provider(Bridge bridge, VsChannel.Log log) {
            this.bridge = bridge;
            this.log = log;
        }

        private boolean failed(int code) {
            if (code == OWNED) {
                active = null; // never clear another provider's slot
                log.log("VEH USB session yielded to existing provider");
                return false;
            }
            failures++;
            if (failures == 1 || failures >= 10) {
                log.log("VEH USB session " + (declared ? "arm" : "declare")
                        + (failures >= 10 ? " retries exhausted" : " failed")
                        + " attempts=" + failures + " code=" + code + " reason=" + result(code));
            }
            return failures < 10;
        }

        boolean refresh(boolean allowed, List<String> hosts, String[] identity) throws IOException {
            if (!allowed) {
                clear();
                return false;
            }
            if (!declared) {
                if (identity == null) return true;
                int result = bridge.arm(DECLARE, null);
                if (result != 0) return failed(result);
                declared = true;
                failures = 0;
                log.log("VEH USB session declared 0x4300/0x4301");
            }
            byte[] next = frame(hosts, identity);
            if (Arrays.equals(active, next)) return true;
            if (!clear()) return false;
            if (next == null) return true;
            int result = bridge.arm(USB, next);
            if (result != 0) return failed(result);
            active = next;
            failures = 0;
            log.log("VEH USB session armed 0x4301");
            return true;
        }

        boolean clear() {
            if (active == null) return true;
            int code = bridge.arm(USB, null);
            if (code == 0 || code == OWNED) active = null;
            log.log("VEH USB session clear code=" + code + " reason=" + result(code));
            return code == 0;
        }
    }

    static void monitor(ModContext m) throws Exception {
        File file = new File("/data/data/com.daudio.app.dipo/files/cpc-airplay");
        Provider provider = new Provider(CarPlayStart::nativeArmStart, m::log);
        String previous = null, readiness = null;
        try {
            while (requested(m)) {
                List<String> hosts = usb();
                String[] id = identity(file);
                boolean allowed = ThemeNative.conflict(m, false) == null;
                String state = !allowed ? "unavailable or competing provider" : id == null ? "waiting for identity"
                        : hosts.isEmpty() ? "waiting for USB" : "identity and USB ready";
                if (!state.equals(readiness)) {
                    m.log("VEH USB session " + state);
                    readiness = state;
                }
                if (!provider.refresh(allowed, hosts, id)) break;
                if (provider.declared) {
                    String now = status(nativeStartStatus(0), nativeStartStatus(1), nativeStartStatus(5),
                            nativeStartStatus(4), nativeStartStatus(2));
                    if (!now.equals(previous)) {
                        m.log(now);
                        previous = now;
                    }
                }
                Thread.sleep(1000);
            }
        } finally {
            if (!provider.clear()) m.log("VEH USB session clear failed, restart required");
        }
    }
}
