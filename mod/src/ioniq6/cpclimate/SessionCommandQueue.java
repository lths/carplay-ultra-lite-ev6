package ioniq6.cpclimate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;

/** Keeps whole writes in order and drops work whose originating phone session has ended. */
final class SessionCommandQueue<T> {
    static final class Batch<T> {
        final VehicleState owner;
        final List<T> commands;
        final long queuedAt = System.nanoTime();

        Batch(VehicleState owner, List<T> commands) {
            this.owner = owner;
            this.commands = Collections.unmodifiableList(new ArrayList<T>(commands));
        }

        boolean fresh() { return System.nanoTime() - queuedAt < 5000000000L; }
    }

    private final ArrayBlockingQueue<Batch<T>> pending = new ArrayBlockingQueue<Batch<T>>(32);
    private final VehicleState[] state;

    SessionCommandQueue(VehicleState[] state) { this.state = state; }

    boolean offer(VehicleState owner, List<T> commands) {
        if (commands.size() > 32 || commands.isEmpty()) return false;
        synchronized (state) {
            if (!VsChannel.owns(state, owner)) return false;
            for (Batch<T> batch : pending) if (batch.owner != owner) pending.remove(batch);
            return pending.offer(new Batch<T>(owner, commands));
        }
    }

    Batch<T> take() throws InterruptedException { return pending.take(); }
}
