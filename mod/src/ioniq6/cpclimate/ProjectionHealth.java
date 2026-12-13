package ioniq6.cpclimate;

/** Recovery follows receiver errors, never a quiet or static picture. Times are elapsed milliseconds. */
final class ProjectionHealth {
    private long session, lastRequest = -1, pending, latestError = -1;
    private final long[] attempts = new long[3];
    private int requests, errors, timeouts, failures;

    synchronized void reset(long id) {
        session = id;
        pending = 0;
        lastRequest = latestError = -1;
        requests = errors = timeouts = failures = 0;
    }

    synchronized boolean event(long id, long now, int code) {
        if (session == 0 || id != session) return false;
        if (code == 0) { pending = 0; return false; }
        if (code == -1) { lastRequest = now; pending = 0; return false; }
        if (code < 1 || code > 4) return false;
        if (code == 4) timeouts++; else errors++;
        latestError = now;
        if (pending != 0 || (lastRequest >= 0 && now - lastRequest < 10000)) return false;
        if (requests >= attempts.length && now - attempts[requests % attempts.length] < 60000) return false;
        pending = id;
        return true;
    }

    synchronized boolean take(long id, long now, boolean visible) {
        if (pending == 0 || pending != id || session != id) return false;
        pending = 0;
        if (!visible || now < latestError || now - latestError > 2500) return false;
        lastRequest = now;
        attempts[requests % attempts.length] = now;
        requests++;
        return true;
    }

    synchronized void failure(long id) { if (id == session) failures++; }

    synchronized String report() {
        return "session=" + session + " decoderErrors=" + errors + " timeouts=" + timeouts
                + " keyframes=" + requests + " failed=" + failures;
    }
}
