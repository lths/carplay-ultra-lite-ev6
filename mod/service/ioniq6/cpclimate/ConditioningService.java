package ioniq6.cpclimate;

import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import hmgapi.client.HmgApi;

import java.io.DataOutputStream;
import java.io.IOException;

/** HMG-API authorizes vehicle commands for the mod's service, independently of DiPO. */
public final class ConditioningService {
    public static void main(String[] args) throws Exception {
        HmgApi api = HmgApi.connect().timeout(3500);
        if (!Conditioning.MOD.equals(api.mod())) throw new IOException("HMG-API did not authorize the conditioning service");
        LocalServerSocket server = new LocalServerSocket(Conditioning.SOCKET);
        try {
            while (true) {
                LocalSocket socket = server.accept();
                try { serve(api, socket); }
                catch (IOException unavailable) { /* The peer may have disconnected while waiting. */ }
                finally { socket.close(); }
            }
        } finally {
            server.close();
        }
    }

    private static void serve(final HmgApi api, LocalSocket socket) throws IOException {
        socket.setSoTimeout(500);
        Credentials peer = socket.getPeerCredentials();
        if (peer == null || !Conditioning.peer(peer.getUid(), peer.getPid(), Conditioning.DIPO_PROCESS)) return;
        int operation = socket.getInputStream().read();
        String result;
        try {
            if (!api.settings().optBoolean(Conditioning.SETTING, false)) return;
            result = Conditioning.answer(operation, action -> api.command("conditioning", action));
        } catch (IOException unavailable) {
            result = Conditioning.refusal(unavailable.getMessage());
        }
        new DataOutputStream(socket.getOutputStream()).writeUTF(result);
    }
}
