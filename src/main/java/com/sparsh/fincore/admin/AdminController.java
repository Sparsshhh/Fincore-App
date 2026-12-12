package com.sparsh.fincore.admin;

import com.sparsh.fincore.common.CurrentUser;
import com.sparsh.fincore.common.PageResponse;
import com.sparsh.fincore.user.UserStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only views, plus two audited operator actions (decision 0047). The ADMIN role is enforced by the security filter chain for everything under /api/v1/admin/**,
 * not here, so a new admin endpoint cannot forget it.
 */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Admin", description = "Read-only views and two audited operator actions. Requires the ADMIN role.")
public class AdminController {

    public record StatusRequest(@NotNull UserStatus status) {
    }

    public record UnlockRequest(@NotBlank @Email @Size(max = 255) String email) {
    }

    private final AdminQueryService queries;
    private final AdminCommandService commands;

    public AdminController(AdminQueryService queries, AdminCommandService commands) {
        this.queries = queries;
        this.commands = commands;
    }

    @PutMapping("/users/{id}/status")
    @Operation(summary = "Set a user's status (ACTIVE, LOCKED or DISABLED)",
            description = "A non-ACTIVE user cannot log in and cannot move money. Not for your own account, "
                    + "admins or the system user.")
    public AdminUserResponse setStatus(@PathVariable long id, @Valid @RequestBody StatusRequest request) {
        return commands.setStatus(CurrentUser.id(), id, request.status());
    }

    @PostMapping("/login-lockouts/clear")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "End a login lockout for an email address")
    public void clearLoginLockout(@Valid @RequestBody UnlockRequest request) {
        commands.clearLoginLockout(CurrentUser.id(), request.email());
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
