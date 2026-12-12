package android.os;

import java.util.ArrayDeque;

/** Host-only main queue. Tests control when posted work runs relative to a reconnect. */
public final class Handler {
    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();

    public Handler(Looper ignored) {}
    public boolean post(Runnable work) { return queue.offer(work); }
    public boolean postDelayed(Runnable work, long ms) { throw new AssertionError("unexpected timer"); }
    public void removeCallbacks(Runnable work) { queue.remove(work); }
    public void drain() { while (!queue.isEmpty()) queue.remove().run(); }
}
