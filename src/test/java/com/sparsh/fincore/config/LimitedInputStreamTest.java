package com.sparsh.fincore.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sparsh.fincore.common.RequestTooLargeException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.DelegatingServletInputStream;

/** The byte cap works whatever the Content-Length header said, for example on a chunked body. */
class LimitedInputStreamTest {

    private static LimitedInputStream streamOf(int bytes, int limit) {
        return new LimitedInputStream(
                new DelegatingServletInputStream(new ByteArrayInputStream(new byte[bytes])), limit);
    }

    @Test
    void aBodyExactlyAtTheLimit_isReadInFull() throws IOException {
        assertThat(streamOf(10, 10).readAllBytes()).hasSize(10);
    }

    @Test
    void oneByteOverTheLimit_isRefused_whenReadInBulk() {
        assertThatThrownBy(() -> streamOf(11, 10).readAllBytes()).isInstanceOf(RequestTooLargeException.class);
    }

    @Test
    void oneByteOverTheLimit_isRefused_whenReadByteByByte() throws IOException {
        LimitedInputStream in = streamOf(11, 10);
        for (int i = 0; i < 10; i++) {
            assertThat(in.read()).isGreaterThanOrEqualTo(0);
        }
        assertThatThrownBy(in::read).isInstanceOf(RequestTooLargeException.class);
    }
}
