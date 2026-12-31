package com.sparsh.fincore.transfer;

import com.sparsh.fincore.common.CurrentUser;
import com.sparsh.fincore.common.CursorPage;
import com.sparsh.fincore.common.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read paths for a user's own transactions. No business logic here. */
@RestController
@RequestMapping("/api/v1/transactions")
@Tag(name = "Transactions")
public class TransactionController {

    private final TransactionQueryService queries;

    public TransactionController(TransactionQueryService queries) {
        this.queries = queries;
    }

    @GetMapping
    @Operation(summary = "Own transaction history, newest first",
            description = "Everything you sent, including rejected attempts, and the completed transfers you received.")
    public CursorPage<TransactionResponse> history(
            @RequestParam(defaultValue = "" + PageResponse.DEFAULT_SIZE) int size,
            @Parameter(description = CursorPage.CURSOR_DESCRIPTION) @RequestParam(required = false) String cursor,
            @Parameter(hidden = true) @RequestParam(required = false) String page,
            @RequestParam(required = false) TransactionType type,
            @RequestParam(required = false) TransactionStatus status,
            @Parameter(description = "Inclusive lower bound, ISO-8601 instant, e.g. 2026-01-01T00:00:00Z")
            @RequestParam(required = false) Instant from,
            @Parameter(description = "Exclusive upper bound, ISO-8601 instant")
            @RequestParam(required = false) Instant to,
            @Parameter(description = "Search: part of the other person's email or of the note, or the exact amount")
            @RequestParam(required = false) String q) {
        CursorPage.rejectPageNumber(page);
        return queries.history(CurrentUser.id(), size, cursor, type, status, from, to, q);
    }

    @GetMapping("/{id}")
    @Operation(summary = "One of your own transactions",
            description = "404 if it does not exist or you are not a party to it; the two cases are indistinguishable.")
    public TransactionResponse one(@PathVariable long id) {
        return queries.findOne(CurrentUser.id(), id);
    }
}
