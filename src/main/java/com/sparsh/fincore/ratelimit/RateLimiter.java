package com.sparsh.fincore.ratelimit;

/**
 * "May this client make another request right now?" The one contract the filters depend on, so the algorithm and
 * where the counters live can change without touching them: a token bucket in memory today, a shared store such as
 * Redis tomorrow (a new class, one new setting, no filter edited). Decision 0033.
 * <p>
 * An implementation must make "check the allowance and use one" a single atomic step: two requests arriving at the
 * same instant must never both be told "yes" to the last request.
 */
public interface RateLimiter {

    /**
     * @param allowed           the request may go ahead
     * @param retryAfterSeconds when refused: whole seconds until a request would be allowed (at least 1); 0 when allowed
     * @param limit             the most requests the client can make in a burst
     * @param remaining         requests still allowed right now, after this one
     * @param resetSeconds      whole seconds until the full allowance is back
     */
    record Decision(boolean allowed, long retryAfterSeconds, int limit, int remaining, long resetSeconds) {

        /** Of two checks that both applied to one request, the one that leaves the client closer to its limit. */
        public static Decision tighter(Decision a, Decision b) {
            if (a.allowed() != b.allowed()) {
                return a.allowed() ? b : a;
            }
            return a.remaining() <= b.remaining() ? a : b;
        }
    }

    /** Counts one request for the key and says whether it is within the limit. */
    Decision tryAcquire(String key);

    /** Number of keys currently tracked (for tests and monitoring). */
    int trackedKeys();
}
