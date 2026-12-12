package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sparsh.fincore.common.Cursor;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Decision 0033: the history and the statement continue with a cursor. These are the cases a cursor gets wrong when
 * it is built carelessly: rows with the same timestamp, filters, someone else's cursor, and values that cannot be a position.
 */
class CursorPaginationIT extends AbstractIntegrationTest {

    private JsonNode history(String token, String query) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/transactions" + query).header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.get("content").forEach(n -> ids.add(n.get("id").asLong()));
        return ids;
    }

    /** Follows nextCursor to the end and returns every id in the order seen. */
    private List<Long> everything(String token, String query, int size) throws Exception {
        List<Long> seen = new ArrayList<>();
        String cursor = null;
        for (int guard = 0; guard < 100; guard++) {
            JsonNode page = history(token, "?size=" + size + query + (cursor == null ? "" : "&cursor=" + cursor));
            seen.addAll(ids(page));
            if (page.get("nextCursor").isNull()) {
                return seen;
            }
            cursor = page.get("nextCursor").asText();
        }
        throw new AssertionError("the cursor never ended");
    }

    @Test
    void rowsWithTheSameTimestamp_areNotSkippedOrRepeated_theIdBreaksTheTie() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        register("bob@example.com", PASSWORD);
        long a = walletIdOf("alice@example.com"), b = walletIdOf("bob@example.com");
        long aliceId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'alice@example.com'", Long.class);
        for (int i = 1; i <= 7; i++) {   // seven transfers created at exactly the same microsecond
            jdbc.update("INSERT INTO transactions (type, status, sender_wallet_id, receiver_wallet_id, amount, currency, "
                    + "initiated_by, idempotency_key, request_hash, created_at, completed_at) VALUES "
                    + "('TRANSFER', 'COMPLETED', ?, ?, 1, 'INR', ?, ?, 'h', '2026-01-01 00:00:00.123456', NOW(6))",
                    a, b, aliceId, "tie" + i);
        }

        List<Long> inOrder = jdbc.queryForList("SELECT id FROM transactions ORDER BY id DESC", Long.class);

        assertThat(everything(alice, "", 2)).containsExactlyElementsOf(inOrder);   // 4 pages, 2+2+2+1, no gap, no repeat
        assertThat(everything(alice, "", 1)).containsExactlyElementsOf(inOrder);
        assertThat(everything(alice, "", 100)).containsExactlyElementsOf(inOrder);
    }

    @Test
    void aCursorKeepsTheFilterItWasGiven_everyPageOfTheFilteredListIsAllOfThatType() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        register("bob@example.com", PASSWORD);
        for (int i = 0; i < 3; i++) {
            deposit(alice, "dep" + i, "10.00").andExpect(status().isOk());
            transfer(alice, "xfer" + i, "bob@example.com", "1.00").andExpect(status().isOk());
        }

        List<Long> deposits = everything(alice, "&type=DEPOSIT", 1);

        assertThat(deposits).hasSize(3).doesNotHaveDuplicates();
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE type = 'DEPOSIT' AND id IN ("
                + deposits.stream().map(String::valueOf).reduce((x, y) -> x + "," + y).orElse("0") + ")")).isEqualTo(3);
        assertThat(everything(alice, "", 2)).hasSize(6).doesNotHaveDuplicates()
                .isSortedAccordingTo(Comparator.reverseOrder());
    }

    @Test
    void someoneElsesCursorOnlyEverShowsTheCallersOwnRows_neverTheOwnersData() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        String carol = registerAndLogin("carol@example.com", PASSWORD);
        for (int i = 0; i < 3; i++) {
            deposit(alice, "a" + i, "10.00").andExpect(status().isOk());
        }
        deposit(carol, "c0", "5.00").andExpect(status().isOk());
        String alicesCursor = history(alice, "?size=1").get("nextCursor").asText();

        List<Long> carolsIds = ids(history(carol, ""));
        JsonNode viaAliceCursor = history(carol, "?cursor=" + alicesCursor);

        assertThat(carolsIds).hasSize(1);
        assertThat(carolsIds).containsAll(ids(viaAliceCursor));   // at most her own rows, whatever the cursor says
        assertThat(viaAliceCursor.toString()).doesNotContain("alice@example.com");
    }

    @Test
    void aCursorOfTheWrongKind_orOutsideWhatTheDatabaseCanCompare_isA400_neverA500() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        deposit(alice, "d1", "10.00").andExpect(status().isOk());
        String statementCursor = Cursor.encode(5);                       // one number: for the statement
        String historyCursor = Cursor.encode(1_796_000_000_000_000L, 5); // two numbers: for the history

        String[] bad = {
                "/api/v1/transactions?cursor=" + statementCursor,
                "/api/v1/wallet/statement?cursor=" + historyCursor,
                "/api/v1/transactions?cursor=" + Cursor.encode(999_999_999_999_999_999L, 1),   // year 33658: not a DATETIME
                "/api/v1/transactions?cursor=garbage", "/api/v1/wallet/statement?cursor=garbage",
                "/api/v1/transactions?cursor=" + "A".repeat(500), "/api/v1/transactions?cursor=%00",
                "/api/v1/transactions?cursor=" + Cursor.encode(1, 2) + "&cursor=x"};
        for (String url : bad) {
            mvc.perform(get(url).header("Authorization", bearer(alice)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        // Well-formed positions the database CAN compare are never an error: before everything is an empty last page,
        // and a time far in the future (the year 2262 here) simply means "everything is older".
        assertThat(history(alice, "?cursor=" + Cursor.encode(0, 0)).get("content")).isEmpty();
        assertThat(history(alice, "?cursor=" + Cursor.encode(Long.MAX_VALUE / 1000, 1)).get("content")).hasSize(1);
    }

    @Test
    void thePageNumberIsRefused_withAMessageThatSaysWhatToUseInstead() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);

        mvc.perform(get("/api/v1/transactions?page=1").header("Authorization", bearer(alice)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0]").value("page: not supported on this list, use cursor"));
    }
}
