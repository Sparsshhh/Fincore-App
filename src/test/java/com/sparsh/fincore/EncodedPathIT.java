package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Decision 0040. A path with a percent-encoded character used to reach its controller (Spring decodes before routing)
 * while the rate limits, which compared the raw path, matched nothing: "/api/v1/%74ransfers" moved money with no
 * movement limit, and "/api/v1/auth/%6cogin" logged in with no per-address limit. Such paths are now refused before
 * anything else runs. Over real HTTP, because MockMvc would build the request differently from a real client.
 */
// Its own @SpringBootTest replaces the base class's properties, so the demo deposit the seed step uses is switched on here.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "fincore.demo-deposits.enabled=true")
class EncodedPathIT extends AbstractIntegrationTest {

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private String alice;

    @BeforeEach
    void seed() throws Exception {
        alice = registerAndLogin("alice@example.com", PASSWORD);
        register("bob@example.com", PASSWORD);
        fund(alice, "100.00");
    }

    private HttpResponse<String> send(String method, String rawPath, String body, boolean withToken) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + rawPath))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (withToken) {
            request.header("Authorization", bearer(alice)).header("Idempotency-Key", "enc-" + System.nanoTime());
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertRefused(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode body = mapper.readTree(response.body());
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.get("details").toString()).contains("percent-encoded");
        assertThat(body.get("requestId").asText()).isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
    }

    @Test
    void anEncodedMovementPath_isRefused_andNoMoneyMoves() throws Exception {
        String transfer = "{\"receiverEmail\":\"bob@example.com\",\"amount\":\"1.00\"}";
        assertRefused(send("POST", "/api/v1/%74ransfers", transfer, true));
        assertRefused(send("POST", "/api/v1/wallet/%77ithdraw", "{\"amount\":\"1.00\"}", true));
        assertRefused(send("POST", "/api/v1/wallet/%64eposit", "{\"amount\":\"1.00\"}", true));

        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("100.00");
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE type <> 'DEPOSIT'")).isZero();
        assertBooksBalance();
    }

    @Test
    void anEncodedLoginOrRegisterPath_isRefused_withOrWithoutAToken() throws Exception {
        String credentials = "{\"email\":\"carol@example.com\",\"password\":\"" + PASSWORD + "\"}";
        assertRefused(send("POST", "/api/v1/auth/%72egister", credentials, true));
        assertRefused(send("POST", "/api/v1/auth/%72egister", credentials, false));
        assertRefused(send("POST", "/api/v1/auth/%6cogin", credentials, true));
        assertRefused(send("POST", "/api/v1/auth/%6Cogin", credentials, false));
        assertThat(count("SELECT COUNT(*) FROM users WHERE email = 'carol@example.com'")).isZero();
    }

    @Test
    void readsAndTheWebAppRefuseEncodedPathsToo() throws Exception {
        assertRefused(send("GET", "/api/v1/%77allet", null, true));
        assertRefused(send("GET", "/%61ctuator/health", null, false));
        assertRefused(send("GET", "/%69ndex.html", null, false));
    }

    @Test
    void thePlainPaths_andAnEncodedQueryString_stillWork() throws Exception {
        assertThat(send("GET", "/api/v1/wallet", null, true).statusCode()).isEqualTo(200);
        // Only the path is checked: a query string may be percent-encoded as usual ("%54RANSFER" is "TRANSFER").
        assertThat(send("GET", "/api/v1/transactions?type=%54RANSFER&size=5", null, true).statusCode()).isEqualTo(200);
        assertThat(send("POST", "/api/v1/transfers", "{\"receiverEmail\":\"bob@example.com\",\"amount\":\"1.00\"}", true)
                .statusCode()).isEqualTo(200);
    }
}
