package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class DepositWithdrawIT extends AbstractIntegrationTest {

    private static final String SYSTEM_EMAIL = "system@fincore.internal";

    @Test
    void deposit_writesTwoSidedEntriesAgainstTheSystemWallet() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);

        deposit(token, "dep-1", "100.00")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("DEPOSIT"))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.direction").value("RECEIVED"))
                .andExpect(jsonPath("$.amount").value("100.00"))
                .andExpect(jsonPath("$.counterpartyEmail").doesNotExist())
                .andExpect(jsonPath("$.completedAt").exists());

        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("100");
        assertThat(balanceOf(SYSTEM_EMAIL)).isEqualByComparingTo("-100");

        List<Map<String, Object>> entries = jdbc.queryForList(
                "SELECT wallet_id, direction, amount, balance_after FROM ledger_entries ORDER BY id");
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).get("direction")).isEqualTo("DEBIT");
        assertThat(entries.get(0).get("wallet_id")).isEqualTo(systemShardOf("ann@example.com"));   // decision 0034
        assertThat((BigDecimal) entries.get(0).get("balance_after")).isEqualByComparingTo("-100");
        assertThat(entries.get(1).get("direction")).isEqualTo("CREDIT");
        assertThat(entries.get(1).get("wallet_id")).isEqualTo(walletIdOf("ann@example.com"));
        assertThat((BigDecimal) entries.get(1).get("balance_after")).isEqualByComparingTo("100");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'MOVEMENT_COMPLETED'", Integer.class)).isEqualTo(1);
        assertBooksBalance();
    }

    @Test
    void withdraw_reducesTheBalance_andPaysTheSystemWallet() throws Exception {
        String token = registerAndLogin("ben@example.com", PASSWORD);
        deposit(token, "dep-1", "100.00").andExpect(status().isOk());

        withdraw(token, "wd-1", "40.25")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("WITHDRAWAL"))
                .andExpect(jsonPath("$.direction").value("SENT"));

        assertThat(balanceOf("ben@example.com")).isEqualByComparingTo("59.75");
        assertThat(balanceOf(SYSTEM_EMAIL)).isEqualByComparingTo("-59.75");
        assertBooksBalance();
    }

    @Test
    void withdraw_moreThanTheBalance_isStoredAsFailed_withNoLedgerEntries() throws Exception {
        String token = registerAndLogin("cat@example.com", PASSWORD);
        deposit(token, "dep-1", "10.00").andExpect(status().isOk());

        withdraw(token, "wd-1", "10.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));

        Map<String, Object> failed = jdbc.queryForMap(
                "SELECT status, failure_reason FROM transactions WHERE idempotency_key = 'wd-1'");
        assertThat(failed.get("status")).isEqualTo("FAILED");
        assertThat(failed.get("failure_reason")).isEqualTo("INSUFFICIENT_BALANCE");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_entries le JOIN transactions t ON t.id = le.transaction_id "
                        + "WHERE t.idempotency_key = 'wd-1'", Integer.class)).isZero();
        assertThat(balanceOf("cat@example.com")).isEqualByComparingTo("10");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'MOVEMENT_FAILED'", Integer.class)).isEqualTo(1);
        assertBooksBalance();
    }

    @Test
    void withdrawExactlyTheBalance_isAllowed() throws Exception {
        String token = registerAndLogin("dan@example.com", PASSWORD);
        deposit(token, "dep-1", "25.50").andExpect(status().isOk());

        withdraw(token, "wd-1", "25.5").andExpect(status().isOk());

        assertThat(balanceOf("dan@example.com")).isEqualByComparingTo("0");
        assertBooksBalance();
    }

    @Test
    void sameKeySameRequest_returnsTheStoredResult_andMovesMoneyOnce() throws Exception {
        String token = registerAndLogin("eve@example.com", PASSWORD);

        String firstBody = deposit(token, "dep-1", "50.00")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String secondBody = deposit(token, "dep-1", "50")    // 50 and 50.00 are the same request
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        // A replay returns exactly the same body as the first response, byte for byte.
        assertThat(secondBody).isEqualTo(firstBody);
        assertThat(firstBody).contains("\"amount\":\"50.00\"");   // a string, so no client can turn 50.00 into 50.0
        assertThat(balanceOf("eve@example.com")).isEqualByComparingTo("50");
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isEqualTo(2);
        assertBooksBalance();
    }

    @Test
    void sameKeyDifferentRequest_isRejectedWithIdempotencyKeyReused() throws Exception {
        String token = registerAndLogin("fay@example.com", PASSWORD);
        deposit(token, "dep-1", "50.00").andExpect(status().isOk());

        deposit(token, "dep-1", "51.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        withdraw(token, "dep-1", "50.00")   // same key, different type
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertThat(balanceOf("fay@example.com")).isEqualByComparingTo("50");
        assertBooksBalance();
    }

    @Test
    void sameKeyAfterAFailedResult_returnsTheSameRejection_andANewKeyIsNeededToRetry() throws Exception {
        String token = registerAndLogin("gus@example.com", PASSWORD);

        withdraw(token, "wd-1", "5.00").andExpect(status().isUnprocessableEntity());
        deposit(token, "dep-1", "100.00").andExpect(status().isOk());

        // Money is there now, but the old key still replays the old rejection.
        withdraw(token, "wd-1", "5.00")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
        assertThat(balanceOf("gus@example.com")).isEqualByComparingTo("100");

        withdraw(token, "wd-2", "5.00").andExpect(status().isOk());
        assertThat(balanceOf("gus@example.com")).isEqualByComparingTo("95");
        assertBooksBalance();
    }

    @Test
    void theSameKeyUsedByTwoUsers_doesNotClash() throws Exception {
        String a = registerAndLogin("hal@example.com", PASSWORD);
        String b = registerAndLogin("ida@example.com", PASSWORD);

        deposit(a, "shared-key", "10.00").andExpect(status().isOk());
        deposit(b, "shared-key", "20.00").andExpect(status().isOk());

        assertThat(balanceOf("hal@example.com")).isEqualByComparingTo("10");
        assertThat(balanceOf("ida@example.com")).isEqualByComparingTo("20");
        assertBooksBalance();
    }

    @Test
    void missingOrMalformedIdempotencyKey_returns400_andStoresNothing() throws Exception {
        String token = registerAndLogin("jon@example.com", PASSWORD);

        deposit(token, null, "10.00")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"));
        deposit(token, "has spaces!", "10.00").andExpect(status().isBadRequest());
        deposit(token, "x".repeat(65), "10.00").andExpect(status().isBadRequest());

        assertThat(count("SELECT COUNT(*) FROM transactions")).isZero();
    }

    @Test
    void invalidAmounts_areRejectedAtTheDto_andStoreNothing() throws Exception {
        String token = registerAndLogin("kim@example.com", PASSWORD);

        for (Object bad : new Object[]{"0", "0.00", "-5", "10.123", "abc", "1234567890123456"}) {   // last: 16 integer digits
            deposit(token, "k-" + bad, bad)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        withdraw(token, "k-missing", "").andExpect(status().isBadRequest());

        assertThat(count("SELECT COUNT(*) FROM transactions")).isZero();
        assertThat(balanceOf("kim@example.com")).isEqualByComparingTo("0");
    }

    @Test
    void movementEndpoints_requireAToken() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/wallet/deposit")
                        .contentType("application/json").content("{\"amount\":\"10\"}").header("Idempotency-Key", "k"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anySequenceOfDepositsAndWithdrawals_keepsTheBooksBalanced() throws Exception {
        String token = registerAndLogin("lee@example.com", PASSWORD);
        BigDecimal expected = BigDecimal.ZERO;
        java.util.Random random = new java.util.Random(42);   // fixed seed: the same sequence every run

        for (int i = 0; i < 60; i++) {
            BigDecimal amount = BigDecimal.valueOf(1 + random.nextInt(5000), 2);   // 0.01 .. 50.00
            if (random.nextBoolean()) {
                deposit(token, "seq-" + i, amount).andExpect(status().isOk());
                expected = expected.add(amount);
            } else if (expected.compareTo(amount) >= 0) {
                withdraw(token, "seq-" + i, amount).andExpect(status().isOk());
                expected = expected.subtract(amount);
            } else {
                withdraw(token, "seq-" + i, amount).andExpect(status().isUnprocessableEntity());
            }
        }

        assertThat(balanceOf("lee@example.com")).isEqualByComparingTo(expected);
        assertThat(balanceOf(SYSTEM_EMAIL)).isEqualByComparingTo(expected.negate());
        assertBooksBalance();
    }

    @Test
    void sameKeyInParallel_movesMoneyOnce_andBothCallersGetTheSameResponse() throws Exception {
        String token = registerAndLogin("mia@example.com", PASSWORD);
        int callers = 4;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String[]>> futures = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            futures.add(pool.submit(() -> {
                start.await();   // all threads begin together
                var response = deposit(token, "par-1", "75.00").andReturn().getResponse();
                return new String[]{String.valueOf(response.getStatus()), response.getContentAsString()};
            }));
        }
        start.countDown();

        List<String[]> results = new ArrayList<>();
        for (Future<String[]> f : futures) {
            results.add(f.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);

        assertThat(results).allSatisfy(r -> assertThat(r[0]).isEqualTo("200"));
        long distinctTransactionIds = results.stream().map(r -> readId(r[1])).distinct().count();
        assertThat(distinctTransactionIds).isEqualTo(1);
        assertThat(results.stream().map(r -> r[1]).distinct().count()).as("identical bodies").isEqualTo(1);
        assertThat(balanceOf("mia@example.com")).isEqualByComparingTo("75");
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(1);
        assertBooksBalance();
    }

    @Test
    void anAmountAboveTheRequestMaximum_isRejected_andTheMaximumItselfIsAllowed() throws Exception {
        String token = registerAndLogin("max@example.com", PASSWORD);

        deposit(token, "k1", "1000000000.01")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        deposit(token, "k2", "1000000000.00").andExpect(status().isOk());

        assertThat(balanceOf("max@example.com")).isEqualByComparingTo("1000000000");
        assertBooksBalance();
    }

    @Test
    void aDepositThatWouldPassTheBalanceCeiling_isRejectedAsABusinessError_not500() throws Exception {
        String token = registerAndLogin("cap@example.com", PASSWORD);
        // Put the wallet right below the 1e12 ceiling directly in the database. This bypasses the ledger,
        // so this test deliberately does not call assertBooksBalance().
        jdbc.update("UPDATE wallets SET balance = 999999999999.00 WHERE id = ?", walletIdOf("cap@example.com"));

        deposit(token, "k1", "1.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BALANCE_LIMIT_EXCEEDED"));
        assertThat(balanceOf("cap@example.com")).isEqualByComparingTo("999999999999");
        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isZero();

        deposit(token, "k2", "1.00").andExpect(status().isOk());   // exactly the ceiling is allowed
        assertThat(balanceOf("cap@example.com")).isEqualByComparingTo("1000000000000");
    }

    @Test
    void whenTheSystemWalletReachesItsFloor_aDepositIsALimitError_notAnOverflow500() throws Exception {
        String token = registerAndLogin("floor@example.com", PASSWORD);
        // Put this user's system wallet shard right at its floor (-9e14) directly in the database. Each shard has its
        // own floor (decision 0034). This bypasses the ledger, so the test deliberately does not call assertBooksBalance().
        jdbc.update("UPDATE wallets SET balance = -900000000000000.00 WHERE id = ?", systemShardOf("floor@example.com"));

        deposit(token, "k1", "0.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BALANCE_LIMIT_EXCEEDED"));   // not INSUFFICIENT_BALANCE, not 500

        assertThat(balanceOf("floor@example.com")).isEqualByComparingTo("0");
        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isZero();
        withdraw(token, "k2", "0.01").andExpect(status().isUnprocessableEntity());   // user has nothing to withdraw
    }

    @Test
    void aDisabledUserWithAStillValidToken_cannotMoveMoney_noteventhroughAReplay() throws Exception {
        String token = registerAndLogin("dis@example.com", PASSWORD);
        deposit(token, "k1", "10.00").andExpect(status().isOk());
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE email = 'dis@example.com'");

        deposit(token, "k2", "10.00").andExpect(status().isUnauthorized());
        withdraw(token, "k3", "10.00").andExpect(status().isUnauthorized());
        deposit(token, "k1", "10.00").andExpect(status().isUnauthorized());   // a replay is stopped too

        assertThat(balanceOf("dis@example.com")).isEqualByComparingTo("10");
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(1);
        assertBooksBalance();
    }

    @Test
    void idempotencyKeys_areCaseSensitive() throws Exception {
        String token = registerAndLogin("case@example.com", PASSWORD);

        deposit(token, "A1", "50.00").andExpect(status().isOk());
        deposit(token, "a1", "50.00").andExpect(status().isOk());   // a different key, so a second deposit

        assertThat(balanceOf("case@example.com")).isEqualByComparingTo("100");
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(2);
        assertBooksBalance();
    }

    private long readId(String json) {
        try {
            return mapper.readTree(json).get("id").asLong();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
