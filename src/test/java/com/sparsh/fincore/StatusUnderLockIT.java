package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.sql.Connection;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Decision 0033: an account locked while a movement is in flight must not let that movement complete. MovementService
 * checks the status first, but that read comes before any lock, so these tests make the early check pass and the
 * status change happen AFTER it, using the database's own locks to hold the movement at an exact point:
 * <ul>
 *   <li>the movement is held at the wallet locks, the account is locked and committed, then the movement resumes;</li>
 *   <li>an uncommitted status change holds the movement at the foreign-key lock on the user row.</li>
 * </ul>
 * Every case must end with nothing stored and no money moved.
 */
class StatusUnderLockIT extends AbstractIntegrationTest {

    private long userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private Connection openTransaction() throws Exception {
        Connection c = jdbc.getDataSource().getConnection();
        c.setAutoCommit(false);
        return c;
    }

    private void execute(Connection c, String sql, Object... args) throws Exception {
        try (var ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            ps.execute();
        }
    }

    private void assertNothingMoved(String key, String aliceBalance) {
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE idempotency_key = ?", key)).isZero();
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action IN ('MOVEMENT_COMPLETED', 'MOVEMENT_FAILED') "
                + "AND JSON_EXTRACT(metadata, '$.transactionId') IS NOT NULL AND created_at > NOW(6) - INTERVAL 1 MINUTE "
                + "AND JSON_EXTRACT(metadata, '$.amount') = '\"1.00\"'")).isZero();
        assertThat(balanceOf("alice@example.com")).isEqualByComparingTo(aliceBalance);
        assertBooksBalance();
    }

    @Test
    void anInitiatorLockedWhileTheMovementWaitsForTheWalletLocks_isRefused_andNothingIsStored() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        register("bob@example.com", PASSWORD);
        fund(alice, "50.00");
        long aliceWallet = walletIdOf("alice@example.com");

        Connection holder = openTransaction();
        try {
            execute(holder, "SELECT id FROM wallets WHERE id = ? FOR UPDATE", aliceWallet);   // the movement will wait here
            CompletableFuture<Integer> movement =
                    CompletableFuture.supplyAsync(() -> asStatus(() -> transfer(alice, "k1", "bob@example.com", "1.00")));
            Thread.sleep(800);
            assertThat(movement.isDone()).as("the movement is held at the wallet lock").isFalse();

            jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", userId("alice@example.com"));   // committed now
            holder.commit();

            assertThat(movement.get(10, TimeUnit.SECONDS)).isEqualTo(401);
        } finally {
            holder.close();
        }
        assertNothingMoved("k1", "50");
    }

    @Test
    void aReceiverLockedWhileTheMovementWaitsForTheWalletLocks_isRefusedAsNotFound_andNothingIsStored() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        register("bob@example.com", PASSWORD);
        fund(alice, "50.00");
        long aliceWallet = walletIdOf("alice@example.com");

        Connection holder = openTransaction();
        try {
            execute(holder, "SELECT id FROM wallets WHERE id = ? FOR UPDATE", aliceWallet);
            CompletableFuture<Integer> movement =
                    CompletableFuture.supplyAsync(() -> asStatus(() -> transfer(alice, "k2", "bob@example.com", "1.00")));
            Thread.sleep(800);
            assertThat(movement.isDone()).as("the movement is held at the wallet lock").isFalse();

            jdbc.update("UPDATE users SET status = 'DISABLED' WHERE id = ?", userId("bob@example.com"));
            holder.commit();

            assertThat(movement.get(10, TimeUnit.SECONDS)).isEqualTo(404);   // RECEIVER_NOT_FOUND
        } finally {
            holder.close();
        }
        assertNothingMoved("k2", "50");
        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("0");
    }

    @Test
    void aStatusChangeThatIsStillUncommitted_holdsTheMovementAtTheUserRowLock_andWinsWhenItCommits() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        fund(alice, "50.00");

        Connection operator = openTransaction();
        try {
            execute(operator, "UPDATE users SET status = 'LOCKED' WHERE id = ?", userId("alice@example.com"));   // not committed
            CompletableFuture<Integer> movement =
                    CompletableFuture.supplyAsync(() -> asStatus(() -> withdraw(alice, "k3", "1.00")));
            Thread.sleep(800);
            // The early check read the committed status (ACTIVE) and passed. The movement is now stuck at the foreign
            // key lock on the user row, which the uncommitted update holds.
            assertThat(movement.isDone()).as("held at the user row lock").isFalse();

            operator.commit();

            assertThat(movement.get(10, TimeUnit.SECONDS)).isEqualTo(401);
        } finally {
            operator.close();
        }
        assertNothingMoved("k3", "50");
    }

    @Test
    void anActiveAccountStillMovesMoney_soTheCheckRefusesOnlyWhatItShould() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        register("bob@example.com", PASSWORD);
        fund(alice, "50.00");

        transfer(alice, "k4", "bob@example.com", "1.00")
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        assertThat(balanceOf("bob@example.com")).isEqualByComparingTo("1");
        assertBooksBalance();
    }

    private interface Call {
        org.springframework.test.web.servlet.ResultActions run() throws Exception;
    }

    private int asStatus(Call call) {
        try {
            return statusOf(call.run());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
