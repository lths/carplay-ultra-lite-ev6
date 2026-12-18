package ioniq6.cpclimate;

import java.io.*;

/** Keep the build and its attempts in one atomically replaced record. */
final class StartupGuard {
    static final int LIMIT = 2;
    static final long WINDOW = 600000L;

    // Positive = recorded attempt, zero = lockout, negative = storage failure.
    static int record(File file, String version, long now, VsChannel.Log log) {
        File tmp = new File(file.getPath() + ".tmp");
        try {
            int recent = 0;
            String previous = null;
            StringBuilder times = new StringBuilder();
            if (file.exists()) {
                if (file.length() > 4096) throw new IOException("oversize record");
                try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
                    String line;
                    boolean first = true;
                    while ((line = reader.readLine()) != null) {
                        if (first && line.matches("version=[0-9]+\\.[0-9]+\\.[0-9]+-ev6\\.[0-9]+")) {
                            previous = line.substring(8);
                        } else {
                            // Legacy timestamp-only records and damaged headers retain recent attempts.
                            try {
                                long t = Long.parseLong(line.trim());
                                if (t <= now && t > now - WINDOW) {
                                    recent++;
                                    times.append(t).append('\n');
                                }
                            } catch (NumberFormatException badLine) {
                                previous = null;
                            }
                        }
                        first = false;
                    }
                }
            }
            if (previous != null && !previous.equals(version)) {
                log.log("VEH crash guard version changed from " + previous + " to " + version);
                recent = 0;
                times.setLength(0);
            }
            if (recent >= LIMIT) return 0;
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(("version=" + version + "\n" + times + now + "\n").getBytes("US-ASCII"));
                out.getFD().sync();
            }
            if (!tmp.renameTo(file)) throw new IOException("rename failed");
            return recent + 1;
        } catch (IOException | SecurityException failure) {
            log.log("VEH crash guard unavailable " + failure.getClass().getSimpleName());
            return -1;
        }
    }
}
