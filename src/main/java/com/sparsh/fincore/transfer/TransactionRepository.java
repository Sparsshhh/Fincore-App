package com.sparsh.fincore.transfer;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface TransactionRepository extends JpaRepository<Transaction, Long>, JpaSpecificationExecutor<Transaction> {

    /** Idempotency lookup. A key is unique per user, through uq_transactions_idem. */
    Optional<Transaction> findByInitiatedByAndIdempotencyKey(Long userId, String idempotencyKey);

    /**
     * History: what this wallet may see (see TransactionSpecs), with optional filters and an optional cursor.
     * A Slice, so one query for size + 1 rows and no COUNT over the whole history.
     */
    default Slice<Transaction> findVisibleTo(Long walletId, TransactionType type, TransactionStatus status,
                                             Instant from, Instant to, Instant beforeCreatedAt, Long beforeId,
                                             Pageable page) {
        Specification<Transaction> spec = TransactionSpecs.visibleTo(walletId, type, status, from, to);
        if (beforeCreatedAt != null) {
            spec = spec.and(TransactionSpecs.olderThan(beforeCreatedAt, beforeId));
        }
        Specification<Transaction> chosen = spec;
        return findBy(chosen, q -> q.slice(page));
    }

    /** One transaction, with the ownership rule built in: empty unless the wallet may see it. */
    default Optional<Transaction> findVisibleById(Long id, Long walletId) {
        return findOne(TransactionSpecs.visibleTo(walletId).and(TransactionSpecs.hasId(id)));
    }
}
