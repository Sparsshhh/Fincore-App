package com.sparsh.fincore.transfer;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Used for deposit and withdraw. 10, 10.0 and 10.00 are the same amount; 10.123 is rejected.
 * Between 0.01 and 1,000,000,000.00, at most 2 decimal places. The upper bound keeps one request
 * far below the DECIMAL(19,4) column limit. remarks is an optional note of at most 140 characters.
 */
public record AmountRequest(
        @NotNull @DecimalMin("0.01") @DecimalMax("1000000000.00") @Digits(integer = 15, fraction = 2)
        BigDecimal amount,
        @Size(max = 140) String remarks) {
}
