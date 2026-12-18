package ioniq6.cpclimate;

/** Recovery follows receiver errors, never a quiet or static picture. Times are elapsed milliseconds. */
final class ProjectionHealth {
    static final class Attempt {
        final long session, at, delayMs;
        Attempt(long session, long at, boolean timeout) {
            this.session = session;
            this.at = at;
            // A screen timeout already follows a prolonged stall. Give short decode glitches time to clear.
            delayMs = timeout ? 0 : 100;
        }
    }

    static final long OBSERVE_MS = 4000;
    private Attempt pending, observing;
    private long requestedAt, resetAt = -1;
    private int furtherErrors;
    private long session, lastRequest = -1;
    private final long[] attempts = new long[3];
    private int requests, errors, timeouts, failures;

    synchronized void reset(long id) {
        session = id;
        observing = null;
        pending = null;
        lastRequest = -1;
        requests = errors = timeouts = failures = 0;
    }

    synchronized Attempt event(long id, long now, int code) {
        if (session == 0 || id != session) return null;
        // Code 0 means the black-screen counter reset. It cannot establish that a frame rendered.
        if (observing != null && now >= requestedAt && now - requestedAt <= OBSERVE_MS) {
            if (code == 0 && resetAt < 0) resetAt = now;
            if (code >= 1 && code <= 4) ++furtherErrors;
        }
        if (code == 0) { pending = null; return null; }
        if (code == -1) { lastRequest = now; pending = null; return null; }
        if (code < 1 || code > 4) return null;
        boolean timeout = code == 4;
        if (timeout) timeouts++; else errors++;
        if (lastRequest >= 0 && now - lastRequest < 10000) return null;
        if (requests >= attempts.length && now - attempts[requests % attempts.length] < 60000) return null;
        // A timeout supersedes a queued decoder retry. Its old callback must never consume the new one.
        if (pending != null && (!timeout || pending.delayMs == 0)) return null;
        pending = new Attempt(id, now, timeout);
        return pending;
    }

    synchronized boolean take(Attempt attempt, long now, boolean visible) {
        if (attempt == null || pending != attempt || session != attempt.session) return false;
        pending = null;
        if (!visible || now < attempt.at || now - attempt.at > 2500) return false;
        lastRequest = now;
        observing = attempt;
        requestedAt = now;
        resetAt = -1;
        furtherErrors = 0;
        attempts[requests % attempts.length] = now;
        requests++;
        return true;
    }

    synchronized void failure(long id) {
        if (id == session) { failures++; observing = null; }
    }

    synchronized String outcome(Attempt attempt, long now) {
        if (attempt == null || observing != attempt || now - requestedAt < OBSERVE_MS) return null;
        observing = null;
        return "VIDEO decoder observation session=" + session + " windowMs=" + OBSERVE_MS
                + " counterResetMs=" + (resetAt < 0 ? "unknown" : Long.toString(resetAt - requestedAt))
                + " furtherErrors=" + furtherErrors + " picture=unverified";
    }

    synchronized String report() {
        return "session=" + session + " decoderErrors=" + errors + " timeouts=" + timeouts
                + " keyframes=" + requests + " failed=" + failures;
    }
}
