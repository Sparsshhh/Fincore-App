package com.sparsh.fincore.admin;

import com.sparsh.fincore.common.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only. The ADMIN role is enforced by the security filter chain for everything under /api/v1/admin/**,
 * not here, so a new admin endpoint cannot forget it.
 */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Admin", description = "Read-only views. Requires the ADMIN role.")
public class AdminController {

    private final AdminQueryService queries;

    public AdminController(AdminQueryService queries) {
        this.queries = queries;
    }

    @GetMapping("/users")
    @Operation(summary = "List users, newest first")
    public PageResponse<AdminUserResponse> users(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + PageResponse.DEFAULT_SIZE) int size) {
        return queries.users(page, size);
    }

    @GetMapping("/transactions")
    @Operation(summary = "List all transactions, newest first")
    public PageResponse<AdminTransactionResponse> transactions(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + PageResponse.DEFAULT_SIZE) int size) {
        return queries.transactions(page, size);
    }

    @GetMapping("/audit-logs")
    @Operation(summary = "List audit log entries, newest first")
    public PageResponse<AuditLogResponse> auditLogs(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + PageResponse.DEFAULT_SIZE) int size) {
        return queries.auditLogs(page, size);
    }
}
