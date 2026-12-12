package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TransferIT extends AbstractIntegrationTest {

    private int transactionCount() {
        return count("SELECT COUNT(*) FROM transactions WHERE type = 'TRANSFER'");
    }

    @Test
    void transfer_movesMoneyBetweenWallets_withADebitAndACreditEntry() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "100.00");

        transfer(alice, "t1", "bob@example.com", "30.25")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("TRANSFER"))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.direction").value("SENT"))
                .andExpect(jsonPath("$.counterpartyEmail").value("bob@example.com"))
                .andExpect(jsonPath("$.amount").value("30.25"));

        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("69.75");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("30.25");

        List<Map<String, Object>> entries = jdbc.queryForList("""
                SELECT le.wallet_id, le.direction, le.balance_after FROM ledger_entries le
                JOIN transactions t ON t.id = le.transaction_id WHERE t.type = 'TRANSFER' ORDER BY le.id""");
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).get("direction")).isEqualTo("DEBIT");
        assertThat(entries.get(0).get("wallet_id")).isEqualTo(walletIdOf("alice@example.com"));
        assertThat((BigDecimal) entries.get(0).get("balance_after")).isEqualByComparingTo("69.75");
        assertThat(entries.get(1).get("direction")).isEqualTo("CREDIT");
        assertThat(entries.get(1).get("wallet_id")).isEqualTo(walletIdOf("bob@example.com"));
        assertThat((BigDecimal) entries.get(1).get("balance_after")).isEqualByComparingTo("30.25");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'MOVEMENT_COMPLETED' "
                        + "AND CAST(metadata AS CHAR) LIKE '%TRANSFER%'", Integer.class)).isEqualTo(1);
        assertBooksBalance();
    }

    @Test
    void theReceiverIsFoundByEmail_whateverTheCase() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "10.00");

        transfer(alice, "t1", "BOB@Example.COM", "5.00").andExpect(status().isOk());

        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("5");
        assertBooksBalance();
    }

    @Test
    void insufficientBalance_isStoredAsFailed_withNoLedgerEntries_andBalancesUnchanged() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "10.00");

        transfer(alice, "t1", "bob@example.com", "10.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));

        Map<String, Object> failed = jdbc.queryForMap(
                "SELECT status, failure_reason FROM transactions WHERE idempotency_key = 't1'");
        assertThat(failed.get("status")).isEqualTo("FAILED");
        assertThat(failed.get("failure_reason")).isEqualTo("INSUFFICIENT_BALANCE");
        assertThat(count("SELECT COUNT(*) FROM ledger_entries le JOIN transactions t "
                + "ON t.id = le.transaction_id WHERE t.type = 'TRANSFER'")).isZero();
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("10");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("0");
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'MOVEMENT_FAILED'")).isEqualTo(1);
        assertBooksBalance();
    }

    @Test
    void aTransferToYourself_isRejected_andStoresNothing() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        fund(alice, "10.00");

        transfer(alice, "t1", "alice@example.com", "1.00")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SELF_TRANSFER"));
        transfer(alice, "t2", "ALICE@example.com", "1.00")   // the same address in another case
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SELF_TRANSFER"));

        assertThat(transactionCount()).isZero();
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("10");
    }

    @Test
    void anUnknownOrInactiveReceiver_isRejectedWith404_andStoresNothing() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("locked@example.com", PASSWORD);
        registerAndLogin("disabled@example.com", PASSWORD);
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE email = 'locked@example.com'");
        jdbc.update("UPDATE users SET status = 'DISABLED' WHERE email = 'disabled@example.com'");
        fund(alice, "10.00");

        int n = 0;
        for (String receiver : List.of("nobody@example.com", "locked@example.com", "disabled@example.com",
                "system@fincore.internal")) {   // the system account can never be paid directly
            transfer(alice, "t-" + n++, receiver, "1.00")   // keys may not contain "@" or "."
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RECEIVER_NOT_FOUND"));
        }

        assertThat(transactionCount()).isZero();
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("10");
        assertBooksBalance();
    }

    @Test
    void invalidRequests_areRejectedAtTheDto_andStoreNothing() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "10.00");

        for (Object bad : new Object[]{"0", "-5", "10.123", "abc", "1000000000.01"}) {
            transfer(alice, "t-bad", "bob@example.com", bad)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        transfer(alice, "t-bad", "not-an-email", "1.00").andExpect(status().isBadRequest());
        // missing receiver, missing amount
        mvc.perform(post("/api/v1/transfers").header("Authorization", "Bearer " + alice)
                        .header("Idempotency-Key", "t-bad").contentType("application/json")
                        .content("{\"amount\":\"1.00\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/transfers").header("Authorization", "Bearer " + alice)
                        .header("Idempotency-Key", "t-bad").contentType("application/json")
                        .content("{\"receiverEmail\":\"bob@example.com\"}"))
                .andExpect(status().isBadRequest());

        assertThat(transactionCount()).isZero();
    }

    @Test
    void aMissingOrMalformedIdempotencyKey_returns400() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "10.00");

        transfer(alice, null, "bob@example.com", "1.00")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"));
        transfer(alice, "not valid!", "bob@example.com", "1.00").andExpect(status().isBadRequest());
        assertThat(transactionCount()).isZero();
    }

    @Test
    void transfers_requireAToken() throws Exception {
        mvc.perform(post("/api/v1/transfers").header("Idempotency-Key", "k").contentType("application/json")
                        .content("{\"receiverEmail\":\"bob@example.com\",\"amount\":\"1.00\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aLockedSender_cannotTransfer() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "10.00");
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE email = 'alice@example.com'");

        transfer(alice, "t1", "bob@example.com", "1.00").andExpect(status().isUnauthorized());

        assertThat(transactionCount()).isZero();
    }

    // --- idempotency ---

    @Test
    void sameKeySameRequest_returnsTheIdenticalResponse_andMovesMoneyOnce() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "100.00");

        String first = transfer(alice, "t1", "bob@example.com", "40.00")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String second = transfer(alice, "t1", "bob@example.com", "40")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(second).isEqualTo(first);   // the same body, byte for byte, including counterpartyEmail
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("60");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("40");
        assertThat(transactionCount()).isEqualTo(1);
        assertBooksBalance();
    }

    @Test
    void sameKeyDifferentRequest_isRejectedWithIdempotencyKeyReused() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        registerAndLogin("carol@example.com", PASSWORD);
        fund(alice, "100.00");
        transfer(alice, "t1", "bob@example.com", "10.00").andExpect(status().isOk());

        transfer(alice, "t1", "bob@example.com", "11.00")       // different amount
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        transfer(alice, "t1", "carol@example.com", "10.00")     // different receiver
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("10");
        assertThat(balanceOf("carol@example.com")).isEqualByComparingTo("0");
        assertBooksBalance();
    }

    @Test
    void sameKeyAfterAFailedTransfer_returnsTheSameRejection_andANewKeyIsNeededToRetry() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);

        transfer(alice, "t1", "bob@example.com", "5.00").andExpect(status().isUnprocessableEntity());
        fund(alice, "100.00");

        transfer(alice, "t1", "bob@example.com", "5.00")   // money is there now, but the key replays the failure
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("0");

        transfer(alice, "t2", "bob@example.com", "5.00").andExpect(status().isOk());
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("5");
        assertBooksBalance();
    }

    @Test
    void theSameKeyUsedByTwoSenders_doesNotClash() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        String bob = registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "50.00");
        fund(bob, "50.00");

        transfer(alice, "shared", "bob@example.com", "10.00").andExpect(status().isOk());
        transfer(bob, "shared", "alice@example.com", "20.00").andExpect(status().isOk());

        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("60");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("40");
        assertBooksBalance();
    }

    @Test
    void aTransferThatWouldPassTheReceiversCeiling_isALimitError_notAnOverflow() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        fund(alice, "10.00");
        // Bob is right at the 1e12 ceiling. Set directly in the database, so this test skips assertBooksBalance().
        jdbc.update("UPDATE wallets SET balance = 1000000000000.00 WHERE id = ?", walletIdOf("bob@example.com"));

        transfer(alice, "t1", "bob@example.com", "1.00")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BALANCE_LIMIT_EXCEEDED"));

        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo("10");
    }
}
