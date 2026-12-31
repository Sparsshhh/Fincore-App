package com.sparsh.fincore.transfer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransactionRepository extends JpaRepository<Transaction, Long>, JpaSpecificationExecutor<Transaction> {

    /** Idempotency lookup. A key is unique per user, through uq_transactions_idem. */
    Optional<Transaction> findByInitiatedByAndIdempotencyKey(Long userId, String idempotencyKey);

    /**
     * History: what this wallet may see (see TransactionSpecs), with optional filters and an optional cursor.
     * A Slice, so size + 1 rows and no COUNT over the whole history.
     * The two halves of the rule are read separately and merged: each is then the newest rows of one index, however
     * long the history. As one query, the OR made MySQL collect and sort every row of the wallet, or scan the whole
     * table (decision 0053). No row is in both halves: ck_transactions_distinct_wallets.
     */
    default Slice<Transaction> findVisibleTo(Long walletId, TransactionType type, TransactionStatus status,
                                             Instant from, Instant to, String text, Instant beforeCreatedAt,
                                             Long beforeId, int size) {
        Specification<Transaction> filters = TransactionSpecs.matching(type, status, from, to);
        if (beforeCreatedAt != null) {
            filters = filters.and(TransactionSpecs.olderThan(beforeCreatedAt, beforeId));
        }
        List<Transaction> rows = new ArrayList<>(newest(TransactionSpecs.sentBy(walletId).and(filters)
                .and(TransactionSpecs.mentions(text, "receiverWalletId")), size + 1));
        rows.addAll(newest(TransactionSpecs.receivedBy(walletId).and(filters)
                .and(TransactionSpecs.mentions(text, "senderWalletId")), size + 1));
        rows.sort(Comparator.comparing(Transaction::getCreatedAt).thenComparing(Transaction::getId).reversed());
        return new SliceImpl<>(rows.stream().limit(size).toList(), PageRequest.of(0, size), rows.size() > size);
    }

    private List<Transaction> newest(Specification<Transaction> which, int limit) {
        return findBy(which, q -> q.sortBy(Sort.by(Sort.Direction.DESC, "createdAt", "id")).limit(limit).all());
    }

    /** Demo money added to this wallet (completed deposits) since a moment. Uses idx_transactions_receiver. */
    @Query("select coalesce(sum(t.amount), 0) from Transaction t "
            + "where t.receiverWalletId = :walletId and t.type = 'DEPOSIT' and t.status = 'COMPLETED' "
            + "and t.createdAt >= :since")
    BigDecimal depositedSince(@Param("walletId") Long walletId, @Param("since") Instant since);

    /** One transaction, with the ownership rule built in: empty unless the wallet may see it. */
    default Optional<Transaction> findVisibleById(Long id, Long walletId) {
        return findOne(TransactionSpecs.visibleTo(walletId).and(TransactionSpecs.hasId(id)));
    }
}
