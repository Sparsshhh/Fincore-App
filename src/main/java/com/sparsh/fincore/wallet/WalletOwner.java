package com.sparsh.fincore.wallet;

/** A wallet id and the email of the user who owns it. */
public interface WalletOwner {

    Long getWalletId();

    String getEmail();
}
