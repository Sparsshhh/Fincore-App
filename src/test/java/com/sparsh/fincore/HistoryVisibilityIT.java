package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Who can see which transaction. The rule, in one line: a sender sees every attempt they made (including failures),
 * a receiver sees only money that actually arrived, and everyone else sees nothing, indistinguishable from "not found".
 */
class HistoryVisibilityIT extends AbstractIntegrationTest {

    String alice, bob, carol;
    long deposit, completedTransfer, failedTransfer, withdrawal;

    private long idOf(String key) {
        return jdbc.queryForObject("SELECT id FROM transactions WHERE idempotency_key = ?", Long.class, key);
    }

    /**
     * alice deposits 100; alice pays bob 30 (completed); alice tries to pay bob 500 (rejected: insufficient balance);
     * bob withdraws 5. Carol is a stranger to all of it.
     */
    @BeforeEach
    void seed() throws Exception {
        alice = registerAndLogin("alice@example.com", PASSWORD);
        bob = registerAndLogin("bob@example.com", PASSWORD);
        carol = registerAndLogin("carol@example.com", PASSWORD);
        deposit(alice, "dep", "100.00").andExpect(status().isOk());
        transfer(alice, "ok", "bob@example.com", "30.00").andExpect(status().isOk());
        transfer(alice, "bad", "bob@example.com", "500.00").andExpect(status().isUnprocessableEntity());
        withdraw(bob, "wd", "5.00").andExpect(status().isOk());
        deposit = idOf("dep");
        completedTransfer = idOf("ok");
        failedTransfer = idOf("bad");
        withdrawal = idOf("wd");
    }

