package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Decision 0031: every amount leaves the API as a JSON string. A JSON number is a 64-bit float in JavaScript, which
 * holds about 15 to 16 significant digits, and a balance can have 15 (the ceiling is 1e12 with 2 decimals).
 */
class AmountsAsStringsIT extends AbstractIntegrationTest {

    private static final Set<String> AMOUNT_FIELDS = Set.of("amount", "balance", "balanceAfter");

    private JsonNode body(String url, String token) throws Exception {
        return mapper.readTree(mvc.perform(get(url).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    /** Collects every amount-like field anywhere in the document and fails if one is not a JSON string. */
    private static List<String> amountsIn(JsonNode node) {
        List<String> found = new ArrayList<>();
        walk(node, found);
        return found;
    }

    private static void walk(JsonNode node, List<String> found) {
        if (node.isObject()) {
            node.fields().forEachRemaining(e -> {
                if (AMOUNT_FIELDS.contains(e.getKey())) {
                    assertThat(e.getValue().isTextual()).as(e.getKey() + " must be a JSON string, was " + e.getValue()).isTrue();
                    found.add(e.getValue().asText());
                }
                walk(e.getValue(), found);
            });
        } else if (node.isArray()) {
            node.forEach(child -> walk(child, found));
        }
    }

    @Test
    void everyEndpointThatReturnsAnAmount_returnsItAsATwoDecimalString() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        String boss = registerAndLogin("boss@example.com", PASSWORD);
        makeAdmin("boss@example.com");
        String bossAdmin = accessToken(login("boss@example.com", PASSWORD));
        fund(ann, "100.5");
        transfer(ann, "t1", "boss@example.com", "30").andExpect(status().isOk());

        String txnId = body("/api/v1/transactions", ann).at("/content/0/id").asText();
        List<String> all = new ArrayList<>();
        all.addAll(amountsIn(body("/api/v1/wallet", ann)));
        all.addAll(amountsIn(body("/api/v1/wallet/statement", ann)));
        all.addAll(amountsIn(body("/api/v1/transactions", ann)));
        all.addAll(amountsIn(body("/api/v1/transactions/" + txnId, ann)));
        all.addAll(amountsIn(body("/api/v1/admin/transactions", bossAdmin)));

        assertThat(all).isNotEmpty().allMatch(a -> a.matches("-?\\d+\\.\\d{2}"));
        assertThat(boss).isNotBlank();
    }

    @Test
    void aBalanceNearTheCeilingKeepsEveryDigit() throws Exception {
        String token = registerAndLogin("rich@example.com", PASSWORD);
        // 15 significant digits. Written straight into the database, so this test skips assertBooksBalance().
        jdbc.update("UPDATE wallets SET balance = 999999999999.99 WHERE id = ?", walletIdOf("rich@example.com"));

        mvc.perform(get("/api/v1/wallet").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value("999999999999.99"));
    }

    @Test
    void theResponseToADepositAndItsReplayAreByteIdentical_asStrings() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);

        String first = deposit(token, "k1", "12.30").andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value("12.30")).andReturn().getResponse().getContentAsString();
        String second = deposit(token, "k1", "12.30").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(second).isEqualTo(first).contains("\"amount\":\"12.30\"");
    }

    @Test
    void requestsStillAcceptAnAmountAsAStringOrAsANumber() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);

        deposit(token, "k1", "5.25").andExpect(status().isOk());   // a string, the recommended form
        deposit(token, "k2", 5.25).andExpect(status().isOk());     // a number, accepted for compatibility

        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("10.50");
    }
}
