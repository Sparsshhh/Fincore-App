package com.sparsh.fincore.config;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    /** All code takes the time from this bean, so tests can replace it. */
    @Bean
    Clock clock() {
        return microsecondTick(Clock.systemUTC());
    }

    /**
     * Ticks at microsecond precision, the same as the DATETIME(6) columns. Without that, a JVM with a
     * nanosecond clock (typical on Linux) would return one value in the first response and a rounded one
     * when the row is read back. Taking the base clock as a parameter lets a test prove this on any host.
     */
    static Clock microsecondTick(Clock base) {
        return new MicrosecondClock(base);
    }

    /**
     * Not {@code Clock.tick(base, Duration.ofNanos(1_000))}: on Java 21, the runtime of the container image, that clock's
     * {@code millis()} divides by the tick in whole milliseconds, which is 0 for a one-microsecond tick, and throws
     * ArithmeticException. The rate limiters call {@code millis()}, so in the image every login and register failed,
     * while the tests passed on a newer JDK where the bug is fixed (found by the load test, decision 0035).
     * This clock only truncates {@code instant()}; {@code millis()} is derived from it and never divides.
     */
    static final class MicrosecondClock extends Clock {

        private final Clock base;

        MicrosecondClock(Clock base) {
            this.base = base;
        }

        @Override
        public Instant instant() {
            return base.instant().truncatedTo(ChronoUnit.MICROS);
        }

        @Override
        public long millis() {
            return instant().toEpochMilli();
        }

        @Override
        public ZoneId getZone() {
            return base.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return zone.equals(base.getZone()) ? this : new MicrosecondClock(base.withZone(zone));
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof MicrosecondClock other && base.equals(other.base);
        }

        @Override
        public int hashCode() {
            return base.hashCode() ^ 0x4d6963;
        }

        @Override
        public String toString() {
            return "MicrosecondClock[" + base + "]";
        }
    }
}
