package com.sparsh.fincore.wallet;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Decision 0055. Where the caller's money went over the last {@code days} days, from the ledger, biggest first.
 * {@code total} is the summary's money out, and always equals the items plus {@code other}, the rest of the receivers.
 * {@code daily} has every day of that period in India, oldest first, also the ones without a payment (decision 0056).
 */
public record WalletSpendingResponse(String currency, BigDecimal total, List<Item> items, BigDecimal other, int days,
                                     Instant since, List<Day> daily) {

    /** {@code email} is null for withdrawals. */
    public record Item(String email, BigDecimal amount) {
    }

    public record Day(LocalDate date, BigDecimal moneyIn, BigDecimal moneyOut) {
    }
}
