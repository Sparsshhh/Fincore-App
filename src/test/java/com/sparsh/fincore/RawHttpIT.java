package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import com.sparsh.fincore.support.LogCapture;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Bad input that only a real HTTP server sees. MockMvc skips Tomcat, so a malformed request line, an oversized
 * or binary header, a multipart body and the firewall's handling of odd URLs are tested here over a plain
 * socket against the embedded Tomcat. Same rule as BadInputIT (decision 0029): never a 5xx, never an ERROR line.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "fincore.demo-deposits.enabled=true")   // the seed step funds a wallet with a deposit
class RawHttpIT extends AbstractIntegrationTest {

    private static final String JSON = "Content-Type: application/json";

    @LocalServerPort
    int port;

    String alice;
    LogCapture logs;

    @BeforeEach
    void seed() throws Exception {
        alice = registerAndLogin("alice@example.com", PASSWORD);
        fund(alice, "100.00");
        logs = new LogCapture();
    }

    @AfterEach
    void stopCapturing() {
        logs.close();
    }

    @Test
    void aNormalRequestWorksOverTheSocket_soTheOtherTestsAreNotPassingByAccident() throws Exception {
        assertThat(status(request("GET /api/v1/wallet", auth(), ""))).isEqualTo(200);
        String reply = request("POST /api/v1/wallet/deposit", auth() + "\r\n" + JSON + "\r\nIdempotency-Key: raw-1",
                "{\"amount\":\"1.00\"}");
        assertThat(status(reply)).isEqualTo(200);
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("101.00");
        assertQuietLog();
    }

    @Test
    void theTwoFindings_overRealHttp_are400() throws Exception {
        String login = request("POST /api/v1/auth/login", JSON,
                "{\"email\":\"alice@example.com\",\"password\":\"a\",\"password\":\"b\"}");
        assertThat(status(login)).isEqualTo(400);
        assertThat(login).contains("\"code\":\"VALIDATION_FAILED\"");

        String page = request("GET /api/v1/transactions?page=2147483647&size=100", auth(), "");
        assertThat(status(page)).isEqualTo(400);
        assertThat(page).contains("\"code\":\"VALIDATION_FAILED\"");
        assertQuietLog();
    }

    @Test
    void aMultipartBody_isNeverParsed_itIsJustTheWrongContentType() throws Exception {
        // This API has no uploads. A multipart request used to be parsed before any controller was chosen.
        String[] types = {"multipart/form-data", "multipart/form-data; boundary=", "multipart/form-data; boundary=xx",
                "multipart/mixed; boundary=xx"};
        String[] bodies = {"", "garbage", "--xx\r\nContent-Disposition: form-data; name=\"amount\"\r\n\r\n1.00\r\n--xx--\r\n",
                "--xx\r\nContent-Disposition: form-data; name=\"f\"; filename=\"a.txt\"\r\n\r\ndata", "--xx\r\n\r\n"};
        for (String type : types) {
            for (String body : bodies) {
                String publicReply = request("POST /api/v1/auth/login", "Content-Type: " + type, body);
                assertThat(status(publicReply)).as(type + " | " + body).isEqualTo(415);
                assertThat(publicReply).contains("\"code\":\"UNSUPPORTED_MEDIA_TYPE\"");

                String moneyReply = request("POST /api/v1/wallet/deposit",
                        auth() + "\r\nIdempotency-Key: mp\r\nContent-Type: " + type, body);
                assertThat(status(moneyReply)).as(type + " | " + body).isEqualTo(415);
            }
        }
        assertNothingMoved();
        assertQuietLog();
    }

