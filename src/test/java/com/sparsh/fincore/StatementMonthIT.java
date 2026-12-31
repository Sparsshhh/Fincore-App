package com.sparsh.fincore;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Decision 0059: one calendar month of the statement, which starts and ends at midnight in India. */
class StatementMonthIT extends AbstractIntegrationTest {

    private ResultActions month(String token, String month, String cursor) throws Exception {
        return mvc.perform(get("/api/v1/wallet/statement").param("month", month).param("cursor", cursor)
                .param("size", "2").header("Authorization", bearer(token)));
    }

    @Test
    void hasTheEntriesOfThatMonthOnly_acrossPages() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        String[] times = {"2026-02-28 18:29:59", "2026-02-28 18:30:00", "2026-03-15 00:00:00", "2026-03-31 18:29:59",
                "2026-03-31 18:30:00"};   // the 2nd to the 4th are March in India
        for (int i = 0; i < times.length; i++) {
            fund(ann, (i + 1) + ".00");
            jdbc.update("UPDATE ledger_entries SET created_at = ? WHERE wallet_id = ? ORDER BY id DESC LIMIT 1",
                    times[i], walletIdOf("ann@example.com"));
        }

        String first = month(ann, "2026-03", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].amount", Matchers.contains("4.00", "3.00")))
                .andReturn().getResponse().getContentAsString();
        month(ann, "2026-03", mapper.readTree(first).get("nextCursor").asText())
                .andExpect(jsonPath("$.content[*].amount", Matchers.contains("2.00")))
                .andExpect(jsonPath("$.nextCursor").value(Matchers.nullValue()));
        month(ann, "2025-01", "").andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void aMonthThatIsNoneIsRefused() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        for (String month : new String[]{"2026-13", "March", "2026-03-01", "+99999-01", "0001-01"}) {
            month(ann, month, "").andExpect(status().isBadRequest());
        }
    }
}
