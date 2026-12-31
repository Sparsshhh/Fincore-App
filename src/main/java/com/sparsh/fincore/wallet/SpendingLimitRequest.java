package com.sparsh.fincore.wallet;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/** The same rules as an amount that moves. */
public record SpendingLimitRequest(
        @NotNull @DecimalMin("0.01") @DecimalMax("1000000000.00") @Digits(integer = 15, fraction = 2)
        BigDecimal amount) {
}
