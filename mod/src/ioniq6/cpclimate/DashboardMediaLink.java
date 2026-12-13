package ioniq6.cpclimate;

import android.content.Context;
import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.util.Log;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Narrow, authenticated local link between the dashboard APK and the DiPO process. */
final class DashboardMediaLink {
    private static final String SOCKET = "cp-climate.dashboard-media";
    private static final String DASHBOARD = "ioniq6.cpclimate.dashboard";
    private static final int TIMEOUT_MS = 500;

    static void start(Context context, DashboardMediaProtocol.Receiver receiver, SnapshotSource source) {
        Context application = context.getApplicationContext();
        final Context app = application == null ? context : application;
        Thread server = new Thread(() -> {
            try {
                LocalServerSocket listener = new LocalServerSocket(SOCKET);
                try {
                    while (!Thread.currentThread().isInterrupted()) {
                        LocalSocket connection = listener.accept();
                        try (LocalSocket socket = connection) {
                            if (peer(app, socket, DASHBOARD)) answer(socket, receiver, source);
                        } catch (IOException rejected) { /* Closed, incomplete or timed-out request. */ }
                    }
                } finally {
                    listener.close();
                }
            } catch (IOException unavailable) {
                Log.w("CpClimateMedia", "Could not start the dashboard media link", unavailable);
            }
        }, "cp-climate-dashboard-media");
        server.setDaemon(true);
        server.start();
    }

    private static boolean peer(Context context, LocalSocket socket, String packageName) throws IOException {
        Credentials remote = socket.getPeerCredentials();
        if (remote == null) return false;
        try {
            int uid = context.getPackageManager().getApplicationInfo(packageName, 0).uid;
            return ProcessIdentity.matches(remote.getUid(), remote.getPid(), uid, packageName);
        } catch (android.content.pm.PackageManager.NameNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    interface SnapshotSource { EvData read(); }

    private static void answer(LocalSocket socket, DashboardMediaProtocol.Receiver receiver, SnapshotSource source) throws IOException {
        socket.setSoTimeout(TIMEOUT_MS);
        DataInputStream input = new DataInputStream(socket.getInputStream());
        if (input.readInt() != DashboardMediaProtocol.MAGIC) return;
        int code = input.readInt();
        long session = input.readLong();
        DataOutputStream output = new DataOutputStream(socket.getOutputStream());
        if (code == EvData.REQUEST && session == 0) {
            EvData data = source.read();
            (data == null ? new EvData(-1) : data).write(output);
        } else if (code == DashboardMediaProtocol.STATUS && session == 0) {
            receiver.status().write(output);
        } else {
            DashboardMediaProtocol.Action action = DashboardMediaProtocol.Action.fromCode(code);
            output.writeInt(DashboardMediaProtocol.MAGIC);
            output.writeBoolean(session != 0 && action != null && receiver.press(session, action));
        }
    }

    private static LocalSocket request(Context context, int code, long session) throws IOException {
        LocalSocket socket = new LocalSocket();
        try {
            socket.connect(new LocalSocketAddress(SOCKET, LocalSocketAddress.Namespace.ABSTRACT));
            socket.setSoTimeout(TIMEOUT_MS);
            if (!peer(context, socket, Conditioning.DIPO_PROCESS)) throw new IOException("Unexpected media service");
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            output.writeInt(DashboardMediaProtocol.MAGIC);
            output.writeInt(code);
            output.writeLong(session);
            return socket;
        } catch (IOException | RuntimeException failure) {
            try { socket.close(); } catch (IOException ignored) { }
            throw failure;
        }
    }

    static EvData snapshot(Context context) {
        try (LocalSocket socket = request(context, EvData.REQUEST, 0)) {
            EvData data = EvData.read(new DataInputStream(socket.getInputStream()));
            return data.fresh(android.os.SystemClock.elapsedRealtime()) ? data : null;
        } catch (IOException | RuntimeException unavailable) { return null; }
    }

    static DashboardMediaProtocol.State status(Context context) throws IOException {
        try (LocalSocket socket = request(context, DashboardMediaProtocol.STATUS, 0)) {
            return DashboardMediaProtocol.readState(new DataInputStream(socket.getInputStream()));
        }
    }

    static boolean press(Context context, long session, DashboardMediaProtocol.Action action) throws IOException {
        try (LocalSocket socket = request(context, action.code, session)) {
            DataInputStream input = new DataInputStream(socket.getInputStream());
            return input.readInt() == DashboardMediaProtocol.MAGIC && input.readBoolean();
        }
    }
}
