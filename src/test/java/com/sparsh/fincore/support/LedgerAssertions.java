package com.sparsh.fincore.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.sparsh.fincore.ledger.ReconciliationRepository;

/** The five books-balance checks as one assertion. Call at the end of every money test. */
public final class LedgerAssertions {

    private LedgerAssertions() {
    }

    public static void assertBooksBalance(ReconciliationRepository checks) {
        assertThat(checks.r1BalanceEqualsNewestEntry()).as("R1 wallet balance = newest ledger entry").isEmpty();
        assertThat(checks.r2BalanceEqualsCreditsMinusDebits()).as("R2 wallet balance = credits - debits").isEmpty();
        assertThat(checks.r3LedgerSumsToZero()).as("R3 whole ledger sums to zero").isEmpty();
        assertThat(checks.r4EntryCountMatchesStatus()).as("R4 entry count matches status").isEmpty();
        assertThat(checks.r5EntriesOnRightWalletsWithRightAmount()).as("R5 entries on right wallets").isEmpty();
    }
}
