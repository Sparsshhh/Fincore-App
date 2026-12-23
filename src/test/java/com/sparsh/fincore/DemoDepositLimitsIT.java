package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import com.sparsh.fincore.support.ConcurrentRunner;
import com.sparsh.fincore.support.ConcurrentRunner.Outcome;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Decision 0031: when the demo deposit is switched on it is still capped, so one account cannot mint without limit.
 * This class runs with the real defaults (10,000.00 per deposit, 2,00,000.00 a month, 2,00,000.00 held); every other test class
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
    void aDepositCannotLiftAWalletAboveItsLimit_andTheAnswerSaysHowMuchFits() throws Exception {
        String token = registerAndLogin("bob@example.com", PASSWORD);
        // Put the wallet close to the limit directly. This bypasses the ledger, so no assertBooksBalance() here.
        jdbc.update("UPDATE wallets SET balance = 195000.00 WHERE id = ?", walletIdOf("bob@example.com"));

        deposit(token, "over", "5000.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BALANCE_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.details[0]").value(
                        "A wallet can hold at most INR 2,00,000.00. You can add up to INR 5,000.00 now."));
        deposit(token, "fits", "5000.00").andExpect(status().isOk());   // exactly the limit is allowed
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("200000");
    }

    @Test
    void topUpsStopAtTheMonthlyLimit_evenAfterTheMoneyIsSentAway_andStartAgainNextMonth() throws Exception {
        String bob = registerAndLogin("bob@example.com", PASSWORD);
        registerAndLogin("ann@example.com", PASSWORD);
        for (int i = 0; i < 20; i++) {
            deposit(bob, "b" + i, "10000.00").andExpect(status().isOk());
        }
        transfer(bob, "away", "ann@example.com", "5000.00").andExpect(status().isOk());

        // Over both limits, with room for 5,000 in the wallet but none left this month: the month is the answer.
        deposit(bob, "both", "10000.00")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MONTHLY_TOPUP_LIMIT_EXCEEDED"));

        deposit(bob, "more", "1.00")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MONTHLY_TOPUP_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.details[0]").value(
                        "In one month you can add at most INR 2,00,000.00. You can add up to INR 0.00 this month."));
        deposit(bob, "more", "1.00")   // same key again: the same stored rejection
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MONTHLY_TOPUP_LIMIT_EXCEEDED"));
        assertBooksBalance();

        jdbc.update("UPDATE transactions SET created_at = created_at - INTERVAL 40 DAY WHERE type = 'DEPOSIT'");
        deposit(bob, "next-month", "1.00").andExpect(status().isOk());
    }

    /**
     * The monthly total is a plain read. It is current only because the first plain read of the movement comes after
     * the wallet lock: MySQL keeps showing a transaction what it saw then. The wallet is emptied first, so that the
     * balance limit cannot hide a stale total.
     */
    @RepeatedTest(3)
    void parallelTopUps_cannotPassTheMonthlyLimitTogether() throws Exception {
        String token = registerAndLogin("cat@example.com", PASSWORD);
        for (int i = 0; i < 19; i++) {
            deposit(token, "c" + i, "10000.00").andExpect(status().isOk());
        }
        withdraw(token, "empty", "190000.00").andExpect(status().isOk());

        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String key = "p" + i;
            tasks.add(() -> deposit(token, key, "5000.00").andReturn().getResponse().getStatus());
        }
        List<Outcome<Integer>> outcomes = ConcurrentRunner.runTogether(tasks);

        // Room for 10,000 this month: two of the eight fit.
        assertThat(outcomes).extracting(Outcome::value).containsExactlyInAnyOrder(200, 200, 422, 422, 422, 422, 422, 422);
        assertThat(balanceOf("cat@example.com")).isEqualByComparingTo("10000");
        assertBooksBalance();
    }

    @Test
    void aTransferCannotFillAWalletPastItsLimit_andTheSenderIsNotToldTheBalance() throws Exception {
        registerAndLogin("bob@example.com", PASSWORD);
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        deposit(ann, "a1", "100.00").andExpect(status().isOk());
        jdbc.update("UPDATE wallets SET balance = 199950.00 WHERE id = ?", walletIdOf("bob@example.com"));

        transfer(ann, "t1", "bob@example.com", "50.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("RECEIVER_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.details").isEmpty());
        assertThat(balanceOf("ann@example.com")).isEqualByComparingTo("100");

        transfer(ann, "t2", "bob@example.com", "50.00").andExpect(status().isOk());
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("200000");
    }
}
