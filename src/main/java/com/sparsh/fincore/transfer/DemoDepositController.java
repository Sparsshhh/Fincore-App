package com.sparsh.fincore.transfer;

import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.CurrentUser;
import com.sparsh.fincore.common.ErrorCode;
import com.sparsh.fincore.common.Money;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The demo top-up. This controller does not exist unless fincore.demo-deposits.enabled=true, so by default the
 * path is a plain 404 and is absent from the API documentation: there is nothing to attack and nothing to
 * misconfigure (decision 0031). A real deployment gets its money from a payment provider instead.
 */
@RestController
@ConditionalOnProperty(prefix = "fincore.demo-deposits", name = "enabled", havingValue = "true")
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Money movement")
public class DemoDepositController {

    private final MovementService movements;
    private final DemoDepositProperties limits;

    public DemoDepositController(MovementService movements, DemoDepositProperties limits) {
        this.movements = movements;
        this.limits = limits;
    }

    @PostMapping("/wallet/deposit")
    @Operation(summary = "Add demo money to your wallet",
            description = "Only when the server runs with demo deposits enabled. The platform's system wallet pays "
                    + "you. Limited per request, per calendar month and by the most a wallet may hold.")
    public TransactionResponse deposit(
            @Parameter(description = IdempotencyKey.DESCRIPTION, required = true)
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody AmountRequest request) {
        String validKey = IdempotencyKey.require(key);
        if (request.amount().compareTo(limits.maxAmount()) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "A deposit may be at most " + Money.display(limits.maxAmount()).toPlainString() + ".");
        }
        return movements.deposit(CurrentUser.id(), request.amount(), validKey, request.remarks());
    }
}
