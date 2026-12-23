package com.sparsh.fincore.transfer;

import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.Emails;
import com.sparsh.fincore.common.FincoreMetrics;
import com.sparsh.fincore.common.ErrorCode;
import com.sparsh.fincore.user.User;
import com.sparsh.fincore.user.UserRepository;
import com.sparsh.fincore.user.UserRole;
import com.sparsh.fincore.user.UserStatus;
import com.sparsh.fincore.wallet.SystemWallets;
import com.sparsh.fincore.wallet.UserWallets;
import com.sparsh.fincore.wallet.Wallet;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Entry point for transfer, deposit and withdraw.
 * NOT transactional, on purpose: it resolves wallet ids, does the idempotency lookup, calls the
 * executor (which holds the one database transaction), and maps the outcome to a response or exception.
 */
@Service
public class MovementService {

    /** Name of the unique index on (initiated_by, idempotency_key). */
    private static final String IDEMPOTENCY_CONSTRAINT = "uq_transactions_idem";

    private final SystemWallets systemWallets;
    private final TransactionRepository transactions;
    private final UserRepository users;
    private final MovementExecutor executor;
    private final UserWallets userWallets;
    private final FincoreMetrics metrics;
    private final String currency;

    public MovementService(SystemWallets systemWallets, TransactionRepository transactions, UserRepository users,
                           MovementExecutor executor, UserWallets userWallets, FincoreMetrics metrics,
                           @Value("${fincore.currency}") String currency) {
        this.systemWallets = systemWallets;
        this.transactions = transactions;
        this.users = users;
        this.executor = executor;
        this.userWallets = userWallets;
        this.metrics = metrics;
        this.currency = currency;
    }

    /** Deposit: the user's system wallet shard pays the user's wallet (decision 0034). */
    public TransactionResponse deposit(long userId, BigDecimal amount, String idempotencyKey, String remarks) {
        requireActive(userId);
        String note = cleanRemarks(remarks);
        Wallet user = userWallet(userId);
        SystemWallets.Choice system = systemWallets.forUserWallet(user.getId());
        String hash = hash(TransactionType.DEPOSIT, system.hashWalletId(), user.getId(), amount, note);
        return move(new MovementCommand(TransactionType.DEPOSIT, userId, system.walletId(), user.getId(), amount,
                currency, idempotencyKey, hash, note), user.getId(), null);
    }

    /** Withdraw: the user's wallet pays the user's system wallet shard, with the balance check on the user. */
    public TransactionResponse withdraw(long userId, BigDecimal amount, String idempotencyKey, String remarks) {
        requireActive(userId);
        String note = cleanRemarks(remarks);
        Wallet user = userWallet(userId);
        SystemWallets.Choice system = systemWallets.forUserWallet(user.getId());
        String hash = hash(TransactionType.WITHDRAWAL, user.getId(), system.hashWalletId(), amount, note);
        return move(new MovementCommand(TransactionType.WITHDRAWAL, userId, user.getId(), system.walletId(), amount,
                currency, idempotencyKey, hash, note), user.getId(), null);
    }

    /**
     * Transfer: the caller's wallet pays the receiver's wallet. Resolving the receiver is plain reads with no
     * locks held, and a rejection here (self, unknown, inactive) stores nothing, because nothing was attempted.
     */
    public TransactionResponse transfer(long userId, String receiverEmail, BigDecimal amount, String idempotencyKey,
                                        String remarks) {
        requireActive(userId);
        String note = cleanRemarks(remarks);
        Wallet sender = userWallet(userId);

        User receiver = users.findByEmail(Emails.normalize(receiverEmail))
                .orElseThrow(() -> new BusinessException(ErrorCode.RECEIVER_NOT_FOUND));
        if (receiver.getId() == userId) {
            throw new BusinessException(ErrorCode.SELF_TRANSFER);
        }
        if (receiver.getStatus() != UserStatus.ACTIVE || receiver.getRole() == UserRole.SYSTEM) {
            throw new BusinessException(ErrorCode.RECEIVER_NOT_FOUND);
        }
        Wallet receiverWallet = userWallets.find(receiver.getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.RECEIVER_NOT_FOUND));

