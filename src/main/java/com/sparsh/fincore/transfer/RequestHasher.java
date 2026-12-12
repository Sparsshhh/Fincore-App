package com.sparsh.fincore.transfer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Detects an idempotency key reused for a different request.
 * The hash is SHA-256 of a canonical string, written as 64 hex characters:
 * TYPE|senderWalletId|receiverWalletId|amount with exactly 4 decimals|CURRENCY
 * Fixing the scale at 4 is what makes 10 and 10.00 hash equally. A note is appended as |remarks only when there is
 * one, so every hash stored before notes existed is still the hash of the same request.
 */
public final class RequestHasher {

    private RequestHasher() {
    }

    public static String hash(TransactionType type, long senderWalletId, long receiverWalletId,
                              BigDecimal amount, String currency) {
        return hash(type, senderWalletId, receiverWalletId, amount, currency, null);
    }

    public static String hash(TransactionType type, long senderWalletId, long receiverWalletId,
                              BigDecimal amount, String currency, String remarks) {
        String canonical = String.join("|",
                type.name(),
                Long.toString(senderWalletId),
                Long.toString(receiverWalletId),
                amount.setScale(4, RoundingMode.UNNECESSARY).toPlainString(),
                currency) + (remarks == null ? "" : "|" + remarks);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }
}
