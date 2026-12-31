package com.sparsh.fincore.wallet;

import com.sparsh.fincore.common.CurrentUser;
import com.sparsh.fincore.common.CursorPage;
import com.sparsh.fincore.common.PageResponse;
import com.sparsh.fincore.ledger.StatementEntryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.YearMonth;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The read paths and the spending limit. The paths that move money are in MovementController. */
@RestController
@RequestMapping("/api/v1/wallet")
@Tag(name = "Wallet")
public class WalletController {

    private final WalletQueryService queries;

    public WalletController(WalletQueryService queries) {
        this.queries = queries;
    }

    @GetMapping
    @Operation(summary = "Your current balance")
    public WalletResponse balance() {
        return queries.balance(CurrentUser.id());
    }

    @GetMapping("/summary")
    @Operation(summary = "Money in and money out over the last 30 days",
            description = "Money in is every credit (deposits and transfers received), money out every debit "
                    + "(withdrawals and transfers sent). Refused movements are not counted.")
    public WalletSummaryResponse summary() {
        return queries.summary(CurrentUser.id());
    }

    @GetMapping("/spending")
    @Operation(summary = "Where the money out of the last 30 days went",
            description = "The four biggest receivers, with withdrawals together as one (no email), and the rest as other.")
    public WalletSpendingResponse spending() {
        return queries.spending(CurrentUser.id());
    }

    @PutMapping("/spending-limit")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Set how much you want to spend in a calendar month",
            description = "A reminder, shown with the summary. No payment is refused because of it.")
    public void setSpendingLimit(@Valid @RequestBody SpendingLimitRequest request) {
        queries.setSpendingLimit(CurrentUser.id(), request.amount());
    }

    @DeleteMapping("/spending-limit")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove your monthly spending limit")
    public void removeSpendingLimit() {
        queries.setSpendingLimit(CurrentUser.id(), null);
    }

    @GetMapping("/statement")
    @Operation(summary = "Your ledger entries, newest first, with the running balance")
    public CursorPage<StatementEntryResponse> statement(
            @RequestParam(defaultValue = "" + PageResponse.DEFAULT_SIZE) int size,
            @Parameter(description = CursorPage.CURSOR_DESCRIPTION) @RequestParam(required = false) String cursor,
            @Parameter(description = "Only this calendar month (India time), e.g. 2026-01")
            @RequestParam(required = false) YearMonth month,
            @Parameter(hidden = true) @RequestParam(required = false) String page) {
        CursorPage.rejectPageNumber(page);
        return queries.statement(CurrentUser.id(), size, cursor, month);
    }
}
