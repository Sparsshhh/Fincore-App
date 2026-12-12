package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.common.RequestId;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import com.sparsh.fincore.support.LogCapture;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;

/** Decision 0033: every request has an id, and the same id is in the header, in the error body and in the log. */
class RequestIdIT extends AbstractIntegrationTest {

    private static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    private MockHttpServletResponse call(org.springframework.test.web.servlet.RequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    @Test
    void everyAnswerCarriesAnId_aNewOneEachTime() throws Exception {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            String id = call(get("/actuator/health")).getHeader(RequestId.HEADER);
            assertThat(id).matches(UUID_PATTERN);
            ids.add(id);
        }
        assertThat(ids).hasSize(20);
    }

    @Test
    void anErrorBodyNamesTheSameIdAsTheHeader_soAReportedErrorCanBeFoundInTheLog() throws Exception {
        MockHttpServletResponse unauthenticated = call(get("/api/v1/wallet"));   // answered by the security chain

        JsonNode body = mapper.readTree(unauthenticated.getContentAsString());
        assertThat(unauthenticated.getStatus()).isEqualTo(401);
        assertThat(body.get("requestId").asText()).isEqualTo(unauthenticated.getHeader(RequestId.HEADER)).matches(UUID_PATTERN);
    }

    @Test
    void errorsFromTheEarlyFiltersAndFromTheControllersCarryItToo() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);

        MockHttpServletResponse wildcard = call(post("/api/v1/auth/login").contentType("application/*").content("{}"));   // ContentTypeGuard
        MockHttpServletResponse tooBig = call(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + "a".repeat(20_000) + "\"}"));                                                  // RequestSizeLimit
        MockHttpServletResponse invalid = call(post("/api/v1/transfers").header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content("{}"));                                                  // controller
        MockHttpServletResponse notFound = call(get("/api/v1/nowhere").header("Authorization", bearer(token)));

        for (MockHttpServletResponse response : new MockHttpServletResponse[] {wildcard, tooBig, invalid, notFound}) {
            assertThat(response.getStatus()).isGreaterThanOrEqualTo(400);
            assertThat(mapper.readTree(response.getContentAsString()).get("requestId").asText())
                    .isEqualTo(response.getHeader(RequestId.HEADER));
        }
    }

    @Test
    void aPlainIdFromTheClientOrAGateway_isUsedEverywhere() throws Exception {
        MockHttpServletResponse ok = call(get("/actuator/health").header(RequestId.HEADER, "gateway-trace-42"));
        MockHttpServletResponse error = call(get("/api/v1/wallet").header(RequestId.HEADER, "gateway-trace-43"));

        assertThat(ok.getHeader(RequestId.HEADER)).isEqualTo("gateway-trace-42");
        assertThat(error.getHeader(RequestId.HEADER)).isEqualTo("gateway-trace-43");
        assertThat(mapper.readTree(error.getContentAsString()).get("requestId").asText()).isEqualTo("gateway-trace-43");
    }

    @Test
    void anIdThatCouldForgeALogLineOrBreakAHeader_isReplaced() throws Exception {
        for (String evil : new String[] {"x\nERROR forged line", "a b", "<script>alert(1)</script>", "x".repeat(65), "café"}) {
            MockHttpServletResponse response = call(get("/api/v1/wallet").header(RequestId.HEADER, evil));

            String id = response.getHeader(RequestId.HEADER);
            assertThat(id).as("sent %s", evil).isNotEqualTo(evil).matches(UUID_PATTERN);
            assertThat(response.getContentAsString()).doesNotContain("forged").doesNotContain("<script>");
        }
    }

    @Test
    void everyLogLineOfARequestCarriesItsId() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);
        try (LogCapture logs = new LogCapture()) {
            MockHttpServletResponse response = call(get("/api/v1/_test/boom").header("Authorization", bearer(token))
                    .header(RequestId.HEADER, "boom-request-1"));   // a real server bug: logged as an ERROR with a stack trace

            assertThat(response.getStatus()).isEqualTo(500);
            assertThat(mapper.readTree(response.getContentAsString()).get("requestId").asText()).isEqualTo("boom-request-1");
            assertThat(logs.errors()).isNotEmpty();
            for (ILoggingEvent event : logs.errors()) {
                assertThat(event.getMDCPropertyMap()).containsEntry(RequestId.MDC_KEY, "boom-request-1");
            }
        }
    }

    @Test
    void theIdDoesNotLeakIntoTheNextRequestOnTheSameThread() throws Exception {
        call(get("/actuator/health").header(RequestId.HEADER, "first-request"));

        assertThat(org.slf4j.MDC.get(RequestId.MDC_KEY)).isNull();
        assertThat(call(get("/actuator/health")).getHeader(RequestId.HEADER)).isNotEqualTo("first-request");
    }
}
