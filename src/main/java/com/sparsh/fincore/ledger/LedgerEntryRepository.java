package com.sparsh.fincore.ledger;

import java.math.BigDecimal;
import java.time.Instant;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    /**
     * Statement, first page: the wallet's newest entries. A Slice, so one query for size + 1 rows and no COUNT.
     * Both statement queries are served by idx_ledger_wallet (wallet_id, id): they read straight down the index.
     */
    Slice<LedgerEntry> findByWalletIdOrderByIdDesc(Long walletId, Pageable page);

    /** Statement, later pages: the entries older than the one the cursor points at. */
    Slice<LedgerEntry> findByWalletIdAndIdLessThanOrderByIdDesc(Long walletId, Long beforeId, Pageable page);

    /**
     * Decision 0039: the total of one direction (money in = CREDIT, money out = DEBIT) for a wallet since a moment, for
     * the dashboard. Null when there are no such entries. Only completed movements have entries, so refused ones never
     * count. It reads the wallet's entries through idx_ledger_wallet and filters by time; fine at this size, and a
     * (wallet_id, created_at) index is the fix if one wallet ever has a very long history.
     */
    @Query("select sum(e.amount) from LedgerEntry e "
            + "where e.walletId = :walletId and e.direction = :direction and e.createdAt >= :since")
    BigDecimal sumSince(@Param("walletId") Long walletId, @Param("direction") EntryDirection direction,
                        @Param("since") Instant since);
}
