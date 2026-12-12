package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Decision 0031: when the demo deposit is switched on it is still capped, so one account cannot mint without limit.
 * This class runs with the real defaults (10,000.00 per deposit, 100,000.00 per wallet); every other test class
 * raises them to the ledger's own ceilings so that it can test those.
 */
@SpringBootTest(properties = "fincore.demo-deposits.enabled=true")
@AutoConfigureMockMvc
class DemoDepositLimitsIT extends AbstractIntegrationTest {

    @Test
    void aSingleDepositAboveTheLimit_isRejected_andTheLimitItselfIsAllowed() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);

        deposit(token, "k1", "10000.01")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(count("SELECT COUNT(*) FROM transactions")).isZero();

        deposit(token, "k2", "10000.00").andExpect(status().isOk());
        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("10000");
        assertBooksBalance();
    }

    @Test
    void depositsCannotLiftAWalletAboveTheCap_andTheRefusalIsStoredAndReplayed() throws Exception {
        String token = registerAndLogin("bob@example.com", PASSWORD);
        for (int i = 0; i < 10; i++) {
            deposit(token, "k" + i, "10000.00").andExpect(status().isOk());
        }
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("100000");

        deposit(token, "over", "0.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BALANCE_LIMIT_EXCEEDED"));
        deposit(token, "over", "0.01")   // same key again: the same stored rejection
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BALANCE_LIMIT_EXCEEDED"));

        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("100000");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE status = 'FAILED'", Integer.class)).isEqualTo(1);
        assertBooksBalance();
    }

    @Test
    void sendingMintedMoneyAway_doesNotFreeRoomToMintMore() throws Exception {
        String bob = registerAndLogin("bob@example.com", PASSWORD);
        registerAndLogin("ann@example.com", PASSWORD);
        for (int i = 0; i < 10; i++) {
            deposit(bob, "b" + i, "10000.00").andExpect(status().isOk());
        }
        transfer(bob, "away", "ann@example.com", "100000.00").andExpect(status().isOk());
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("0");

        deposit(bob, "more", "1.00")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BALANCE_LIMIT_EXCEEDED"));
        assertBooksBalance();
    }

    @Test
    void theCapCountsOnlyMintedMoney_aTransferIntoAFullWalletIsStillAllowed() throws Exception {
        String bob = registerAndLogin("bob@example.com", PASSWORD);
        for (int i = 0; i < 10; i++) {
            deposit(bob, "b" + i, "10000.00").andExpect(status().isOk());
        }
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        deposit(ann, "a1", "10000.00").andExpect(status().isOk());

        transfer(ann, "t1", "bob@example.com", "10000.00").andExpect(status().isOk());

        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("110000");
        deposit(bob, "more", "1.00").andExpect(status().isUnprocessableEntity());   // but minting more is not
        assertBooksBalance();
    }
}
