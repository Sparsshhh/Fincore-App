package com.sparsh.fincore.wallet;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Decision 0039. What came into and went out of the caller's wallet over the last {@code days} days, from the ledger:
 * money in is every credit (deposits and transfers received), money out every debit (withdrawals and transfers sent).
 * Refused movements wrote no ledger entries, so they are not counted. Amounts are strings like every other amount.
 * {@code spendingLimit} is the caller's own limit for a calendar month in India, null when they set none, and
 * {@code spentThisMonth} every debit of the current one (decision 0057).
 */
public record WalletSummaryResponse(String currency, BigDecimal moneyIn, BigDecimal moneyOut, int days, Instant since,
                                    BigDecimal spendingLimit, BigDecimal spentThisMonth) {
}
