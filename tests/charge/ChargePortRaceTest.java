package ioniq6.cpclimate;

import android.os.IBinder;
import android.os.SystemClock;

/** Runs ChargePort in a separate JVM with a fake service clock and no vehicle access. */
public class ChargePortRaceTest {
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("ok " + name);
    }

    public static void main(String[] args) {
        ChargePort port = new ChargePort();
        ChargePort.Active active = () -> CarClimate.owner == 1;
        CarClimate.waitMs = ParkedState.FRESH_MS + 1;
        check("slow Park reply withheld", port.request(false, active).equals("Park reading expired") && CarClimate.writes == 0);
        CarClimate.waitMs = 10;
        for (int next : new int[] {0, 2}) {
            CarClimate.owner = 1;
            CarClimate.afterRead = next;
            port.request(false, active);
            check("disconnect or replacement during Park read " + next, CarClimate.writes == 0);
        }
        CarClimate.owner = CarClimate.afterRead = 1;
        long now = SystemClock.now;
        port.request(false, () -> SystemClock.now - now < 10);
        check("deadline checked after Park", CarClimate.writes == 0);
        CarClimate.ambiguous = true;
        check("ambiguous write", port.request(false, active).equals("Request not confirmed") && CarClimate.writes == 1);
        port.request(false, active);
        check("cooldown even on ambiguous response", CarClimate.writes == 1);
        CarClimate.ambiguous = false;
        SystemClock.now += 5000;
        check("new tap after cooldown", port.request(true, active).startsWith("Close requested") && CarClimate.writes == 2);
    }
}

class CarApi {
    static final String BCM = "mock";
    static boolean ev6Target(String product) { return true; }
    static int code(String name, String method, String signature) { return 1; }
}
class IntakeLearning { static String product() { return "mock"; } }
class CarClimate {
    static final String BCM = "mock";
    static int owner = 1, afterRead = 1, writes;
    static long waitMs;
    static boolean ambiguous;
    static IBinder service(String name) {
        return (tx, data, reply, flags) -> {
            writes++;
            if (ambiguous) throw new IllegalStateException();
            return true;
        };
    }
    static int readInt(IBinder service, String name, int tx) {
        SystemClock.now += waitMs;
        owner = afterRead;
        return 1;
    }
}
