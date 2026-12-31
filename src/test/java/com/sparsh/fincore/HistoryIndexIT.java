package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import com.sparsh.fincore.transfer.Transaction;
import com.sparsh.fincore.transfer.TransactionRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Slice;

/**
 * "These reads use the indexes", measured rather than assumed: 30,000 transactions across 100 wallets, then MySQL's own
 * EXPLAIN. The SQL is what TransactionRepository and LedgerEntryRepository produce, written out by hand, so if they
 * change this test must change with them.
 */
class HistoryIndexIT extends AbstractIntegrationTest {

    private static final int WALLETS = 100;
    private static final int TRANSACTIONS = 30_000;
    private static final int ROWS_PER_INSERT = 1_000;

    private static final String NEWEST = " ORDER BY t.created_at DESC, t.id DESC LIMIT 21";
    private static final String AFTER_CURSOR = " AND (t.created_at < ? OR (t.created_at = ? AND t.id < ?))";
    /** The two halves of the visibility rule, read separately (decision 0053). */
    private static final String SENT = "SELECT t.* FROM transactions t WHERE t.sender_wallet_id = ?";
    private static final String RECEIVED =
            "SELECT t.* FROM transactions t WHERE t.receiver_wallet_id = ? AND t.status = 'COMPLETED'";

    /** The rule as one plain query: slow on a busy wallet, but obviously right, so it checks the answers. */
    private static final String RULE = """
            SELECT t.id FROM transactions t
            WHERE (t.sender_wallet_id = ? OR (t.receiver_wallet_id = ? AND t.status = 'COMPLETED'))
            ORDER BY t.created_at DESC, t.id DESC
            """;

    @Autowired
    private TransactionRepository transactions;

    private long walletId;

    /** 100 users with wallets, then 30,000 completed transfers between them, in multi-row inserts. */
    private void seedManyTransactions() {
        for (int i = 0; i < WALLETS; i++) {
            jdbc.update("INSERT INTO users (email, password_hash, role, status) VALUES (?, 'x', 'USER', 'ACTIVE')",
                    "bulk" + i + "@test.local");
        }
        jdbc.update("INSERT INTO wallets (user_id, type, currency, balance) "
                + "SELECT id, 'USER', 'INR', 0 FROM users WHERE email LIKE 'bulk%@test.local'");
        List<Map<String, Object>> wallets = jdbc.queryForList(
                "SELECT w.id, w.user_id FROM wallets w WHERE w.type = 'USER' ORDER BY w.id");
        assertThat(wallets).hasSize(WALLETS);
        walletId = ((Number) wallets.get(1).get("id")).longValue();   // the first one never receives anything

        for (int start = 0; start < TRANSACTIONS; start += ROWS_PER_INSERT) {
            StringBuilder sql = new StringBuilder("""
                    INSERT INTO transactions (type, status, sender_wallet_id, receiver_wallet_id, amount, currency,
                                              initiated_by, idempotency_key, request_hash, created_at, completed_at)
                    VALUES""");
            for (int n = start; n < start + ROWS_PER_INSERT; n++) {
                int sender = n % WALLETS;
                int receiver = (sender + 1 + n % 98) % WALLETS;   // always a different wallet
                sql.append(n == start ? " " : ", ")
                        .append("('TRANSFER', 'COMPLETED', ").append(wallets.get(sender).get("id")).append(", ")
                        .append(wallets.get(receiver).get("id")).append(", 1, 'INR', ")
                        .append(wallets.get(sender).get("user_id")).append(", 'k").append(n)
                        .append("', 'h', NOW(6) - INTERVAL ").append(n).append(" SECOND, NOW(6))");
            }
            jdbc.update(sql.toString());   // every value is a number taken from the database, never user input
        }
        jdbc.execute("ANALYZE TABLE transactions");   // refresh the optimiser's statistics
    }

    /** One step, on exactly this index, already in the right order: nothing is collected and sorted. */
    private void assertReadsStraightDown(String index, String sql, Object... args) {
        List<Map<String, Object>> plan = jdbc.queryForList("EXPLAIN " + sql, args);
        assertThat(plan).hasSize(1);
        assertThat(plan.getFirst().get("key")).as("index used, plan: %s", plan).isEqualTo(index);
        assertThat(String.valueOf(plan.getFirst().get("Extra"))).as("no sort, plan: %s", plan).doesNotContain("filesort");
    }

    @Test
    void bothHalvesOfTheHistory_readStraightDownTheirIndex_onTheFirstPageAndAfterACursor() {
        seedManyTransactions();
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(TRANSACTIONS);
        Object at = jdbc.queryForObject("SELECT created_at FROM transactions ORDER BY id LIMIT 1 OFFSET 15000",
                LocalDateTime.class);

        assertReadsStraightDown("idx_transactions_sender", SENT + NEWEST, walletId);
        assertReadsStraightDown("idx_transactions_receiver", RECEIVED + NEWEST, walletId);
        assertReadsStraightDown("idx_transactions_sender", SENT + AFTER_CURSOR + NEWEST, walletId, at, at, 15_000);
        assertReadsStraightDown("idx_transactions_receiver", RECEIVED + AFTER_CURSOR + NEWEST, walletId, at, at, 15_000);
    }

    @Test
    void pagingThroughTheHistory_givesExactlyTheRowsOfTheRule_inItsOrder() {
        seedManyTransactions();
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE sender_wallet_id = ?", walletId)).isGreaterThan(100);
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE receiver_wallet_id = ?", walletId)).isGreaterThan(100);

        List<Long> paged = new ArrayList<>();
        Instant beforeCreatedAt = null;
        Long beforeId = null;
        Slice<Transaction> page;
        do {
            page = transactions.findVisibleTo(walletId, null, null, null, null, null, beforeCreatedAt, beforeId, 20);
            page.forEach(t -> paged.add(t.getId()));
            Transaction last = page.getContent().getLast();
            beforeCreatedAt = last.getCreatedAt();
            beforeId = last.getId();
        } while (page.hasNext());

        assertThat(paged).isEqualTo(jdbc.queryForList(RULE, Long.class, walletId, walletId));
    }

    @Test
    void theThirtyDayTotals_areAnsweredFromTheirIndexAlone() {
        seedManyTransactions();
        jdbc.update("INSERT INTO ledger_entries (transaction_id, wallet_id, direction, amount, balance_after, created_at) "
                + "SELECT id, sender_wallet_id, 'DEBIT', amount, 0, created_at FROM transactions");
        jdbc.execute("ANALYZE TABLE ledger_entries");

        Map<String, Object> plan = jdbc.queryForList("EXPLAIN SELECT SUM(amount) FROM ledger_entries "
                + "WHERE wallet_id = ? AND direction = 'DEBIT' AND created_at >= NOW(6) - INTERVAL 1 HOUR",
                walletId).getFirst();
        assertThat(plan.get("key")).as("plan: %s", plan).isEqualTo("idx_ledger_totals");
        assertThat(String.valueOf(plan.get("Extra"))).as("plan: %s", plan).contains("Using index");
        assertThat(((Number) plan.get("rows")).longValue()).as("only the period is read, plan: %s", plan).isLessThan(100);
    }
}
