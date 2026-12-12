package com.sparsh.fincore.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class RequestIdTest {

    @Test
    void aPlainShortIdFromTheClientIsKept() {
        for (String id : new String[] {"abc", "req-12345", "a.b_c-D9", "0f8fad5b-d9cb-469f-a165-70867728950e", "x".repeat(64)}) {
            assertThat(RequestId.resolve(id)).isEqualTo(id);
        }
    }

    @Test
    void anythingElseIsReplacedByAFreshUuid_neverCleanedUp() {
        String[] bad = {null, "", " ", "has space", "tab\there", "line\nbreak", "cr\rlf", "a\r\nSet-Cookie: x=1",
                "<script>", "x".repeat(65), "café", "\u0000", "a;b", "a/b", "a,b", "{\"k\":1}", "%0d%0a"};
        for (String id : bad) {
            String resolved = RequestId.resolve(id);
            assertThat(resolved).as("input %s", id).isNotEqualTo(id);
            assertThat(UUID.fromString(resolved).toString()).isEqualTo(resolved);
        }
    }

    @Test
    void everyGeneratedIdIsDifferent() {
        assertThat(java.util.stream.IntStream.range(0, 1_000).mapToObj(i -> RequestId.resolve(null)).distinct().count())
                .isEqualTo(1_000);
    }

    @Test
    void anErrorBodyCarriesTheIdOfTheRequestThatIsRunning_andNullOutsideOne() {
        assertThat(ApiError.of(ErrorCode.NOT_FOUND, List.of(), Instant.EPOCH, "/x").requestId()).isNull();

        MDC.put(RequestId.MDC_KEY, "req-777");
        try {
            ApiError error = ApiError.of(ErrorCode.NOT_FOUND, List.of(), Instant.EPOCH, "/x");
            assertThat(error.requestId()).isEqualTo("req-777");
            assertThat(RequestId.current()).isEqualTo("req-777");
        } finally {
            MDC.remove(RequestId.MDC_KEY);
        }
    }
}
