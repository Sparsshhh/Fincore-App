package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Decision 0037. A failure outside a controller (in a filter, or one the container raises) is forwarded by the server to
 * /error. The security chain used to demand a token for that forward, so on a public path the client got 401
 * "Authentication is required" instead of the real 500. That is exactly how the Java 21 clock bug (decision 0035) looked
 * in the Docker image: every login and register "needed authentication".
 * <p>
 * This reproduces that bug on purpose, with a clock whose millis() throws like the Java 21 one, over real HTTP (MockMvc
 * never performs the forward to /error).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CrashResponseIT extends AbstractIntegrationTest {

    /** The application clock, except that millis() can be made to fail the way Clock.tick did on Java 21. */
    static final class BreakableClock extends Clock {
        volatile boolean broken;

        @Override
        public Instant instant() {
            return Instant.now().truncatedTo(ChronoUnit.MICROS);
        }

        @Override
        public long millis() {
            if (broken) {
                throw new ArithmeticException("/ by zero");
            }
            return instant().toEpochMilli();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        BreakableClock breakableClock() {
            return new BreakableClock();
        }
    }

    @Autowired
    BreakableClock clock;

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void repairTheClock() {
        clock.broken = false;
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }

    private HttpRequest.Builder register(String email) {
        return to("/api/v1/auth/register").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"));
    }

    /** A crash is a 500 in our error shape, with the request id of this request and nothing internal in it. */
    private void assertInternalError(HttpResponse<String> response, String path) throws Exception {
        assertThat(response.statusCode()).isEqualTo(500);
        JsonNode body = mapper.readTree(response.body());
        assertThat(body.get("code").asText()).isEqualTo("INTERNAL_ERROR");
        assertThat(body.get("path").asText()).isEqualTo(path);
        assertThat(body.get("requestId").asText()).isNotBlank()
                .isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
        assertThat(response.body()).doesNotContain("Exception", "\tat ", "com.sparsh", "/ by zero");
    }

    @Test
    void aCrashOnAPublicPath_isA500_notA401() throws Exception {
        clock.broken = true;   // the rate-limit filter calls millis() before the controller

        assertInternalError(send(register("crash@example.com")), "/api/v1/auth/register");
        assertThat(count("SELECT COUNT(*) FROM users WHERE email = 'crash@example.com'")).isZero();
    }

    @Test
    void aStaleTokenOnAPublicPath_doesNotTurnTheCrashInto401Either() throws Exception {
        clock.broken = true;

        assertInternalError(send(register("stale@example.com").header("Authorization", "Bearer expired.or.garbage")),
                "/api/v1/auth/register");
    }

    @Test
    void aCrashOnAnAuthenticatedPath_isA500_too() throws Exception {
        String token = registerAndLogin("member@example.com", PASSWORD);
        clock.broken = true;   // the per-user rate-limit filter now fails

        assertInternalError(send(to("/api/v1/wallet").header("Authorization", bearer(token)).GET()), "/api/v1/wallet");
    }

    @Test
    void whenNothingIsBroken_theSameRequestsWork_soTheTestsAboveAreNotPassingByAccident() throws Exception {
        assertThat(send(register("fine@example.com")).statusCode()).isEqualTo(201);
    }

    @Test
    void aRefusalTheServerForwards_keepsItsOwn4xx_insteadOfBecoming401() throws Exception {
        // The firewall refuses this URL before anything else runs and the server forwards the 400 to /error.
        HttpResponse<String> response = send(to("/api/v1/wallet;jsessionid=abc").GET());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(response.body()).get("code").asText()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void askingForTheErrorPageDirectly_stillNeedsAToken() throws Exception {
        // Only the server's own forward is allowed through; a client's request for /error is an ordinary request.
        assertThat(send(to("/error").GET()).statusCode()).isEqualTo(401);
    }
}
