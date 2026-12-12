package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Decision 0031: the deposit endpoint creates money from nothing, so a server started with the default
 * configuration must not have it at all. This class runs with the flag off, which is what production has.
 */
@SpringBootTest(properties = "fincore.demo-deposits.enabled=false")
@AutoConfigureMockMvc
class DemoDepositDisabledIT extends AbstractIntegrationTest {

    @Test
    void withTheFlagOff_depositIsA404_andNoMoneyIsCreated() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);

        deposit(token, "dep-1", "100.00")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("0");
        assertThat(count("SELECT COUNT(*) FROM transactions")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isZero();
        assertBooksBalance();
    }

    @Test
    void withTheFlagOff_theEndpointIsNotEvenListedInTheApiDocumentation() throws Exception {
        JsonNode docs = mapper.readTree(mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        assertThat(docs.get("paths").has("/api/v1/wallet/deposit")).isFalse();
        assertThat(docs.get("paths").has("/api/v1/wallet/withdraw")).isTrue();   // the rest of the API is unaffected
    }

    @Test
    void withTheFlagOff_theOtherMovementsStillWork() throws Exception {
        String token = registerAndLogin("bob@example.com", PASSWORD);

        withdraw(token, "w-1", "5.00")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));   // a real rule ran, so the route exists
    }
}
