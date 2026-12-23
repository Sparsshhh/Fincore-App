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
    void amountsInMessagesUseIndianGrouping() {
        assertThat(Money.grouped(BigDecimal.ZERO)).isEqualTo("0.00");
        assertThat(Money.grouped(new BigDecimal("999.5"))).isEqualTo("999.50");
        assertThat(Money.grouped(new BigDecimal("1000"))).isEqualTo("1,000.00");
        assertThat(Money.grouped(new BigDecimal("100000.0000"))).isEqualTo("1,00,000.00");
        assertThat(Money.grouped(new BigDecimal("12345678.90"))).isEqualTo("1,23,45,678.90");
    }

    @Test
    void itNeverRoundsAFigure_itRefusesInstead() {
        assertThatThrownBy(() -> Money.display(new BigDecimal("1.005"))).isInstanceOf(ArithmeticException.class);
    }
}
