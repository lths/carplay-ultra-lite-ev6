package ioniq6.cpclimate;

import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Optional KitKat loader hint. Keep narrow gaps unavailable just during the receiver load.
 * All reservations are private, inaccessible and non-fixed. Never replace an existing mapping. */
final class NativeRoom extends MethodHook {
    private final ModContext mod;
    private final Object os;
    private final Method reserve, release;
    private final List<long[]> held = new ArrayList<>();
    private Param loading;
    private boolean done;

    static void install(ModContext mod) {
        try {
            NativeRoom hook = new NativeRoom(mod);
            mod.hook(null, "framework.runtime.load_library", hook);
            mod.hook(null, "framework.runtime.load", hook);
        } catch (Exception | LinkageError failure) {
            mod.log("VEH loader hints unavailable: " + failure.getClass().getSimpleName());
        }
    }

    private NativeRoom(ModContext mod) throws Exception {
        this.mod = mod;
        os = Class.forName("libcore.io.Libcore").getField("os").get(null);
        Class<?> api = Class.forName("libcore.io.Os");
        reserve = api.getMethod("mmap", long.class, long.class, int.class, int.class, FileDescriptor.class, long.class);
        release = api.getMethod("munmap", long.class, long.class);
    }

    static boolean target(String name) {
        return "CarPlayAndroid".equals(name) || "CarPlayCore".equals(name)
                || name.endsWith("/libCarPlayCore.so") || name.endsWith("/libCarPlayAndroid.so");
    }

    static List<long[]> gaps(BufferedReader input) throws Exception {
        List<long[]> gaps = new ArrayList<>();
        long previous = 0, budget = 32L << 20;
        String line;
        while ((line = input.readLine()) != null) {
            if (line.endsWith("/libCarPlayCore.so")) { gaps.clear(); break; }
            if (line.endsWith("[stack]")) break;
            int dash = line.indexOf('-');
            long start = Long.parseLong(line.substring(0, dash), 16);
            long end = Long.parseLong(line.substring(dash + 1, line.indexOf(' ')), 16);
            long size = start - previous;
            if (previous > 0 && size >= 4096 && size < (16L << 20) && size <= budget
                    && gaps.size() < 64 && ((start | previous) & 4095) == 0) {
                gaps.add(new long[] {previous, size});
                budget -= size;
            }
            previous = line.endsWith("[heap]") ? 0 : end;
        }
        return gaps;
    }

    @Override protected synchronized void beforeHookedMethod(Param p) {
        if (done || loading != null || !target(String.valueOf(p.args[0]))) return;
        loading = p;
        try (BufferedReader maps = new BufferedReader(new FileReader("/proc/self/maps"))) {
            for (long[] gap : gaps(maps)) {
                long address = (Long) reserve.invoke(os, gap[0], gap[1], 0, 0x22, new FileDescriptor(), 0L);
                if (address == gap[0]) held.add(gap);
                else release.invoke(os, address, gap[1]);
            }
        } catch (Exception | LinkageError failure) {
            clear();
            mod.log("VEH loader hints skipped: " + failure.getClass().getSimpleName());
        }
    }

    @Override protected synchronized void afterHookedMethod(Param p) {
        if (loading != p) return;
        int count = held.size();
        clear();
        mod.log("VEH receiver load completed=" + (p.getThrowable() == null) + " temporary gaps=" + count);
    }

    private void clear() {
        done = true;
        loading = null;
        for (long[] gap : held) {
            try { release.invoke(os, gap[0], gap[1]); }
            catch (Exception failure) { mod.log("VEH temporary gap release failed"); }
        }
        held.clear();
    }
}