    /**
     * Found by the independent judge after the first fix round: a Content-Type containing "*" made Spring throw
     * IllegalArgumentException while reading the headers, and the client got a 500 with a stack trace in the log.
     * It works without a token on the public login. MockMvc cannot show it, because Boot's character-encoding
     * filter rewrites the header only on a real server, so this has to run over a real socket.
     */
    @Test
    void aWildcardContentType_isA415_notAnUnhandledError_onEveryKindOfEndpoint() throws Exception {
        String[] wildcards = {"*/*", "application/*", "text/*", "*/*;q=1", "application/*+json", "*/json",
                "application/json, */*", "*"};
        for (String type : wildcards) {
            String login = request("POST /api/v1/auth/login", "Content-Type: " + type,
                    "{\"email\":\"alice@example.com\",\"password\":\"a\"}");
            assertThat(status(login)).as("public login, Content-Type: " + type).isEqualTo(415);
            assertThat(login).contains("\"code\":\"UNSUPPORTED_MEDIA_TYPE\"");

            String deposit = request("POST /api/v1/wallet/deposit",
                    auth() + "\r\nIdempotency-Key: wild\r\nContent-Type: " + type, "{\"amount\":\"1.00\"}");
            assertThat(status(deposit)).as("deposit, Content-Type: " + type).isEqualTo(415);

            String transfer = request("POST /api/v1/transfers",
                    auth() + "\r\nIdempotency-Key: wild\r\nContent-Type: " + type,
                    "{\"receiverEmail\":\"bob@example.com\",\"amount\":\"1.00\"}");
            assertThat(status(transfer)).as("transfer, Content-Type: " + type).isEqualTo(415);

            // A request without a body never reads its Content-Type, but a wildcard is never valid there either.
            assertThat(status(request("GET /api/v1/wallet", auth() + "\r\nContent-Type: " + type, "")))
                    .as("GET, Content-Type: " + type).isEqualTo(415);
        }
        assertNothingMoved();
        assertQuietLog();
    }

