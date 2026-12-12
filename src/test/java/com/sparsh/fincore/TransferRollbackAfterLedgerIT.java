package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.audit.AuditAction;
import com.sparsh.fincore.audit.AuditService;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * The failure comes at the very end, after BOTH ledger entries have really been inserted and both balances changed:
 * the audit write for the completed movement throws. Everything, including both entries, must roll back, because
 * the audit row is meant to commit together with the movement.
 */
class TransferRollbackAfterLedgerIT extends AbstractIntegrationTest {

    @MockitoSpyBean
    AuditService audit;

    @Test
    void aFailureAfterBothLedgerEntriesAreWritten_rollsBackAllOfIt() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "100.00");
        int ledgerBefore = count("SELECT COUNT(*) FROM ledger_entries");
        int transactionsBefore = count("SELECT COUNT(*) FROM transactions");

        // Only the audit write for a completed movement fails; every other audit call runs for real.
        doThrow(new IllegalStateException("boom: audit write failed"))
                .when(audit).record(eq(AuditAction.MOVEMENT_COMPLETED), any(), any(), any());

        transfer(alice, "t1", "bob@example.com", "40.00")
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).as("both entries rolled back").isEqualTo(ledgerBefore);
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(transactionsBefore);
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("100");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("0");
        assertBooksBalance();
    }
}
