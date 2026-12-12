package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import com.sparsh.fincore.support.ConcurrentRunner;
import com.sparsh.fincore.support.ConcurrentRunner.Outcome;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.RepeatedTest;

/**
 * These tests prove the wallet row lock. If findByIdForUpdate were a plain read, parallel deposits would
 * lose updates and parallel withdrawals would overdraw (or hit the balance CHECK and return 500).
 * Each test is repeated, because a race can pass on a lucky run.
 */
class DepositWithdrawConcurrencyIT extends AbstractIntegrationTest {

    private static final String SYSTEM_EMAIL = "system@fincore.internal";
    private static final int TASKS = 20;

    private int status(String token, boolean deposit, String key, String amount) throws Exception {
        var result = deposit ? deposit(token, key, amount) : withdraw(token, key, amount);
        return result.andReturn().getResponse().getStatus();
    }

    @RepeatedTest(3)
    void parallelDepositsWithDistinctKeys_neverLoseAnUpdate() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);

        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < TASKS; i++) {
            String key = "dep-" + i;
            tasks.add(() -> status(token, true, key, "10.00"));
        }
        List<Outcome<Integer>> outcomes = ConcurrentRunner.runTogether(tasks);

        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.error()).isNull();
            assertThat(o.value()).isEqualTo(200);
        });
        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("200");
        assertThat(balanceOf(SYSTEM_EMAIL)).isEqualByComparingTo("-200");
        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isEqualTo(TASKS * 2);
        assertBooksBalance();
    }

    @RepeatedTest(3)
    void parallelWithdrawalsAgainstASmallerBalance_neverOverdraw() throws Exception {
        String token = registerAndLogin("ben@example.com", PASSWORD);
        deposit(token, "seed", "100.00").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < TASKS; i++) {
            String key = "wd-" + i;
            tasks.add(() -> status(token, false, key, "10.00"));
        }
        List<Outcome<Integer>> outcomes = ConcurrentRunner.runTogether(tasks);

        long succeeded = outcomes.stream().filter(o -> !o.failed() && o.value() == 200).count();
        long rejected = outcomes.stream().filter(o -> !o.failed() && o.value() == 422).count();
        // Balance 100 and 20 withdrawals of 10: exactly 10 can succeed, and nothing else (no 500, no 503).
        assertThat(succeeded).isEqualTo(10);
        assertThat(rejected).isEqualTo(10);
        assertThat(succeeded + rejected).isEqualTo(TASKS);

        assertThat(balanceOf("ben@example.com")).isEqualByComparingTo("0");
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE status = 'FAILED'"))
                .isEqualTo(10);
        assertBooksBalance();
    }

    @RepeatedTest(3)
    void twoUsersMovingMoneyAtOnce_contendForTheSystemWallet_andStayCorrect() throws Exception {
        String a = registerAndLogin("cat@example.com", PASSWORD);
        String b = registerAndLogin("dan@example.com", PASSWORD);
        deposit(a, "seed", "100.00").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        deposit(b, "seed", "100.00").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        // Each user: 10 withdrawals of 10 and 10 deposits of 5, all at once. Even if every withdrawal ran
        // first, the balance would only reach exactly 0, so every request must succeed.
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            int n = i;
            tasks.add(() -> status(a, false, "a-wd-" + n, "10.00"));
            tasks.add(() -> status(a, true, "a-dep-" + n, "5.00"));
            tasks.add(() -> status(b, false, "b-wd-" + n, "10.00"));
            tasks.add(() -> status(b, true, "b-dep-" + n, "5.00"));
        }
        List<Outcome<Integer>> outcomes = ConcurrentRunner.runTogether(tasks);

        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.error()).isNull();
            assertThat(o.value()).isEqualTo(200);
        });
        assertThat(balanceOf("cat@example.com")).isEqualByComparingTo("50");
        assertThat(balanceOf("dan@example.com")).isEqualByComparingTo("50");
        assertThat(balanceOf(SYSTEM_EMAIL)).isEqualByComparingTo("-100");
        assertBooksBalance();
    }
}
