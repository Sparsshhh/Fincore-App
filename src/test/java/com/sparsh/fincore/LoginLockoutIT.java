package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.auth.LoginThrottle;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import com.sparsh.fincore.support.ConcurrentRunner;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Decision 0032: the login lockout. Real defaults (5 attempts, then a 15 minute lock); the rest of the suite
 * lifts the limit out of the way. "Time passing" is simulated by moving the stored timestamps back, so nothing
 * here sleeps.
 */
@TestPropertySource(properties = {
        "fincore.login-lockout.max-attempts=5",
        "fincore.login-lockout.window=15m",
        "fincore.login-lockout.lock-duration=15m"})
class LoginLockoutIT extends AbstractIntegrationTest {

    private static final String WRONG = "wrong-wrong-wrong";

    @Autowired
    LoginThrottle throttle;

    private int statusOf(String email, String password) throws Exception {
        return login(email, password).andReturn().getResponse().getStatus();
    }

    private void wrongAttempts(String email, int times) throws Exception {
        for (int i = 0; i < times; i++) {
            assertThat(statusOf(email, WRONG)).as("wrong attempt %d", i + 1).isEqualTo(401);
        }
    }

    /** Pretends the lock and the window ended a minute ago. */
    private void letTheLockExpire() {
        jdbc.update("UPDATE login_throttle SET locked_until = NOW(6) - INTERVAL 1 MINUTE, "
                + "window_started_at = NOW(6) - INTERVAL 1 HOUR");
    }

    @Test
    void theFiveAllowedWrongAttemptsAreAnswered401_theSixthIsLockedWith429AndRetryAfter() throws Exception {
        register("ann@example.com", PASSWORD);
        wrongAttempts("ann@example.com", 5);

        MvcResult sixth = login("ann@example.com", WRONG)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_LOGIN_ATTEMPTS"))
                .andReturn();

        long retryAfter = Long.parseLong(sixth.getResponse().getHeader("Retry-After"));
        assertThat(retryAfter).isBetween(14L * 60, 15L * 60);
    }

    /**
     * Times are stored as UTC wall-clock. Checked against the DATABASE's own clock, so a time-zone slip in the code
     * (this test machine is not in UTC) shows up as a number of hours, not a flaky second.
     */
    @Test
    void theLockEndTimeIsStoredInUtc_fifteenMinutesAhead_byTheDatabasesOwnClock() throws Exception {
        register("ann@example.com", PASSWORD);
        wrongAttempts("ann@example.com", 5);
        login("ann@example.com", WRONG).andExpect(status().isTooManyRequests());

        Integer secondsAhead = jdbc.queryForObject(
                "SELECT TIMESTAMPDIFF(SECOND, NOW(6), locked_until) FROM login_throttle", Integer.class);

        assertThat(secondsAhead).isBetween(14 * 60, 15 * 60);
    }

    @Test
    void theLockoutIsCounted_failedAttemptsTheLockItselfAndTheAttemptsRefusedWhileLocked() throws Exception {
        register("ann@example.com", PASSWORD);
        double failed = counterValue("fincore.logins", "outcome", "failed");
        double locked = counterValue("fincore.logins", "outcome", "locked");
        double blocked = counterValue("fincore.logins", "outcome", "blocked");

        wrongAttempts("ann@example.com", 5);
        assertThat(statusOf("ann@example.com", WRONG)).isEqualTo(429);   // starts the lock
        assertThat(statusOf("ann@example.com", PASSWORD)).isEqualTo(429);
        assertThat(statusOf("ann@example.com", WRONG)).isEqualTo(429);

        assertThat(counterValue("fincore.logins", "outcome", "failed")).isEqualTo(failed + 5);
        assertThat(counterValue("fincore.logins", "outcome", "locked")).isEqualTo(locked + 1);
        assertThat(counterValue("fincore.logins", "outcome", "blocked")).isEqualTo(blocked + 2);
    }

