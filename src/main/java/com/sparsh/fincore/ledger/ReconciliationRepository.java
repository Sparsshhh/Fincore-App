package com.sparsh.fincore.ledger;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The five books-balance checks. Each query returns only the rows that are wrong,
 * so an empty result means the check passed. Read-only.
 * The scheduled job (Milestone 5) and the shared test assertion both use these.
 */
@Repository
public class ReconciliationRepository {

    private final JdbcTemplate jdbc;

    public ReconciliationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** R1. Wallet balance equals the balance_after of its newest ledger entry. */
    public List<Map<String, Object>> r1BalanceEqualsNewestEntry() {
        return jdbc.queryForList("""
                SELECT w.id AS wallet_id, w.balance, COALESCE(le.balance_after, 0) AS ledger_balance
                FROM wallets w
                LEFT JOIN ledger_entries le
                       ON le.id = (SELECT MAX(x.id) FROM ledger_entries x WHERE x.wallet_id = w.id)
                WHERE w.balance <> COALESCE(le.balance_after, 0)
                """);
    }

    /** R2. Wallet balance equals credits minus debits. */
    public List<Map<String, Object>> r2BalanceEqualsCreditsMinusDebits() {
        return jdbc.queryForList("""
                SELECT w.id AS wallet_id, w.balance,
                       COALESCE(SUM(CASE le.direction WHEN 'CREDIT' THEN le.amount ELSE -le.amount END), 0) AS ledger_sum
                FROM wallets w
                LEFT JOIN ledger_entries le ON le.wallet_id = w.id
                GROUP BY w.id, w.balance
                HAVING w.balance <> ledger_sum
                """);
    }

    /** R3. The whole ledger sums to zero. */
    public List<Map<String, Object>> r3LedgerSumsToZero() {
        return jdbc.queryForList("""
                SELECT COALESCE(SUM(CASE direction WHEN 'CREDIT' THEN amount ELSE -amount END), 0) AS net
                FROM ledger_entries
                HAVING net <> 0
                """);
    }

    /** R4. A completed transaction has exactly two entries; any other status has none. */
    public List<Map<String, Object>> r4EntryCountMatchesStatus() {
        return jdbc.queryForList("""
                SELECT t.id AS transaction_id, t.status, COUNT(le.id) AS entries
                FROM transactions t
                LEFT JOIN ledger_entries le ON le.transaction_id = t.id
                GROUP BY t.id, t.status
                HAVING (t.status = 'COMPLETED' AND entries <> 2)
                    OR (t.status <> 'COMPLETED' AND entries <> 0)
                """);
    }

    /** R5. Entries sit on the right wallets with the right amount. */
    public List<Map<String, Object>> r5EntriesOnRightWalletsWithRightAmount() {
        return jdbc.queryForList("""
                SELECT le.id AS entry_id
                FROM ledger_entries le
                JOIN transactions t ON t.id = le.transaction_id
                WHERE le.amount <> t.amount
                   OR (le.direction = 'DEBIT'  AND le.wallet_id <> t.sender_wallet_id)
                   OR (le.direction = 'CREDIT' AND le.wallet_id <> t.receiver_wallet_id)
                """);
    }
}
