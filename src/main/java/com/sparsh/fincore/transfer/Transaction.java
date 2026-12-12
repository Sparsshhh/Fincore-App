package com.sparsh.fincore.transfer;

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

/** A request and its outcome. A ledger entry, by contrast, is money that actually moved. */
@Entity
@Table(name = "transactions")
public class Transaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, updatable = false)
    private TransactionType type;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false)
    private TransactionStatus status;

    @Column(name = "sender_wallet_id", nullable = false, updatable = false)
    private Long senderWalletId;

    @Column(name = "receiver_wallet_id", nullable = false, updatable = false)
    private Long receiverWalletId;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, updatable = false)
    private String currency;

    /** The user id from the token. */
    @Column(name = "initiated_by", nullable = false, updatable = false)
    private Long initiatedBy;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    /** 64 hex characters. */
    @Column(name = "request_hash", nullable = false, updatable = false)
    private String requestHash;

    /** Set only when FAILED. */
    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "remarks", updatable = false)
    private String remarks;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected Transaction() {
    }

    public static Transaction pending(MovementCommand c, Instant now) {
        Transaction t = new Transaction();
        t.type = c.type();
        t.status = TransactionStatus.PENDING;
        t.senderWalletId = c.senderWalletId();
        t.receiverWalletId = c.receiverWalletId();
        t.amount = c.amount();
        t.currency = c.currency();
        t.initiatedBy = c.userId();
        t.idempotencyKey = c.idempotencyKey();
        t.requestHash = c.requestHash();
        t.remarks = c.remarks();
        t.createdAt = now;
        return t;
    }

    /** One of only two ways to change status, and both refuse to run unless the status is PENDING. */
    public void complete(Instant now) {
        requirePending();
        status = TransactionStatus.COMPLETED;
        completedAt = now;
    }

    public void fail(String reason) {
        requirePending();
        status = TransactionStatus.FAILED;
        failureReason = reason;
    }

    private void requirePending() {
        if (status != TransactionStatus.PENDING) {
            throw new IllegalStateException("Transaction is already " + status);
        }
    }

    public Long getId() {
        return id;
    }

    public TransactionType getType() {
        return type;
    }

    public TransactionStatus getStatus() {
        return status;
    }

    public Long getSenderWalletId() {
        return senderWalletId;
    }

    public Long getReceiverWalletId() {
        return receiverWalletId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public Long getInitiatedBy() {
        return initiatedBy;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public String getRemarks() {
        return remarks;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Transaction other && id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
