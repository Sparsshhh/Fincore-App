package com.sparsh.fincore.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sparsh.fincore.common.RequestId;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void theIdIsInTheLogContextWhileTheRequestRuns_inTheResponseHeader_andGoneAfterwards() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/wallet");
        request.addHeader(RequestId.HEADER, "client-id-1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenInside = new AtomicReference<>();

        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                seenInside.set(MDC.get(RequestId.MDC_KEY));
            }
        });

        assertThat(seenInside.get()).isEqualTo("client-id-1");
        assertThat(response.getHeader(RequestId.HEADER)).isEqualTo("client-id-1");
        assertThat(MDC.get(RequestId.MDC_KEY)).as("the pool reuses this thread: nothing may be left behind").isNull();
    }

    @Test
    void theLogContextIsCleanedEvenWhenTheRequestFails() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");

        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                throw new IllegalStateException("boom");
            }
        })).isInstanceOf(IllegalStateException.class);

        assertThat(MDC.get(RequestId.MDC_KEY)).isNull();
    }

    @Test
    void aMissingOrUnacceptableIdIsReplaced_andTheReplacementIsWhatTheResponseSays() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(RequestId.HEADER, "bad id with spaces");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader(RequestId.HEADER)).isNotEqualTo("bad id with spaces")
                .matches("[0-9a-f-]{36}");
    }

    @Test
    void whenTheServerForwardsAnErrorToTheErrorPage_theSameIdIsUsedAgain() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");   // no id from the client
        MockHttpServletResponse first = new MockHttpServletResponse();
        filter.doFilter(request, first, new MockFilterChain());
        String id = first.getHeader(RequestId.HEADER);

        // The container re-enters the chain for /error with the same request object (and so the same attributes).
        MockHttpServletResponse second = new MockHttpServletResponse();
        AtomicReference<String> seenInside = new AtomicReference<>();
        filter.doFilter(request, second, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                seenInside.set(MDC.get(RequestId.MDC_KEY));
            }
        });

        assertThat(seenInside.get()).isEqualTo(id);
        assertThat(second.getHeader(RequestId.HEADER)).isEqualTo(id);
    }
}
