package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import com.sparsh.fincore.support.LogCapture;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Decision 0029: bad client input is a 4xx in the standard error shape, stores nothing, and writes no ERROR
 * line and no stack trace to the log. Found by a red team: a repeated JSON key and a huge page number each
 * returned 500. Every test here ends with the same three checks (status and code, nothing stored, quiet log).
 */
class BadInputIT extends AbstractIntegrationTest {

    private static final String LOGIN = "/api/v1/auth/login";
    private static final String REGISTER = "/api/v1/auth/register";
    private static final String DEPOSIT = "/api/v1/wallet/deposit";
    private static final String WITHDRAW = "/api/v1/wallet/withdraw";
    private static final String TRANSFERS = "/api/v1/transfers";
    private static final String[] BODY_ENDPOINTS = {LOGIN, REGISTER, DEPOSIT, WITHDRAW, TRANSFERS};
    private static final String[] USER_LISTS = {"/api/v1/transactions", "/api/v1/wallet/statement"};
    private static final String[] ADMIN_LISTS = {"/api/v1/admin/users", "/api/v1/admin/transactions",
            "/api/v1/admin/audit-logs"};

    String alice, admin;
    String stateBefore;
    LogCapture logs;

    @BeforeEach
    void seed() throws Exception {
        alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        register("boss@example.com", PASSWORD);
        makeAdmin("boss@example.com");
        admin = accessToken(login("boss@example.com", PASSWORD));
        fund(alice, "100.00");

        stateBefore = storedState();
        logs = new LogCapture();
    }

    @AfterEach
    void stopCapturing() {
        logs.close();
    }

    // ---------------------------------------------------------------- F1: a repeated JSON key

    @Test
    void aRepeatedKey_onLogin_is400_andNoFailedLoginIsAudited() throws Exception {
        for (String body : new String[]{
                "{\"email\":\"alice@example.com\",\"password\":\"a\",\"password\":\"b\"}",          // the finding
                "{\"email\":\"x@example.com\",\"email\":\"alice@example.com\",\"password\":\"" + PASSWORD + "\"}",
                "{\"password\":\"" + PASSWORD + "\",\"email\":\"alice@example.com\",\"password\":\"" + PASSWORD + "\"}",
                "{\"email\":\"alice@example.com\",\"password\":\"" + PASSWORD + "\",\"email\":\"alice@example.com\"}"}) {
            rejected(send(LOGIN, null, null, body));
        }
        assertNothingStored();
        assertQuietLog();
    }

    @Test
    void aRepeatedKey_onRegister_is400_andNoUserIsCreated() throws Exception {
        for (String body : new String[]{
                "{\"email\":\"new@example.com\",\"password\":\"first-password\",\"password\":\"second-password\"}",
                "{\"email\":\"new@example.com\",\"email\":\"other@example.com\",\"password\":\"first-password\"}",
                "{\"password\":\"first-password\",\"password\":\"first-password\",\"email\":\"new@example.com\"}"}) {
            rejected(send(REGISTER, null, null, body));
        }
        assertNothingStored();   // includes the users table
        assertQuietLog();
    }

