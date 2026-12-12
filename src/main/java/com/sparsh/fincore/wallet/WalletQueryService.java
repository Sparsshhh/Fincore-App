package com.sparsh.fincore.wallet;

import com.sparsh.fincore.common.Cursor;
import com.sparsh.fincore.common.CursorPage;
import com.sparsh.fincore.common.Money;
import com.sparsh.fincore.common.PageResponse;
import com.sparsh.fincore.ledger.EntryDirection;
import com.sparsh.fincore.ledger.LedgerEntry;
import com.sparsh.fincore.ledger.LedgerEntryRepository;
import com.sparsh.fincore.ledger.StatementEntryResponse;
import com.sparsh.fincore.transfer.Transaction;
import com.sparsh.fincore.transfer.TransactionRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletQueryService {

    /** The dashboard's window for money in and money out (decision 0039). */
    static final int SUMMARY_DAYS = 30;

    private final UserWallets wallets;
    private final LedgerEntryRepository ledger;
    private final TransactionRepository transactions;
    private final Clock clock;

    public WalletQueryService(UserWallets wallets, LedgerEntryRepository ledger, TransactionRepository transactions,
                              Clock clock) {
        this.transactions = transactions;
        this.wallets = wallets;
        this.ledger = ledger;
        this.clock = clock;
    }

    /** Reads the cached balance. The wallet is always found through the caller's own user id. */
    @Transactional(readOnly = true)
    public WalletResponse balance(long userId) {
        return WalletResponse.from(wallets.require(userId));
    }

    /** Money in and money out over the last 30 days, for the dashboard (decision 0039). Two sums, one per direction. */
    @Transactional(readOnly = true)
    public WalletSummaryResponse summary(long userId) {
        Wallet wallet = wallets.require(userId);
        Instant since = clock.instant().minus(Duration.ofDays(SUMMARY_DAYS));
        return new WalletSummaryResponse(wallet.getCurrency(),
                total(wallet.getId(), EntryDirection.CREDIT, since),
                total(wallet.getId(), EntryDirection.DEBIT, since),
                SUMMARY_DAYS, since);
    }

    private BigDecimal total(long walletId, EntryDirection direction, Instant since) {
        BigDecimal sum = ledger.sumSince(walletId, direction, since);
        return Money.display(sum == null ? BigDecimal.ZERO : sum);
    }

    /** Newest first, continued with a cursor (decision 0033). Page size defaults to 20 and is capped at 100. */
    @Transactional(readOnly = true)
    public CursorPage<StatementEntryResponse> statement(long userId, int size, String cursor) {
        Wallet wallet = wallets.require(userId);
        // The shared size rule, not a copy of it: a second copy is how one list ends up without a check.
        PageRequest page = PageRequest.of(0, PageResponse.clampSize(size));
        Slice<LedgerEntry> entries = Cursor.isAbsent(cursor)
                ? ledger.findByWalletIdOrderByIdDesc(wallet.getId(), page)
                : ledger.findByWalletIdAndIdLessThanOrderByIdDesc(wallet.getId(), Cursor.decode(cursor, 1)[0], page);
        // One query for the notes of this page's transactions, not one per row.
        Map<Long, String> remarks = new HashMap<>();
        for (Transaction t : transactions.findAllById(entries.stream().map(LedgerEntry::getTransactionId).distinct().toList())) {
            remarks.put(t.getId(), t.getRemarks());
        }
        return CursorPage.from(entries, e -> StatementEntryResponse.from(e, remarks.get(e.getTransactionId())),
                e -> Cursor.encode(e.getId()));
    }
}
