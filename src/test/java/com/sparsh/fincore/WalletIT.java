package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.common.Cursor;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class WalletIT extends AbstractIntegrationTest {

    @Test
    void balance_showsTheCallersOwnWallet() throws Exception {
        String token = registerAndLogin("amy@example.com", PASSWORD);
        deposit(token, "d1", "12.34").andExpect(status().isOk());

        mvc.perform(get("/api/v1/wallet").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.walletId").value(walletIdOf("amy@example.com")))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.balance").value("12.34"));
    }

    @Test
    void newUser_hasAZeroBalance_andAnEmptyStatement() throws Exception {
        String token = registerAndLogin("bo@example.com", PASSWORD);

        mvc.perform(get("/api/v1/wallet").header("Authorization", bearer(token)))
                .andExpect(jsonPath("$.balance").value("0.00"));
        mvc.perform(get("/api/v1/wallet/statement").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void anUnsupportedAcceptHeader_isAClientError_not500() throws Exception {
        String token = registerAndLogin("acc@example.com", PASSWORD);

        // The body must be our standard JSON error. With the handler removed Spring answers 406 with an EMPTY
        // body, so asserting on the body is what makes this test fail without the handler.
        mvc.perform(get("/api/v1/wallet").header("Authorization", bearer(token)).header("Accept", "application/xml"))
                .andExpect(status().isNotAcceptable())
                .andExpect(jsonPath("$.code").value("NOT_ACCEPTABLE"))
                .andExpect(jsonPath("$.path").value("/api/v1/wallet"));
    }

    @Test
    void walletEndpoints_requireAToken() throws Exception {
        mvc.perform(get("/api/v1/wallet")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/wallet/statement")).andExpect(status().isUnauthorized());
    }

    @Test
    void statement_listsOwnEntriesNewestFirst_withRunningBalance() throws Exception {
        String token = registerAndLogin("cy@example.com", PASSWORD);
        deposit(token, "d1", "100.00").andExpect(status().isOk());
        withdraw(token, "w1", "30.00").andExpect(status().isOk());
        deposit(token, "d2", "5.00").andExpect(status().isOk());

        mvc.perform(get("/api/v1/wallet/statement").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(3))
                .andExpect(jsonPath("$.content[0].direction").value("CREDIT"))
                .andExpect(jsonPath("$.content[0].balanceAfter").value("75.00"))
                .andExpect(jsonPath("$.content[1].direction").value("DEBIT"))
                .andExpect(jsonPath("$.content[1].balanceAfter").value("70.00"))
                .andExpect(jsonPath("$.content[2].balanceAfter").value("100.00"));
    }

    @Test
    void statement_neverShowsAnotherUsersEntries() throws Exception {
        String a = registerAndLogin("di@example.com", PASSWORD);
        String b = registerAndLogin("ed@example.com", PASSWORD);
        deposit(a, "d1", "10.00").andExpect(status().isOk());
        deposit(b, "d1", "20.00").andExpect(status().isOk());
        deposit(b, "d2", "30.00").andExpect(status().isOk());

        mvc.perform(get("/api/v1/wallet/statement").header("Authorization", bearer(a)))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].amount").value("10.00"));
    }

    @Test
    void statement_pagesWithACursor_newestFirst_eachEntryExactlyOnce_andCapsThePageSize() throws Exception {
        String token = registerAndLogin("flo@example.com", PASSWORD);
        for (int i = 0; i < 5; i++) {
            deposit(token, "d" + i, "1.00").andExpect(status().isOk());
        }

        JsonNode first = statement(token, "?size=2");
        assertThat(first.get("content")).hasSize(2);
        assertThat(first.get("size").asInt()).isEqualTo(2);
        assertThat(first.get("nextCursor").asText()).isNotBlank();
        assertThat(first.has("totalElements")).as("no total: counting a long history is the slow part").isFalse();

        JsonNode second = statement(token, "?size=2&cursor=" + first.get("nextCursor").asText());
        JsonNode third = statement(token, "?size=2&cursor=" + second.get("nextCursor").asText());
        assertThat(second.get("content")).hasSize(2);
        assertThat(third.get("content")).hasSize(1);
        assertThat(third.get("nextCursor").isNull()).as("the last page has no next cursor").isTrue();

        List<Long> seen = new ArrayList<>();
        for (JsonNode page : new JsonNode[] {first, second, third}) {
            page.get("content").forEach(n -> seen.add(n.get("entryId").asLong()));
        }
        assertThat(seen).hasSize(5).doesNotHaveDuplicates().isSortedAccordingTo(java.util.Comparator.reverseOrder());

        assertThat(statement(token, "?size=100000").get("size").asInt()).isEqualTo(100);
        assertThat(statement(token, "").get("size").asInt()).isEqualTo(20);
    }

    @Test
    void statement_aNewEntryWhilePaging_neverMakesARowRepeatOrDisappear() throws Exception {
        String token = registerAndLogin("gus@example.com", PASSWORD);
        for (int i = 0; i < 4; i++) {
            deposit(token, "d" + i, "1.00").andExpect(status().isOk());
        }
        JsonNode first = statement(token, "?size=2");
        List<Long> seen = new ArrayList<>();
        first.get("content").forEach(n -> seen.add(n.get("entryId").asLong()));

        deposit(token, "late", "1.00").andExpect(status().isOk());   // arrives between the two page requests

        JsonNode second = statement(token, "?size=2&cursor=" + first.get("nextCursor").asText());
        second.get("content").forEach(n -> seen.add(n.get("entryId").asLong()));

        // With page numbers the new entry would push the 2nd entry of page 1 onto page 2 (a repeat).
        assertThat(seen).hasSize(4).doesNotHaveDuplicates();
        assertThat(second.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void statement_aBadCursorOrAPageNumber_isA400() throws Exception {
        String token = registerAndLogin("hal@example.com", PASSWORD);

        for (String query : new String[] {"?cursor=garbage", "?cursor=" + Cursor.encode(1, 2), "?page=0", "?page=abc"}) {
            mvc.perform(get("/api/v1/wallet/statement" + query).header("Authorization", bearer(token)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(get("/api/v1/wallet/statement?page=0").header("Authorization", bearer(token)))
                .andExpect(jsonPath("$.details[0]").value("page: not supported on this list, use cursor"));
        mvc.perform(get("/api/v1/wallet/statement?cursor=garbage").header("Authorization", bearer(token)))
                .andExpect(jsonPath("$.details[0]").value("cursor: invalid"));
    }

    private JsonNode statement(String token, String query) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/wallet/statement" + query)
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
}
