package com.sparsh.fincore.transfer;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/** The receiver is named by email; the amount follows the same rules as a deposit or withdrawal. */
public record TransferRequest(
        @NotBlank @Email @Size(max = 255) String receiverEmail,
        @NotNull @DecimalMin("0.01") @DecimalMax("1000000000.00") @Digits(integer = 15, fraction = 2)
        BigDecimal amount,
        @Size(max = 140) String remarks) {
}
