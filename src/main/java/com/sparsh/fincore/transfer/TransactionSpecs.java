package com.sparsh.fincore.transfer;

import com.sparsh.fincore.user.User;
import com.sparsh.fincore.wallet.Wallet;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

    /** The first half of the rule: everything this wallet tried to send. */
    static Specification<Transaction> sentBy(long walletId) {
        return (root, query, cb) -> cb.equal(root.get("senderWalletId"), walletId);
    }

    /** The second half: money that arrived. */
    static Specification<Transaction> receivedBy(long walletId) {
        return (root, query, cb) -> cb.and(cb.equal(root.get("receiverWalletId"), walletId),
                cb.equal(root.get("status"), TransactionStatus.COMPLETED));
    }

    static Specification<Transaction> visibleTo(long walletId) {
        return sentBy(walletId).or(receivedBy(walletId));
    }

    /** The optional filters of the list (a null filter adds no condition). */
    static Specification<Transaction> matching(TransactionType type, TransactionStatus status, Instant from, Instant to) {
        return (root, query, cb) -> {
            List<Predicate> all = new ArrayList<>();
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

    /**
     * Decision 0060. The search box: the other person's email, the note, or exactly this amount. `otherSide` is the
     * wallet column of the other person in the half of the rule being read. Only a transfer has another person: the
     * system account behind a deposit or withdrawal is never matched.
     * shortcut: reads through the wallet's own history until the page is full; a full-text index if one wallet
     * ever has hundreds of thousands of payments.
     */
    static Specification<Transaction> mentions(String text, String otherSide) {
        if (text == null || text.isBlank()) {
            return (root, query, cb) -> cb.conjunction();
        }
        String typed = text.strip();
        String like = "%" + typed.replaceAll("[!%_]", "!$0") + "%";
        String number = typed.replaceAll("[₹,\\s]", "");
        return (root, query, cb) -> {
            Subquery<Integer> person = query.subquery(Integer.class);
            Root<Wallet> wallet = person.from(Wallet.class);
            Root<User> user = person.from(User.class);
            person.select(cb.literal(1)).where(cb.equal(wallet.get("id"), root.get(otherSide)),
                    cb.equal(user.get("id"), wallet.get("userId")),
                    cb.like(user.get("email"), like.toLowerCase(Locale.ROOT), '!'));
            Predicate found = cb.or(cb.like(root.get("remarks"), like, '!'),
                    cb.and(cb.equal(root.get("type"), TransactionType.TRANSFER), cb.exists(person)));
            return number.matches("\\d{1,15}(\\.\\d{1,2})?")
                    ? cb.or(found, cb.equal(root.get("amount"), new BigDecimal(number))) : found;
        };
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
