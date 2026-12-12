package ioniq6.cpclimate;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.Charset;

final class ProcessIdentity {
    static boolean matches(int uid, int pid, int expectedUid, String process) {
        if (uid != expectedUid || pid <= 0) return false;
        try (FileInputStream in = new FileInputStream("/proc/" + pid + "/cmdline")) {
            byte[] name = new byte[128];
            for (int i = 0; i < name.length; i++) {
                int b = in.read();
                if (b <= 0) return process.equals(new String(name, 0, i, Charset.forName("US-ASCII")));
                name[i] = (byte) b;
            }
        } catch (IOException | SecurityException unavailable) { return false; }
        return false;
    }
}
