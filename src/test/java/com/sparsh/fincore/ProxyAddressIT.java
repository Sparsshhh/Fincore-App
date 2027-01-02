package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Decision 0061: the public demo runs behind the host's proxy, with server.request.header.forwarded.strategy=web-server. Every visitor
 * must get an allowance of their own, and a visitor must not get a new one by writing an X-Forwarded-For header. Over
 * real HTTP, because Tomcat reads the header before MockMvc would see the request. The test is the proxy: it connects
 * from 127.0.0.1, which is one of the private addresses Tomcat trusts.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.request.header.forwarded.strategy=web-server",
        "fincore.rate-limit.login-per-ip=3",
        "fincore.rate-limit.login-window=10m"})
class ProxyAddressIT extends AbstractIntegrationTest {

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private int login(String forwardedFor) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-Forwarded-For", forwardedFor)
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"nobody@example.com\",\"password\":\"" + PASSWORD + "\"}"))
                .build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void eachVisitorBehindTheProxyHasAnAllowanceOfTheirOwn() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(login("198.51.100.1")).isEqualTo(401);
        }
        assertThat(login("198.51.100.1")).isEqualTo(429);

        assertThat(login("198.51.100.2")).isEqualTo(401);
    }

    /** A proxy that appends puts the address it saw last, so whatever the visitor wrote stands to the left of it. */
    @Test
    void anAddressTheVisitorWroteDoesNotCount_onlyTheOneTheProxyAdded() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(login("203.0.113." + i + ", 198.51.100.3")).isEqualTo(401);
        }
        assertThat(login("203.0.113.99, 198.51.100.3")).isEqualTo(429);
        assertThat(login("127.0.0.1, 10.0.0.1, 198.51.100.3")).isEqualTo(429);   // not even one that looks trusted
    }

    @Test
    void theAuditLogRecordsTheVisitorAndNotTheProxy() throws Exception {
        login("203.0.113.5, 198.51.100.4");

        assertThat(jdbc.queryForObject("SELECT ip_address FROM audit_logs WHERE action = 'LOGIN_FAILED'", String.class))
                .isEqualTo("198.51.100.4");
    }
}
