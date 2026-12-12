package ioniq6.cpclimate;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** A short-lived handoff from DiPO's live panel feedback to the stock UI filters. */
final class ProjectionFeedback {
    static final String VOLUME = "cpc-volume-ready", CLIMATE = "cpc-climate-ready";
    static final long MAX_AGE_MS = 1500;

    static boolean ready(long now, long sample) { return sample > 0 && now >= sample && now - sample < MAX_AGE_MS; }

    static boolean current(File file, long now) {
        if (file == null) return false;
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            return ready(now, in.readLong());
        } catch (IOException unavailable) { return false; }
    }

    static void publish(File file, long now) throws IOException {
        File staging = new File(file.getParentFile(), file.getName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(staging))) { out.writeLong(now); }
        if (!staging.renameTo(file)) throw new IOException("projection feedback update failed");
    }
}
