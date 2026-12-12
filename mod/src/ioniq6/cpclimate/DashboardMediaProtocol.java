package ioniq6.cpclimate;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

final class DashboardMediaProtocol {
    static final int MAGIC = 0x43504d31;
    static final int STATUS = 0;
    static final State OFF = new State(0, 0);

    interface Receiver {
        State status();
        boolean press(long session, Action action);
    }

    enum Action {
        PREVIOUS(1, "previousItem", "ScanPreviousTrack"),
        PLAY(2, "play", "Play"),
        PAUSE(3, "pause", "Pause"),
        NEXT(4, "nextItem", "ScanNextTrack");

        static final int ALL = 0xf;
        final int code;
        final String control, consumer;

        Action(int code, String control, String consumer) {
            this.code = code;
            this.control = control;
            this.consumer = consumer;
        }

        int bit() { return 1 << (code - 1); }

        static Action fromCode(int code) {
            for (Action action : values()) if (action.code == code) return action;
            return null;
        }
    }

    static final class State {
        final long session;
        final int enabled;

        State(long session, int enabled) {
            this.session = session;
            this.enabled = enabled;
        }

        boolean has(Action action) { return session != 0 && (enabled & action.bit()) != 0; }

        void write(DataOutputStream output) throws IOException {
            output.writeInt(MAGIC);
            output.writeLong(session);
            output.writeInt(enabled);
        }
    }

    static State readState(DataInputStream input) throws IOException {
        if (input.readInt() != MAGIC) throw new IOException("Unknown media protocol");
        long session = input.readLong();
        int enabled = input.readInt();
        if ((enabled & ~Action.ALL) != 0 || (session == 0 && enabled != 0)) throw new IOException("Invalid media state");
        return new State(session, enabled);
    }
}
