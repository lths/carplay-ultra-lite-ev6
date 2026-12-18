package ioniq6.cpclimate;

import android.net.Credentials;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import java.io.DataInputStream;
import java.io.IOException;

final class ConditioningClient {
    private ConditioningClient() { }

    static String request(int operation) { return request(operation, () -> operation == Conditioning.STATUS); }

    static String request(int operation, ChargePort.Active active) {
        LocalSocket socket = new LocalSocket();
        try {
            socket.connect(new LocalSocketAddress(Conditioning.SOCKET, LocalSocketAddress.Namespace.ABSTRACT));
            socket.setSoTimeout(operation == Conditioning.STATUS ? 1500 : 8000);
            Credentials peer = socket.getPeerCredentials();
            if (peer == null || !Conditioning.peer(peer.getUid(), peer.getPid(), Conditioning.SOCKET)) return Conditioning.UNAVAILABLE;
            if (!active.current()) return Conditioning.UNAVAILABLE;
            socket.getOutputStream().write(operation);
            return new DataInputStream(socket.getInputStream()).readUTF();
        } catch (IOException unavailable) {
            return Conditioning.UNAVAILABLE;
        } finally {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }
}
