package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;

/**
 * Decision 0031: "the ledger is never edited" is enforced by the database, not only by the code behaving.
 * Every statement here runs as the account the running service really uses (appJdbc, the application datasource),
 * so a bug or an injected statement in the service cannot rewrite or erase history. The suite itself proves the
 * other half: it runs the whole application as this restricted account, so every statement the code needs is allowed.
 */
class DatabasePrivilegesIT extends AbstractIntegrationTest {

    /** The statement must be refused by MySQL's privilege check, not fail for some other reason. */
    private void assertDenied(String sql) {
        // Spring wraps MySQL's error 1142 or 1044 as a generic "bad SQL grammar", so the wording is in the root cause.
        assertThatThrownBy(() -> appJdbc.execute(sql))
                .as(sql)
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("denied");
    }

    private void someHistory() throws Exception {
        String token = registerAndLogin("ann@example.com", PASSWORD);
        fund(token, "50.00");
        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isEqualTo(2);
    }

    @Test
    void theServiceCannotEditOrDeleteLedgerEntries() throws Exception {
        someHistory();

        assertDenied("UPDATE ledger_entries SET amount = 1");
        assertDenied("UPDATE ledger_entries SET amount = 1 WHERE 1 = 0");   // refused before any row is looked at
        assertDenied("DELETE FROM ledger_entries");
        assertDenied("TRUNCATE TABLE ledger_entries");

        assertThat(jdbc.queryForObject("SELECT SUM(amount) FROM ledger_entries", java.math.BigDecimal.class))
                .isEqualByComparingTo("100");   // untouched: two entries of 50
    }

    @Test
    void theServiceCannotEditOrDeleteAuditLogs() throws Exception {
        someHistory();

        assertDenied("UPDATE audit_logs SET action = 'x'");
        assertDenied("DELETE FROM audit_logs");
        assertDenied("TRUNCATE TABLE audit_logs");

        assertThat(count("SELECT COUNT(*) FROM audit_logs")).isPositive();
    }

    @Test
    void theServiceCannotDeleteTransactionsWalletsOrUsers_orChangeUsers() throws Exception {
        someHistory();

        assertDenied("DELETE FROM transactions");
        assertDenied("DELETE FROM wallets");
        assertDenied("DELETE FROM users");
        assertDenied("UPDATE users SET role = 'ADMIN'");   // nobody can make themselves an admin through the service
    }

    @Test
    void theServiceCannotChangeTheSchemaOrReadTheMigrationHistory() {
        assertDenied("DROP TABLE ledger_entries");
        assertDenied("ALTER TABLE ledger_entries ADD COLUMN x INT");
        assertDenied("CREATE TABLE sneaky (id INT)");
        assertDenied("SELECT * FROM flyway_schema_history");
        assertDenied("GRANT ALL ON *.* TO 'fincore_app'@'%'");
    }

    /**
     * Decision 0032. login_throttle holds only temporary lockout counters, so it is one of the two tables the service
     * may delete from (refresh_tokens is the other: StaySignedInIT). Everything else about the grants stays as strict as before (the tests above).
     */
    @Test
    void theServiceMayAlsoDeleteLockoutCounters() {
        String key = "e".repeat(64);
        appJdbc.update("INSERT INTO login_throttle VALUES (?, 1, NOW(6), NULL)", key);
        appJdbc.update("UPDATE login_throttle SET attempts = 2 WHERE key_hash = ?", key);
        assertThat(appJdbc.queryForObject("SELECT attempts FROM login_throttle WHERE key_hash = ?", Integer.class, key))
                .isEqualTo(2);

        appJdbc.update("DELETE FROM login_throttle WHERE key_hash = ?", key);

        assertThat(appJdbc.queryForObject("SELECT COUNT(*) FROM login_throttle", Integer.class)).isZero();
        assertDenied("ALTER TABLE login_throttle ADD COLUMN x INT");
        assertDenied("DROP TABLE login_throttle");
        assertDenied("TRUNCATE TABLE login_throttle");
    }

    /**
     * The grants run again on every migrate step, possibly while a service is answering requests, so no statement
     * in the script may take away, even for a moment, something that service needs.
     */
    @Test
    void reapplyingTheGrantsNeverInterruptsARunningService() throws Exception {
        String script = new ClassPathResource("db/grants/afterMigrate.sql").getContentAsString(StandardCharsets.UTF_8)
                .replace("${flyway:defaultSchema}", jdbc.queryForObject("SELECT DATABASE()", String.class))
                .replace("${app_user}", appJdbc.queryForObject("SELECT SUBSTRING_INDEX(USER(), '@', 1)", String.class))
                .replaceAll("(?m)^\\s*--.*$", "");
        for (String statement : script.split(";")) {
            if (statement.isBlank()) {
                continue;
            }
            jdbc.execute(statement);
            assertThatCode(() -> {
                appJdbc.update("UPDATE users SET status = status WHERE 1 = 0");
                appJdbc.update("UPDATE wallets SET balance = balance WHERE 1 = 0");
                appJdbc.update("UPDATE transactions SET status = status, failure_reason = failure_reason, "
                        + "completed_at = completed_at WHERE 1 = 0");
                appJdbc.update("UPDATE login_throttle SET attempts = attempts WHERE 1 = 0");
            }).as("after: " + statement.strip()).doesNotThrowAnyException();
        }
    }

    @Test
    void theServiceCanStillDoWhatItNeeds() throws Exception {
        someHistory();

        // Reads on everything it uses, and the writes the code performs (the full flows are exercised by the suite).
        for (String table : new String[]{"users", "wallets", "transactions", "ledger_entries", "audit_logs"}) {
            assertThat(appJdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isPositive();
        }
        appJdbc.update("UPDATE wallets SET balance = balance WHERE type = 'SYSTEM'");
        appJdbc.update("UPDATE transactions SET failure_reason = failure_reason WHERE 1 = 0");
    }

    @Test
    void theServiceCanUpdateOnlyTheColumnsTheCodeChanges() throws Exception {
        someHistory();

        assertDenied("UPDATE wallets SET user_id = user_id + 1");
        assertDenied("UPDATE wallets SET currency = 'USD'");
        assertDenied("UPDATE transactions SET amount = 1");
        assertDenied("UPDATE transactions SET initiated_by = initiated_by + 1");
        assertDenied("UPDATE users SET role = 'ADMIN'");
        assertDenied("UPDATE users SET password_hash = 'x'");
        assertDenied("UPDATE users SET email = 'x@example.com'");
        assertDenied("UPDATE refresh_tokens SET user_id = user_id + 1");
        assertDenied("UPDATE refresh_tokens SET expires_at = NOW(6) + INTERVAL 1 YEAR");

        // ...while the columns it does change still work (the suite proves this too: every movement updates them).
        appJdbc.update("UPDATE users SET status = status WHERE 1 = 0");
        appJdbc.update("UPDATE wallets SET balance = balance WHERE 1 = 0");
        appJdbc.update("UPDATE transactions SET status = status WHERE 1 = 0");
    }
}
