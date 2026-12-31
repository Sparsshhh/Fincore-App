package com.sparsh.fincore.transfer;

import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.ErrorCode;
import com.sparsh.fincore.common.Cursor;
import com.sparsh.fincore.common.CursorPage;
import com.sparsh.fincore.common.PageResponse;
import com.sparsh.fincore.wallet.UserWallets;
import com.sparsh.fincore.wallet.Wallet;
import com.sparsh.fincore.wallet.WalletOwner;
import com.sparsh.fincore.wallet.WalletRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only. The caller's own wallet is always found through the user id from the token. */
@Service
public class TransactionQueryService {

    /** The range of a MySQL DATETIME column, which is what the history filters are compared with. */
    private static final Instant EARLIEST_FILTER = Instant.parse("1000-01-01T00:00:00Z");
    private static final Instant LATEST_FILTER = Instant.parse("9999-12-31T23:59:59.999999Z");

    /** Longer than any note. */
    private static final int MAX_SEARCH = 140;

    private final TransactionRepository transactions;
    private final WalletRepository wallets;
    private final UserWallets userWallets;

    public TransactionQueryService(TransactionRepository transactions, WalletRepository wallets,
                                   UserWallets userWallets) {
        this.transactions = transactions;
        this.wallets = wallets;
        this.userWallets = userWallets;
    }

    /**
     * Newest first, continued with a cursor (decision 0033). Filters are optional; `from` is inclusive and `to` is
     * exclusive. The cursor is the (created_at, id) of the last row of the previous page, the same two columns the list
     * is sorted by, so the next page starts exactly after it.
     */
    @Transactional(readOnly = true)
    public CursorPage<TransactionResponse> history(long userId, int size, String cursor, TransactionType type,
                                                   TransactionStatus status, Instant from, Instant to, String text) {
        requireStorableInstant("from", from);
        requireStorableInstant("to", to);
        if (text != null && text.length() > MAX_SEARCH) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "q: at most " + MAX_SEARCH + " characters");
        }
        Wallet own = userWallets.require(userId);
        Instant beforeCreatedAt = null;
        Long beforeId = null;
        if (!Cursor.isAbsent(cursor)) {
            long[] position = Cursor.decode(cursor, 2);
            beforeCreatedAt = instantFromMicros(position[0]);
            beforeId = position[1];
        }
        Slice<Transaction> result = transactions.findVisibleTo(own.getId(), type, status, from, to, text,
                beforeCreatedAt, beforeId, PageResponse.clampSize(size));

        Map<Long, String> emails = counterpartyEmails(result.getContent(), own.getId());
        return CursorPage.from(result, t -> toResponse(t, own.getId(), emails),
                t -> Cursor.encode(microsOf(t.getCreatedAt()), t.getId()));
    }

    private static long microsOf(Instant instant) {
        return ChronoUnit.MICROS.between(Instant.EPOCH, instant);
    }

    /** A cursor from the client is a number of microseconds, which can be anything: it must be a time the database can compare. */
    private static Instant instantFromMicros(long micros) {
        try {
            Instant instant = Instant.EPOCH.plus(micros, ChronoUnit.MICROS);
            if (instant.isBefore(EARLIEST_FILTER) || instant.isAfter(LATEST_FILTER)) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "cursor: invalid");
            }
            return instant;
        } catch (ArithmeticException | java.time.DateTimeException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "cursor: invalid");
        }
    }

    /**
     * One transaction. A transaction that does not exist and one the caller may not see look exactly the same
     * (404), so ids cannot be probed.
     */
    @Transactional(readOnly = true)
    public TransactionResponse findOne(long userId, long transactionId) {
        Wallet own = userWallets.require(userId);
        Transaction t = transactions.findVisibleById(transactionId, own.getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        return toResponse(t, own.getId(), counterpartyEmails(List.of(t), own.getId()));
    }

    /**
     * An ISO-8601 instant can be a billion years away, but a MySQL DATETIME only covers the years 1000 to 9999.
     * A filter outside that range cannot be compared with created_at: the driver overflowed while converting it
     * and the client got a 500 (decision 0029). Such a value is a mistake in the request, so it is a 400.
     */
    private static void requireStorableInstant(String name, Instant value) {
        if (value != null && (value.isBefore(EARLIEST_FILTER) || value.isAfter(LATEST_FILTER))) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, name + ": out of range");
        }
    }

    private TransactionResponse toResponse(Transaction t, long ownWalletId, Map<Long, String> emails) {
        String counterparty = t.getType() == TransactionType.TRANSFER
                ? emails.get(otherWallet(t, ownWalletId)) : null;   // never the system account's address
        return TransactionResponse.from(t, ownWalletId, counterparty);
    }

    private static long otherWallet(Transaction t, long ownWalletId) {
        return t.getSenderWalletId() == ownWalletId ? t.getReceiverWalletId() : t.getSenderWalletId();
    }

    /** One query for the whole page, not one per row. */
    private Map<Long, String> counterpartyEmails(Collection<Transaction> page, long ownWalletId) {
        Set<Long> ids = new HashSet<>();
        for (Transaction t : page) {
            if (t.getType() == TransactionType.TRANSFER) {
                ids.add(otherWallet(t, ownWalletId));
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        return wallets.findOwners(ids).stream()
                .collect(Collectors.toMap(WalletOwner::getWalletId, WalletOwner::getEmail));
    }
}