    @Test
    void aWildcardIsStillFineWhereItBelongs_inAnAcceptHeader() throws Exception {
        assertThat(status(request("GET /api/v1/wallet", auth() + "\r\nAccept: */*", ""))).isEqualTo(200);
        assertThat(status(request("GET /api/v1/wallet", auth() + "\r\nAccept: application/*", ""))).isEqualTo(200);
        assertThat(status(request("POST /api/v1/wallet/deposit",
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: accept-wild\r\nAccept: */*", "{\"amount\":\"1.00\"}")))
                .isEqualTo(200);
        assertQuietLog();
    }

    @Test
    void aHeaderWithBinaryOrControlCharacters_is400_notAnUnhandledFirewallError() throws Exception {
        // Bytes 0x80 to 0x9f pass Tomcat but are control characters to Spring Security's firewall, which
        // refuses them only when the header is read, inside the controller call.
        for (String key : new String[]{"k\u0085k", "k\u009fk", "\u0080", "kÿk", "k\tk"}) {
            String reply = request("POST /api/v1/wallet/deposit", auth() + "\r\n" + JSON + "\r\nIdempotency-Key: " + key,
                    "{\"amount\":\"1.00\"}");
            assertThat(status(reply)).as("Idempotency-Key " + printable(key)).isEqualTo(400);
            assertThat(reply).doesNotContain("Exception");
        }
        for (String value : new String[]{"Bearer \u0085", "Bearer " + alice + "\u0090", "\u0085", "Bearer é"}) {
            String reply = request("GET /api/v1/wallet", "Authorization: " + value, "");
            assertThat(status(reply)).as("Authorization " + printable(value)).isBetween(400, 401);
        }
        // A header nobody asks for is never read, so it changes nothing.
        assertThat(status(request("GET /api/v1/wallet", auth() + "\r\nX-Whatever: \u0085", ""))).isEqualTo(200);
        assertNothingMoved();
        assertQuietLog();
    }

    @Test
    void oversizedDuplicatedOrContradictoryHeaders_areRefusedWithA4xx() throws Exception {
        String body = "{\"amount\":\"1.00\"}";
        String deposit = "POST /api/v1/wallet/deposit";
        String[] headerSets = {
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: " + "k".repeat(20_000),            // larger than Tomcat reads
                "Authorization: Bearer " + "A".repeat(20_000) + "\r\n" + JSON + "\r\nIdempotency-Key: big",
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: one\r\nIdempotency-Key: two",
                auth() + "\r\n" + JSON + "\r\n" + "X-Filler: y\r\n".repeat(300) + "Idempotency-Key: many-headers",
                "Authorization: Bearer junk\r\n" + auth() + "\r\n" + JSON + "\r\nIdempotency-Key: two-auth",
                auth() + "\r\nContent-Type: text/plain\r\n" + JSON + "\r\nIdempotency-Key: two-types",
                auth() + "\r\nContent-Type: \r\nIdempotency-Key: empty-type",
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: len\r\nContent-Length: 5",       // contradicts the real length
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: len\r\nContent-Length: -1",
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: len\r\nContent-Length: abc",
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: len\r\nContent-Length: 99999999999999999999",
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: te\r\nTransfer-Encoding: gzip",
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: bad name\r\nBad Header Name: x",
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: accept\r\nAccept: not a media type",
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: accept2\r\nAccept: application/xml;q=abc",
                auth() + "\r\n" + JSON + "\r\nIdempotency-Key: expect\r\nExpect: 200-ok"};
        for (String headers : headerSets) {
            String reply = request(deposit, headers, body);
            assertRefused(reply, abbreviate(headers));
        }
        assertNothingMoved();
        assertQuietLog();
    }

    @Test
    void aBrokenChunkedBody_orOneLargerThanTheLimit_isA4xx() throws Exception {
        String head = "POST /api/v1/wallet/deposit HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n" + auth() + "\r\n"
                + JSON + "\r\nIdempotency-Key: chunk\r\nTransfer-Encoding: chunked\r\n\r\n";
        assertThat(status(exchange(head + "zz\r\n{\"amount\":\"1.00\"}\r\n0\r\n\r\n"))).isEqualTo(400);     // bad chunk size
        assertRefused(exchange(head + "5\r\n{\"amo"), "a body that ends in the middle of a chunk");
        String big = "{\"amount\":\"1.00\",\"pad\":\"" + "x".repeat(20_000) + "\"}";
        String reply = exchange(head + Integer.toHexString(big.length()) + "\r\n" + big + "\r\n0\r\n\r\n");
        assertThat(status(reply)).isEqualTo(413);
        assertThat(reply).contains("\"code\":\"PAYLOAD_TOO_LARGE\"");
        assertNothingMoved();
        assertQuietLog();
    }

    @Test
    void oddUrls_areA4xx_whetherTomcatTheFirewallOrTheApplicationRefusesThem() throws Exception {
        String[] targets = {"/api/v1/transactions/%2e%2e/wallet", "/api/v1/transactions/..;/wallet", "//api/v1/wallet",
                "/api/v1//wallet", "/api/v1/wallet;jsessionid=abc", "/api/v1/wallet%00", "/api/v1/wallet%0d%0aX:%20y",
                "/api/v1/transactions/%zz", "/api/v1/transactions/%", "/api/v1/transactions/%ff%fe",
                "/api/v1/transactions/%252e%252e", "/api/v1/wallet/%5c..%5c", "/api/v1/wallet\\statement",
                "/api/v1/transactions?pa%00ge=1&page=x", "/api/v1/transactions?%00=1&page=x",
                "/api/v1/transactions?page=%0d%0a", "/api/v1/transactions?size=%20", "/api/v1/transactions/%20",
                "/api/v1/transactions/" + "9".repeat(9000), "/api/v1/transactions?from=" + "9".repeat(9000),
                "/api/v1/wallet/../../actuator/env", "/error", "/api/v1/wallet?<script>", "*",
                "/api/v1/wallet#frag"};
        for (String target : targets) {
            assertRefused(request("GET " + target, auth(), ""), abbreviate(target));
        }
        // Asking for the error page directly used to be a 500 (Spring Boot's default error controller).
        String direct = request("GET /error", auth(), "");
        assertThat(status(direct)).isEqualTo(404);
        assertThat(direct).contains("\"code\":\"NOT_FOUND\"");
        assertQuietLog();
    }

    /** Tomcat 11 throws where Tomcat 10 dropped the parameter. It must be a 400, for anyone, and never fill the log. */
    @Test
    void aQueryStringThatCannotBeRead_isA400_andNeverA500() throws Exception {
        String[] queries = {"?page=%zz", "?page=%", "?%zz=1", "?&&==&=", "?=1", "?" + "a&".repeat(1100)};
        for (String query : queries) {
            String reply = request("GET /api/v1/transactions" + query, auth(), "");
            assertThat(status(reply)).as(abbreviate(query)).isEqualTo(400);
            assertThat(reply).contains("\"code\":\"VALIDATION_FAILED\"");
            for (String path : new String[]{"GET /api/v1/transactions", "GET /", "GET /actuator/health", "GET /error",
                    "GET /v3/api-docs", "GET /nothing-here", "POST /api/v1/auth/login", "POST /api/v1/auth/refresh"}) {
                for (String headers : new String[]{"", auth()}) {
                    assertThat(status(request(path + query, headers, ""))).as(path + abbreviate(query)).isLessThan(500);
                }
            }
        }
        assertQuietLog();
    }

    @Test
    void aMalformedRequestLineOrAnUnknownMethod_isNotA500() throws Exception {
        String[] requests = {
                "GARBAGE\r\n\r\n",
                "GET\r\n\r\n",
                "GET /api/v1/wallet\r\n\r\n",
                "GET /api/v1/wallet HTTP/9.9\r\nHost: localhost\r\nConnection: close\r\n\r\n",
                "GET /api/v1/wallet HTTP/1.1\r\nConnection: close\r\n\r\n",                                  // no Host
                "FOO /api/v1/wallet HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n" + auth() + "\r\n\r\n",
                "TRACE /api/v1/wallet HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n" + auth() + "\r\n\r\n",
                "PATCH /api/v1/wallet HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n" + auth() + "\r\n\r\n",
                "G\u0000T /api/v1/wallet HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n",
                "GET /api/v1/wal let HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n",
                "GET /api/v1/wallet HTTP/1.1\r\nHost: a b\r\nConnection: close\r\n\r\n",
                "GET /api/v1/wallet HTTP/1.1\r\nHost: localhost\r\nHost: other\r\nConnection: close\r\n\r\n"};
        for (String raw : requests) {
            String reply = exchange(raw);
            assertRefused(reply, abbreviate(raw));
        }
        assertQuietLog();
    }

    // ---------------------------------------------------------------- helpers

    private String auth() {
        return "Authorization: Bearer " + alice;
    }

    /** One request with a correct Content-Length (unless the extra headers set their own), then the whole reply. */
    private String request(String methodAndTarget, String headers, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.ISO_8859_1);
        boolean ownLength = headers.contains("Content-Length:") || headers.contains("Transfer-Encoding:");
        String head = methodAndTarget + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                + (headers.isEmpty() ? "" : headers + "\r\n")
                + (ownLength || bytes.length == 0 ? "" : "Content-Length: " + bytes.length + "\r\n")
                + "\r\n";
        return exchange(head + body);
    }

    /** Sends the bytes exactly as given (ISO-8859-1, so 0x80 to 0xff go out as single bytes) and reads the reply. */
    private String exchange(String raw) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5_000);
            ByteArrayOutputStream reply = new ByteArrayOutputStream();
            try {
                socket.getOutputStream().write(raw.getBytes(StandardCharsets.ISO_8859_1));
                socket.getOutputStream().flush();
                socket.shutdownOutput();   // "that was everything", so the server never waits for more
                socket.getInputStream().transferTo(reply);
            } catch (SocketTimeoutException e) {
                // The server is waiting for more of a body we will never send. What it already answered is enough.
            } catch (IOException e) {
                // The server closed the connection while we were still writing: it refused the request.
            }
            return reply.toString(StandardCharsets.ISO_8859_1);
        }
    }