        String hash = hash(TransactionType.TRANSFER, sender.getId(), receiverWallet.getId(), amount, note);
        return move(new MovementCommand(TransactionType.TRANSFER, userId, sender.getId(), receiverWallet.getId(), amount,
                currency, idempotencyKey, hash, note), sender.getId(), receiver.getEmail());
    }

    /**
     * A token stays valid for up to 15 minutes, but money must stop moving the moment an account is
     * locked or disabled. A plain read, no lock. Runs before the idempotency lookup, so it also stops replays.
     */
    private void requireActive(long userId) {
        boolean active = users.findById(userId).map(u -> u.getStatus() == UserStatus.ACTIVE).orElse(false);
        if (!active) {
            throw new BusinessException(ErrorCode.UNAUTHENTICATED);
        }
    }

    /**
     * The request hash. For a deposit or withdrawal the system side is always shard 0's id, not the shard that will be
     * used, so the hash depends only on what the client asked for (see SystemWallets).
     */
    private String hash(TransactionType type, long senderWalletId, long receiverWalletId, BigDecimal amount,
                        String remarks) {
        return RequestHasher.hash(type, senderWalletId, receiverWalletId, amount, currency, remarks);
    }

    /** The optional note: trimmed, and null when empty, so "no note" has one form. Length is checked at the request. */
    private static String cleanRemarks(String remarks) {
        String trimmed = remarks == null ? "" : remarks.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private TransactionResponse move(MovementCommand command, long callerWalletId, String counterpartyEmail) {
        TransactionType type = command.type();
        long userId = command.userId();
        String key = command.idempotencyKey();

        Optional<Transaction> existing = transactions.findByInitiatedByAndIdempotencyKey(userId, key);
        if (existing.isPresent()) {
            return replay(existing.get(), command, callerWalletId, counterpartyEmail);
        }

        MovementOutcome outcome;
        try {
            outcome = executor.execute(command);   // one database transaction
        } catch (DataIntegrityViolationException e) {
            if (!violatesIdempotencyIndex(e)) {
                throw e;   // any other integrity error is a real error, never mistaken for a replay
            }
            // A parallel request with this key won. Its result is now committed: return it.
            Transaction winner = transactions.findByInitiatedByAndIdempotencyKey(userId, key).orElseThrow(() -> e);
            return replay(winner, command, callerWalletId, counterpartyEmail);
        }
        return switch (outcome) {
            case MovementOutcome.Completed c -> {
                metrics.movement(type.name(), "completed", "none");
                yield TransactionResponse.from(c.transaction(), callerWalletId, counterpartyEmail);
            }
            case MovementOutcome.Rejected r -> {
                metrics.movement(type.name(), "rejected", r.reason().name());
                throw r.detail() == null
                        ? new BusinessException(r.reason())
                        : new BusinessException(r.reason(), r.detail());
            }
        };
    }

    /** Same key, same request: the stored result again, nothing runs. Same key, different request: 409. */
    private TransactionResponse replay(Transaction existing, MovementCommand command, long callerWalletId,
                                       String counterpartyEmail) {
        if (!existing.getRequestHash().equals(command.requestHash())) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        metrics.movement(command.type().name(), "replayed", "none");
        return switch (existing.getStatus()) {
            case COMPLETED -> TransactionResponse.from(existing, callerWalletId, counterpartyEmail);
            // A FAILED result is replayed as the same rejection. A new attempt needs a new key.
            case FAILED -> throw new BusinessException(ErrorCode.valueOf(existing.getFailureReason()));
            // PENDING is never committed, so this means something is badly wrong.
            case PENDING -> throw new IllegalStateException("Committed transaction " + existing.getId() + " is PENDING");
        };
    }

    /** The duplicate is recognised by constraint name, so a different integrity error is never mistaken for a replay. */
    private static boolean violatesIdempotencyIndex(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(IDEMPOTENCY_CONSTRAINT)) {
                return true;
            }
        }
        return false;
    }

    /** The caller was authenticated and is active, so a missing wallet is an internal error, not a 404. */
    private Wallet userWallet(long userId) {
        return userWallets.find(userId)
                .orElseThrow(() -> new IllegalStateException("User " + userId + " has no " + currency + " wallet"));
    }
}
