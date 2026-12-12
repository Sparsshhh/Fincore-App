package com.sparsh.fincore.admin;

import com.sparsh.fincore.audit.AuditLogRepository;
import com.sparsh.fincore.common.PageResponse;
import com.sparsh.fincore.transfer.TransactionRepository;
import com.sparsh.fincore.user.UserRepository;
import java.util.function.Function;
import org.springframework.data.domain.Sort;
import org.springframework.data.repository.PagingAndSortingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only views for the ADMIN role. Newest first, with the same page size rules as everywhere else. */
@Service
public class AdminQueryService {

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "id");

    private final UserRepository users;
    private final TransactionRepository transactions;
    private final AuditLogRepository auditLogs;

    public AdminQueryService(UserRepository users, TransactionRepository transactions, AuditLogRepository auditLogs) {
        this.users = users;
        this.transactions = transactions;
        this.auditLogs = auditLogs;
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminUserResponse> users(int page, int size) {
        return newestFirst(users, page, size, AdminUserResponse::from);
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminTransactionResponse> transactions(int page, int size) {
        return newestFirst(transactions, page, size, AdminTransactionResponse::from);
    }

    @Transactional(readOnly = true)
    public PageResponse<AuditLogResponse> auditLogs(int page, int size) {
        return newestFirst(auditLogs, page, size, AuditLogResponse::from);
    }

    /** All three lists are the same query: one page of a table, newest first, each row mapped to its response. */
    private static <E, R> PageResponse<R> newestFirst(PagingAndSortingRepository<E, ?> repository, int page,
                                                      int size, Function<E, R> mapper) {
        return PageResponse.from(repository.findAll(PageResponse.pageRequest(page, size, NEWEST_FIRST)), mapper);
    }
}
