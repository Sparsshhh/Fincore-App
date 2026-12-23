package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Decision 0032: request rate limits. Small limits so a test can reach them; every test uses its own client
 * addresses (and its own users), because the counters live in the running application and are not reset between tests.
 */
@TestPropertySource(properties = {
        "fincore.rate-limit.login-per-ip=3",
        "fincore.rate-limit.login-window=10m",
        "fincore.rate-limit.register-per-ip=2",
        "fincore.rate-limit.register-window=1h",
        "fincore.rate-limit.per-user=5",
        "fincore.rate-limit.per-user-window=10m",
        "fincore.rate-limit.movements-per-user=2",
        "fincore.rate-limit.movements-window=10m"})
class RateLimitIT extends AbstractIntegrationTest {

    private static final AtomicInteger NEXT_ADDRESS = new AtomicInteger(1);

    /** A client address nobody else in this run uses. */
    private static String freshAddress() {
        int n = NEXT_ADDRESS.getAndIncrement();
        return "10.77." + (n / 250) + "." + (n % 250 + 1);
    }

    private ResultActions loginFrom(String address, String email, String password) throws Exception {
        return mvc.perform(from(address, post("/api/v1/auth/login"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private ResultActions registerFrom(String address, String email) throws Exception {
        return mvc.perform(from(address, post("/api/v1/auth/register"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))));
    }

    private static MockHttpServletRequestBuilder from(String address, MockHttpServletRequestBuilder builder) {
        return builder.with(request -> {
            request.setRemoteAddr(address);
            return request;
        });
    }

    /** Registers and logs in from addresses of their own, so the user starts with a clean per-user allowance. */
    private String newUserToken(String email) throws Exception {
        registerFrom(freshAddress(), email).andExpect(status().isCreated());
        String body = loginFrom(freshAddress(), email, PASSWORD).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("accessToken").asText();
    }

    private ResultActions walletOf(String token) throws Exception {
        return mvc.perform(get("/api/v1/wallet").header("Authorization", "Bearer " + token));
    }

    // --- login and register: per client address ---

    @Test
    void loginIsLimitedPerAddress_andTheRefusalCarriesRetryAfterAndTheStandardBody() throws Exception {
        String address = freshAddress();
        for (int i = 0; i < 3; i++) {
            loginFrom(address, "nobody@example.com", PASSWORD).andExpect(status().isUnauthorized());
        }

        var refused = loginFrom(address, "nobody@example.com", PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andExpect(jsonPath("$.path").value("/api/v1/auth/login"))
                .andReturn();

        assertThat(Long.parseLong(refused.getResponse().getHeader("Retry-After"))).isBetween(1L, 600L);
        assertThat(refused.getResponse().getContentType()).startsWith("application/json");
    }

    @Test
    void anotherAddressIsNotAffected() throws Exception {
        String busy = freshAddress();
        for (int i = 0; i < 4; i++) {
            loginFrom(busy, "nobody@example.com", PASSWORD);
        }

        loginFrom(freshAddress(), "nobody@example.com", PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void ipv6AddressesInOne64ShareOneAllowance_andTheNext64HasItsOwn() throws Exception {
        for (String sameNetwork : new String[] {"2001:db8:1:2::1", "2001:db8:1:2::2", "2001:db8:1:2:aaaa::3"}) {
            loginFrom(sameNetwork, "nobody@example.com", PASSWORD).andExpect(status().isUnauthorized());
        }

        loginFrom("2001:db8:1:2:ffff:ffff:ffff:ffff", "nobody@example.com", PASSWORD)
                .andExpect(status().isTooManyRequests());
        loginFrom("2001:db8:1:3::1", "nobody@example.com", PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void aRefusedLoginDoesNoWork_noPasswordCheckNoAuditRowNoLockoutCount() throws Exception {
        String address = freshAddress();
        for (int i = 0; i < 3; i++) {
            loginFrom(address, "nobody@example.com", PASSWORD);
        }
        for (int i = 0; i < 5; i++) {
            loginFrom(address, "nobody@example.com", PASSWORD).andExpect(status().isTooManyRequests());
        }

        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGIN_FAILED'"))
                .isEqualTo(3);   // only the three that were let through
        assertThat(jdbc.queryForObject("SELECT attempts FROM login_throttle", Integer.class)).isEqualTo(3);
    }

    @Test
    void theLimitIsAppliedBeforeTheBodyIsRead_soGarbageFromALimitedAddressIsStillJust429() throws Exception {
        String address = freshAddress();
        for (int i = 0; i < 3; i++) {
            loginFrom(address, "nobody@example.com", PASSWORD);
        }

        mvc.perform(from(address, post("/api/v1/auth/login")).contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void aClientCannotEscapeTheLimitByInventingAnAddressInAHeader() throws Exception {
        String address = freshAddress();
        for (int i = 0; i < 3; i++) {
            loginFrom(address, "nobody@example.com", PASSWORD);
        }

        for (String spoofed : new String[] {"203.0.113.7", "198.51.100.9, 192.0.2.1"}) {
            mvc.perform(from(address, post("/api/v1/auth/login"))
                            .header("X-Forwarded-For", spoofed).header("X-Real-IP", spoofed).header("Forwarded", "for=" + spoofed)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("email", "nobody@example.com", "password", PASSWORD))))
                    .andExpect(status().isTooManyRequests());
        }
    }

    @Test
    void registrationIsLimitedPerAddress_separatelyFromLogin() throws Exception {
        String address = freshAddress();

        registerFrom(address, "r1@example.com").andExpect(status().isCreated());
        registerFrom(address, "r2@example.com").andExpect(status().isCreated());
        registerFrom(address, "r3@example.com")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));

        assertThat(count("SELECT COUNT(*) FROM users WHERE email = 'r3@example.com'"))
                .isZero();
        loginFrom(address, "r1@example.com", PASSWORD).andExpect(status().isOk());   // login has its own allowance
    }

    @Test
    void healthChecksAreNeverLimited() throws Exception {
        for (int i = 0; i < 30; i++) {
            mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        }
    }

    // --- the quota headers ---

    @Test
    void everyAnswerFromALimitedPathSaysWhereTheClientStands_allowedOrRefused() throws Exception {
        String address = freshAddress();

        var first = loginFrom(address, "nobody@example.com", PASSWORD).andReturn().getResponse();
        assertThat(first.getStatus()).isEqualTo(401);   // wrong credentials, but within the limit
        assertThat(first.getHeader("RateLimit-Limit")).isEqualTo("3");
        assertThat(first.getHeader("RateLimit-Remaining")).isEqualTo("2");
        assertThat(Long.parseLong(first.getHeader("RateLimit-Reset"))).isBetween(1L, 600L);
        assertThat(first.getHeader("Retry-After")).isNull();   // only a refusal says "wait"

        loginFrom(address, "nobody@example.com", PASSWORD);
        var third = loginFrom(address, "nobody@example.com", PASSWORD).andReturn().getResponse();
        assertThat(third.getHeader("RateLimit-Remaining")).isEqualTo("0");

        var refused = loginFrom(address, "nobody@example.com", PASSWORD).andReturn().getResponse();
        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(refused.getHeader("RateLimit-Limit")).isEqualTo("3");
        assertThat(refused.getHeader("RateLimit-Remaining")).isEqualTo("0");
        assertThat(Long.parseLong(refused.getHeader("Retry-After"))).isBetween(1L, 600L);
    }

    @Test
    void aMovementReportsTheTighterOfItsTwoLimits_andAReadReportsTheGeneralOne() throws Exception {
        String token = newUserToken("ann@example.com");

        var read = walletOf(token).andReturn().getResponse();
        assertThat(read.getHeader("RateLimit-Limit")).isEqualTo("5");   // per-user limit; one request used by the read
        assertThat(read.getHeader("RateLimit-Remaining")).isEqualTo("4");

        var deposit = deposit(token, "k1", "10.00").andReturn().getResponse();
        assertThat(deposit.getStatus()).isEqualTo(200);
        assertThat(deposit.getHeader("RateLimit-Limit")).isEqualTo("2");       // the movement limit is the tighter one
        assertThat(deposit.getHeader("RateLimit-Remaining")).isEqualTo("1");
    }

    @Test
    void everyRefusalIsCounted_byTheLimiterThatRefused() throws Exception {
        double login = counterValue("fincore.ratelimit.rejected", "limiter", "login");
        double register = counterValue("fincore.ratelimit.rejected", "limiter", "register");
        double user = counterValue("fincore.ratelimit.rejected", "limiter", "user");
        double movements = counterValue("fincore.ratelimit.rejected", "limiter", "movements");

        String address = freshAddress();
        for (int i = 0; i < 4; i++) {
            loginFrom(address, "nobody@example.com", PASSWORD);   // the 4th is refused
        }
        String regAddress = freshAddress();
        for (int i = 0; i < 3; i++) {
            registerFrom(regAddress, "m" + i + "@example.com");   // the 3rd is refused
        }
        String token = newUserToken("ann@example.com");
        deposit(token, "k1", "1.00");
        deposit(token, "k2", "1.00");
        deposit(token, "k3", "1.00");                              // refused by the movement limit
        for (int i = 0; i < 4; i++) {
            walletOf(token);                                       // the general limit (5) runs out in here
        }

        assertThat(counterValue("fincore.ratelimit.rejected", "limiter", "login")).isEqualTo(login + 1);
        assertThat(counterValue("fincore.ratelimit.rejected", "limiter", "register")).isEqualTo(register + 1);
        assertThat(counterValue("fincore.ratelimit.rejected", "limiter", "movements")).isEqualTo(movements + 1);
        assertThat(counterValue("fincore.ratelimit.rejected", "limiter", "user")).isGreaterThan(user);
    }

    // --- authenticated requests: per user ---

    @Test
    void everyAuthenticatedCallCountsAgainstTheUser_andTheNextOneIsRefused() throws Exception {
        String token = newUserToken("ann@example.com");

        for (int i = 0; i < 5; i++) {
            walletOf(token).andExpect(status().isOk());
        }
        var refused = walletOf(token)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andReturn();

        assertThat(Long.parseLong(refused.getResponse().getHeader("Retry-After"))).isBetween(1L, 600L);
    }

    @Test
    void oneUsersTrafficDoesNotUseUpAnotherUsersAllowance() throws Exception {
        String ann = newUserToken("ann@example.com");
        String bob = newUserToken("bob@example.com");
        for (int i = 0; i < 6; i++) {
            walletOf(ann);
        }

        walletOf(ann).andExpect(status().isTooManyRequests());
        walletOf(bob).andExpect(status().isOk());
    }

    @Test
    void requestsWithoutAValidToken_areAnswered401_andChargeNobody() throws Exception {
        String token = newUserToken("ann@example.com");

        for (int i = 0; i < 20; i++) {
            mvc.perform(get("/api/v1/wallet")).andExpect(status().isUnauthorized());
            mvc.perform(get("/api/v1/wallet").header("Authorization", "Bearer garbage")).andExpect(status().isUnauthorized());
        }

        walletOf(token).andExpect(status().isOk());   // ann's allowance is untouched
    }

    @Test
    void moneyMovementsHaveAStricterLimitOfTheirOwn_andReadingStillWorksAfterIt() throws Exception {
        String token = newUserToken("ann@example.com");

        deposit(token, "k1", "10.00").andExpect(status().isOk());
        deposit(token, "k2", "10.00").andExpect(status().isOk());
        deposit(token, "k3", "10.00")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
        withdraw(token, "k4", "1.00").andExpect(status().isTooManyRequests());   // movements share one allowance

        walletOf(token).andExpect(status().isOk());   // the general allowance (5) is not used up
        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("20");   // the refused ones moved nothing
        assertBooksBalance();
    }

    @Test
    void aRefusedMovementIsNotRecordedAnywhere() throws Exception {
        String token = newUserToken("ann@example.com");
        deposit(token, "k1", "10.00");
        deposit(token, "k2", "10.00");
        int transactions = count("SELECT COUNT(*) FROM transactions");

        deposit(token, "k3", "10.00").andExpect(status().isTooManyRequests());

        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(transactions);
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE idempotency_key = 'k3'"))
                .isZero();
    }
}
