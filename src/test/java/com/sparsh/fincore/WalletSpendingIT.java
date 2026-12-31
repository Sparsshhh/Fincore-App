package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Decision 0055: where the money went over the last 30 days, for the ring on Home. */
class WalletSpendingIT extends AbstractIntegrationTest {

    private ResultActions spending(String token) throws Exception {
        return mvc.perform(get("/api/v1/wallet/spending").header("Authorization", bearer(token)));
    }

    @Test
    void addsUpPerReceiver_biggestFirst_withdrawalsTogether_andTheRestAsOther() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        fund(ann, "500.00");
        withdraw(ann, "w1", "30.00").andExpect(status().isOk());
        withdraw(ann, "w2", "20.50").andExpect(status().isOk());
        String[] amounts = {"40.00", "35.00", "25.00", "10.00", "5.25"};
        for (int i = 0; i < amounts.length; i++) {
            register("friend" + i + "@example.com", PASSWORD);
            transfer(ann, "t" + i, "friend" + i + "@example.com", amounts[i]).andExpect(status().isOk());
        }
        transfer(ann, "again", "friend1@example.com", "10.00").andExpect(status().isOk());                  // 45 in all
        transfer(ann, "refused", "friend4@example.com", "9999.00").andExpect(status().isUnprocessableEntity());

        spending(ann).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value("175.75"))
                .andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.items[0].email").value(nullValue()))
                .andExpect(jsonPath("$.items[0].amount").value("50.50"))
                .andExpect(jsonPath("$.items[1].email").value("friend1@example.com"))
                .andExpect(jsonPath("$.items[1].amount").value("45.00"))
                .andExpect(jsonPath("$.items[2].amount").value("40.00"))
                .andExpect(jsonPath("$.items[3].amount").value("25.00"))
                .andExpect(jsonPath("$.other").value("15.25"));
    }

    @Test
    void moneyReceivedAndOldPayments_areLeftOut() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        String ben = registerAndLogin("ben@example.com", PASSWORD);
        fund(ann, "100.00");
        transfer(ann, "old", "ben@example.com", "7.00").andExpect(status().isOk());
        jdbc.update("UPDATE ledger_entries SET created_at = NOW(6) - INTERVAL 31 DAY WHERE wallet_id = ?",
                walletIdOf("ann@example.com"));
        transfer(ann, "new", "ben@example.com", "3.00").andExpect(status().isOk());

        spending(ann).andExpect(jsonPath("$.total").value("3.00")).andExpect(jsonPath("$.items[0].amount").value("3.00"));
        spending(ben).andExpect(jsonPath("$.total").value("0.00")).andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.other").value("0.00"));
    }

    /** Decision 0056. 18:29 UTC is still the same day in India, a minute later is the next one. */
    @Test
    void everyDayIsThere_inIndiaTime_andTheDaysAddUpToTheTotal() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        LocalDate yesterday = LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1);
        LocalDate dayBefore = yesterday.minusDays(1);
        fund(ann, "100.00");
        withdraw(ann, "w1", "10.00");
        jdbc.update("UPDATE ledger_entries SET created_at = ?", dayBefore + " 18:29:00");
        withdraw(ann, "w2", "3.00");
        jdbc.update("UPDATE ledger_entries SET created_at = ? WHERE amount = 3", dayBefore + " 18:30:00");
        withdraw(ann, "w3", "2.00");

        spending(ann).andExpect(jsonPath("$.total").value("15.00"))
                .andExpect(jsonPath("$.daily.length()").value(31))
                .andExpect(jsonPath("$.daily[28].date").value(dayBefore.toString()))
                .andExpect(jsonPath("$.daily[28].moneyIn").value("100.00"))
                .andExpect(jsonPath("$.daily[28].moneyOut").value("10.00"))
                .andExpect(jsonPath("$.daily[29].moneyOut").value("3.00"))
                .andExpect(jsonPath("$.daily[30].moneyOut").value("2.00"))
                .andExpect(jsonPath("$.daily[0].moneyIn").value("0.00"));
    }

    @Test
    void itNeedsAToken() throws Exception {
        assertThat(statusOf(mvc.perform(get("/api/v1/wallet/spending")))).isEqualTo(401);
    }
}
