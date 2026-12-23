package com.sparsh.fincore.transfer;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class DemoDepositPropertiesTest {

    private static DemoDepositProperties with(String maxAmount, String maxPerMonth) {
        return new DemoDepositProperties(true, new BigDecimal(maxAmount), new BigDecimal(maxPerMonth));
    }

    @Test
    void ordinaryLimitsAreAccepted() {
        assertThatCode(() -> with("10000.00", "100000.00")).doesNotThrowAnyException();
        assertThatCode(() -> with("10000", "1E+5")).doesNotThrowAnyException();
        assertThatCode(() -> with("0.01", "0.01")).doesNotThrowAnyException();
    }

    @Test
    void aLimitThatIsZeroNegativeOrNeedsMoreThanTwoDecimals_stopsTheApplicationAtStartup() {
        assertThatThrownBy(() -> with("0", "100000.00")).hasMessageContaining("max-amount");
        assertThatThrownBy(() -> with("-5.00", "100000.00")).hasMessageContaining("max-amount");
        assertThatThrownBy(() -> with("10000.005", "100000.00")).hasMessageContaining("max-amount");
        assertThatThrownBy(() -> with("10000.00", "0.001")).hasMessageContaining("max-per-month");
        assertThatThrownBy(() -> new WalletLimitProperties(new BigDecimal("0"))).hasMessageContaining("wallet.max-balance");
        assertThatThrownBy(() -> new DemoDepositProperties(true, null, new BigDecimal("1.00")))
                .hasMessageContaining("max-amount");
    }
}
