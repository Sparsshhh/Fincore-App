package com.sparsh.fincore.wallet;

import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.ErrorCode;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * "The wallet that belongs to this user, in the platform currency", asked in one place. Every service that starts
 * from the user id in the token used to carry its own copy of this lookup and of the currency setting.
 */
@Component
public class UserWallets {

    private final WalletRepository wallets;
    private final String currency;

    public UserWallets(WalletRepository wallets, @Value("${fincore.currency}") String currency) {
        this.wallets = wallets;
        this.currency = currency;
    }

    public Optional<Wallet> find(long userId) {
        return wallets.findByUserIdAndCurrencyAndType(userId, currency, WalletType.USER);
    }

    /** For reads on the caller's own wallet: a 404, the same answer whatever the reason. */
    public Wallet require(long userId) {
        return find(userId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}
