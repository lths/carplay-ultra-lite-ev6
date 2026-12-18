package ioniq6.cpclimate;

import java.io.*;
import java.util.*;
import java.nio.file.Files;

public final class ParityTest {
    interface Body {
        void onRemoteTeleHeatingStatusChanged(int wheel, int rear);
        void onDigitalKeyDataChanged(byte[] data);
        void onModemInfoChanged(byte[] data);
        void other(float value);
    }
    static class Stub {
        static final int TRANSACTION_onRemoteTeleHeatingStatusChanged = 31;
        static final int TRANSACTION_onDigitalKeyDataChanged = 13;
        static final int TRANSACTION_onModemInfoChanged = 2;
        static final int TRANSACTION_other = 7;
    }
    interface Unknown { void onRemoteTeleHeatingStatusChanged(int a, int b); void unknown(byte[] bytes); }
    static class Extra {
        static final int TRANSACTION_onRemoteTeleHeatingStatusChanged = 8;
        static final int TRANSACTION_unknown = 2;
    }
    interface Temperature {
        void onTemperatureInformation(float a,int b,float c,int d,float e,int f,float g,int h,
                float i,int j,float k,int l,float m,int n,float o,int p);
    }
    interface Short { void onTemperatureInformation(float a); }
    static class TempStub { static final int TRANSACTION_onTemperatureInformation = 27; }

    static void verify(String name, boolean success) {
        if (!success) throw new AssertionError(name);
        System.out.println("ok " + name);
    }

    public static void main(String[] args) throws Exception {
        guardTests(args[0]);
        usbTests(args[0]);
        parity(args);
    }

    private static void guardTests(String root) throws Exception {
        File dir = Files.createTempDirectory(new File(root).toPath(), "guard").toFile();
        VsChannel.Log quiet = ignored -> {};
        File guard = new File(dir, "guard");
        String old = "1.3.3-ev6.22", version = CpClimate.VERSION;
        long now = 2000000;
        verify("guard records both starts and protects the third", StartupGuard.record(guard, old, now, quiet) == 1
                && StartupGuard.record(guard, old, now, quiet) == 2 && StartupGuard.record(guard, old, now, quiet) == 0);
        verify("upgrade begins its own protected window", StartupGuard.record(guard, version, now, quiet) == 1
                && StartupGuard.record(guard, version, now, quiet) == 2 && StartupGuard.record(guard, version, now, quiet) == 0
                && StartupGuard.record(guard, version, now + StartupGuard.WINDOW, quiet) == 1);
        for (String header : new String[]{"", "version=?\n"}) {
            Files.write(guard.toPath(), (header + now + "\n" + now + "\n").getBytes("US-ASCII"));
            verify("legacy or unknown versions retain starts", StartupGuard.record(guard, version, now, quiet) == 0);
        }
        byte[] previous = Files.readAllBytes(guard.toPath());
        verify("failed write preserves original history", new File(dir, "guard.tmp").mkdir()
                && StartupGuard.record(guard, version, now + StartupGuard.WINDOW, quiet) == -1
                && Arrays.equals(previous, Files.readAllBytes(guard.toPath())));
        verify("unknown firmware stays unsupported", CarApi.receiverProfile("ef49c09b7ab5eb72298f9973443b66b3").contains("unverified")
                && CarApi.receiverProfile(null).equals("unknown"));
        verify("initialize negotiation", Negotiation.reset(dir, quiet));
        try (FileOutputStream stale = new FileOutputStream(new File(dir, Negotiation.NAME))) {
            verify("reset negotiation", Negotiation.reset(dir, quiet));
            stale.write('3');
            verify("old descriptor cannot overwrite discovery", "discovery".equals(Negotiation.describe(dir)));
        }
    }

