package com.sparsh.fincore.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void anAmountIsAlwaysShownWithTwoDecimals_whateverScaleItWasStoredWith() {
        assertThat(Money.display(new BigDecimal("50")).toPlainString()).isEqualTo("50.00");
        assertThat(Money.display(new BigDecimal("50.5000")).toPlainString()).isEqualTo("50.50");
        assertThat(Money.display(new BigDecimal("1E+3")).toPlainString()).isEqualTo("1000.00");
        assertThat(Money.display(new BigDecimal("0.0000")).toPlainString()).isEqualTo("0.00");
    }

    @Test
    void itNeverRoundsAFigure_itRefusesInstead() {
        assertThatThrownBy(() -> Money.display(new BigDecimal("1.005"))).isInstanceOf(ArithmeticException.class);
    }
}
