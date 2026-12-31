package com.sparsh.fincore.wallet;

import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.Cursor;
import com.sparsh.fincore.common.CursorPage;
import com.sparsh.fincore.common.ErrorCode;
import com.sparsh.fincore.common.IndiaTime;
import com.sparsh.fincore.common.Money;
import com.sparsh.fincore.common.PageResponse;
import com.sparsh.fincore.ledger.DailyRow;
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
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletQueryService {

    /** The dashboard's window for money in and money out (decision 0039). */
    static final int SUMMARY_DAYS = 30;

    /** As many as the ring on Home can show in colours that are easy to tell apart. */
    private static final int SPENDING_ITEMS = 4;

    private final UserWallets wallets;
    private final WalletRepository walletRows;
    private final LedgerEntryRepository ledger;
    private final TransactionRepository transactions;
    private final Clock clock;

    public WalletQueryService(UserWallets wallets, WalletRepository walletRows, LedgerEntryRepository ledger,
                              TransactionRepository transactions, Clock clock) {
        this.walletRows = walletRows;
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
                SUMMARY_DAYS, since,
                wallet.getSpendingLimit() == null ? null : Money.display(wallet.getSpendingLimit()),
                total(wallet.getId(), EntryDirection.DEBIT, IndiaTime.monthStart(clock.instant())));
    }

    /** Sets, changes or (with null) removes the caller's own monthly limit. It only informs; see decision 0057. */
    @Transactional
    public void setSpendingLimit(long userId, BigDecimal amount) {
        walletRows.setSpendingLimit(wallets.require(userId).getId(), amount);
    }

    /** Where that money out went: the biggest receivers, and the rest as one amount (decision 0055). */
    @Transactional(readOnly = true)
    public WalletSpendingResponse spending(long userId) {
        Wallet wallet = wallets.require(userId);
        Instant since = clock.instant().minus(Duration.ofDays(SUMMARY_DAYS));
        BigDecimal total = total(wallet.getId(), EntryDirection.DEBIT, since);
        List<WalletSpendingResponse.Item> items = ledger.spendingSince(wallet.getId(), since, Limit.of(SPENDING_ITEMS))
                .stream().map(r -> new WalletSpendingResponse.Item(r.getEmail(), Money.display(r.getAmount()))).toList();
        BigDecimal other = items.stream().map(WalletSpendingResponse.Item::amount).reduce(total, BigDecimal::subtract);
        return new WalletSpendingResponse(wallet.getCurrency(), total, items, other, SUMMARY_DAYS, since,
                daily(wallet.getId(), since));
    }

    /** Every day from `since` to today, so the days add up to the totals. The first one is only its later part. */
    private List<WalletSpendingResponse.Day> daily(long walletId, Instant since) {
        Map<String, BigDecimal> sums = new HashMap<>();
        for (DailyRow row : ledger.dailySince(walletId, since)) {
            sums.put(row.getDay() + row.getDirection(), row.getAmount());
        }
        return IndiaTime.dateOf(since).datesUntil(IndiaTime.dateOf(clock.instant()).plusDays(1))
                .map(day -> new WalletSpendingResponse.Day(day,
                        Money.display(sums.getOrDefault(day + EntryDirection.CREDIT.name(), BigDecimal.ZERO)),
                        Money.display(sums.getOrDefault(day + EntryDirection.DEBIT.name(), BigDecimal.ZERO))))
                .toList();
    }

    private BigDecimal total(long walletId, EntryDirection direction, Instant since) {
        BigDecimal sum = ledger.sumSince(walletId, direction, since);
        return Money.display(sum == null ? BigDecimal.ZERO : sum);
    }

    /**
     * Newest first, continued with a cursor (decision 0033). Page size defaults to 20 and is capped at 100.
     * With a month, only the entries of that calendar month in India (decision 0059).
     */
    @Transactional(readOnly = true)
    public CursorPage<StatementEntryResponse> statement(long userId, int size, String cursor, YearMonth month) {
        Wallet wallet = wallets.require(userId);
        // The shared size rule, not a copy of it: a second copy is how one list ends up without a check.
        PageRequest page = PageRequest.of(0, PageResponse.clampSize(size));
        long before = Cursor.isAbsent(cursor) ? Long.MAX_VALUE : Cursor.decode(cursor, 1)[0];
        if (month != null && (month.getYear() < 2000 || month.getYear() > 9998)) {   // what a DATETIME can be compared with
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "month: out of range");
        }
        Slice<LedgerEntry> entries = month == null
                ? ledger.findByWalletIdAndIdLessThanOrderByIdDesc(wallet.getId(), before, page)
                : ledger.findBetween(wallet.getId(), IndiaTime.startOf(month), IndiaTime.startOf(month.plusMonths(1)),
                        before, page);
        // One query for the notes of this page's transactions, not one per row.
        Map<Long, String> remarks = new HashMap<>();
        for (Transaction t : transactions.findAllById(entries.stream().map(LedgerEntry::getTransactionId).distinct().toList())) {
            remarks.put(t.getId(), t.getRemarks());
        }
        return CursorPage.from(entries, e -> StatementEntryResponse.from(e, remarks.get(e.getTransactionId())),
                e -> Cursor.encode(e.getId()));
    }
}
