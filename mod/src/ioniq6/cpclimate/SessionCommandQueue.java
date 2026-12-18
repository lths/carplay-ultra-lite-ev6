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

        boolean valid(VehicleState[] state) {
            return VsChannel.live(state, owner) && inTime(System.nanoTime());
        }
        boolean inTime(long now) { return fresh(queuedAt, now); }
    }

    static boolean fresh(long queuedAt, long now) {
        long age = now - queuedAt;
        return age >= 0 && age < 5000000000L;
    }

    private final ArrayBlockingQueue<Batch<T>> pending = new ArrayBlockingQueue<Batch<T>>(32);
    private final VehicleState[] state;

    SessionCommandQueue(VehicleState[] state) { this.state = state; }

    boolean offer(VehicleState owner, List<T> commands) {
        if (commands.size() > 32 || commands.isEmpty()) return false;
        synchronized (state) {
            if (!VsChannel.live(state, owner)) return false;
            for (Batch<T> batch : pending) if (batch.owner != owner) pending.remove(batch);
            return pending.offer(new Batch<T>(owner, commands));
        }
    }

    Batch<T> take() throws InterruptedException { return pending.take(); }
}
