package com.sparsh.fincore;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sparsh.fincore.ledger.ReconciliationJob;
import com.sparsh.fincore.ledger.ReconciliationJob.Mismatch;
import com.sparsh.fincore.ledger.ReconciliationJob.Result;
import com.sparsh.fincore.support.AbstractIntegrationTest;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Clean books pass; each deliberately planted corruption is reported, by the checks the design says should catch it.
 * Real money movements build the data, then raw SQL breaks it the way a bug (or a bad manual edit) would.
 */
class ReconciliationIT extends AbstractIntegrationTest {

    @Autowired
    ReconciliationJob job;
    @Autowired
    DataSource dataSource;

    ListAppender<ILoggingEvent> logs;
    long transfer;   // id of the completed alice -> bob transfer of 30.00

    @BeforeEach
    void setUp() throws Exception {
        String alice = registerAndLogin("alice@example.com", PASSWORD);
        registerAndLogin("bob@example.com", PASSWORD);
        registerAndLogin("carol@example.com", PASSWORD);
        fund(alice, "100.00");
        transfer(alice, "t1", "bob@example.com", "30.00");
        transfer = jdbc.queryForObject("SELECT id FROM transactions WHERE idempotency_key = 't1'", Long.class);

        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(ReconciliationJob.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(ReconciliationJob.class)).detachAppender(logs);
    }

    private Set<String> failedChecks(Result result) {
        return result.mismatches().stream().map(Mismatch::check).collect(Collectors.toSet());
    }

    private List<String> errorLogs() {
        return logs.list.stream().filter(e -> e.getLevel() == Level.ERROR)
                .map(ILoggingEvent::getFormattedMessage).toList();
    }

    private int mismatchAuditRows() {
        return count("SELECT COUNT(*) FROM audit_logs WHERE action = 'RECONCILIATION_MISMATCH'");
    }

    // --- clean books ---

    @Test
    void cleanBooks_pass_withNothingLoggedAsAnErrorAndNothingAudited() {
        Result result = job.run();

        assertThat(result.clean()).isTrue();
        assertThat(result.skipped()).isFalse();
        assertThat(errorLogs()).isEmpty();
        assertThat(mismatchAuditRows()).isZero();
    }

    @Test
    void anEmptyDatabase_isAlsoClean() {
        cleanDatabase();   // no users, no movements: only the system wallet at zero

        assertThat(job.run().clean()).isTrue();
    }

    // --- the numbers an operator alerts on (decision 0045) ---

    private double gauge(String name) {
        var g = meters.find(name).gauge();
        return g == null ? Double.NaN : g.value();
    }

    @Test
    void aCleanRun_publishesZeroFailingChecks_andWhenItFinished() {
        double before = counterValue("fincore.reconciliation.runs", "outcome", "clean");   // the registry spans all tests

        job.run();

        assertThat(gauge("fincore.reconciliation.mismatched.checks")).isZero();
        assertThat(gauge("fincore.reconciliation.last.run.epoch.seconds")).isGreaterThan(1_700_000_000d);
        assertThat(counterValue("fincore.reconciliation.runs", "outcome", "clean")).isEqualTo(before + 1);
    }

    @Test
    void aMismatch_publishesTheNumberOfFailingChecks_andCountsAMismatchRun() {
        double before = counterValue("fincore.reconciliation.runs", "outcome", "mismatch");
        jdbc.update("UPDATE wallets SET balance = balance + 5 WHERE id = ?", walletIdOf("alice@example.com"));

        job.run();

        assertThat(gauge("fincore.reconciliation.mismatched.checks")).isEqualTo(2);   // R1 and R2
        assertThat(counterValue("fincore.reconciliation.runs", "outcome", "mismatch")).isEqualTo(before + 1);
        // The books balancing again clears it: the gauge is "now", not "ever".
        jdbc.update("UPDATE wallets SET balance = balance - 5 WHERE id = ?", walletIdOf("alice@example.com"));
        job.run();
        assertThat(gauge("fincore.reconciliation.mismatched.checks")).isZero();
    }

    // --- planted corruption, one at a time (the design's table) ---

    @Test
    void aWalletBalanceChangedWithNoLedgerEntry_isCaughtByR1AndR2() {
        jdbc.update("UPDATE wallets SET balance = balance + 5 WHERE id = ?", walletIdOf("alice@example.com"));

        Result result = job.run();

        assertThat(failedChecks(result)).containsExactlyInAnyOrder("R1", "R2");
    }

    @Test
    void aLedgerEntryAmountEdited_isCaughtByR2R3AndR5() {
        jdbc.update("UPDATE ledger_entries SET amount = amount + 1 WHERE transaction_id = ? AND direction = 'CREDIT'",
                transfer);

        assertThat(failedChecks(job.run())).containsExactlyInAnyOrder("R2", "R3", "R5");
    }

    @Test
    void aLedgerEntryMovedToTheWrongWallet_isCaughtByR1R2AndR5() {
        jdbc.update("UPDATE ledger_entries SET wallet_id = ? WHERE transaction_id = ? AND direction = 'CREDIT'",
                walletIdOf("carol@example.com"), transfer);

        assertThat(failedChecks(job.run())).containsExactlyInAnyOrder("R1", "R2", "R5");
    }

