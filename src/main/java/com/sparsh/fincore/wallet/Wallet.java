package com.sparsh.fincore.wallet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * The balance changes only through debit and credit, and only inside the movement transaction
 * while the row lock is held and the matching ledger entry is written.
 */
@Entity
@Table(name = "wallets")
public class Wallet {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Plain id, not @ManyToOne: related rows are never loaded implicitly.
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, updatable = false)
    private WalletType type;

    @Column(nullable = false, updatable = false)
    private String currency;

    /** Always 0 for a user wallet. The system wallet is split into shards 0..n-1 (decision 0034, V6). */
    @Column(nullable = false, updatable = false)
    private int shard;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal balance;

    /** Decision 0057. Null when the user set none. Written only by WalletRepository.setSpendingLimit, never by a movement. */
    @Column(name = "spending_limit", insertable = false, updatable = false)
    private BigDecimal spendingLimit;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private Instant updatedAt;

    protected Wallet() {
    }

    private Wallet(Long userId, WalletType type, String currency, Instant now) {
        this.userId = userId;
        this.type = type;
        this.currency = currency;
        this.balance = BigDecimal.ZERO.setScale(4);
        this.createdAt = now;
    }

    public static Wallet forUser(Long userId, String currency, Instant now) {
        return new Wallet(userId, WalletType.USER, currency, now);
    }

    public static Wallet forSystem(Long userId, String currency, Instant now) {
        return new Wallet(userId, WalletType.SYSTEM, currency, now);
    }

    /**
     * Ceiling for a user balance. The column holds 15 integer digits, so without a ceiling two large
     * deposits could overflow it and every later movement would fail with a 500.
     */
    public static final BigDecimal MAX_USER_BALANCE = new BigDecimal("1000000000000.0000");   // 1e12

    /**
     * The system wallet mirrors every user balance (it goes negative as users deposit), so its size is the sum
     * of all user balances, and the number of users is not bounded. It needs its own limit, kept well inside
     * the DECIMAL(19,4) range (about 1e15), or enough accounts at the user ceiling would overflow the column
     * and every later deposit would fail with a 500.
     */
    public static final BigDecimal MIN_SYSTEM_BALANCE = new BigDecimal("-900000000000000.0000");   // -9e14
    public static final BigDecimal MAX_SYSTEM_BALANCE = new BigDecimal("900000000000000.0000");    //  9e14

    /** A wallet may not grow past its ceiling: MAX_USER_BALANCE for a user, MAX_SYSTEM_BALANCE for the system. */
    public boolean canCredit(BigDecimal amount) {
        BigDecimal ceiling = type == WalletType.SYSTEM ? MAX_SYSTEM_BALANCE : MAX_USER_BALANCE;
        return balance.add(amount).compareTo(ceiling) <= 0;
    }

    /**
     * A user wallet needs a balance that covers the amount. The system wallet may go negative,
     * but not below MIN_SYSTEM_BALANCE.
     */
    public boolean canDebit(BigDecimal amount) {
        if (type == WalletType.SYSTEM) {
            return balance.subtract(amount).compareTo(MIN_SYSTEM_BALANCE) >= 0;
        }
        return balance.compareTo(amount) >= 0;
    }

    /** Returns the new balance, which becomes balance_after on the ledger entry. Call only after canDebit. */
    public BigDecimal debit(BigDecimal amount) {
        balance = balance.subtract(amount);
        return balance;
    }

    public BigDecimal credit(BigDecimal amount) {
        balance = balance.add(amount);
        return balance;
    }

    public Long getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public WalletType getType() {
        return type;
    }

    public int getShard() {
        return shard;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public BigDecimal getSpendingLimit() {
        return spendingLimit;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Wallet other && id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