    @Test
    void whileLocked_theRightPasswordIsRefusedToo_andNoTokenIsIssued() throws Exception {
        register("ann@example.com", PASSWORD);
        wrongAttempts("ann@example.com", 5);

        login("ann@example.com", PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_LOGIN_ATTEMPTS"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGIN_SUCCESS'")).isZero();
    }

    @Test
    void theLockIsAuditedOnce_theRefusedAttemptsAreNotLoggedOneByOne() throws Exception {
        register("ann@example.com", PASSWORD);
        wrongAttempts("ann@example.com", 5);
        for (int i = 0; i < 10; i++) {
            assertThat(statusOf("ann@example.com", WRONG)).isEqualTo(429);
        }

        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGIN_FAILED'")).isEqualTo(5);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGIN_LOCKED'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGIN_LOCKED' AND user_id IS NOT NULL"))
                .isEqualTo(1);   // a real account: the row says whose
    }

    @Test
    void anUnknownEmailIsLockedExactlyLikeAKnownOne_soTheLockRevealsNothingAboutWhoIsRegistered() throws Exception {
        register("known@example.com", PASSWORD);

        List<String> known = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            known.add(summary(login("known@example.com", WRONG).andReturn()));
            unknown.add(summary(login("nobody@example.com", WRONG).andReturn()));
        }

        assertThat(unknown).isEqualTo(known);
        assertThat(known.subList(0, 5)).allMatch(s -> s.startsWith("401 INVALID_CREDENTIALS"));
        assertThat(known.subList(5, 8)).allMatch(s -> s.startsWith("429 TOO_MANY_LOGIN_ATTEMPTS"));
        // The audit row for the unknown email has no user, like its failed logins.
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGIN_LOCKED' AND user_id IS NULL"))
                .isEqualTo(1);
    }

    private String summary(MvcResult result) throws Exception {
        var node = mapper.readTree(result.getResponse().getContentAsString());
        return result.getResponse().getStatus() + " " + node.get("code").asText();
    }

    @Test
    void whenTheLockEnds_theRightPasswordWorksAgain_andTheThrottleRowIsGone() throws Exception {
        register("ann@example.com", PASSWORD);
        wrongAttempts("ann@example.com", 5);
        assertThat(statusOf("ann@example.com", PASSWORD)).isEqualTo(429);

        letTheLockExpire();

        assertThat(statusOf("ann@example.com", PASSWORD)).isEqualTo(200);
        assertThat(count("SELECT COUNT(*) FROM login_throttle")).isZero();
    }

    @Test
    void whenTheLockEnds_aWrongGuessStartsAFreshAllowance_notAnInstantRelock() throws Exception {
        register("ann@example.com", PASSWORD);
        wrongAttempts("ann@example.com", 5);
        assertThat(statusOf("ann@example.com", WRONG)).isEqualTo(429);

        letTheLockExpire();

        wrongAttempts("ann@example.com", 5);                                   // five more, answered 401
        assertThat(statusOf("ann@example.com", WRONG)).isEqualTo(429);         // and then locked again
    }

    @Test
    void aSuccessfulLoginResetsTheCount() throws Exception {
        register("ann@example.com", PASSWORD);

        wrongAttempts("ann@example.com", 4);
        assertThat(statusOf("ann@example.com", PASSWORD)).isEqualTo(200);
        assertThat(count("SELECT COUNT(*) FROM login_throttle")).isZero();
        wrongAttempts("ann@example.com", 4);   // would have been locked on the 2nd of these without the reset

        assertThat(statusOf("ann@example.com", PASSWORD)).isEqualTo(200);
    }

    @Test
    void differentSpellingsOfTheSameEmailShareOneCounter() throws Exception {
        register("ann@example.com", PASSWORD);

        assertThat(statusOf("ann@example.com", WRONG)).isEqualTo(401);
        assertThat(statusOf("ANN@example.com", WRONG)).isEqualTo(401);
        assertThat(statusOf("  Ann@Example.com ", WRONG)).isEqualTo(401);
        assertThat(statusOf("ann@EXAMPLE.com", WRONG)).isEqualTo(401);
        assertThat(statusOf("ANN@EXAMPLE.COM", WRONG)).isEqualTo(401);

        assertThat(statusOf("ann@example.com", PASSWORD)).isEqualTo(429);
        assertThat(count("SELECT COUNT(*) FROM login_throttle")).isEqualTo(1);
    }

    @Test
    void lockingOneAccountLeavesEveryoneElseAlone() throws Exception {
        register("ann@example.com", PASSWORD);
        register("bob@example.com", PASSWORD);
        wrongAttempts("ann@example.com", 5);
        assertThat(statusOf("ann@example.com", WRONG)).isEqualTo(429);

        assertThat(statusOf("bob@example.com", PASSWORD)).isEqualTo(200);
    }

    @Test
    void nothingTheClientTypedIsStored_onlyAHashOfIt() throws Exception {
        // People paste their password into the email box. It must not end up in the database.
        String typed = "my-secret-Passw0rd!";
        for (int i = 0; i < 3; i++) {
            login(typed, WRONG);
        }

        List<String> keys = jdbc.queryForList("SELECT key_hash FROM login_throttle", String.class);
        assertThat(keys).hasSize(1);
        assertThat(keys.get(0)).matches("[0-9a-f]{64}").doesNotContain("secret");
    }

    @Test
    void aBurstOfParallelGuessesCannotSlipPastTheLimit() throws Exception {
        register("ann@example.com", PASSWORD);

        // 40 wrong guesses arrive at the same moment. A lock that only counted failures AFTER checking the
        // password would let all 40 through. Counting first, under a row lock, lets exactly 5 be checked.
        List<Callable<Integer>> guesses = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            guesses.add(() -> statusOf("ann@example.com", WRONG));
        }
        var outcomes = ConcurrentRunner.runTogether(guesses);

        long answered401 = outcomes.stream().filter(o -> !o.failed() && o.value() == 401).count();
        long answered429 = outcomes.stream().filter(o -> !o.failed() && o.value() == 429).count();
        assertThat(outcomes).noneMatch(ConcurrentRunner.Outcome::failed);
        assertThat(answered401).isEqualTo(5);
        assertThat(answered429).isEqualTo(35);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGIN_FAILED'")).isEqualTo(5);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGIN_LOCKED'")).isEqualTo(1);
    }

    @Test
    void theCleanUpRemovesFinishedRows_butKeepsActiveCountsAndActiveLocks() {
        String old = "a".repeat(64), recent = "b".repeat(64), locked = "c".repeat(64), expired = "d".repeat(64);
        jdbc.update("INSERT INTO login_throttle VALUES (?, 3, NOW(6) - INTERVAL 2 HOUR, NULL)", old);
        jdbc.update("INSERT INTO login_throttle VALUES (?, 3, NOW(6) - INTERVAL 1 MINUTE, NULL)", recent);
        jdbc.update("INSERT INTO login_throttle VALUES (?, 0, NOW(6) - INTERVAL 20 MINUTE, NOW(6) + INTERVAL 5 MINUTE)",
                locked);   // its window ended, but the lock is still running
        jdbc.update("INSERT INTO login_throttle VALUES (?, 0, NOW(6) - INTERVAL 2 HOUR, NOW(6) - INTERVAL 1 HOUR)",
                expired);

        int removed = throttle.purgeStale();

        assertThat(removed).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT key_hash FROM login_throttle", String.class))
                .containsExactlyInAnyOrder(recent, locked);
    }
}
