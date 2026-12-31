package com.sparsh.fincore.ledger;

import java.math.BigDecimal;

/** What one direction added up to on one day, written like 2026-01-31. */
public interface DailyRow {

    String getDay();

    String getDirection();

    BigDecimal getAmount();
}
