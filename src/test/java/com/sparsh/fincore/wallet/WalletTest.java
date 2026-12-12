package com.sparsh.fincore.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class WalletTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private static BigDecimal amount(String value) {
        return new BigDecimal(value);
    }

    @Test
    void newWalletStartsAtZero() {
        assertThat(Wallet.forUser(1L, "INR", NOW).getBalance()).isEqualByComparingTo("0");
    }

    @Test
    void creditThenDebit_returnsTheNewBalanceEachTime() {
        Wallet wallet = Wallet.forUser(1L, "INR", NOW);

        assertThat(wallet.credit(amount("100.00"))).isEqualByComparingTo("100");
        assertThat(wallet.debit(amount("30.50"))).isEqualByComparingTo("69.50");
        assertThat(wallet.getBalance()).isEqualByComparingTo("69.50");
    }

    @Test
    void userWallet_canDebitUpToItsBalance_butNotMore() {
        Wallet wallet = Wallet.forUser(1L, "INR", NOW);
        wallet.credit(amount("50.00"));

        assertThat(wallet.canDebit(amount("50.00"))).isTrue();    // exactly the balance, compared with compareTo
        assertThat(wallet.canDebit(amount("50"))).isTrue();       // 50 and 50.00 are the same amount
        assertThat(wallet.canDebit(amount("50.01"))).isFalse();
    }

    @Test
    void userWallet_canBeCreditedUpToTheCeiling_butNotPastIt() {
        Wallet wallet = Wallet.forUser(1L, "INR", NOW);
        wallet.credit(amount("999999999999.00"));

        assertThat(wallet.canCredit(amount("1.00"))).isTrue();     // exactly 1e12
        assertThat(wallet.canCredit(amount("1.01"))).isFalse();
    }

    @Test
    void systemWallet_hasItsOwnCeiling_wellInsideTheColumnRange() {
        Wallet system = Wallet.forSystem(1L, "INR", NOW);

        assertThat(system.canCredit(amount("900000000000000.00"))).isTrue();    // exactly 9e14
        assertThat(system.canCredit(amount("900000000000000.01"))).isFalse();
    }

    @Test
    void emptyUserWallet_cannotDebitAnything() {
        assertThat(Wallet.forUser(1L, "INR", NOW).canDebit(amount("0.01"))).isFalse();
    }

    @Test
    void systemWallet_goesNegative_butNotBelowItsFloor() {
        Wallet system = Wallet.forSystem(1L, "INR", NOW);

        assertThat(system.canDebit(amount("1000000"))).isTrue();
        assertThat(system.debit(amount("1000000"))).isEqualByComparingTo("-1000000");

        // The floor is -9e14: from -1,000,000 there is room for 899,999,999,000,000 more, and not a paisa beyond.
        assertThat(system.canDebit(amount("899999999000000.00"))).isTrue();
        assertThat(system.canDebit(amount("899999999000000.01"))).isFalse();
    }
}
