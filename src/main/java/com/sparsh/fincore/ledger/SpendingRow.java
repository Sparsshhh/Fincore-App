package com.sparsh.fincore.ledger;

import java.math.BigDecimal;

/** What went to one receiver. The email is null for withdrawals, which are added up together. */
public interface SpendingRow {

    String getEmail();

    BigDecimal getAmount();
}
