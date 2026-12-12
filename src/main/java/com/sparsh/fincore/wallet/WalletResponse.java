package com.sparsh.fincore.wallet;

import com.sparsh.fincore.common.Money;
import java.math.BigDecimal;

public record WalletResponse(Long walletId, String currency, BigDecimal balance) {

    public static WalletResponse from(Wallet w) {
        return new WalletResponse(w.getId(), w.getCurrency(), Money.display(w.getBalance()));
    }
}