    @Test
    void aRepeatedKey_onAMoneyRequest_is400_movesNothing_andDoesNotUseUpTheIdempotencyKey() throws Exception {
        // First value small and last value large, and the reverse: neither "first wins" nor "last wins" may apply.
        for (String path : new String[]{DEPOSIT, WITHDRAW}) {
            for (String body : new String[]{
                    "{\"amount\":\"1.00\",\"amount\":\"999999.00\"}",                                // the finding
                    "{\"amount\":\"999999.00\",\"amount\":\"1.00\"}",
                    "{\"amount\":\"1.00\",\"amount\":\"1.00\"}",                                     // even when equal
                    "{\"amount\":\"1.00\",\"note\":\"a\",\"note\":\"b\"}",                           // a field we ignore
                    "{\"amount\":\"1.00\",\"meta\":{\"a\":1,\"a\":2}}"}) {                           // nested
                rejected(send(path, alice, "dup-key", body));
            }
        }
        for (String body : new String[]{
                "{\"receiverEmail\":\"bob@example.com\",\"amount\":\"1.00\",\"amount\":\"90.00\"}",
                "{\"amount\":\"90.00\",\"receiverEmail\":\"bob@example.com\",\"amount\":\"1.00\"}",
                "{\"receiverEmail\":\"bob@example.com\",\"receiverEmail\":\"boss@example.com\",\"amount\":\"1.00\"}",
                "{\"receiverEmail\":\"boss@example.com\",\"amount\":\"1.00\",\"receiverEmail\":\"bob@example.com\"}"}) {
            rejected(send(TRANSFERS, alice, "dup-key", body));
        }
        assertNothingStored();
        assertQuietLog();

        // The key was never stored, so the corrected request can use it.
        deposit(alice, "dup-key", "1.00").andExpect(status().isOk());
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("101.00");
        assertBooksBalance();
    }

