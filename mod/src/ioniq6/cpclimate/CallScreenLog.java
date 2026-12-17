package ioniq6.cpclimate;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Private Bluetooth app history. Keep only screen decisions and state changes across reboots. */
final class CallScreenLog {
    static final int LIMIT = 16 * 1024;
    static final String NAME = "cpc-call-screen.log";
    private final File directory;
    private final ThreadPoolExecutor writer = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(32), new ThreadPoolExecutor.DiscardPolicy());

    CallScreenLog(File directory) {
        this.directory = directory;
        writer.allowCoreThreadTimeOut(true);
    }

    // Only fixed messages and numeric/boolean state from CarPlayCallPopup. Never pass intent data.
    void record(String message) {
        if (directory == null) return;
        long time = System.currentTimeMillis();
        try {
            writer.execute(() -> {
                try { append(directory, time, message); }
                catch (IOException | RuntimeException ignored) { /* Logging must not affect call handling. */ }
            });
        } catch (RuntimeException ignored) {}
    }

    static void append(File directory, long time, String message) throws IOException {
        String date = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSSZ", Locale.US).format(new Date(time));
        byte[] data = (date + " " + message + "\n").getBytes("UTF-8");
        if (data.length > LIMIT) return;
        File file = new File(directory, NAME);
        if (file.length() + data.length > LIMIT && !file.renameTo(new File(directory, NAME + ".1"))) return;
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write(data);
        }
    }
}
