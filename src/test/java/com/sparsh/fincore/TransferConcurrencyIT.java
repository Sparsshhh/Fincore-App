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
 * The heart of the project: money stays correct under concurrency. Each test starts all its requests at the same
 * moment behind a latch and is repeated, because a race or a deadlock can hide on a lucky run.
 * A deadlock would show up here as a 503 (TRY_AGAIN) or a 500, and every assertion below demands exact counts.
 */
class TransferConcurrencyIT extends AbstractIntegrationTest {

    private static long count(List<Outcome<Integer>> outcomes, int status) {
        return outcomes.stream().filter(o -> !o.failed() && o.value() == status).count();
    }

    @RepeatedTest(5)
    void concurrentDrain_neverOverdraws_andSuccessesPlusFailuresEqualAttempts() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        registerAndLogin("carol@example.com", PASSWORD);
        fund(alice, "100.00");

        int attempts = 30;   // 30 transfers of 10 against a balance of 100, to two different receivers
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            int n = i;
            String receiver = n % 2 == 0 ? "bob@example.com" : "carol@example.com";
            tasks.add(() -> statusOf(transfer(alice, "drain-" + n, receiver, "10.00")));
        }
        List<Outcome<Integer>> outcomes = ConcurrentRunner.runTogether(tasks);

        assertThat(outcomes).noneMatch(Outcome::failed);
        assertThat(count(outcomes, 200)).isEqualTo(10);   // exactly the balance, no more
        assertThat(count(outcomes, 422)).isEqualTo(20);   // everything else is a clean rejection, not 500 or 503
        assertThat(count(outcomes, 200) + count(outcomes, 422)).isEqualTo(attempts);

        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("0");   // never negative
        assertThat(balanceOf("bob@example.com").add(balanceOf("carol@example.com"))).isEqualByComparingTo("100");
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE status = 'FAILED'"))
                .isEqualTo(20);
        assertBooksBalance();
    }

    @RepeatedTest(5)
    void oppositeDirectionsAtTheSameMoment_neverDeadlock() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        String bob = registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "100.00");
        fund(bob, "100.00");

        // A pays B and B pays A at the same time. If each locked its own wallet first they would deadlock;
        // locking the lower wallet id first makes them queue.
        int each = 20;
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < each; i++) {
            int n = i;
            tasks.add(() -> statusOf(transfer(alice, "a-" + n, "bob@example.com", "1.00")));
            tasks.add(() -> statusOf(transfer(bob, "b-" + n, "alice@example.com", "1.00")));
        }
        List<Outcome<Integer>> outcomes = ConcurrentRunner.runTogether(tasks);

        assertThat(outcomes).noneMatch(Outcome::failed);
        assertThat(count(outcomes, 200)).isEqualTo(each * 2L);   // every one succeeds: no 503 deadlock, no 500
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("100");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("100");
        assertBooksBalance();
    }

    @RepeatedTest(5)
    void aCycleOfThreeWallets_neverDeadlocks() throws Exception {
        String a = registerAndLogin("alice@example.com", PASSWORD);
        String b = registerAndLogin("bob@example.com", PASSWORD);
        String c = registerAndLogin("carol@example.com", PASSWORD);
        fund(a, "100.00");
        fund(b, "100.00");
        fund(c, "100.00");

        // A->B, B->C, C->A all at once: the classic circular wait if locks were taken sender-first.
        int each = 15;
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < each; i++) {
            int n = i;
            tasks.add(() -> statusOf(transfer(a, "ab-" + n, "bob@example.com", "1.00")));
            tasks.add(() -> statusOf(transfer(b, "bc-" + n, "carol@example.com", "1.00")));
            tasks.add(() -> statusOf(transfer(c, "ca-" + n, "alice@example.com", "1.00")));
        }
        List<Outcome<Integer>> outcomes = ConcurrentRunner.runTogether(tasks);

        assertThat(outcomes).noneMatch(Outcome::failed);
        assertThat(count(outcomes, 200)).isEqualTo(each * 3L);
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("100");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("100");
        assertThat(balanceOf("carol@example.com")).isEqualByComparingTo("100");
        assertBooksBalance();
    }

    @RepeatedTest(5)
    void transfersAndWithdrawalsFromTheSameWallet_shareOneBalance() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "100.00");

        // 10 transfers and 10 withdrawals of 10 against 100: exactly 10 of the 20 can succeed, in any mix.
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            int n = i;
            tasks.add(() -> statusOf(transfer(alice, "t-" + n, "bob@example.com", "10.00")));
            tasks.add(() -> statusOf(withdraw(alice, "w-" + n, "10.00")));
        }
        List<Outcome<Integer>> outcomes = ConcurrentRunner.runTogether(tasks);

        assertThat(outcomes).noneMatch(Outcome::failed);
        assertThat(count(outcomes, 200)).isEqualTo(10);
        assertThat(count(outcomes, 422)).isEqualTo(10);
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("0");
        assertBooksBalance();
    }

    @RepeatedTest(5)
    void sameKeyInParallel_movesMoneyOnce_andEveryCallerGetsTheSameResponse() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "100.00");

        int callers = 6;
        List<Callable<String[]>> tasks = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            tasks.add(() -> {
                var response = transfer(alice, "same-key", "bob@example.com", "25.00").andReturn().getResponse();
                return new String[]{String.valueOf(response.getStatus()), response.getContentAsString()};
            });
        }
        List<Outcome<String[]>> outcomes = ConcurrentRunner.runTogether(tasks);

        assertThat(outcomes).noneMatch(Outcome::failed);
        assertThat(outcomes).allSatisfy(o -> assertThat(o.value()[0]).isEqualTo("200"));
        assertThat(outcomes.stream().map(o -> o.value()[1]).distinct().count()).as("identical bodies").isEqualTo(1);
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("75");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("25");
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE type = 'TRANSFER'"))
                .isEqualTo(1);
        assertBooksBalance();
    }
}
