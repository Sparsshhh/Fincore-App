package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * "History uses the indexes", measured rather than assumed: 30,000 transactions across 100 wallets, then MySQL's
 * own EXPLAIN for the history query. The SQL below is what the visibility rule (TransactionSpecs) produces, written
 * out by hand, so if the rule changes this test must change with it.
 */
class HistoryIndexIT extends AbstractIntegrationTest {

    private static final int WALLETS = 100;
    private static final int TRANSACTIONS = 30_000;
    private static final int ROWS_PER_INSERT = 1_000;

    private static final String HISTORY_SQL = """
            SELECT t.* FROM transactions t
            WHERE (t.sender_wallet_id = ? OR (t.receiver_wallet_id = ? AND t.status = 'COMPLETED'))
            ORDER BY t.created_at DESC, t.id DESC
            LIMIT 20""";

    /** The same list, continued with a cursor (decision 0033): everything older than (created_at, id). */
    private static final String KEYSET_SQL = """
            SELECT t.* FROM transactions t
            WHERE (t.sender_wallet_id = ? OR (t.receiver_wallet_id = ? AND t.status = 'COMPLETED'))
              AND (t.created_at < ? OR (t.created_at = ? AND t.id < ?))
            ORDER BY t.created_at DESC, t.id DESC
            LIMIT 21""";

    private long firstWalletId;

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
        firstWalletId = ((Number) wallets.get(0).get("id")).longValue();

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

    @Test
    void theHistoryQuery_usesTheSenderAndReceiverIndexes_notAFullTableScan() {
        seedManyTransactions();
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(TRANSACTIONS);

        List<Map<String, Object>> plan = jdbc.queryForList("EXPLAIN " + HISTORY_SQL, firstWalletId, firstWalletId);
        System.out.println("HISTORY QUERY PLAN: " + plan);   // visible in the test log, for the record

        Map<String, Object> row = plan.get(0);
        String type = String.valueOf(row.get("type"));
        String keys = String.valueOf(row.get("key"));
        long examined = ((Number) row.get("rows")).longValue();
        // A full scan would show type ALL and about 30,000 rows. Each wallet appears in roughly 600 of them.
        assertThat(type).as("access type, plan: %s", plan).isNotEqualTo("ALL");
        assertThat(keys).as("index used, plan: %s", plan).contains("idx_transactions");
        assertThat(examined).as("rows examined, plan: %s", plan).isLessThan(TRANSACTIONS / 4);
    }

    @Test
    void theHistoryQuery_returnsTheRightRowsQuickly_onALargeTable() {
        seedManyTransactions();

        long start = System.nanoTime();
        List<Map<String, Object>> page = jdbc.queryForList(HISTORY_SQL, firstWalletId, firstWalletId);
        long millis = (System.nanoTime() - start) / 1_000_000;
        System.out.println("HISTORY PAGE QUERY TOOK " + millis + " ms on " + TRANSACTIONS + " rows");

        assertThat(page).hasSize(20);
        assertThat(page).allSatisfy(r -> assertThat(
                r.get("sender_wallet_id").equals(firstWalletId) || r.get("receiver_wallet_id").equals(firstWalletId)).isTrue());
        // Newest first.
        for (int i = 1; i < page.size(); i++) {
            assertThat((LocalDateTime) page.get(i - 1).get("created_at"))
                    .isAfterOrEqualTo((LocalDateTime) page.get(i).get("created_at"));
        }
        // Not a benchmark (that is the Milestone 5 load test), only a guard against a query that scans everything.
        assertThat(millis).as("one history page on 30,000 rows").isLessThan(2_000);
    }

    @Test
    void aDeepCursorPage_usesTheIndexes_andReturnsExactlyTheRowsThatFollowTheCursor() {
        seedManyTransactions();
        // The 201st row of the wallet's history, a client well into the list.
        Map<String, Object> position = jdbc.queryForMap(HISTORY_SQL.replace("LIMIT 20", "LIMIT 1 OFFSET 200"),
                firstWalletId, firstWalletId);
        Object createdAt = position.get("created_at");
        Object id = position.get("id");

        List<Map<String, Object>> plan = jdbc.queryForList("EXPLAIN " + KEYSET_SQL,
                firstWalletId, firstWalletId, createdAt, createdAt, id);
        System.out.println("KEYSET QUERY PLAN: " + plan);
        Map<String, Object> row = plan.get(0);
        assertThat(String.valueOf(row.get("type"))).as("access type, plan: %s", plan).isNotEqualTo("ALL");
        assertThat(String.valueOf(row.get("key"))).as("index used, plan: %s", plan).contains("idx_transactions");
        assertThat(((Number) row.get("rows")).longValue()).as("rows examined, plan: %s", plan)
                .isLessThan(TRANSACTIONS / 4);

        // And it is exactly the page that follows: the same 21 rows an OFFSET query reaches by walking past 201.
        List<Long> byCursor = idsOf(jdbc.queryForList(KEYSET_SQL, firstWalletId, firstWalletId, createdAt, createdAt, id));
        List<Long> byOffset = idsOf(jdbc.queryForList(HISTORY_SQL.replace("LIMIT 20", "LIMIT 21 OFFSET 201"),
                firstWalletId, firstWalletId));
        assertThat(byCursor).hasSize(21).containsExactlyElementsOf(byOffset);
    }

    private static List<Long> idsOf(List<Map<String, Object>> rows) {
        return rows.stream().map(r -> ((Number) r.get("id")).longValue()).toList();
    }
}
