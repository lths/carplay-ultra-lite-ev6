package ioniq6.cpclimate;

/** Both readings must be fresh, in the current session, and from a completed sample. */
final class ParkedState {
    static final long FRESH_MS = 1500;
    private long owner, sampledAt = -1;
    private boolean stopped;

    synchronized void sample(long session, int park, float speed, long startedAt) {
        owner = session;
        sampledAt = startedAt;
        stopped = park == 1 && speed == 0.0f;
    }

    synchronized boolean allowed(long session, long now) {
        return stopped && session != 0 && session == owner && sampledAt >= 0
                && now >= sampledAt && now - sampledAt <= FRESH_MS;
    }
}
