package com.sparsh.fincore.transfer;

import com.sparsh.fincore.common.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves the paths that move money. No business logic here.
 * "produces" makes Spring check the Accept header BEFORE the method runs. Without it a request with, say,
 * "Accept: application/xml" moved the money first and only then failed with 406 while writing the reply, so the
 * client was told "error" about a movement that had completed (decision 0029).
 */
@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Money movement", description = "Every call needs an Idempotency-Key header.")
public class MovementController {

    private final MovementService movements;

    public MovementController(MovementService movements) {
        this.movements = movements;
    }

    @PostMapping("/wallet/withdraw")
    @Operation(summary = "Take money out of your wallet")
    public TransactionResponse withdraw(
            @Parameter(description = IdempotencyKey.DESCRIPTION, required = true)
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody AmountRequest request) {
        return movements.withdraw(CurrentUser.id(), request.amount(), IdempotencyKey.require(key),
                request.remarks());
    }

    @PostMapping("/transfers")
    @Operation(summary = "Send money to another user",
            description = "The receiver is named by email. A business rejection such as insufficient balance is "
                    + "stored and returns 422; replaying the same key returns the same result.")
    public TransactionResponse transfer(
            @Parameter(description = IdempotencyKey.DESCRIPTION, required = true)
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody TransferRequest request) {
        return movements.transfer(CurrentUser.id(), request.receiverEmail(), request.amount(), IdempotencyKey.require(key),
                request.remarks());
    }
}
