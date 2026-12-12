package com.sparsh.fincore.transfer;

import com.sparsh.fincore.audit.AuditAction;
import com.sparsh.fincore.audit.AuditService;
import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.ErrorCode;
import com.sparsh.fincore.ledger.EntryDirection;
import com.sparsh.fincore.ledger.LedgerEntry;
import com.sparsh.fincore.ledger.LedgerEntryRepository;
import com.sparsh.fincore.user.UserRepository;
import com.sparsh.fincore.user.UserStatus;
import com.sparsh.fincore.wallet.Wallet;
import com.sparsh.fincore.wallet.WalletRepository;
import com.sparsh.fincore.wallet.WalletType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only place money moves. A separate bean from MovementService so that the transaction
 * proxy is actually applied when MovementService calls it. Database work only inside:
 * no HTTP calls, no hashing, no logging of large objects.
 */
@Service
public class MovementExecutor {

    private final WalletRepository wallets;
    private final TransactionRepository transactions;
    private final LedgerEntryRepository ledger;
    private final AuditService audit;
    private final Clock clock;
    private final DemoDepositProperties demoDeposits;
    private final UserRepository users;

    public MovementExecutor(WalletRepository wallets, TransactionRepository transactions,
                            LedgerEntryRepository ledger, AuditService audit, Clock clock,
                            DemoDepositProperties demoDeposits, UserRepository users) {
        this.wallets = wallets;
        this.transactions = transactions;
        this.ledger = ledger;
        this.audit = audit;
        this.clock = clock;
        this.demoDeposits = demoDeposits;
        this.users = users;
    }

    @Transactional
    public MovementOutcome execute(MovementCommand command) {
        // 1. Lock both wallets, lower id first, BEFORE inserting the transaction row.
        //    Inserting first takes shared foreign-key locks on both wallets, and two concurrent
        //    movements then deadlock when upgrading them. Lower id first makes A->B and B->A queue.
        long lowId = Math.min(command.senderWalletId(), command.receiverWalletId());
        long highId = Math.max(command.senderWalletId(), command.receiverWalletId());
        Wallet first = lockWallet(lowId);
        Wallet second = lockWallet(highId);
        Wallet sender = first.getId() == command.senderWalletId() ? first : second;
        Wallet receiver = sender == first ? second : first;

        // One instant for the whole movement, so its rows carry the same timestamp. Taken AFTER the locks (decision
        // 0046): a movement that waited for a lock must not be stamped with the moment it started waiting, or its
        // rows would sort before earlier-committed movements on the same wallet.
        Instant now = clock.instant();

        // 2. Insert the PENDING row and flush now, so a duplicate idempotency key fails here,
        //    before any ledger write.
        Transaction txn = transactions.saveAndFlush(Transaction.pending(command, now));

        // 2b. The accounts must STILL be active (decision 0033). MovementService checked a moment ago, but that read
        //     happened before any lock and long before the commit, so an account locked in between would still move
        //     money. Here the wallets are locked, and the insert above took a shared lock on the initiator's user row
        //     (foreign key initiated_by): a status change to that user cannot commit until this movement does, and one
        //     that already committed is seen by this first plain read of the transaction. So "locked" takes effect
        //     strictly before or strictly after the movement, never in the middle of it. Nothing has been written yet
        //     except the PENDING row, which the exception rolls back, so a refused movement stores nothing.
        requireStillActive(command.userId(), ErrorCode.UNAUTHENTICATED);
        if (command.type() == TransactionType.TRANSFER) {
            requireStillActive(receiver.getUserId(), ErrorCode.RECEIVER_NOT_FOUND);
        }

        // 3. Rules, checked on the locked rows.
        if (!sender.getCurrency().equals(command.currency()) || !receiver.getCurrency().equals(command.currency())) {
            return reject(txn, command, ErrorCode.CURRENCY_MISMATCH);
        }
        if (!sender.canDebit(command.amount())) {
            // A deposit fails here only if the system wallet hit its floor: that is a limit, not "insufficient balance".
            return reject(txn, command, sender.getType() == WalletType.SYSTEM
                    ? ErrorCode.BALANCE_LIMIT_EXCEEDED : ErrorCode.INSUFFICIENT_BALANCE);
        }
        if (!receiver.canCredit(command.amount())) {
            return reject(txn, command, ErrorCode.BALANCE_LIMIT_EXCEEDED);
        }
        // Demo money is capped per wallet by what was MINTED into it, not by its balance (decision 0046): spending
        // or sending the money away does not free room to mint more. Checked under the wallet lock, so two
        // deposits cannot both pass.
        if (command.type() == TransactionType.DEPOSIT
                && transactions.totalDeposited(receiver.getId()).add(command.amount())
                        .compareTo(demoDeposits.maxBalance()) > 0) {
            return reject(txn, command, ErrorCode.BALANCE_LIMIT_EXCEEDED);
        }

        // 4. Move the money: both balances and both ledger entries, together.
        BigDecimal senderAfter = sender.debit(command.amount());
        BigDecimal receiverAfter = receiver.credit(command.amount());
        ledger.save(new LedgerEntry(txn.getId(), sender.getId(), EntryDirection.DEBIT,
                command.amount(), senderAfter, now));
        ledger.save(new LedgerEntry(txn.getId(), receiver.getId(), EntryDirection.CREDIT,
                command.amount(), receiverAfter, now));

        txn.complete(now);
        audit.record(AuditAction.MOVEMENT_COMPLETED, command.userId(), null,
                Map.of("transactionId", txn.getId(), "type", command.type().name(),
                        "amount", command.amount().toPlainString()));
        return new MovementOutcome.Completed(txn);   // commit happens on return
    }

    private void requireStillActive(Long userId, ErrorCode refusal) {
        if (users.findStatusById(userId).filter(s -> s == UserStatus.ACTIVE).isEmpty()) {
            throw new BusinessException(refusal);
        }
    }

    /** Returns normally, so the FAILED row commits. Throwing would roll it back. */
    private MovementOutcome reject(Transaction txn, MovementCommand command, ErrorCode reason) {
        txn.fail(reason.name());
        audit.record(AuditAction.MOVEMENT_FAILED, command.userId(), null,
                Map.of("transactionId", txn.getId(), "type", command.type().name(),
                        "amount", command.amount().toPlainString(), "reason", reason.name()));
        return new MovementOutcome.Rejected(txn, reason);
    }

    /** Wallet ids were resolved moments earlier, so a missing wallet here is an internal error. */
    private Wallet lockWallet(long id) {
        return wallets.findByIdForUpdate(id)
                .orElseThrow(() -> new IllegalStateException("Wallet " + id + " disappeared before locking"));
    }
}
