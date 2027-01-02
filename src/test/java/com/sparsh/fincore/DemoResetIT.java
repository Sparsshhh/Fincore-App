package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import com.sparsh.fincore.support.ConcurrentRunner;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Decision 0061: the nightly clean-up of the public demo, docker/mysql/reset.sql, run as the owner account. */
class DemoResetIT extends AbstractIntegrationTest {

    private void reset() {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try {
                ScriptUtils.executeSqlScript(connection, new FileSystemResource("docker/mysql/reset.sql"));
            } catch (RuntimeException e) {
                connection.createStatement().execute("ROLLBACK");   // as when the real job's connection ends
                throw e;
            }
            return null;
        });
    }

    @Test
    void everythingVisitorsLeftIsGone_theBooksBalance_andTheDemoStillWorks() throws Exception {
        String ann = registerAndLogin("ann@example.com", PASSWORD);
        register("bob@example.com", PASSWORD);
        fund(ann, "100.00");
        transfer(ann, "k1", "bob@example.com", "30.00").andExpect(status().isOk());

        reset();

        assertThat(jdbc.queryForList("SELECT email FROM users WHERE role <> 'SYSTEM' ORDER BY email", String.class))
                .containsExactly("asha@demo.example", "kabir@demo.example", "meera@demo.example");
        for (String table : new String[] {"transactions", "ledger_entries", "audit_logs", "login_throttle", "refresh_tokens"}) {
            assertThat(count("SELECT COUNT(*) FROM " + table)).as(table).isZero();
        }
        assertThat(balanceOf("system@fincore.internal")).isEqualByComparingTo("0");

        String guest = registerAndLogin("guest-1@demo.example", PASSWORD);
        fund(guest, "50.00");
        transfer(guest, "k1", "asha@demo.example", "20.00").andExpect(status().isOk());
        assertThat(balanceOf("asha@demo.example")).isEqualByComparingTo("20");
        assertBooksBalance();
        reset();   // and again the next night
        assertBooksBalance();
    }

    @Test
    void aTokenFromBeforeNeverOpensSomeoneElsesWallet() throws Exception {
        String old = registerAndLogin("ann@example.com", PASSWORD);
        reset();
        for (int i = 0; i < 5; i++) {
            fund(registerAndLogin("new" + i + "@example.com", PASSWORD), "10.00");   // ids must not be handed out again
        }

        assertThat(statusOf(mvc.perform(get("/api/v1/wallet").header("Authorization", bearer(old))))).isBetween(400, 499);
        assertThat(statusOf(deposit(old, "k1", "10.00"))).isBetween(400, 499);
        assertBooksBalance();
    }

    @Test
    void nobodyCanSignInAsTheReadyMadePeople() throws Exception {
        reset();
        for (String password : new String[] {"!", PASSWORD}) {
            login("asha@demo.example", password).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void aResetWhileMoneyIsMovingLeavesNoHalfPayment() throws Exception {
        for (int round = 0; round < 3; round++) {
            String ann = registerAndLogin("ann" + round + "@example.com", PASSWORD);
            register("bob" + round + "@example.com", PASSWORD);
            fund(ann, "100.00");
            String bob = "bob" + round + "@example.com";
            List<Callable<Integer>> together = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                String key = "r" + i;
                together.add(() -> statusOf(transfer(ann, key, bob, "1.00")));
            }
            together.add(6, () -> {
                reset();   // may lose a deadlock: then nothing was cleared, and the next night clears it
                return 0;
            });

            ConcurrentRunner.runTogether(together);

            assertBooksBalance();
        }
    }
}