    private static void usbTests(String root) throws Exception {
        verify("infer actual transport from the channel interface", "USB".equals(VsChannel.transport("ncm1"))
                && "wireless".equals(VsChannel.transport("wlan0")) && "unknown".equals(VsChannel.transport("eth0")));
        java.net.InetAddress v4 = java.net.InetAddress.getByName("192.0.2.2");
        java.net.InetAddress v6 = java.net.InetAddress.getByName("fe80::2%2");
        List<String> ipv4 = CarPlayStart.addresses(Collections.enumeration(Arrays.asList(v4)));
        List<String> ipv6 = CarPlayStart.addresses(Collections.enumeration(Arrays.asList(v4, v6)));
        verify("prefer link local USB IPv6 without scope", ipv6.size() == 1 && ipv6.get(0).startsWith("fe80:")
                && !ipv6.get(0).contains("%") && ipv4.equals(Arrays.asList("192.0.2.2")));
        File file = new File(root, "test-airplay");
        Files.write(file.toPath(), "pi=test-pi\n".getBytes("UTF-8"));
        verify("incomplete receiver identity waits", CarPlayStart.identity(file) == null);
        Files.write(file.toPath(), "pi=test-pi\ndeviceID=device\n".getBytes("UTF-8"));
        String[] id = CarPlayStart.identity(file);
        byte[] frame = CarPlayStart.frame(ipv4, id);
        StringBuilder hex = new StringBuilder();
        for (byte b : frame) hex.append(String.format("%02x", b & 255));
        verify("USB 0x4301 frame matches the themed fixture", hex.toString().equals(
                "40400067430100120000000e00003139322e302e322e32000008000200001b58000b000364657669636500000c0004746573"
                + "742d706900000c00053935302e372e31000009000631392e3000001b0007000f0000343443394641333145430000080001000003d9"));
        List<String> calls = new ArrayList<>(), logs = new ArrayList<>();
        CarPlayStart.Provider p = new CarPlayStart.Provider((mode, bytes) -> {
            calls.add(mode + (bytes == null ? "-" : "+"));
            return 0;
        }, logs::add);
        verify("no other provider and a known identity required", p.refresh(true, ipv4, null)
                && !p.refresh(false, ipv4, id) && calls.isEmpty());
        verify("declare once and arm USB only", p.refresh(true, Collections.emptyList(), id)
                && p.refresh(true, ipv4, id) && p.refresh(true, ipv4, id)
                && calls.equals(Arrays.asList("2-", "1+")));
        verify("replace changed USB address, clear, reconnect and yield", p.refresh(true, ipv6, id)
                && p.refresh(true, Collections.emptyList(), id) && p.refresh(true, ipv4, id)
                && !p.refresh(false, ipv4, id)
                && calls.equals(Arrays.asList("2-", "1+", "1-", "1+", "1-", "1+", "1-")));
        verify("session logs omit identity and addresses", !logs.toString().contains("test-pi")
                && !logs.toString().contains("192.0.") && !logs.toString().contains("fe80"));
        String declined = CarPlayStart.status(3, 1, 3, 1, -12);
        verify("redacted USB offer, selection and reason", declined.contains("offered=USB+wireless")
                && declined.contains("transport=USB") && declined.contains("start request refused")
                && CarPlayStart.status(0, 0, -1, 0, -4).contains("no matching transport"));
        CarPlayStart.Provider retry = new CarPlayStart.Provider((mode, bytes) -> -10, logs::add);
        for (int i = 0; i < 9; i++) if (!retry.refresh(true, ipv4, id)) throw new AssertionError("early exit");
        verify("USB retry budget and last failure", !retry.refresh(true, ipv4, id)
                && logs.get(logs.size()-1).contains("retries exhausted attempts=10 code=-10 reason=library unavailable"));
        calls.clear();
        CarPlayStart.Provider occupied = new CarPlayStart.Provider((mode, bytes) -> {
            calls.add(String.valueOf(mode));
            return -21;
        }, logs::add);
        verify("owned slot ends experiment without clearing a peer", !occupied.refresh(true, ipv4, id)
                && occupied.clear() && calls.equals(Arrays.asList("2")));
    }

