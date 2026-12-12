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
 *   <li>maxBalance: a deposit that would take the total ever minted into a wallet above this is refused
 *       (BALANCE_LIMIT_EXCEEDED). Money that arrives by transfer is not counted, only money minted by deposits,
 *       and spending it does not give the room back (decision 0046).</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "fincore.demo-deposits")
public record DemoDepositProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("10000.00") BigDecimal maxAmount,
        @DefaultValue("100000.00") BigDecimal maxBalance) {

    /** A wrong limit stops the application at startup, and keeps the amounts printable as exact two-decimal figures. */
    public DemoDepositProperties {
        requireMoney(maxAmount, "max-amount");
        requireMoney(maxBalance, "max-balance");
    }

    private static void requireMoney(BigDecimal value, String name) {
        if (value == null || value.signum() <= 0 || value.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(
                    "fincore.demo-deposits." + name + " must be a positive amount with at most 2 decimal places");
        }
    }
}