    private JsonNode list(String token, String query) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/transactions" + query).header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.get("content").forEach(n -> ids.add(n.get("id").asLong()));
        return ids;
    }

    @Test
    void theSenderSeesEveryAttempt_includingTheRejectedOne_newestFirst() throws Exception {
        JsonNode page = list(alice, "");

        assertThat(ids(page)).containsExactly(failedTransfer, completedTransfer, deposit);   // newest first
        assertThat(page.get("content")).hasSize(3);
    }

    @Test
    void theReceiverSeesOnlyMoneyThatArrived_neverTheSendersFailedAttempt() throws Exception {
        JsonNode page = list(bob, "");

        assertThat(ids(page)).containsExactly(withdrawal, completedTransfer);
        assertThat(ids(page)).doesNotContain(failedTransfer);
    }

    @Test
    void aStrangerSeesNothing() throws Exception {
        JsonNode page = list(carol, "");

        assertThat(page.get("content")).isEmpty();
        assertThat(page.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void directionAndCounterparty_areFromTheCallersSide_andTheSystemAccountIsNeverShown() throws Exception {
        JsonNode aliceView = list(alice, "");
        JsonNode bobView = list(bob, "");

        JsonNode sent = aliceView.get("content").get(1);   // the completed transfer
        assertThat(sent.get("direction").asText()).isEqualTo("SENT");
        assertThat(sent.get("counterpartyEmail").asText()).isEqualTo("bob@example.com");
        JsonNode received = bobView.get("content").get(1);
        assertThat(received.get("direction").asText()).isEqualTo("RECEIVED");
        assertThat(received.get("counterpartyEmail").asText()).isEqualTo("alice@example.com");

        JsonNode aliceDeposit = aliceView.get("content").get(2);
        assertThat(aliceDeposit.get("type").asText()).isEqualTo("DEPOSIT");
        assertThat(aliceDeposit.get("counterpartyEmail").isNull()).isTrue();   // not the system account's address

        String everything = aliceView + " " + bobView;
        assertThat(everything).doesNotContain("system@fincore.internal");
    }

    @Test
    void aRejectedTransfer_showsItsReason_onlyToItsSender() throws Exception {
        mvc.perform(get("/api/v1/transactions/" + failedTransfer).header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value("INSUFFICIENT_BALANCE"))
                .andExpect(jsonPath("$.direction").value("SENT"));
    }

    @Test
    void theReceiver_getsNotFoundForTheSendersFailedAttempt() throws Exception {
        mvc.perform(get("/api/v1/transactions/" + failedTransfer).header("Authorization", bearer(bob)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void bothPartiesCanOpenACompletedTransfer() throws Exception {
        mvc.perform(get("/api/v1/transactions/" + completedTransfer).header("Authorization", bearer(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.direction").value("SENT"));
        mvc.perform(get("/api/v1/transactions/" + completedTransfer).header("Authorization", bearer(bob)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.direction").value("RECEIVED"));
    }

    @Test
    void aStrangerGets404ForAnyoneElsesTransaction() throws Exception {
        for (long id : new long[]{deposit, completedTransfer, failedTransfer, withdrawal}) {
            mvc.perform(get("/api/v1/transactions/" + id).header("Authorization", bearer(carol)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }
        // Someone else's deposit is not visible to bob either, even though it moved money in the system.
        mvc.perform(get("/api/v1/transactions/" + deposit).header("Authorization", bearer(bob)))
                .andExpect(status().isNotFound());
    }

    @Test
    void notFoundAndNotAllowed_areIndistinguishable_soIdsCannotBeProbed() throws Exception {
        JsonNode missing = mapper.readTree(mvc.perform(get("/api/v1/transactions/999999")
                        .header("Authorization", bearer(carol)))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString());
        JsonNode forbidden = mapper.readTree(mvc.perform(get("/api/v1/transactions/" + deposit)
                        .header("Authorization", bearer(carol)))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString());

        assertThat(forbidden.get("code")).isEqualTo(missing.get("code"));
        assertThat(forbidden.get("message")).isEqualTo(missing.get("message"));
    }

    @Test
    void aNonNumericId_isABadRequest_notAServerError() throws Exception {
        mvc.perform(get("/api/v1/transactions/abc").header("Authorization", bearer(alice)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void theEndpointsRequireAToken() throws Exception {
        mvc.perform(get("/api/v1/transactions")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/transactions/" + deposit)).andExpect(status().isUnauthorized());
    }

    // --- filters and paging ---

    @Test
    void filterByType() throws Exception {
        assertThat(ids(list(alice, "?type=TRANSFER"))).containsExactly(failedTransfer, completedTransfer);
        assertThat(ids(list(alice, "?type=DEPOSIT"))).containsExactly(deposit);
        assertThat(ids(list(bob, "?type=WITHDRAWAL"))).containsExactly(withdrawal);
        assertThat(ids(list(alice, "?type=WITHDRAWAL"))).isEmpty();
    }

    @Test
    void filterByStatus() throws Exception {
        assertThat(ids(list(alice, "?status=FAILED"))).containsExactly(failedTransfer);
        assertThat(ids(list(alice, "?status=COMPLETED"))).containsExactly(completedTransfer, deposit);
        assertThat(ids(list(bob, "?status=FAILED"))).isEmpty();   // a receiver never sees failures, filter or not
    }

    @Test
    void filterByDateRange_fromIsInclusive_toIsExclusive() throws Exception {
        String completedAt = jdbc.queryForObject(
                "SELECT DATE_FORMAT(created_at, '%Y-%m-%dT%H:%i:%s.%fZ') FROM transactions WHERE id = ?",
                String.class, completedTransfer);

        assertThat(ids(list(alice, "?from=" + completedAt + "&to=" + completedAt))).isEmpty();   // empty range
        assertThat(ids(list(alice, "?from=" + completedAt))).contains(completedTransfer);        // inclusive
        assertThat(ids(list(alice, "?from=2999-01-01T00:00:00Z"))).isEmpty();
        assertThat(ids(list(alice, "?to=2000-01-01T00:00:00Z"))).isEmpty();
        assertThat(ids(list(alice, "?from=2000-01-01T00:00:00Z&to=2999-01-01T00:00:00Z"))).hasSize(3);
    }

    @Test
    void badFilterValues_areBadRequests() throws Exception {
        for (String bad : new String[]{"?type=NOPE", "?status=NOPE", "?from=yesterday", "?page=abc"}) {
            mvc.perform(get("/api/v1/transactions" + bad).header("Authorization", bearer(alice)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    void paging_defaultsTo20_isCappedAt100_andPagesThroughEverythingOnce() throws Exception {
        assertThat(list(alice, "").get("size").asInt()).isEqualTo(20);
        assertThat(list(alice, "?size=100000").get("size").asInt()).isEqualTo(100);

        List<Long> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            JsonNode page = list(alice, "?size=1" + (cursor == null ? "" : "&cursor=" + cursor));
            seen.addAll(ids(page));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asText();
            pages++;
        } while (cursor != null && pages < 10);

        assertThat(seen).containsExactly(failedTransfer, completedTransfer, deposit);
        assertThat(pages).isEqualTo(3);
    }

    // --- what must never be exposed ---

    @Test
    void responsesNeverContainAnIdempotencyKeyOrARequestHash() throws Exception {
        String hash = jdbc.queryForObject("SELECT request_hash FROM transactions WHERE id = ?", String.class, completedTransfer);
        String mine = mvc.perform(get("/api/v1/transactions").header("Authorization", bearer(alice)))
                .andReturn().getResponse().getContentAsString();
        String one = mvc.perform(get("/api/v1/transactions/" + completedTransfer).header("Authorization", bearer(bob)))
                .andReturn().getResponse().getContentAsString();

        for (String body : new String[]{mine, one}) {
            assertThat(body).doesNotContain(hash).doesNotContainIgnoringCase("idempotency")
                    .doesNotContainIgnoringCase("requestHash");
            assertThat(body).doesNotContain("\"ok\"").doesNotContain("\"bad\"");   // the keys alice chose
        }
    }
}
