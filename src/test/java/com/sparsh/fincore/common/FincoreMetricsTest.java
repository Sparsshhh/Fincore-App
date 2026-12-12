package com.sparsh.fincore.common;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class FincoreMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final FincoreMetrics metrics = new FincoreMetrics(registry);

    private Set<String> tagKeys(String meter) {
        return registry.find(meter).meters().stream()
                .map(m -> m.getId().getTags().stream().map(t -> t.getKey()).sorted().collect(Collectors.joining(",")))
                .collect(Collectors.toSet());
    }

    @Test
    void movementsAreCountedByTypeOutcomeAndReason() {
        metrics.movement("DEPOSIT", "completed", "none");
        metrics.movement("DEPOSIT", "completed", "none");
        metrics.movement("TRANSFER", "rejected", "INSUFFICIENT_BALANCE");
        metrics.movement("TRANSFER", "replayed", "none");

        assertThat(registry.get("fincore.movements").tags("type", "DEPOSIT", "outcome", "completed").counter().count())
                .isEqualTo(2);
        assertThat(registry.get("fincore.movements").tags("reason", "INSUFFICIENT_BALANCE").counter().count()).isEqualTo(1);
    }

    @Test
    void everyCounterOfAGivenNameHasTheSameTagKeys_whichPrometheusRequires() {
        metrics.movement("DEPOSIT", "completed", "none");
        metrics.movement("WITHDRAWAL", "rejected", "INSUFFICIENT_BALANCE");
        metrics.login("success");
        metrics.login("blocked");
        metrics.rateLimited("login");
        metrics.rateLimited("movements");

        assertThat(tagKeys("fincore.movements")).containsExactly("outcome,reason,type");
        assertThat(tagKeys("fincore.logins")).containsExactly("outcome");
        assertThat(tagKeys("fincore.ratelimit.rejected")).containsExactly("limiter");
    }

    @Test
    void noMeterHoldsAUserEmailOrAmount_soTheNumberOfSeriesStaysSmall() {
        metrics.movement("TRANSFER", "completed", "none");
        metrics.login("failed");
        metrics.rateLimited("user");

        for (Meter m : registry.getMeters()) {
            assertThat(m.getId().getTags()).allSatisfy(t -> assertThat(t.getValue()).doesNotContain("@").doesNotMatch("[0-9.]{4,}"));
        }
    }
}
