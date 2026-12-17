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
