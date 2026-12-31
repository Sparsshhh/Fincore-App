package com.sparsh.fincore.ledger;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    /**
     * Statement: the wallet's newest entries older than the one the cursor points at. A Slice, so one query for
     * size + 1 rows and no COUNT. Served by idx_ledger_wallet (wallet_id, id): it reads straight down the index.
     */
    Slice<LedgerEntry> findByWalletIdAndIdLessThanOrderByIdDesc(Long walletId, Long beforeId, Pageable page);

    /** One calendar month of the statement (decision 0059): {@code from} is inclusive, {@code to} is not. */
    @Query("select e from LedgerEntry e where e.walletId = :walletId and e.id < :beforeId "
            + "and e.createdAt >= :from and e.createdAt < :to order by e.id desc")
    Slice<LedgerEntry> findBetween(@Param("walletId") Long walletId, @Param("from") Instant from, @Param("to") Instant to,
                                   @Param("beforeId") Long beforeId, Pageable page);

    /**
     * Decision 0039: the total of one direction (money in = CREDIT, money out = DEBIT) for a wallet since a moment, for
     * the dashboard. Null when there are no such entries. Only completed movements have entries, so refused ones never
     * count. Answered from idx_ledger_totals alone, which starts at the first entry of the period (decision 0053).
     */
    @Query("select sum(e.amount) from LedgerEntry e "
            + "where e.walletId = :walletId and e.direction = :direction and e.createdAt >= :since")
    BigDecimal sumSince(@Param("walletId") Long walletId, @Param("direction") EntryDirection direction,
                        @Param("since") Instant since);

    /**
     * Decision 0055: the same debits as sumSince, per receiver and biggest first. Withdrawals go to the system wallets,
     * whose owner is not joined, so they form one row without an email.
     */
    @Query("select u.email as email, sum(e.amount) as amount from LedgerEntry e "
            + "join Transaction t on t.id = e.transactionId "
            + "left join Wallet w on w.id = t.receiverWalletId and t.type = 'TRANSFER' "
            + "left join User u on u.id = w.userId "
            + "where e.walletId = :walletId and e.direction = 'DEBIT' and e.createdAt >= :since "
            + "group by u.email order by sum(e.amount) desc, u.email")
    List<SpendingRow> spendingSince(@Param("walletId") Long walletId, @Param("since") Instant since, Limit limit);

    /**
     * Decision 0056: the entries of sumSince, per day in India, which is 330 minutes ahead of UTC all year. Naming both
     * directions looks needless, but idx_ledger_totals has the direction before the date.
     */
    @Query(value = "SELECT DATE_FORMAT(created_at + INTERVAL 330 MINUTE, '%Y-%m-%d') AS day, direction, "
            + "SUM(amount) AS amount FROM ledger_entries "
            + "WHERE wallet_id = :walletId AND direction IN ('CREDIT', 'DEBIT') AND created_at >= :since "
            + "GROUP BY day, direction", nativeQuery = true)
    List<DailyRow> dailySince(@Param("walletId") Long walletId, @Param("since") Instant since);
}
