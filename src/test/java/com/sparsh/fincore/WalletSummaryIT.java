package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Decision 0039: money in and money out over the last 30 days, for the web app's dashboard. */
class WalletSummaryIT extends AbstractIntegrationTest {

    private ResultActions summary(String token) throws Exception {
        return mvc.perform(get("/api/v1/wallet/summary").header("Authorization", bearer(token)));
    }

    @Test
    void aNewWallet_hasNothingInAndNothingOut_asStrings() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);

        summary(ann).andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.moneyIn").value("0.00"))
                .andExpect(jsonPath("$.moneyOut").value("0.00"))
                .andExpect(jsonPath("$.days").value(30))
                .andExpect(jsonPath("$.since").exists());
    }

    @Test
    void creditsAreMoneyIn_debitsAreMoneyOut_andARefusedMovementCountsForNothing() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        String ben = registerAndLogin("ben@example.com", PASSWORD);
        fund(ann, "100.00");                                                            // in 100
        withdraw(ann, "w1", "30.00").andExpect(status().isOk());                       // out 30
        transfer(ann, "t1", "ben@example.com", "20.00").andExpect(status().isOk());    // out 20
        fund(ben, "75.50");
        transfer(ben, "t2", "ann@example.com", "50.25").andExpect(status().isOk());    // in 50.25
        transfer(ann, "t3", "ben@example.com", "9999.00").andExpect(status().isUnprocessableEntity());   // refused

        summary(ann).andExpect(jsonPath("$.moneyIn").value("150.25")).andExpect(jsonPath("$.moneyOut").value("50.00"));
        // Ben's side is his own: 75.50 + 20 in, 50.25 out. Neither user sees the other's totals.
        summary(ben).andExpect(jsonPath("$.moneyIn").value("95.50")).andExpect(jsonPath("$.moneyOut").value("50.25"));
    }

    @Test
    void entriesOlderThan30Days_areLeftOut() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        fund(ann, "10.00");
        fund(ann, "5.00");
        // Age the first deposit's ledger entry (as the owner account; the application cannot edit the ledger).
        long oldest = jdbc.queryForObject("SELECT MIN(id) FROM ledger_entries WHERE wallet_id = ?", Long.class,
                walletIdOf("ann@example.com"));
        jdbc.update("UPDATE ledger_entries SET created_at = NOW(6) - INTERVAL 31 DAY WHERE id = ?", oldest);

        summary(ann).andExpect(jsonPath("$.moneyIn").value("5.00"));
        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("15");   // the balance itself is all-time
    }

    @Test
    void itNeedsAToken() throws Exception {
        assertThat(statusOf(mvc.perform(get("/api/v1/wallet/summary")))).isEqualTo(401);
    }
}
