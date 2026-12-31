package com.sparsh.fincore.wallet;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WalletRepository extends JpaRepository<Wallet, Long> {

    /**
     * Read without a lock, for balance and for resolving wallet ids. The type is part of the lookup because the system
     * user owns one wallet per shard (decision 0034): only a USER wallet is ever "the wallet of this user".
     */
    Optional<Wallet> findByUserIdAndCurrencyAndType(Long userId, String currency, WalletType type);

    /**
     * The ids of the system wallet's shards for a currency, in shard order (index i is shard i). Plain read.
     * Native because system_currency (set only on SYSTEM rows) is the indexed column; filtering on type and currency
     * reads every wallet, and this runs on every deposit and withdrawal.
     */
    @Query(value = "SELECT id FROM wallets WHERE system_currency = :currency ORDER BY shard", nativeQuery = true)
    List<Long> findSystemWalletIds(@Param("currency") String currency);

    /** Writes this one column, so it cannot carry an old balance back into the row (decision 0057). Null removes it. */
    @Modifying
    @Query(value = "UPDATE wallets SET spending_limit = :amount WHERE id = :id", nativeQuery = true)
    void setSpendingLimit(@Param("id") Long id, @Param("amount") BigDecimal amount);

    /** Who owns these wallets, for showing the other side of a transfer. Plain read, no lock. */
    @Query("select w.id as walletId, u.email as email from Wallet w join User u on u.id = w.userId where w.id in :ids")
    List<WalletOwner> findOwners(@Param("ids") Collection<Long> ids);

    /**
     * The locking read: SELECT ... FOR UPDATE on the primary key, which locks exactly one row.
     * Called twice per movement, lower id first, so the lock order is fixed by the code.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Wallet w where w.id = :id")
    Optional<Wallet> findByIdForUpdate(@Param("id") Long id);
}
