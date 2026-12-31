package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import com.sparsh.fincore.wallet.SystemWallets;
import java.math.BigDecimal;
import java.sql.Connection;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Decision 0034: the system wallet is split into shards, and each user's deposits and withdrawals book against one of
 * them (user wallet id mod the shard count). These tests check the three things that matter:
 * <ul>
 *   <li>money lands on the user's own shard, and the shards together still balance the books;</li>
 *   <li>a lock on one shard does NOT hold up a user on another shard (the whole point), but does hold its own users;</li>
 *   <li>a retry still replays after shards are added, although the user then maps to a different shard.</li>
 * </ul>
 */
class SystemWalletShardingIT extends AbstractIntegrationTest {

    @Autowired
    private SystemWallets systemWallets;

    /** The shard ids are read once per run of the service (decision 0053), so new ones are seen after a restart. */
    private void asAfterARestart() {
        ReflectionTestUtils.setField(systemWallets, "shardIds", null);
    }

    /** Shards a test adds beyond the 16 that V6 creates are removed again, so no other test sees them. */
    @AfterEach
    void removeExtraShards() {
        cleanDatabase();   // their ledger rows first
        jdbc.update("DELETE FROM wallets WHERE type = 'SYSTEM' AND shard >= 16");
        asAfterARestart();
    }

    private int asStatus(Call call) {
        try {
            return statusOf(call.run());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @FunctionalInterface
    private interface Call {
        ResultActions run() throws Exception;
    }

    private BigDecimal balanceOfWallet(long walletId) {
        return jdbc.queryForObject("SELECT balance FROM wallets WHERE id = ?", BigDecimal.class, walletId);
    }

    private long debitedWalletOf(String idempotencyKey) {
        return jdbc.queryForObject("""
                SELECT le.wallet_id FROM ledger_entries le JOIN transactions t ON t.id = le.transaction_id
                WHERE t.idempotency_key = ? AND le.direction = 'DEBIT'
                """, Long.class, idempotencyKey);
    }

    @Test
    void depositsAndWithdrawals_bookAgainstEachUsersOwnShard_andTheShardsTogetherBalanceTheBooks() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        String ben = registerAndLogin("ben@example.com", PASSWORD);
        long annShard = systemShardOf("ann@example.com");
        long benShard = systemShardOf("ben@example.com");
        assertThat(annShard).as("consecutive wallets map to different shards").isNotEqualTo(benShard);

        deposit(ann, "a1", "100.00").andExpect(status().isOk());
        deposit(ben, "b1", "40.00").andExpect(status().isOk());
        withdraw(ann, "a2", "30.00").andExpect(status().isOk());

        assertThat(debitedWalletOf("a1")).isEqualTo(annShard);
        assertThat(debitedWalletOf("b1")).isEqualTo(benShard);
        assertThat(jdbc.queryForObject("""
                SELECT le.wallet_id FROM ledger_entries le JOIN transactions t ON t.id = le.transaction_id
                WHERE t.idempotency_key = 'a2' AND le.direction = 'CREDIT'
                """, Long.class)).isEqualTo(annShard);   // a withdrawal pays the same shard
        assertThat(balanceOfWallet(annShard)).isEqualByComparingTo("-70");
        assertThat(balanceOfWallet(benShard)).isEqualByComparingTo("-40");
        assertThat(balanceOf("system@fincore.internal")).isEqualByComparingTo("-110");   // the sum of all shards
        assertThat(count("SELECT COUNT(*) FROM wallets WHERE type = 'SYSTEM' AND balance <> 0")).isEqualTo(2);
        assertBooksBalance();
    }

    @Test
    void aLockOnOneShard_doesNotHoldUpAUserOnAnotherShard_butDoesHoldItsOwnUsers() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        String ben = registerAndLogin("ben@example.com", PASSWORD);
        long annShard = systemShardOf("ann@example.com");
        assertThat(annShard).isNotEqualTo(systemShardOf("ben@example.com"));

        Connection holder = jdbc.getDataSource().getConnection();
        holder.setAutoCommit(false);
        try {
            try (var lock = holder.prepareStatement("SELECT id FROM wallets WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, annShard);
                lock.execute();   // as if a long deposit were in flight on ann's shard
            }
            CompletableFuture<Integer> annDeposit =
                    CompletableFuture.supplyAsync(() -> asStatus(() -> deposit(ann, "a1", "10.00")));
            // Long enough for ann's deposit to finish if nothing held it, so "still waiting" below means the lock.
            Thread.sleep(800);
            assertThat(annDeposit.isDone()).as("ann waits for her own shard").isFalse();

            // Ben is on another shard: his deposit goes straight through while ann's shard is locked.
            // With a single system wallet it would wait here for the lock (and time out after 5 s).
            assertThat(asStatus(() -> deposit(ben, "b1", "10.00"))).isEqualTo(200);
            assertThat(annDeposit.isDone()).as("ann is still waiting").isFalse();

            holder.commit();
            assertThat(annDeposit.get(10, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            holder.close();
        }
        assertThat(debitedWalletOf("a1")).isEqualTo(annShard);
        assertThat(debitedWalletOf("b1")).isEqualTo(systemShardOf("ben@example.com"));
        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("10");
        assertThat(balanceOf("ben@example.com")).isEqualByComparingTo("10");
        assertBooksBalance();
    }

    @Test
    void aRetryAfterShardsWereAdded_stillReplays_eventhoughTheUserNowMapsToAnotherShard() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        String first = deposit(ann, "k1", "25.00").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long bookedOn = debitedWalletOf("k1");

        // Add shards (as a later migration would) until ann maps somewhere else.
        long systemUser = jdbc.queryForObject("SELECT id FROM users WHERE role = 'SYSTEM'", Long.class);
        for (int shard = 16; systemShardOf("ann@example.com") == bookedOn; shard++) {
            jdbc.update("INSERT INTO wallets (user_id, type, currency, balance, shard) VALUES (?, 'SYSTEM', 'INR', 0, ?)",
                    systemUser, shard);
        }

        // Until a restart the service keeps to the shards it knows, and the books balance all the same.
        deposit(ann, "k0", "1.00").andExpect(status().isOk());
        assertThat(debitedWalletOf("k0")).isEqualTo(bookedOn);
        assertBooksBalance();
        asAfterARestart();

        // The same request again: the stored result, not "key reused" (409), and no money moves.
        String again = deposit(ann, "k1", "25.00").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(again)).isEqualTo(mapper.readTree(first));
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(2);   // k1 and k0
        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("26");

        // A different request under that key is still caught.
        deposit(ann, "k1", "26.00").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        // A new deposit books against the new shard, and the books still balance across old and new shards.
        deposit(ann, "k2", "5.00").andExpect(status().isOk());
        assertThat(debitedWalletOf("k2")).isEqualTo(systemShardOf("ann@example.com")).isNotEqualTo(bookedOn);
        assertBooksBalance();
    }
}
