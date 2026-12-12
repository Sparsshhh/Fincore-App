package com.sparsh.fincore.wallet;

import com.sparsh.fincore.common.CurrentUser;
import com.sparsh.fincore.common.CursorPage;
import com.sparsh.fincore.common.PageResponse;
import com.sparsh.fincore.ledger.StatementEntryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Only the read paths. The paths that move money are in MovementController. */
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

    @GetMapping("/statement")
    @Operation(summary = "Your ledger entries, newest first, with the running balance")
    public CursorPage<StatementEntryResponse> statement(
            @RequestParam(defaultValue = "" + PageResponse.DEFAULT_SIZE) int size,
            @Parameter(description = CursorPage.CURSOR_DESCRIPTION) @RequestParam(required = false) String cursor,
            @Parameter(hidden = true) @RequestParam(required = false) String page) {
        CursorPage.rejectPageNumber(page);
        return queries.statement(CurrentUser.id(), size, cursor);
    }
}
