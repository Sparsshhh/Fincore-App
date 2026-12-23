package com.sparsh.fincore.transfer;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings for the demo deposit, the one endpoint that creates money out of nothing (the system wallet "pays" it).
 * That is fine for trying the API on a laptop and dangerous anywhere else, so it is OFF unless someone turns it on
 * deliberately (decision 0031). When it is on, two limits keep the damage small:
 * <ul>
 *   <li>maxAmount: the most a single deposit may add.</li>
 *   <li>maxPerMonth: the most a wallet may be topped up in one calendar month, India time
 *       (MONTHLY_TOPUP_LIMIT_EXCEEDED). Spending does not give this back; the next month does (decision 0050).</li>
 * </ul>
 * How much a wallet may hold is a rule for every wallet, not only for demo money: see {@link WalletLimitProperties}.
 */
@ConfigurationProperties(prefix = "fincore.demo-deposits")
public record DemoDepositProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("10000.00") BigDecimal maxAmount,
        @DefaultValue("200000.00") BigDecimal maxPerMonth) {

    /** A wrong limit stops the application at startup, and keeps the amounts printable as exact two-decimal figures. */
    public DemoDepositProperties {
        requireMoney(maxAmount, "demo-deposits.max-amount");
        requireMoney(maxPerMonth, "demo-deposits.max-per-month");
    }

    static void requireMoney(BigDecimal value, String name) {
        if (value == null || value.signum() <= 0 || value.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(
                    "fincore." + name + " must be a positive amount with at most 2 decimal places");
        }
    }
}
