package com.sparsh.fincore.transfer;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The most a user's wallet may hold at any time, like the balance limit on a real prepaid wallet (decision 0050).
 * A deposit or a transfer that would pass it is refused. Spending or sending money makes room again.
 */
@ConfigurationProperties(prefix = "fincore.wallet")
public record WalletLimitProperties(@DefaultValue("200000.00") BigDecimal maxBalance) {

    public WalletLimitProperties {
        DemoDepositProperties.requireMoney(maxBalance, "wallet.max-balance");
    }
}
