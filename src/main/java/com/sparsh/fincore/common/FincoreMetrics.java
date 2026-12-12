package com.sparsh.fincore.common;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * The business numbers an operator watches next to the standard HTTP, JVM and connection-pool metrics (decision 0033):
 * money movements by type and outcome, logins by outcome, and requests turned away by a rate limiter. One class, so the
 * names and tags are written in one place; every counter of a name always carries the same tag keys, which Prometheus
 * requires. No tag ever holds a user id, an email or an amount: those would make the number of series unbounded.
 */
@Component
public class FincoreMetrics {

    private final MeterRegistry registry;
    private final AtomicInteger mismatchedChecks = new AtomicInteger();
    private final AtomicLong lastReconciliation = new AtomicLong();

    public FincoreMetrics(MeterRegistry registry) {
        this.registry = registry;
        // Gauges, not counters: an alert needs "how many checks are failing now" and "when did the last run finish".
        registry.gauge("fincore.reconciliation.mismatched.checks", mismatchedChecks);
        registry.gauge("fincore.reconciliation.last.run.epoch.seconds", lastReconciliation);
    }

    /** outcome is clean, mismatch, skipped (another instance held the lock) or error (the run itself failed). */
    public void reconciliationRun(String outcome) {
        registry.counter("fincore.reconciliation.runs", "outcome", outcome).increment();
    }

    /** A finished run: how many of the five checks found wrong rows, and when. Zero means the books balance. */
    public void reconciliationFinished(int failingChecks, long epochSeconds) {
        mismatchedChecks.set(failingChecks);
        lastReconciliation.set(epochSeconds);
    }

    /** outcome is completed, rejected or replayed; reason is the rejection's error code, else "none". */
    public void movement(String type, String outcome, String reason) {
        registry.counter("fincore.movements", "type", type, "outcome", outcome, "reason", reason).increment();
    }

    /** outcome is success, failed (wrong credentials), locked (this attempt started a lock) or blocked (refused while locked). */
    public void login(String outcome) {
        registry.counter("fincore.logins", "outcome", outcome).increment();
    }

    /** limiter is login, register, user or movements. */
    public void rateLimited(String limiter) {
        registry.counter("fincore.ratelimit.rejected", "limiter", limiter).increment();
    }
}