    @Test
    void oneEntryOfACompletedTransactionDeleted_isCaughtByR1R2R3AndR4() {
        jdbc.update("DELETE FROM ledger_entries WHERE transaction_id = ? AND direction = 'CREDIT'", transfer);

        assertThat(failedChecks(job.run())).containsExactlyInAnyOrder("R1", "R2", "R3", "R4");
    }

    @Test
    void aFailedTransactionWithALedgerEntry_isCaughtByR4() throws Exception {
        String alice = accessToken(login("alice@example.com", PASSWORD));
        transfer(alice, "too-much", "bob@example.com", "9999.00");   // rejected: a FAILED row with no entries
        long failed = jdbc.queryForObject("SELECT id FROM transactions WHERE idempotency_key = 'too-much'", Long.class);
        jdbc.update("INSERT INTO ledger_entries (transaction_id, wallet_id, direction, amount, balance_after) "
                + "VALUES (?, ?, 'DEBIT', 9999, 0)", failed, walletIdOf("alice@example.com"));

        assertThat(failedChecks(job.run())).contains("R4");
    }

    // --- what a mismatch does, and what it must never do ---

    @Test
    void aMismatch_isLoggedAsAnError_withTheCheckAndTheOffendingIds() {
        long aliceWallet = walletIdOf("alice@example.com");
        jdbc.update("UPDATE wallets SET balance = balance + 5 WHERE id = ?", aliceWallet);

        job.run();

        List<String> errors = errorLogs();
        assertThat(errors).hasSize(2);   // R1 and R2
        assertThat(errors).anySatisfy(e -> assertThat(e).contains("R1").contains(String.valueOf(aliceWallet)));
        assertThat(errors).anySatisfy(e -> assertThat(e).contains("R2").contains(String.valueOf(aliceWallet)));
    }

    @Test
    void aMismatch_writesOneAuditRowPerFailedCheck() {
        jdbc.update("UPDATE wallets SET balance = balance + 5 WHERE id = ?", walletIdOf("alice@example.com"));

        job.run();

        assertThat(mismatchAuditRows()).isEqualTo(2);
        List<String> metadata = jdbc.queryForList(
                "SELECT CAST(metadata AS CHAR) FROM audit_logs WHERE action = 'RECONCILIATION_MISMATCH' ORDER BY id",
                String.class);
        assertThat(metadata.get(0)).contains("\"check\"").contains("R1");
        assertThat(metadata.get(1)).contains("R2");
    }

    @Test
    void theJobNeverRepairsAnything() {
        long aliceWallet = walletIdOf("alice@example.com");
        jdbc.update("UPDATE wallets SET balance = balance + 5 WHERE id = ?", aliceWallet);
        var before = jdbc.queryForObject("SELECT balance FROM wallets WHERE id = ?", java.math.BigDecimal.class, aliceWallet);
        int entriesBefore = count("SELECT COUNT(*) FROM ledger_entries");
        int transactionsBefore = count("SELECT COUNT(*) FROM transactions");

        job.run();
        job.run();   // even twice

        assertThat(jdbc.queryForObject("SELECT balance FROM wallets WHERE id = ?", java.math.BigDecimal.class, aliceWallet))
                .isEqualByComparingTo(before);   // still wrong: a mismatch is a bug to investigate, not to hide
        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isEqualTo(entriesBefore);
        assertThat(count("SELECT COUNT(*) FROM transactions")).isEqualTo(transactionsBefore);
    }

    // --- scheduling and safety with several instances ---

    @Test
    void theJobIsScheduledNightlyInUtc_andItsCronComesFromConfiguration() throws Exception {
        Method run = ReconciliationJob.class.getMethod("run");
        Scheduled scheduled = run.getAnnotation(Scheduled.class);

        assertThat(scheduled).isNotNull();
        assertThat(scheduled.zone()).isEqualTo("UTC");   // 02:00 means 02:00 UTC even if the container zone is wrong
        assertThat(scheduled.cron()).isEqualTo("${fincore.reconciliation.cron}");
    }

    @Test
    void whenAnotherInstanceHoldsTheLock_thisOneSkips_andRunsAgainOnceItIsFree() throws Exception {
        try (Connection other = dataSource.getConnection();
             PreparedStatement take = other.prepareStatement("SELECT GET_LOCK(?, 0)")) {
            take.setString(1, ReconciliationJob.LOCK_NAME);
            take.executeQuery().close();   // "another instance" is now running the job

            jdbc.update("UPDATE wallets SET balance = balance + 5 WHERE id = ?", walletIdOf("alice@example.com"));
            Result skipped = job.run();

            assertThat(skipped.skipped()).isTrue();
            assertThat(skipped.mismatches()).isEmpty();   // it did not even look
            assertThat(mismatchAuditRows()).isZero();

            try (PreparedStatement release = other.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                release.setString(1, ReconciliationJob.LOCK_NAME);
                release.executeQuery().close();
            }
        }

        assertThat(failedChecks(job.run())).containsExactlyInAnyOrder("R1", "R2");   // free again: it runs, finds it
    }

    @Test
    void theLockIsReleasedAfterEveryRun_soBackToBackRunsBothWork() {
        assertThat(job.run().skipped()).isFalse();
        assertThat(job.run().skipped()).isFalse();
    }
}
