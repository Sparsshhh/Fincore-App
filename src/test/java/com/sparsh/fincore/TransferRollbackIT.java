package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.ledger.EntryDirection;
import com.sparsh.fincore.ledger.LedgerEntry;
import com.sparsh.fincore.ledger.LedgerEntryRepository;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * A technical failure in the middle of a transfer leaves no trace. The ledger repository is wrapped in a spy that
 * really performs the first save (the debit entry is genuinely inserted) and then throws on the second save (the
 * credit). The rollback must remove the debit entry, the transaction row and the balance changes.
 */
class TransferRollbackIT extends AbstractIntegrationTest {

    @MockitoSpyBean
    LedgerEntryRepository ledger;

    private static boolean isCredit(LedgerEntry entry) {
        return entry.getDirection() == EntryDirection.CREDIT;
    }

    @Test
    void aFailureAfterTheDebitWasWritten_rollsEverythingBack() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "100.00");   // before the fault is armed, so the spy behaves normally
        int ledgerBefore = count("SELECT COUNT(*) FROM ledger_entries");
        int transactionsBefore = count("SELECT COUNT(*) FROM transactions");
        int auditBefore = count("SELECT COUNT(*) FROM audit_logs");

        // Arm the fault: saving the CREDIT entry throws. The DEBIT entry is not stubbed, so it really runs and is
        // genuinely inserted before the failure.
        doThrow(new IllegalStateException("boom: simulated database fault"))
                .when(ledger).save(argThat(TransferRollbackIT::isCredit));

        transfer(alice, "t1", "bob@example.com", "40.00")
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

        // Nothing is left: no transaction row, no debit entry, no audit row, and both balances are unchanged.
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(transactionsBefore);
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE idempotency_key = 't1'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isEqualTo(ledgerBefore);
        assertThat(count("SELECT COUNT(*) FROM audit_logs")).isEqualTo(auditBefore);
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("100");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("0");
        assertBooksBalance();
    }

    @Test
    void afterATechnicalError_theSameKeyIsSafeToRetry_andMovesMoneyOnce() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "100.00");

        doThrow(new IllegalStateException("boom")).when(ledger).save(argThat(TransferRollbackIT::isCredit));
        transfer(alice, "t1", "bob@example.com", "40.00").andExpect(status().isInternalServerError());

        // The fault is gone. Nothing was stored, so the same key runs as if it were the first request.
        reset(ledger);
        transfer(alice, "t1", "bob@example.com", "40.00")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("60");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("40");
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE idempotency_key = 't1'")).isEqualTo(1);
        assertBooksBalance();
    }

    @Test
    void aFailureOnTheVeryFirstWrite_alsoLeavesNoTrace() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "100.00");
        int transactionsBefore = count("SELECT COUNT(*) FROM transactions");

        doThrow(new IllegalStateException("boom")).when(ledger).save(any());

        transfer(alice, "t1", "bob@example.com", "40.00").andExpect(status().isInternalServerError());

        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(transactionsBefore);
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("100");
        assertBooksBalance();
    }
}
