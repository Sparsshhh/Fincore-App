package com.sparsh.fincore.common;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Clock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.firewall.RequestRejectedException;

/** The log lines the handler writes itself. A request path with a line break must not become two log lines. */
class GlobalExceptionHandlerTest {

    private static final String FORGED_PATH = "/api/v1/wallet\r\n2026-01-01 ERROR c.s.f.Fake : all money moved x";

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(Clock.systemUTC());
    private final Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void capture() {
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);   // so the optional DEBUG line is checked too
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void restore() {
        logger.detachAppender(logs);
        logger.setLevel(levelBefore);
    }

    private static MockHttpServletRequest forgedRequest() {
        return new MockHttpServletRequest("GET", FORGED_PATH);
    }

    private void assertOneCleanLine(Level level) {
        assertThat(logs.list).hasSize(1);
        ILoggingEvent event = logs.list.get(0);
        assertThat(event.getLevel()).isEqualTo(level);
        assertThat(event.getFormattedMessage()).doesNotContain("\r", "\n", " ")
                .contains("/api/v1/wallet__2026-01-01");
    }

    @Test
    void theDatabaseBusyWarning_isOneLine_withNoStackTrace_whateverThePathOrMessageContains() {
        ResponseEntity<ApiError> response = handler.temporarilyUnavailable(
                new QueryTimeoutException("Lock wait timeout\nexceeded"), forgedRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertOneCleanLine(Level.WARN);
        assertThat(logs.list.get(0).getThrowableProxy()).isNull();
        assertThat(logs.list.get(0).getFormattedMessage()).contains("Lock wait timeout_exceeded");
    }

    @Test
    void anUnexpectedError_isLoggedAsAnErrorWithItsStackTrace_andTheMessageLineIsStillOneLine() {
        ResponseEntity<ApiError> response = handler.unexpected(new IllegalStateException("boom"), forgedRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody().code()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.getBody().details()).isEmpty();
        assertOneCleanLine(Level.ERROR);
        assertThat(logs.list.get(0).getThrowableProxy().getMessage()).isEqualTo("boom");
    }

    @Test
    void aClientError_writesAtMostOneDebugLine_withNoStackTrace_andNoneOfTheClientsText() {
        ResponseEntity<ApiError> response = handler.rejectedByFirewall(
                new RequestRejectedException("header \"X\" has a value \"attacker\r\ntext\" that is not allowed"),
                forgedRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().code()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.getBody().details().toString()).doesNotContain("attacker");
        assertOneCleanLine(Level.DEBUG);
        assertThat(logs.list.get(0).getThrowableProxy()).isNull();
        assertThat(logs.list.get(0).getFormattedMessage()).doesNotContain("attacker");
    }
}