    /**
     * Refused, and not by a server error. Tomcat answers some malformed requests itself with 400, 501 (an
     * unsupported transfer coding) or 505 (an unknown HTTP version), simply closes the connection for others,
     * and answers an HTTP/0.9 request line with a bare body and no status line.
     */
    private static void assertRefused(String reply, String what) {
        assertThat(reply).as(what).doesNotContain("\tat ", "com.sparsh", "INTERNAL_ERROR");
        if (reply.startsWith("HTTP/1.1 ")) {
            assertThat(status(reply)).as(what).matches(s -> (s >= 400 && s <= 499) || s == 501 || s == 505,
                    "a 4xx, 501 or 505");
        } else if (!reply.isEmpty()) {
            assertThat(reply).as(what).contains("\"code\":\"UNAUTHENTICATED\"");
        }
    }

    private static int status(String reply) {
        assertThat(reply).as("an HTTP reply").startsWith("HTTP/1.1 ");
        return Integer.parseInt(reply.substring(9, 12));
    }

    private static String abbreviate(String s) {
        String oneLine = printable(s);
        return oneLine.length() <= 100 ? oneLine : oneLine.substring(0, 100) + "...";
    }

    private static String printable(String s) {
        StringBuilder out = new StringBuilder();
        s.chars().forEach(c -> out.append(c < 0x20 || c > 0x7e ? String.format("\\x%02x", c) : String.valueOf((char) c)));
        return out.toString();
    }

    private void assertNothingMoved() {
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(1);   // the funding
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("100.00");
        assertBooksBalance();
    }

    private void assertQuietLog() {
        assertThat(logs.errors()).as("ERROR events").extracting(ILoggingEvent::getFormattedMessage).isEmpty();
        assertThat(logs.withStackTrace()).as("events with a stack trace")
                .extracting(e -> e.getLevel() + " " + e.getLoggerName() + " " + e.getFormattedMessage()).isEmpty();
    }
}
