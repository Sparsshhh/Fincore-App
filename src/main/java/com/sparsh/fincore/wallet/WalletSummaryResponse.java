package com.sparsh.fincore.wallet;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Decision 0039. What came into and went out of the caller's wallet over the last {@code days} days, from the ledger:
 * money in is every credit (deposits and transfers received), money out every debit (withdrawals and transfers sent).
 * Refused movements wrote no ledger entries, so they are not counted. Amounts are strings like every other amount.
 */
public record WalletSummaryResponse(String currency, BigDecimal moneyIn, BigDecimal moneyOut, int days, Instant since) {
}
