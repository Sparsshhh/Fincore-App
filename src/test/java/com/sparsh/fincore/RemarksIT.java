package com.sparsh.fincore;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** Decision 0042: an optional note on a deposit, withdrawal or transfer, shown on the ledger of both sides. */
class RemarksIT extends AbstractIntegrationTest {

    private ResultActions send(String url, String token, String key, Map<String, Object> body) throws Exception {
        return mvc.perform(post(url).header("Authorization", bearer(token)).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private Map<String, Object> body(String amount, String remarks) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", amount);
        if (remarks != null) {
            body.put("remarks", remarks);
        }
        return body;
    }

    @Test
    void aNoteIsOptional_trimmed_andBlankMeansNone() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        send("/api/v1/wallet/deposit", ann, "d1", body("100.00", null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.remarks").doesNotExist());
        send("/api/v1/wallet/deposit", ann, "d2", body("100.00", "   ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.remarks").doesNotExist());
        send("/api/v1/wallet/deposit", ann, "d3", body("100.00", "  salary  ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.remarks").value("salary"));
    }

    @Test
    void theNoteIsOnTheLedgerOfBothSides_andOfAWithdrawal() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        String ben = registerAndLogin("ben@example.com", PASSWORD);
        fund(ann, "100.00");
        Map<String, Object> pay = body("40.00", "Dinner on Friday");
        pay.put("receiverEmail", "ben@example.com");
        send("/api/v1/transfers", ann, "t1", pay).andExpect(status().isOk())
                .andExpect(jsonPath("$.remarks").value("Dinner on Friday"));
        send("/api/v1/wallet/withdraw", ann, "w1", body("10.00", "Rent")).andExpect(status().isOk());

        mvc.perform(get("/api/v1/wallet/statement").header("Authorization", bearer(ann))).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].remarks").value("Rent"))
                .andExpect(jsonPath("$.content[1].remarks").value("Dinner on Friday"))
                .andExpect(jsonPath("$.content[2].remarks").doesNotExist());   // the funding deposit had no note
        mvc.perform(get("/api/v1/wallet/statement").header("Authorization", bearer(ben))).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].remarks").value("Dinner on Friday"));
        mvc.perform(get("/api/v1/transactions").header("Authorization", bearer(ben))).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].remarks").value("Dinner on Friday"));
        assertBooksBalance();
    }

    @Test
    void aNoteLongerThan140Characters_isRefused_andExactly140IsFine() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        send("/api/v1/wallet/deposit", ann, "d1", body("5.00", "x".repeat(141))).andExpect(status().isBadRequest());
        send("/api/v1/wallet/deposit", ann, "d2", body("5.00", "x".repeat(140))).andExpect(status().isOk());
    }

    @Test
    void sameKeySameNote_replays_butSameKeyAnotherNote_isAConflict() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        send("/api/v1/wallet/deposit", ann, "k", body("5.00", "bonus")).andExpect(status().isOk());
        send("/api/v1/wallet/deposit", ann, "k", body("5.00", "bonus")).andExpect(status().isOk())
                .andExpect(jsonPath("$.remarks").value("bonus"));
        send("/api/v1/wallet/deposit", ann, "k", body("5.00", "gift")).andExpect(status().isConflict());
        send("/api/v1/wallet/deposit", ann, "k", body("5.00", null)).andExpect(status().isConflict());
    }
}
