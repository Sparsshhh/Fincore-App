package com.sparsh.fincore.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LogSafeTest {

    @Test
    void lineBreaksAndOtherControlCharacters_areReplaced_soOneRequestIsOneLogLine() {
        String forged = "/api/v1/wallet\r\n2026-01-01 ERROR FakeLogger : money stolen\n\u0085  \u0000\t\u001b[31m";

        String safe = LogSafe.of(forged);

        assertThat(safe).startsWith("/api/v1/wallet__2026-01-01 ERROR FakeLogger : money stolen_");
        assertThat(safe.chars()).noneMatch(c -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029);
        assertThat(safe).hasSameSizeAs(forged);
    }

    @Test
    void ordinaryText_isUnchanged_includingNonAscii() {
        assertThat(LogSafe.of("GET /api/v1/transactions/42?x=é")).isEqualTo("GET /api/v1/transactions/42?x=é");
        assertThat(LogSafe.of("")).isEmpty();
        assertThat(LogSafe.of(null)).isEmpty();
    }

    @Test
    void longText_isCut_soOneRequestCannotWriteKilobytes() {
        assertThat(LogSafe.of("a".repeat(LogSafe.MAX_LENGTH))).hasSize(LogSafe.MAX_LENGTH);
        assertThat(LogSafe.of("a".repeat(50_000))).hasSize(LogSafe.MAX_LENGTH + 3).endsWith("...");
    }
}
