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
 * Decision 0061, the other half of ProxyAddressIT: the header is believed only when a trusted proxy sent it. Here only
 * 192.0.2.1 is trusted and the test connects from 127.0.0.1, so it stands for a caller who reached the service directly.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.request.header.forwarded.strategy=web-server",
        "server.tomcat.remoteip.internal-proxies=192\\.0\\.2\\.1",
        "fincore.rate-limit.login-per-ip=3",
        "fincore.rate-limit.login-window=10m"})
class UntrustedProxyIT extends AbstractIntegrationTest {

    @LocalServerPort
    int port;

    @Test
    void aDirectCallerCannotInventAnAddress() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        int[] answers = new int[4];
        for (int i = 0; i < 4; i++) {
            answers[i] = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/login"))
                    .header("Content-Type", "application/json")
                    .header("X-Forwarded-For", "203.0.113." + i)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"nobody@example.com\",\"password\":\"" + PASSWORD + "\"}"))
                    .build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        }

        assertThat(answers).containsExactly(401, 401, 401, 429);
    }
}
