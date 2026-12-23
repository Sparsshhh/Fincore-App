package com.sparsh.fincore.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.ErrorCode;
import com.sparsh.fincore.user.User;
import com.sparsh.fincore.user.UserRepository;
import com.sparsh.fincore.user.UserStatus;
import com.sparsh.fincore.common.FincoreMetrics;
import com.sparsh.fincore.wallet.SystemWallets;
import com.sparsh.fincore.wallet.UserWallets;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.sparsh.fincore.wallet.Wallet;
import com.sparsh.fincore.wallet.WalletRepository;
import com.sparsh.fincore.wallet.WalletType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;

/** Idempotency and outcome mapping in isolation: replay, key reuse, duplicate-key handling, status check. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MovementServiceTest {

    private static final long USER_ID = 7L;
    private static final long USER_WALLET = 2L;
    /** Shard 0, the original system wallet: the request hash always uses this id (decision 0034). */
    private static final long SYSTEM_WALLET = 1L;
    /** Three shards, and wallet 2 maps to index 2 mod 3 = 2, so this user's movements book against shard 2. */
    private static final List<Long> SYSTEM_SHARDS = List.of(SYSTEM_WALLET, 3L, 5L);
    private static final long USERS_SHARD = 5L;
    private static final BigDecimal AMOUNT = new BigDecimal("50.00");
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock WalletRepository wallets;
    @Mock TransactionRepository transactions;
    @Mock UserRepository users;
    @Mock MovementExecutor executor;

    MovementService service;

    @BeforeEach
    void setUp() {
        Wallet userWallet = mock(Wallet.class);
        when(userWallet.getId()).thenReturn(USER_WALLET);
        when(wallets.findByUserIdAndCurrencyAndType(USER_ID, "INR", WalletType.USER)).thenReturn(Optional.of(userWallet));
        when(wallets.findSystemWalletIds("INR")).thenReturn(SYSTEM_SHARDS);
        givenUserStatus(UserStatus.ACTIVE);
        service = new MovementService(new SystemWallets(wallets, "INR"), transactions, users, executor,
                new UserWallets(wallets, "INR"), new FincoreMetrics(new SimpleMeterRegistry()), "INR");
    }

    /** Build the mock first, then stub the repository with it: nesting the two confuses Mockito. */
    private void givenUserStatus(UserStatus status) {
        User user = mock(User.class);
        when(user.getStatus()).thenReturn(status);
        when(users.findById(USER_ID)).thenReturn(Optional.of(user));
    }

    /** A stored deposit transaction for the same request the service will build: booked on the user's shard. */
    private static Transaction storedDeposit(BigDecimal amount) {
        String hash = RequestHasher.hash(TransactionType.DEPOSIT, SYSTEM_WALLET, USER_WALLET, amount, "INR");
        return Transaction.pending(new MovementCommand(TransactionType.DEPOSIT, USER_ID, USERS_SHARD, USER_WALLET,
                amount, "INR", "key-1", hash, null), NOW);
    }

    private MovementCommand commandSentToTheExecutor() {
        ArgumentCaptor<MovementCommand> sent = ArgumentCaptor.forClass(MovementCommand.class);
        verify(executor).execute(sent.capture());
        return sent.getValue();
    }

    @Test
    void depositAndWithdrawal_bookAgainstTheUsersShard_butHashWithShardZero() {
        when(transactions.findByInitiatedByAndIdempotencyKey(any(), any())).thenReturn(Optional.empty());
        Transaction done = storedDeposit(AMOUNT);
        done.complete(NOW);
        when(executor.execute(any())).thenReturn(new MovementOutcome.Completed(done));

        service.deposit(USER_ID, AMOUNT, "key-1", null);
        MovementCommand deposit = commandSentToTheExecutor();
        assertThat(deposit.senderWalletId()).isEqualTo(USERS_SHARD);
        assertThat(deposit.receiverWalletId()).isEqualTo(USER_WALLET);
        assertThat(deposit.requestHash()).isEqualTo(
                RequestHasher.hash(TransactionType.DEPOSIT, SYSTEM_WALLET, USER_WALLET, AMOUNT, "INR"));

        clearInvocations(executor);
        service.withdraw(USER_ID, AMOUNT, "key-2", null);
        MovementCommand withdrawal = commandSentToTheExecutor();
        assertThat(withdrawal.senderWalletId()).isEqualTo(USER_WALLET);
        assertThat(withdrawal.receiverWalletId()).isEqualTo(USERS_SHARD);
        assertThat(withdrawal.requestHash()).isEqualTo(
                RequestHasher.hash(TransactionType.WITHDRAWAL, USER_WALLET, SYSTEM_WALLET, AMOUNT, "INR"));
    }

    @Test
    void aReplay_stillMatches_whenShardsWereAddedSinceAndTheUserNowMapsElsewhere() {
        Transaction stored = storedDeposit(AMOUNT);   // booked on shard 2 of 3
        stored.complete(NOW);
        when(transactions.findByInitiatedByAndIdempotencyKey(USER_ID, "key-1")).thenReturn(Optional.of(stored));
        // The shard count changed: wallet 2 now maps to 2 mod 2 = shard 0, not the shard the request was booked on.
        when(wallets.findSystemWalletIds("INR")).thenReturn(List.of(SYSTEM_WALLET, 3L));

        TransactionResponse response = service.deposit(USER_ID, AMOUNT, "key-1", null);

        assertThat(response.status()).isEqualTo(TransactionStatus.COMPLETED);
        verifyNoInteractions(executor);
    }

    @Test
    void completedOutcome_isMappedToAResponse() {
        Transaction txn = storedDeposit(AMOUNT);
        txn.complete(NOW);
        when(transactions.findByInitiatedByAndIdempotencyKey(USER_ID, "key-1")).thenReturn(Optional.empty());
        when(executor.execute(any())).thenReturn(new MovementOutcome.Completed(txn));

        TransactionResponse response = service.deposit(USER_ID, AMOUNT, "key-1", null);

        assertThat(response.status()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(response.direction()).isEqualTo(TransactionResponse.Direction.RECEIVED);
        assertThat(response.amount()).isEqualByComparingTo("50");
    }

    @Test
    void rejectedOutcome_isThrownAsItsBusinessReason() {
        Transaction txn = storedDeposit(AMOUNT);
        txn.fail("INSUFFICIENT_BALANCE");
        when(transactions.findByInitiatedByAndIdempotencyKey(USER_ID, "key-1")).thenReturn(Optional.empty());
        when(executor.execute(any())).thenReturn(new MovementOutcome.Rejected(txn, ErrorCode.INSUFFICIENT_BALANCE, null));

        assertThatThrownBy(() -> service.deposit(USER_ID, AMOUNT, "key-1", null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE));
    }

    @Test
    void existingKeyWithTheSameRequest_isReplayed_andTheExecutorIsNeverCalled() {
        Transaction stored = storedDeposit(AMOUNT);
        stored.complete(NOW);
        when(transactions.findByInitiatedByAndIdempotencyKey(USER_ID, "key-1")).thenReturn(Optional.of(stored));

        TransactionResponse response = service.deposit(USER_ID, new BigDecimal("50"), "key-1", null);   // 50 == 50.00

        assertThat(response.status()).isEqualTo(TransactionStatus.COMPLETED);
        verifyNoInteractions(executor);
    }

    @Test
    void existingKeyWithADifferentRequest_isRejectedAsKeyReused() {
        Transaction stored = storedDeposit(AMOUNT);
        stored.complete(NOW);
        when(transactions.findByInitiatedByAndIdempotencyKey(USER_ID, "key-1")).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> service.deposit(USER_ID, new BigDecimal("51.00"), "key-1", null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED));
        verifyNoInteractions(executor);
    }

    @Test
    void existingFailedKey_replaysTheSameRejection() {
        Transaction stored = storedDeposit(AMOUNT);
        stored.fail("INSUFFICIENT_BALANCE");
        when(transactions.findByInitiatedByAndIdempotencyKey(USER_ID, "key-1")).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> service.deposit(USER_ID, AMOUNT, "key-1", null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE));
        verifyNoInteractions(executor);
    }

    @Test
    void duplicateKeyOnTheIdempotencyIndex_returnsTheWinnersResult() {
        Transaction winner = storedDeposit(AMOUNT);
        winner.complete(NOW);
        // First lookup: nothing yet. After the parallel request commits: the winner.
        when(transactions.findByInitiatedByAndIdempotencyKey(USER_ID, "key-1"))
                .thenReturn(Optional.empty(), Optional.of(winner));
        when(executor.execute(any())).thenThrow(new DataIntegrityViolationException(
                "could not execute statement",
                new RuntimeException("Duplicate entry '7-key-1' for key 'transactions.uq_transactions_idem'")));

        TransactionResponse response = service.deposit(USER_ID, AMOUNT, "key-1", null);

        assertThat(response.status()).isEqualTo(TransactionStatus.COMPLETED);
        verify(executor, times(1)).execute(any());
    }

    @Test
    void anyOtherIntegrityError_isRethrown_neverMistakenForAReplay() {
        when(transactions.findByInitiatedByAndIdempotencyKey(USER_ID, "key-1")).thenReturn(Optional.empty());
        DataIntegrityViolationException other = new DataIntegrityViolationException(
                "could not execute statement",
                new RuntimeException("Check constraint 'ck_wallets_balance' is violated."));
        when(executor.execute(any())).thenThrow(other);

        assertThatThrownBy(() -> service.deposit(USER_ID, AMOUNT, "key-1", null)).isSameAs(other);
        verify(transactions, times(1)).findByInitiatedByAndIdempotencyKey(USER_ID, "key-1");   // no second lookup
    }

    @Test
    void aLockedOrDisabledUser_isStoppedBeforeAnythingElseHappens() {
        for (UserStatus status : new UserStatus[]{UserStatus.LOCKED, UserStatus.DISABLED}) {
            givenUserStatus(status);

            assertThatThrownBy(() -> service.withdraw(USER_ID, AMOUNT, "key-1", null))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getCode()).isEqualTo(ErrorCode.UNAUTHENTICATED));
        }
        verifyNoInteractions(executor);
        verify(transactions, never()).findByInitiatedByAndIdempotencyKey(any(), any());
    }

    @Test
    void anUnknownUser_isStopped() {
        when(users.findById(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deposit(USER_ID, AMOUNT, "key-1", null)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(executor);
    }
}
