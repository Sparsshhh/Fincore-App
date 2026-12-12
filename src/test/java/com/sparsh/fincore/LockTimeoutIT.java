package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Confirms that a lock wait timeout becomes a retryable 503 and leaves nothing behind. */
class LockTimeoutIT extends AbstractIntegrationTest {

    @Autowired
    DataSource dataSource;

    @Test
    void aWalletLockedByAnotherConnection_returns503_andStoresNothing_andIsSafeToRetry() throws Exception {
        String token = registerAndLogin("lou@example.com", "correct-horse-battery");
        long walletId = walletIdOf("lou@example.com");

        try (Connection blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (PreparedStatement lock = blocker.prepareStatement("SELECT id FROM wallets WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, walletId);
                lock.executeQuery();   // holds the row lock until rollback

                // The application waits for the 5-second innodb_lock_wait_timeout, then gives up.
                deposit(token, "k1", "10.00")
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(jsonPath("$.code").value("TRY_AGAIN"));
            } finally {
                blocker.rollback();
            }
        }

        // The whole transaction rolled back: no row, no entry, no change.
        assertThat(count("SELECT COUNT(*) FROM transactions")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isZero();
        assertThat(balanceOf("lou@example.com")).isEqualByComparingTo("0");

        // The same key can be retried, because a technical error stored nothing.
        deposit(token, "k1", "10.00").andExpect(status().isOk());
        assertThat(balanceOf("lou@example.com")).isEqualByComparingTo("10");
        assertBooksBalance();
    }
}
