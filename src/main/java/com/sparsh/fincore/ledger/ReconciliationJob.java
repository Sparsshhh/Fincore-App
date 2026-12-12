package com.sparsh.fincore.ledger;

import com.sparsh.fincore.audit.AuditAction;
import com.sparsh.fincore.audit.AuditService;
import com.sparsh.fincore.common.FincoreMetrics;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The correctness monitor. Once a night (02:00 UTC) it runs the five books-balance checks. Each query returns only
 * the rows that are wrong, so an empty result means the check passed.
 * <p>
 * On a mismatch it logs an ERROR with the check and the offending ids and writes a RECONCILIATION_MISMATCH audit row.
 * It NEVER repairs anything: a mismatch means a bug, and the fix is a code change plus a reviewed correcting
 * transaction, not a silent edit by a scheduled job.
 * <p>
 * Safe when several instances run: a MySQL advisory lock lets only one of them do the work at a time.
 */
@Component
public class ReconciliationJob {

    /** The advisory lock that stops two instances from reconciling at once. */
    public static final String LOCK_NAME = "fincore.reconciliation";

    private static final Logger log = LoggerFactory.getLogger(ReconciliationJob.class);
    private static final int MAX_IDS_REPORTED = 20;

    /** One failed check: which one, how many rows are wrong, and the first few ids. */
    public record Mismatch(String check, String description, int rows, List<Object> ids) {
    }

    /** What a run did. `skipped` means another instance held the lock, so no check ran here. */
    public record Result(boolean skipped, List<Mismatch> mismatches) {
        public boolean clean() {
            return !skipped && mismatches.isEmpty();
        }
    }

    private final ReconciliationRepository checks;
    private final AuditService audit;
    private final DataSource dataSource;
    private final FincoreMetrics metrics;
    private final Clock clock;

    public ReconciliationJob(ReconciliationRepository checks, AuditService audit, DataSource dataSource,
                             FincoreMetrics metrics, Clock clock) {
        this.checks = checks;
        this.audit = audit;
        this.dataSource = dataSource;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** Scheduled nightly in UTC, and called directly by tests. The cron can be overridden by configuration. */
    @Scheduled(cron = "${fincore.reconciliation.cron}", zone = "UTC")
    public Result run() {
        try (Connection lockConnection = dataSource.getConnection()) {
            // The lock belongs to this one connection, so the same connection must release it.
            if (!tryLock(lockConnection)) {
                log.info("Reconciliation skipped: another instance is running it");
                metrics.reconciliationRun("skipped");
                return new Result(true, List.of());
            }
            try {
                Result result = runChecks();
                // Published for monitoring (decision 0045): a log line nobody reads is not an alert.
                metrics.reconciliationFinished(result.mismatches().size(), clock.instant().getEpochSecond());
                metrics.reconciliationRun(result.clean() ? "clean" : "mismatch");
                return result;
            } finally {
                unlock(lockConnection);
            }
        } catch (SQLException | RuntimeException e) {
            // A run that could not finish must be visible too: silence would look the same as "all clear".
            metrics.reconciliationRun("error");
            log.error("RECONCILIATION FAILED TO RUN", e);
            throw e instanceof RuntimeException r ? r : new IllegalStateException("Reconciliation could not take its lock", e);
        }
    }

    private Result runChecks() {
        List<Mismatch> mismatches = new ArrayList<>();
        check(mismatches, "R1", "wallet balance = balance_after of its newest ledger entry",
                checks::r1BalanceEqualsNewestEntry);
        check(mismatches, "R2", "wallet balance = credits minus debits", checks::r2BalanceEqualsCreditsMinusDebits);
        check(mismatches, "R3", "the whole ledger sums to zero", checks::r3LedgerSumsToZero);
        check(mismatches, "R4", "a completed transaction has two entries, any other has none",
                checks::r4EntryCountMatchesStatus);
        check(mismatches, "R5", "entries sit on the right wallets with the right amount",
                checks::r5EntriesOnRightWalletsWithRightAmount);

        if (mismatches.isEmpty()) {
            log.info("Reconciliation passed: all 5 checks are clean");
        }
        return new Result(false, List.copyOf(mismatches));
    }

    private void check(List<Mismatch> mismatches, String name, String description,
                       Supplier<List<Map<String, Object>>> query) {
        List<Map<String, Object>> wrong = query.get();
        if (wrong.isEmpty()) {
            return;
        }
        List<Object> ids = wrong.stream().limit(MAX_IDS_REPORTED).map(ReconciliationJob::identify).toList();
        Mismatch mismatch = new Mismatch(name, description, wrong.size(), ids);
        mismatches.add(mismatch);

        log.error("RECONCILIATION MISMATCH {} ({}): {} offending row(s), first ids {}", name, description,
                wrong.size(), ids);
        try {
            audit.record(AuditAction.RECONCILIATION_MISMATCH, null, null,
                    Map.of("check", name, "rows", wrong.size(), "ids", ids));
        } catch (RuntimeException e) {
            // The mismatch is already in the error log; a failed audit write must not hide the other checks.
            log.error("Could not write the audit row for {}", name, e);
        }
    }

    /** The id that points at the offending row, whichever check found it. */
    private static Object identify(Map<String, Object> row) {
        for (String key : new String[]{"wallet_id", "transaction_id", "entry_id"}) {
            if (row.containsKey(key)) {
                return row.get(key);
            }
        }
        return row;   // R3 has no id: the row is the net amount itself
    }

    private static boolean tryLock(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT GET_LOCK(?, 0)")) {
            statement.setString(1, LOCK_NAME);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() && rs.getInt(1) == 1;
            }
        }
    }

    private static void unlock(Connection connection) {
        try (PreparedStatement statement = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
            statement.setString(1, LOCK_NAME);
            statement.executeQuery().close();
        } catch (SQLException e) {
            log.warn("Could not release the reconciliation lock; it is released when the connection closes", e);
        }
    }
}
