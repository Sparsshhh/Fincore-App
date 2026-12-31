package com.sparsh.fincore;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** Decision 0057: a monthly limit people set for themselves. */
class SpendingLimitIT extends AbstractIntegrationTest {

    private ResultActions set(String token, String body) throws Exception {
        return mvc.perform(put("/api/v1/wallet/spending-limit").header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions summary(String token) throws Exception {
        return mvc.perform(get("/api/v1/wallet/summary").header("Authorization", bearer(token)));
    }

    @Test
    void itIsShownWithWhatWasSpentThisMonth_andNeverStopsAPayment() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        String ben = registerAndLogin("ben@example.com", PASSWORD);
        fund(ann, "100.00");
        transfer(ann, "before", "ben@example.com", "5.00").andExpect(status().isOk());
        jdbc.update("UPDATE ledger_entries SET created_at = created_at - INTERVAL 32 DAY");
        summary(ann).andExpect(jsonPath("$.spendingLimit").value(nullValue()))
                .andExpect(jsonPath("$.spentThisMonth").value("0.00"));

        set(ann, "{\"amount\":\"20\"}").andExpect(status().isNoContent());
        transfer(ann, "over", "ben@example.com", "30.00").andExpect(status().isOk());

        summary(ann).andExpect(jsonPath("$.spendingLimit").value("20.00"))
                .andExpect(jsonPath("$.spentThisMonth").value("30.00"));
        summary(ben).andExpect(jsonPath("$.spendingLimit").value(nullValue()));   // it is each person's own
        assertBooksBalance();

        mvc.perform(delete("/api/v1/wallet/spending-limit").header("Authorization", bearer(ann)))
                .andExpect(status().isNoContent());
        summary(ann).andExpect(jsonPath("$.spendingLimit").value(nullValue()));
    }

    @Test
    void nonsenseIsRefused_andItNeedsAToken() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        for (String body : new String[]{"{\"amount\":\"0\"}", "{\"amount\":\"-5\"}", "{\"amount\":\"1.001\"}",
                "{\"amount\":\"1000000000.01\"}", "{}", "{\"amount\":null}"}) {
            set(ann, body).andExpect(status().isBadRequest());
        }
        mvc.perform(delete("/api/v1/wallet/spending-limit")).andExpect(status().isUnauthorized());
    }
}