    private static void parity(String[] args) throws Exception {
        ListenerLayout body = ListenerLayout.inspect(Body.class, Stub.class, true);
        verify("resolved reordered BCM callbacks", body.heating == 31 && body.digitalKey == 13 && body.modem == 2 && body.last == 31);
        verify("unknown array reply blocks registration", ListenerLayout.inspect(Unknown.class, Extra.class, true) == null);
        verify("temperature callback matches entire descriptor", ListenerLayout.inspect(Temperature.class, TempStub.class, false).temperatures == 27
                && ListenerLayout.inspect(Short.class, TempStub.class, false) == null);
        String routing = "egmp-carplay-ev-routing", wireless = "wireless-carplay-aa";
        verify("legacy and shared routing differ", ThemeNative.conflictsWith(routing, "0.4.3-ioniq6.15", true, true)
                && !ThemeNative.conflictsWith(routing, "0.5.2", true, true)
                && ThemeNative.conflictsWith(routing, "", true, true));
        verify("native yields to enabled providers", ThemeNative.conflictsWith(wireless, "2.2.0", false, false)
                && ThemeNative.conflictsWith(routing, "0.5.2", true, false)
                && !ThemeNative.conflictsWith("other", "1.0.0", true, false));
        verify("shared identity setting", !ThemeNative.conflictsWith(wireless, "2.2.0", true, true)
                && ThemeNative.conflictsWith(wireless, "2.2.0", false, true));
        verify("only receiver libraries", NativeRoom.target("CarPlayAndroid") && NativeRoom.target("/system/lib/libCarPlayCore.so")
                && !NativeRoom.target("other"));
        String maps = "1000-2000 r-xp /system/lib/libc.so\n4000-5000 rw-p [heap]\n8000-9000 r-xp file\n";
        List<long[]> gaps = NativeRoom.gaps(new BufferedReader(new StringReader(maps)));
        verify("bounded placement excludes heap", gaps.size() == 1 && gaps.get(0)[0] == 8192 && gaps.get(0)[1] == 8192);
        verify("skip loaded receiver", NativeRoom.gaps(new BufferedReader(new StringReader(maps
                + "a000-b000 r-xp /system/lib/libCarPlayCore.so\n"))).isEmpty());
        File dir = new File(args[0], "flags");
        dir.mkdir();
        for (String name : new String[]{"cpc-ddp", "cpc-zoom", "cpc-climate-memory", "cpc-feat", "cpc-alt-other"})
            Files.write(new File(dir, name).toPath(), new byte[]{1});
        CpClimate.clearExperiments(dir, message -> {});
        verify("only retired flags removed", dir.list().length == 3 && !new File(dir, "cpc-ddp").exists()
                && !new File(dir, "cpc-zoom").exists());
        verify("USM indicator feedback", VehicleDescription.wheelIndicator(1,0) == 1 && VehicleDescription.wheelIndicator(0,1) == 1
                && VehicleDescription.wheelIndicator(0,0) == 0 && VehicleDescription.wheelIndicator(-1,0) == -1
                && VehicleDescription.wheelIndicator(0,3) == -1);
        verify("three makes", VehicleModel.detect("NEEV23.USA").make.equals("Hyundai")
                && VehicleModel.detect("JW.EUR").model.equals("GV60") && VehicleModel.detect("CVEV.USA").model.equals("EV6")
                && VehicleModel.detect("OTHER").model.equals("Vehicle"));
        new VehicleDescription.Trim(3,0,true,true).publish();
        VehicleDescription.Trim later = new VehicleDescription.Trim(1,2,false,false);
        verify("restore layout after failed update", !later.replace(() -> false) && VehicleDescription.frontMask == 3
                && VehicleDescription.wheelHeat && VehicleDescription.rearMask == 0);
        verify("promote idle layout", later.replace(() -> true) && !later.changed());
    }
}
