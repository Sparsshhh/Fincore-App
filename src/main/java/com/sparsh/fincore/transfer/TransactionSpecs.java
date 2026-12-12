package com.sparsh.fincore.transfer;

import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/**
 * THE visibility rule, written once and used by both the list and the single lookup, so ownership cannot be
 * forgotten in one of them:
 * <pre>
 *   sender_wallet_id = :wallet  OR  (receiver_wallet_id = :wallet AND status = 'COMPLETED')
 * </pre>
 * A sender sees every attempt they made, including failures. A receiver sees only money that arrived; without the
 * status condition a receiver would see other people's failed attempts to pay them.
 */
final class TransactionSpecs {

    private TransactionSpecs() {
    }

    /** What this wallet may see, narrowed by the optional filters (a null filter adds no condition). */
    static Specification<Transaction> visibleTo(long walletId, TransactionType type, TransactionStatus status,
                                                Instant from, Instant to) {
        return (root, query, cb) -> {
            List<Predicate> all = new ArrayList<>();
            all.add(cb.or(
                    cb.equal(root.get("senderWalletId"), walletId),
                    cb.and(cb.equal(root.get("receiverWalletId"), walletId),
                            cb.equal(root.get("status"), TransactionStatus.COMPLETED))));
            if (type != null) {
                all.add(cb.equal(root.get("type"), type));
            }
            if (status != null) {
                all.add(cb.equal(root.get("status"), status));
            }
            if (from != null) {
                all.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                all.add(cb.lessThan(root.get("createdAt"), to));
            }
            return cb.and(all.toArray(new Predicate[0]));
        };
    }

    static Specification<Transaction> visibleTo(long walletId) {
        return visibleTo(walletId, null, null, null, null);
    }

    /**
     * Everything older than the row a cursor points at, in the list's own order (created_at, then id, both
     * descending): a row is older if it was created earlier, or at the same instant with a smaller id.
     */
    static Specification<Transaction> olderThan(Instant createdAt, long id) {
        return (root, query, cb) -> cb.or(
                cb.lessThan(root.get("createdAt"), createdAt),
                cb.and(cb.equal(root.get("createdAt"), createdAt), cb.lessThan(root.get("id"), id)));
    }

    static Specification<Transaction> hasId(long id) {
        return (root, query, cb) -> cb.equal(root.get("id"), id);
    }
}
