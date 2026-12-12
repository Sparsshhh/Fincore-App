package com.sparsh.fincore.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class ClockConfigTest {

    /** A fixed nanosecond-precision base clock stands in for a Linux JVM, so this proves it on any host. */
    @Test
    void truncatesToMicroseconds_likeTheDatetime6Columns() {
        Clock nanoPrecise = Clock.fixed(Instant.parse("2026-01-01T00:00:00.123456789Z"), ZoneOffset.UTC);

        Instant ticked = ClockConfig.microsecondTick(nanoPrecise).instant();

        assertThat(ticked).isEqualTo(Instant.parse("2026-01-01T00:00:00.123456Z"));
        assertThat(ticked.getNano() % 1_000).isZero();
    }

    /**
     * Decision 0035. Clock.tick with a sub-millisecond tick threw ArithmeticException from millis() on Java 21, the
     * container's runtime, and the rate limiters call millis(). This JDK may already be fixed, so the test also
     * insists the clock is not a JDK tick clock: the old implementation fails it on any version.
     */
    @Test
    void millis_isTheInstantsMillisecond_andNeverComesFromAJdkTickClock() {
        Clock nanoPrecise = Clock.fixed(Instant.parse("2026-01-01T00:00:00.123999999Z"), ZoneOffset.UTC);
        Clock clock = ClockConfig.microsecondTick(nanoPrecise);

        assertThat(clock.millis()).isEqualTo(Instant.parse("2026-01-01T00:00:00.123Z").toEpochMilli());
        assertThat(clock.millis()).isEqualTo(clock.instant().toEpochMilli());
        assertThat(clock.getClass().getName()).doesNotContain("TickClock");
        assertThat(new ClockConfig().clock().millis()).isPositive();
    }

    @Test
    void keepsTheZone_andAnotherZoneKeepsTheTruncation() {
        Clock clock = ClockConfig.microsecondTick(
                Clock.fixed(Instant.parse("2026-01-01T00:00:00.123456789Z"), ZoneOffset.UTC));
        Clock inIndia = clock.withZone(java.time.ZoneId.of("Asia/Kolkata"));

        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(inIndia.getZone()).isEqualTo(java.time.ZoneId.of("Asia/Kolkata"));
        assertThat(inIndia.instant()).isEqualTo(Instant.parse("2026-01-01T00:00:00.123456Z"));
        assertThat(clock.withZone(ZoneOffset.UTC)).isSameAs(clock);
    }

    @Test
    void theRealClockBean_alsoOnlyProducesWholeMicroseconds() {
        Clock clock = new ClockConfig().clock();

        for (int i = 0; i < 5_000; i++) {
            assertThat(clock.instant().getNano() % 1_000).isZero();
        }
    }
}