    @Test
    void anythingAfterTheJsonObject_is400_soASecondObjectIsNeverSilentlyDropped() throws Exception {
        for (String body : new String[]{
                "{\"amount\":\"1.00\"}{\"amount\":\"999999.00\"}",
                "{\"amount\":\"1.00\"} {\"amount\":\"999999.00\"}",
                "{\"amount\":\"1.00\"}\n\"x\"",
                "{\"amount\":\"1.00\"} 7",
                "{\"amount\":\"1.00\"}]",
                "{\"amount\":\"1.00\"}}"}) {
            rejected(send(DEPOSIT, alice, "trail", body));
            rejected(send(WITHDRAW, alice, "trail", body));
        }
        rejected(send(TRANSFERS, alice, "trail",
                "{\"receiverEmail\":\"bob@example.com\",\"amount\":\"1.00\"}{\"receiverEmail\":\"boss@example.com\",\"amount\":\"90.00\"}"));
        rejected(send(LOGIN, null, null,
                "{\"email\":\"alice@example.com\",\"password\":\"" + PASSWORD + "\"}{\"email\":\"boss@example.com\"}"));
        rejected(send(REGISTER, null, null,
                "{\"email\":\"new@example.com\",\"password\":\"first-password\"}[]"));
        assertNothingStored();
        assertQuietLog();

        // Trailing white space is not content.
        send(DEPOSIT, alice, "trail", "{\"amount\":\"1.00\"} \r\n\t ").andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- other odd request bodies

    @Test
    void aBodyThatIsNotTheExpectedJsonObject_is400_onEveryEndpointThatTakesABody() throws Exception {
        String deep = "[".repeat(3000) + "]".repeat(3000);
        String[] bodies = {
                "", " ", "null", "true", "123", "\"text\"", "[]", "[{\"amount\":\"1.00\"}]", "[[]]",
                "{", "}", "{\"amount\":}", "{\"amount\"}", "{amount:\"1.00\"}", "{'amount':'1.00'}",
                "{\"amount\":\"1.00\",}", "{\"amount\":\"1.00\" /* c */}", "{\"amount\":NaN}", "{\"amount\":Infinity}",
                "{\"amount\":01}", "{\"amount\":\"1.00\"", "{\"amount\":\"\\ud800\"}", "{\"amount\":\"\\x\"}",
                "{\"amount\":{\"value\":\"1.00\"},\"email\":{},\"password\":{},\"receiverEmail\":{}}",
                "{\"amount\":[\"1.00\"],\"email\":[\"a@example.com\"],\"password\":[\"x\"],\"receiverEmail\":[\"b\"]}",
                "{\"amount\":true,\"email\":[],\"password\":[],\"receiverEmail\":[]}",
                "{\"amount\":null,\"email\":null,\"password\":null,\"receiverEmail\":null}",
                "{\"x\":" + deep + "}", deep,
                "{\"amount\":" + "9".repeat(5000) + "}",
                "{\"" + "k".repeat(9000) + "\":1}",
                "\ufeff", "<amount>1.00</amount>", "amount=1.00"};
        for (String path : BODY_ENDPOINTS) {
            for (String body : bodies) {
                rejected(send(path, alice, "odd-body", body));
            }
            // Bytes that are not valid UTF-8.
            rejected(mvc.perform(json(path, alice, "odd-body")
                    .content(new byte[]{'{', '"', 'a', (byte) 0xff, (byte) 0xfe, '"', ':', '1', '}'})));
            rejected(mvc.perform(json(path, alice, "odd-body").content(new byte[]{(byte) 0xc3, 0x28})));
            // No body at all.
            rejected(mvc.perform(json(path, alice, "odd-body")));
        }
        assertNothingStored();
        assertQuietLog();
    }

    @Test
    void wrongTypesInsideAnOtherwiseValidObject_are400() throws Exception {
        rejected(send(LOGIN, null, null, "{\"email\":{\"a\":1},\"password\":\"" + PASSWORD + "\"}"));
        rejected(send(LOGIN, null, null, "{\"email\":\"alice@example.com\",\"password\":[\"" + PASSWORD + "\"]}"));
        rejected(send(LOGIN, null, null, "{\"email\":\"alice@example.com\"}"));
        rejected(send(LOGIN, null, null, "{\"email\":\"\",\"password\":\"\"}"));
        rejected(send(REGISTER, null, null, "{\"email\":12345,\"password\":\"long-enough-password\"}"));
        rejected(send(REGISTER, null, null, "{\"email\":\"new@example.com\",\"password\":12}"));
        rejected(send(REGISTER, null, null, "{\"email\":\"new@example.com\",\"password\":{\"$ne\":null}}"));
        rejected(send(REGISTER, null, null, "{\"email\":\"new@example.com\\u0000\",\"password\":\"long-enough-password\"}"));
        rejected(send(TRANSFERS, alice, "types", "{\"receiverEmail\":[\"bob@example.com\"],\"amount\":\"1.00\"}"));
        rejected(send(TRANSFERS, alice, "types", "{\"receiverEmail\":true,\"amount\":\"1.00\"}"));
        rejected(send(TRANSFERS, alice, "types", "{\"receiverEmail\":\"bob@example.com\",\"amount\":{\"$gt\":0}}"));
        rejected(send(TRANSFERS, alice, "types", "{\"receiverEmail\":\"bob@example.com\\r\\nX: y\",\"amount\":\"1.00\"}"));
        rejected(send(TRANSFERS, alice, "types", "{\"receiverEmail\":\"b\\u00f6b@example.com \",\"amount\":\"1.00\"}"));
        assertNothingStored();
        assertQuietLog();
    }

    @Test
    void amountsThatAreNotAPlainPositiveMoneyValue_are400_andMoveNothing() throws Exception {
        String[] amounts = {
                "\"1e1000000000\"", "\"1E-1000000000\"", "\"1E+2147483647\"", "\"-1E+2147483647\"", "1e400", "1e-400",
                "1E+2147483647", "-0", "\"-0.00\"", "\"0x10\"", "\"NaN\"", "\"Infinity\"", "\"1,000.00\"", "\"1_000\"",
                "\"1.00 INR\"", "\"\"", "\" \"", "\"१२\"", "\"1.005\"", "0.001", "1000000000.01", "\"--5\"",
                "\"" + "9".repeat(2000) + "\"", "0." + "0".repeat(2000) + "1"};
        for (String amount : amounts) {
            rejected(send(DEPOSIT, alice, "odd-amount", "{\"amount\":" + amount + "}"));
            rejected(send(WITHDRAW, alice, "odd-amount", "{\"amount\":" + amount + "}"));
            rejected(send(TRANSFERS, alice, "odd-amount",
                    "{\"receiverEmail\":\"bob@example.com\",\"amount\":" + amount + "}"));
        }
        assertNothingStored();
        assertQuietLog();
        assertBooksBalance();
    }

    @Test
    void unknownFields_areIgnored_andNeverChangeTheAmount() throws Exception {
        // Deliberately unchanged behaviour: an extra field is not an error, so a newer client still works.
        send(DEPOSIT, alice, "extra", "{\"amount\":\"1.00\",\"Amount\":\"999.00\",\"currency\":\"USD\",\"userId\":1}")
                .andExpect(status().isOk());
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("101.00");
        assertQuietLog();
        assertBooksBalance();
    }

    // ---------------------------------------------------------------- F2: paging

    @Test
    void aPageNumberWhoseOffsetCannotBeAddressed_is400_onEveryList() throws Exception {
        String[] tooFar = {"?page=2147483647&size=100",          // the finding
                "?page=2147483647",                              // default size 20
                "?page=2147483647&size=2",
                "?page=21474837&size=100",                       // 2,147,483,700: just past the limit
                "?page=107374183&size=20",
                "?page=2147483647&size=2147483647"};             // the size is capped to 100 first
        for (String query : tooFar) {
            for (String path : USER_LISTS) {
                // The user lists use a cursor now (decision 0033): any page number is refused, however large or small.
                rejected(getAs(alice, path + query))
                        .andExpect(jsonPath("$.details[0]").value("page: not supported on this list, use cursor"));
            }
            for (String path : ADMIN_LISTS) {
                rejected(getAs(admin, path + query))
                        .andExpect(jsonPath("$.details[0]").value("page: too large"));
            }
        }
        assertNothingStored();
        assertQuietLog();
    }

    @Test
    void theLargestAddressablePage_andEveryOtherOddPageOrSize_stillAnswer200() throws Exception {
        String[] fine = {"?page=2147483647&size=1",              // offset is exactly Integer.MAX_VALUE
                "?page=21474836&size=100",                       // 2,147,483,600: the last page of 100 that fits
                "?page=107374182&size=20",
                "?page=-1", "?page=-2147483648", "?page=0&size=0", "?size=-5", "?size=-2147483648",
                "?page=-2147483648&size=-2147483648", "?size=2147483647", "?page=&size=", "?page=+3", "?page=007",
                "?page=0x10",                                    // Spring also reads hexadecimal: page 16
                "?page=%D9%A1",                                  // and digits of other scripts: page 1
                "?page=1&page=2", "?page=1&page=x",              // a repeated parameter: the first value is used
                "?page%5B%5D=5", "?PAGE=x", "?page=1&unknown=x",
                "?page=1%0D%0A"};                                // white space around a number is trimmed
        for (String query : fine) {
            for (String path : ADMIN_LISTS) {
                getAs(admin, path + query).andExpect(status().isOk());
            }
        }
        // The user lists have no page number; every odd SIZE (and an empty or unknown parameter) still answers 200.
        String[] fineSizes = {"?size=1", "?size=100", "?size=0", "?size=-5", "?size=-2147483648", "?size=2147483647",
                "?size=", "?size=007", "?size=+3", "?size=%D9%A1", "?size=1&size=2", "?size=1&size=x", "?size=1%0D%0A",
                "?PAGE=x", "?unknown=x", "?cursor=", "?cursor=%20", "?size=1&unknown=x"};   // "page[]=5" is a page number too: refused
        for (String query : fineSizes) {
            for (String path : USER_LISTS) {
                var reply = getAs(alice, path + query).andReturn().getResponse();
                assertThat(reply.getStatus()).as("GET %s -> %s", path + query, reply.getContentAsString()).isEqualTo(200);
            }
        }
        // A page past the end, but addressable, is an empty page with the true totals, as before (admin lists only).
        getAs(admin, "/api/v1/admin/transactions?page=21474836&size=100")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.page").value(21474836))
                .andExpect(jsonPath("$.totalElements").value(rowsIn("transactions")));
        assertQuietLog();
    }

    @Test
    void pageAndSizeValuesThatAreNotIntegers_are400() throws Exception {
        String[] bad = {"?page=2147483648", "?page=-2147483649", "?page=99999999999999999999", "?size=2147483648",
                "?page=abc", "?size=abc", "?page=1.5", "?size=1e2", "?page=%00", "?page=x&page=1",
                "?page=1,2", "?page=NaN", "?size=%20", "?page=%20", "?page=%09", "?page%5B%5D=1&page=x", "?page=true",
                "?size=%F0%9F%92%B0"};
        for (String query : bad) {
            for (String path : USER_LISTS) {
                rejected(getAs(alice, path + query));
            }
            for (String path : ADMIN_LISTS) {
                rejected(getAs(admin, path + query));
            }
        }
        assertQuietLog();
    }

    // ---------------------------------------------------------------- filters and path variables

    @Test
    void historyFilterValues_outsideWhatTheDatabaseCanCompare_are400_notADatabaseError() throws Exception {
        String[] bad = {"?from=%2B1000000000-12-31T23:59:59.999999999Z",      // Instant.MAX
                "?to=-1000000000-01-01T00:00:00Z",                            // Instant.MIN
                "?from=%2B10000-01-01T00:00:00Z", "?to=%2B10000-01-01T00:00:00Z",
                "?from=-0001-01-01T00:00:00Z", "?from=0000-01-01T00:00:00Z", "?to=0999-12-31T23:59:59Z",
                "?from=2026-01-01", "?from=2026-01-01T00:00:00", "?from=1700000000", "?to=now",
                "?from=2026-13-01T00:00:00Z", "?from=2026-02-30T00:00:00Z", "?from=2026-01-01T00:00:00Z%00",
                "?type=transfer", "?type=", "?status=%20", "?from=%20", "?type=TRANSFER,DEPOSIT", "?status=COMPLETED&status=NOPE",
                "?type=0", "?status=1"};
        for (String query : bad) {
            MvcResult result = getAs(alice, "/api/v1/transactions" + query)
                    .andReturn();
            assertThat(result.getResponse().getStatus()).as(query).isIn(200, 400);
        }
        for (String query : new String[]{"?from=%2B1000000000-12-31T23:59:59.999999999Z",
                "?to=-1000000000-01-01T00:00:00Z", "?from=%2B10000-01-01T00:00:00Z", "?to=0999-12-31T23:59:59Z",
                "?from=2026-01-01", "?to=now", "?type=transfer", "?type=0"}) {
            rejected(getAs(alice, "/api/v1/transactions" + query));
        }
        // The edges of the accepted range work, and so does a range that is simply empty.
        for (String query : new String[]{"?from=1000-01-01T00:00:00Z", "?to=9999-12-31T23:59:59.999999Z",
                "?from=9999-12-31T23:59:59Z&to=1000-01-01T00:00:00Z", "?from=2026-01-01T00:00:00.123456789Z",
                "?from=2026-01-01T05:30:00%2B05:30", "?from=&to="}) {
            getAs(alice, "/api/v1/transactions" + query)
                    .andExpect(status().isOk());
        }
        assertQuietLog();
    }

    @Test
    void oddTransactionIds_are400Or404_never500() throws Exception {
        // Any percent-encoded path, such as an encoded digit ("%D9%A1") or a trailing space ("1%20"), is refused before
        // routing since decision 0040, so these are 400 now.
        for (String id : new String[]{"abc", "1.5", "1e3", "99999999999999999999", "9223372036854775808",
                "-9223372036854775809", "%20", "%09", "1,2", "null", "%F0%9F%92%B0", "%D9%A1", "1%20"}) {
            rejected(getAs(alice, "/api/v1/transactions/" + id));
        }
        // "0x1" is read as hexadecimal by Spring, so it is simply transaction 1, which alice may not see.
        for (String id : new String[]{"0", "-1", "9223372036854775807", "-9223372036854775808", "+1000000", "0x1"}) {
            getAs(alice, "/api/v1/transactions/" + id)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }
        assertQuietLog();
    }

    // ---------------------------------------------------------------- headers and content type

    @Test
    void anOddIdempotencyKeyHeader_is400_andMovesNothing() throws Exception {
        String body = "{\"amount\":\"1.00\"}";
        for (String key : new String[]{"", " ", "a b", "k".repeat(65), "k".repeat(5000), "clé", "a,b", "a.b", "💰"}) {
            mvc.perform(json(DEPOSIT, alice, key).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"));
        }
        // Control characters are refused one step earlier, by Spring Security's firewall, when the header is
        // read. That used to be an unhandled exception and a 500.
        for (String key : new String[]{"key\r\nX-Injected: 1", "key\u0000", "a\tb", "key\u0085", "\u001b[31m"}) {
            MvcResult result = mvc.perform(json(DEPOSIT, alice, key).content(body)).andReturn();
            assertThat(result.getResponse().getStatus()).isEqualTo(400);
            assertThat(mapper.readTree(result.getResponse().getContentAsString()).path("code").asText())
                    .isIn("VALIDATION_FAILED", "IDEMPOTENCY_KEY_INVALID");
        }
        // Sent twice: Spring joins the two values, so it is not a valid key and neither value is picked silently.
        mvc.perform(json(DEPOSIT, alice, "first").header("Idempotency-Key", "second").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"));
        assertNothingStored();
        assertQuietLog();
    }

    @Test
    void anOddAuthorizationHeader_is401_never500() throws Exception {
        for (String value : new String[]{"", "Bearer", "Bearer ", "Bearer  x", "bearer", "Basic YTpi", "Bearer a.b.c",
                "Bearer " + "A".repeat(12000), "Bearer é", "Bearer a b", "Bearer eyJhbGciOiJub25lIn0.eyJzdWIiOiIxIn0.",
                "Bearer " + alice + "x", "Bearer " + alice + " extra", alice}) {
            mvc.perform(get("/api/v1/wallet").header("Authorization", value))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        // Two Authorization headers: only the first is read, and a bad first one is refused.
        mvc.perform(get("/api/v1/wallet").header("Authorization", "Bearer junk").header("Authorization", bearer(alice)))
                .andExpect(status().isUnauthorized());
        // A token is never read from the query string or a form field.
        mvc.perform(get("/api/v1/wallet?access_token=" + alice)).andExpect(status().isUnauthorized());
        assertQuietLog();
    }

    @Test
    void aMissingOrWrongContentType_is415_andStoresNothing() throws Exception {
        String body = "{\"amount\":\"1.00\"}";
        for (String path : BODY_ENDPOINTS) {
            for (String type : new String[]{"text/plain", "application/xml", "application/x-www-form-urlencoded",
                    "multipart/form-data", "multipart/form-data; boundary=x", "application/octet-stream",
                    "application/json; charset=no-such-charset", "garbage", "application/", "*/*"}) {
                mvc.perform(post(path).header("Authorization", bearer(alice)).header("Idempotency-Key", "ct")
                                .header("Content-Type", type).content(body))
                        .andExpect(status().isUnsupportedMediaType())
                        .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
            }
            mvc.perform(post(path).header("Authorization", bearer(alice)).header("Idempotency-Key", "ct").content(body))
                    .andExpect(status().isUnsupportedMediaType());
        }
        assertNothingStored();
        assertQuietLog();
    }

    @Test
    void anAcceptHeaderTheApiCannotSatisfy_is406_beforeAnyMoneyMoves() throws Exception {
        // The reply could not be written in that format, so the movement must not happen at all.
        for (String accept : new String[]{"application/xml", "text/html", "image/png", "not a media type", "text/*"}) {
            for (String[] request : new String[][]{{DEPOSIT, "{\"amount\":\"1.00\"}"}, {WITHDRAW, "{\"amount\":\"1.00\"}"},
                    {TRANSFERS, "{\"receiverEmail\":\"bob@example.com\",\"amount\":\"1.00\"}"}}) {
                mvc.perform(json(request[0], alice, "accept").header("Accept", accept).content(request[1]))
                        .andExpect(status().isNotAcceptable())
                        .andExpect(jsonPath("$.code").value("NOT_ACCEPTABLE"));
            }
        }
        assertNothingStored();
        assertQuietLog();

        // Every way of saying "JSON is fine" still works.
        int n = 0;
        for (String accept : new String[]{"*/*", "application/json", "application/*", "text/html, application/json;q=0.1",
                "application/xml, */*;q=0.8"}) {
            mvc.perform(json(DEPOSIT, alice, "accept-" + n++).header("Accept", accept).content("{\"amount\":\"1.00\"}"))
                    .andExpect(status().isOk());
        }
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("105.00");
        assertBooksBalance();
    }

    @Test
    void onTheTwoAuthPaths_anAcceptHeaderTheApiCannotSatisfy_isStillAnsweredAfterTheWork_anAcceptedGap() throws Exception {
        // Recorded in decision 0012, not fixed: no money is involved, and decision 0014 needs an error from
        // these paths to be JSON whatever the client asked for. What matters here: a 406, never a 500.
        mvc.perform(json(REGISTER, null, null).header("Accept", "application/xml")
                        .content("{\"email\":\"new@example.com\",\"password\":\"long-enough-password\"}"))
                .andExpect(status().isNotAcceptable())
                .andExpect(jsonPath("$.code").value("NOT_ACCEPTABLE"));
        assertThat(count("SELECT COUNT(*) FROM users WHERE email = 'new@example.com'"))
                .isEqualTo(1);
        mvc.perform(json(LOGIN, null, null).header("Accept", "application/xml")
                        .content("{\"email\":\"alice@example.com\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isNotAcceptable());
        assertQuietLog();
    }

    @Test
    void askingForTheErrorPageDirectly_is404_inTheStandardShape_notA500() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(get("/error"), post("/error"),
                get("/error").header("Accept", "text/html"), get("/error?status=500"))) {
            mvc.perform(request.header("Authorization", bearer(alice)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                    .andExpect(jsonPath("$.path").value("/error"));
        }
        mvc.perform(get("/error")).andExpect(status().isUnauthorized());   // and it is not public
        assertQuietLog();
    }

    // ---------------------------------------------------------------- odd text in fields that reach the database

    @Test
    void oddTextInLoginAndReceiverFields_isAnOrdinaryRejection() throws Exception {
        String longMultiByte = "é".repeat(72);   // 72 characters but 144 bytes, more than BCrypt reads
        for (String[] attempt : new String[][]{
                {"alice@example.com", longMultiByte}, {"ghost@example.com", longMultiByte},
                {"alice@example.com", "a\u0000b"}, {"alice@example.com\u0000x", PASSWORD},
                {"💰@example.com", PASSWORD}, {"ALICE@EXAMPLE.COM ", "wrong-password"},
                {"alice@example.com' OR '1'='1", PASSWORD}, {"é@example.com", PASSWORD},
                {"line\r\nbreak@example.com", PASSWORD}}) {
            login(attempt[0], attempt[1])
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        }
        for (String receiver : new String[]{"💰@example.com", "é@example.com", "bob@example.com' --",
                "a".repeat(64) + "@" + "b".repeat(180) + ".com"}) {
            MvcResult result = transfer(alice, "odd-receiver", receiver, "1.00").andReturn();
            assertThat(result.getResponse().getStatus()).as(receiver).isIn(400, 404);
        }
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(1);   // the funding
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("100.00");
        assertQuietLog();
        assertBooksBalance();
    }

    // ---------------------------------------------------------------- the catch-all stays honest

    @Test
    void aRealServerBug_isStill500_withNoInternalDetail_andIsLoggedAsAnErrorWithItsStackTrace() throws Exception {
        getAs(alice, "/api/v1/_test/boom")
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("Something went wrong."))
                .andExpect(jsonPath("$.details").isEmpty());

        List<ILoggingEvent> errors = logs.errors();
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0).getLevel()).isEqualTo(Level.ERROR);
        assertThat(errors.get(0).getThrowableProxy().getClassName()).isEqualTo(IllegalStateException.class.getName());
        assertThat(errors.get(0).getThrowableProxy().getMessage()).contains("internal detail");
    }

    @Test
    void aRequestTypeJacksonCannotBuild_isStill500_soTheDuplicateKeyFixDidNotHideServerBugs() throws Exception {
        // Same exception family as the duplicate-key finding (InvalidDefinitionException), but the server's fault.
        String body = mvc.perform(json("/api/v1/_test/unbuildable", alice, null).content("{\"value\":\"x\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("Unbuildable", "jackson", "Exception");
        assertThat(logs.errors()).hasSize(1);
        assertThat(logs.errors().get(0).getThrowableProxy()).isNotNull();
    }

    // ---------------------------------------------------------------- helpers

    /** A JSON POST. The token and the key are left out when null. */
    private MockHttpServletRequestBuilder json(String path, String token, String key) {
        MockHttpServletRequestBuilder request = post(path).contentType("application/json");
        if (token != null) {
            request.header("Authorization", bearer(token));
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return request;
    }

    /** A GET with the path and query sent exactly as written (MockMvc would otherwise encode the "%" again). */
    private ResultActions getAs(String token, String pathAndQuery) throws Exception {
        return mvc.perform(get(URI.create(pathAndQuery)).header("Authorization", bearer(token)));
    }

    private ResultActions send(String path, String token, String key, String body) throws Exception {
        return mvc.perform(json(path, token, key).content(body.getBytes(StandardCharsets.UTF_8)));
    }

    /** 400 in the standard error shape, with nothing internal in it. */
    private ResultActions rejected(ResultActions result) throws Exception {
        MvcResult r = result.andReturn();
        String what = r.getRequest().getMethod() + " " + r.getRequest().getRequestURI()
                + (r.getRequest().getQueryString() == null ? "" : "?" + r.getRequest().getQueryString())
                + " " + abbreviate(r.getRequest().getContentAsString());
        assertThat(r.getResponse().getStatus()).as(what).isEqualTo(400);
        String body = r.getResponse().getContentAsString();
        assertThat(mapper.readTree(body).path("code").asText()).as(what).isEqualTo("VALIDATION_FAILED");
        assertThat(body).as(what).doesNotContainIgnoringCase("exception").doesNotContain("jackson", "com.sparsh", "java.");
        return result;
    }

    private static String abbreviate(String s) {
        return s == null ? "" : s.length() <= 120 ? s : s.substring(0, 120) + "...";
    }

    /** Every table a request could have written to, and the one balance that matters. */
    private String storedState() {
        return "users=" + rowsIn("users") + " wallets=" + rowsIn("wallets") + " transactions=" + rowsIn("transactions")
                + " ledger=" + rowsIn("ledger_entries") + " audit=" + rowsIn("audit_logs")
                + " alice=" + balanceOf("alice@example.com").setScale(2) + " bob=" + balanceOf("bob@example.com").setScale(2);
    }

    private int rowsIn(String table) {
        return count("SELECT COUNT(*) FROM " + table);
    }

    private void assertNothingStored() {
        assertThat(storedState()).isEqualTo(stateBefore);
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo(new BigDecimal("100.00"));
    }

    /** The logging rule: bad input writes no ERROR line and no stack trace at any level. */
    private void assertQuietLog() {
        assertThat(logs.errors()).as("ERROR events").extracting(ILoggingEvent::getFormattedMessage).isEmpty();
        assertThat(logs.withStackTrace()).as("events with a stack trace")
                .extracting(e -> e.getLevel() + " " + e.getLoggerName() + " " + e.getFormattedMessage()).isEmpty();
    }
}
