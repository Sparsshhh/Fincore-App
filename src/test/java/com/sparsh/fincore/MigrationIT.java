package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Flyway runs every migration (V1 to V6) on an empty MySQL 8, then Hibernate (ddl-auto=validate) accepts the schema
 * against the real entities. If the context fails to start, the migration or the validation failed.
 * The rest checks the database constraints, the second of the three layers of protection: each one
 * must reject bad data by name, even if the service code were buggy.
 */
class MigrationIT extends AbstractIntegrationTest {

    // --- small helpers that insert rows directly, bypassing the application ---

    private long user(String email, String role) {
        jdbc.update("INSERT INTO users (email, password_hash, role, status) VALUES (?, 'x', ?, 'ACTIVE')", email, role);
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private long wallet(long userId, String type, String balance) {
        jdbc.update("INSERT INTO wallets (user_id, type, currency, balance) VALUES (?, ?, 'INR', ?)", userId, type, balance);
        return jdbc.queryForObject("SELECT id FROM wallets WHERE user_id = ? AND type = ?", Long.class, userId, type);
    }

    private long transaction(String status, long sender, long receiver, long initiatedBy, String key, String amount,
                             String completedAt) {
        jdbc.update("""
                INSERT INTO transactions (type, status, sender_wallet_id, receiver_wallet_id, amount, currency,
                                          initiated_by, idempotency_key, request_hash, completed_at)
                VALUES ('TRANSFER', ?, ?, ?, ?, 'INR', ?, ?, 'h', ?)
                """, status, sender, receiver, amount, initiatedBy, key, completedAt);
        return jdbc.queryForObject("SELECT id FROM transactions WHERE initiated_by = ? AND idempotency_key = ?",
                Long.class, initiatedBy, key);
    }

    /** Two ordinary users with wallets, ready for transaction inserts. */
    private long[] twoWallets() {
        long a = user("a@test.local", "USER");
        long b = user("b@test.local", "USER");
        return new long[]{a, wallet(a, "USER", "0"), wallet(b, "USER", "0")};
    }

    // --- seeding and the wallet rules ---

    @Test
    void systemWalletIsSeeded_asSixteenShardsOfTheSystemUser() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT w.id, w.type, w.currency, w.balance, w.shard, u.role, u.status
                FROM wallets w JOIN users u ON u.id = w.user_id
                WHERE u.email = 'system@fincore.internal'
                ORDER BY w.shard
                """);

        assertThat(rows).hasSize(16);   // decision 0034, V6
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            assertThat(row.get("shard")).isEqualTo(i);
            assertThat(row.get("type")).isEqualTo("SYSTEM");
            assertThat(row.get("currency")).isEqualTo("INR");
            assertThat((BigDecimal) row.get("balance")).isEqualByComparingTo("0");
            assertThat(row.get("role")).isEqualTo("SYSTEM");
            assertThat(row.get("status")).isEqualTo("DISABLED");
        }
        // The V2 wallet became shard 0 and kept its id: it is the oldest system wallet.
        assertThat(rows.getFirst().get("id")).isEqualTo(
                jdbc.queryForObject("SELECT MIN(id) FROM wallets WHERE type = 'SYSTEM'", Long.class));
    }

    @Test
    void aUserWalletMustBeShardZero_andAUserHasOneWalletPerCurrency() {
        long userId = user("shard@test.local", "USER");
        wallet(userId, "USER", "0");

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO wallets (user_id, type, currency, balance, shard) VALUES (?, 'USER', 'INR', 0, 1)", userId))
                .hasMessageContaining("ck_wallets_shard");
        assertThatThrownBy(() -> wallet(userId, "USER", "0")).hasMessageContaining("uq_wallets_user_currency_shard");
    }

    @Test
    void aSystemShardNumberIsBounded() {
        long systemUser = jdbc.queryForObject("SELECT id FROM users WHERE role = 'SYSTEM'", Long.class);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO wallets (user_id, type, currency, balance, shard) VALUES (?, 'SYSTEM', 'INR', 0, 256)",
                systemUser)).hasMessageContaining("ck_wallets_shard");
    }

    @Test
    void userWalletCannotGoNegative() {
        long userId = user("neg@test.local", "USER");

        assertThatThrownBy(() -> wallet(userId, "USER", "-1")).hasMessageContaining("ck_wallets_balance");
    }

    @Test
    void aSecondSystemWalletForTheSameCurrencyAndShardIsRejected() {
        long other = user("other-system@test.local", "USER");   // role USER, so the test clean-up removes it

        assertThatThrownBy(() -> wallet(other, "SYSTEM", "0"))   // shard 0 by default, and shard 0 exists
                .hasMessageContaining("uq_wallets_one_system_per_currency_shard");
    }

    // --- exact matching (V3) and normalised emails (V4) ---

    @Test
    void emailsMustBeLowercaseAscii_andStayUnique() {
        assertThatCode(() -> user("jose@test.local", "USER")).doesNotThrowAnyException();

        assertThatThrownBy(() -> user("Jose@test.local", "USER")).hasMessageContaining("ck_users_email_normalized");
        assertThatThrownBy(() -> user("josé@test.local", "USER")).hasMessageContaining("ck_users_email_normalized");
        assertThatThrownBy(() -> user("jоse@test.local", "USER"))   // the "о" is Cyrillic, a look-alike
                .hasMessageContaining("ck_users_email_normalized");
        assertThatThrownBy(() -> user("jose@test.local", "USER")).hasMessageContaining("uq_users_email");
    }

    @Test
    void idempotencyKeysAreCaseSensitive_butStillUniquePerUser() {
        long[] ids = twoWallets();
        long user = ids[0], sender = ids[1], receiver = ids[2];

        assertThatCode(() -> {
            transaction("PENDING", sender, receiver, user, "A1", "1", null);
            transaction("PENDING", sender, receiver, user, "a1", "1", null);
        }).doesNotThrowAnyException();
        assertThatThrownBy(() -> transaction("PENDING", sender, receiver, user, "A1", "1", null))
                .hasMessageContaining("uq_transactions_idem");
    }

    // --- transaction rules ---

    @Test
    void transactionCheckConstraintsRejectBadRows() {
        long[] ids = twoWallets();
        long user = ids[0], sender = ids[1], receiver = ids[2];

        assertThatThrownBy(() -> transaction("PENDING", sender, receiver, user, "k1", "0", null))
                .hasMessageContaining("ck_transactions_amount");
        assertThatThrownBy(() -> transaction("PENDING", sender, sender, user, "k2", "1", null))
                .hasMessageContaining("ck_transactions_distinct_wallets");
        assertThatThrownBy(() -> transaction("COMPLETED", sender, receiver, user, "k3", "1", null))
                .hasMessageContaining("ck_transactions_completed");   // COMPLETED needs completed_at
        assertThatThrownBy(() -> transaction("PENDING", sender, receiver, user, "k4", "1", "2026-01-01 00:00:00"))
                .hasMessageContaining("ck_transactions_completed");   // and only COMPLETED may have it
    }

    @Test
    void aFailureReasonIsOnlyAllowedOnAFailedTransaction() {
        long[] ids = twoWallets();
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO transactions (type, status, sender_wallet_id, receiver_wallet_id, amount, currency,
                                          initiated_by, idempotency_key, request_hash, failure_reason)
                VALUES ('TRANSFER', 'PENDING', ?, ?, 1, 'INR', ?, 'k1', 'h', 'because')
                """, ids[1], ids[2], ids[0])).hasMessageContaining("ck_transactions_failure");
    }

    // --- V5: login lockout ---

    @Test
    void theAuditLogAcceptsTheLockEvent_butStillRejectsAnythingElse() {
        jdbc.update("INSERT INTO audit_logs (user_id, action) VALUES (NULL, 'LOGIN_LOCKED')");
        jdbc.update("INSERT INTO audit_logs (user_id, action) VALUES (NULL, 'LOGIN_FAILED')");   // an old one still fine

        assertThatThrownBy(() -> jdbc.update("INSERT INTO audit_logs (user_id, action) VALUES (NULL, 'SOMETHING_ELSE')"))
                .hasMessageContaining("ck_audit_action");
    }

    @Test
    void theThrottleTableHasOneRowPerKey_andNeverANegativeCount() {
        jdbc.update("INSERT INTO login_throttle VALUES (?, 1, NOW(6), NULL)", "f".repeat(64));

        assertThatThrownBy(() -> jdbc.update("INSERT INTO login_throttle VALUES (?, 1, NOW(6), NULL)", "f".repeat(64)))
                .hasMessageContaining("PRIMARY");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO login_throttle VALUES (?, -1, NOW(6), NULL)", "9".repeat(64)))
                .hasMessageContaining("ck_login_throttle_attempts");
    }

    // --- ledger rules ---

    @Test
    void aSecondDebitOnOneTransactionIsRejected() {
        long[] ids = twoWallets();
        long txn = transaction("PENDING", ids[1], ids[2], ids[0], "k1", "1", null);
        String insert = "INSERT INTO ledger_entries (transaction_id, wallet_id, direction, amount, balance_after) "
                + "VALUES (?, ?, 'DEBIT', 1, 0)";

        jdbc.update(insert, txn, ids[1]);

        assertThatThrownBy(() -> jdbc.update(insert, txn, ids[2])).hasMessageContaining("uq_ledger_txn_direction");
    }

    @Test
    void aLedgerEntryAmountMustBePositive() {
        long[] ids = twoWallets();
        long txn = transaction("PENDING", ids[1], ids[2], ids[0], "k1", "1", null);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO ledger_entries (transaction_id, wallet_id, direction, amount, balance_after) "
                        + "VALUES (?, ?, 'CREDIT', 0, 0)", txn, ids[2])).hasMessageContaining("ck_ledger_amount");
    }
}
