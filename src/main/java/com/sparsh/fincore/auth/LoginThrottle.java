package com.sparsh.fincore.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Decision 0032: the login lockout. After too many attempts for one email, further attempts are refused for a while,
 * so a password cannot be guessed at the speed of the network. It guards passwords, so it lives in the database
 * and every instance shares it (an in-memory counter would reset on restart and multiply with each instance).
 * <p>
 * Three rules make it hold up:
 * <ul>
 *   <li><b>The attempt is counted BEFORE the password is checked.</b> Counting only failures, after the check, lets
 *       a client send 500 guesses at once: all 500 pass the "not locked yet" test before any failure is recorded.
 *       Here the count and the lock test happen together, under a row lock, so exactly the allowed number of
 *       attempts get through however many arrive together.</li>
 *   <li><b>A locked email is refused even with the right password.</b> Otherwise the lock would not stop a guesser:
 *       the correct guess would simply work.</li>
 *   <li><b>Known and unknown emails behave identically.</b> The key is a hash of the typed email, whether or not
 *       such a user exists, so the lock reveals nothing about who is registered (and nothing typed is stored).</li>
 * </ul>
 * Accepted trade-off: anyone can lock someone else's email for `lockDuration` by guessing wrongly. That is the
 * price of any lockout; the per-IP limit on the login path bounds how often one source can do it, and the lock is
 * short and heals by itself.
 */
@Service
public class LoginThrottle {

    private static final Logger log = LoggerFactory.getLogger(LoginThrottle.class);

    /**
     * @param allowed           the attempt may go ahead and the password be checked
     * @param newlyLocked       this very attempt is the one that started the lock (the caller audits it once)
     * @param retryAfterSeconds when blocked: how long until the lock ends
     */
    public record Decision(boolean allowed, boolean newlyLocked, long retryAfterSeconds) {
        static Decision allow() {
            return new Decision(true, false, 0);
        }
    }

    private record Row(int attempts, Instant windowStart, Instant lockedUntil) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final LoginLockoutProperties properties;

    public LoginThrottle(JdbcTemplate jdbc, Clock clock, LoginLockoutProperties properties) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.properties = properties;
    }

    /** Counts one login attempt for this (normalised) email and says whether it may be checked. */
    @Transactional
    public Decision begin(String normalizedEmail) {
        String key = keyOf(normalizedEmail);
        Instant now = clock.instant();

        // Make sure the row exists and take its lock. A no-op update still locks the row, and two first attempts
        // arriving together cannot both insert it. Everything after this is serialised per email.
        jdbc.update("INSERT INTO login_throttle (key_hash, attempts, window_started_at, locked_until) "
                + "VALUES (?, 0, ?, NULL) ON DUPLICATE KEY UPDATE key_hash = key_hash", key, ts(now));
        List<Row> rows = jdbc.query(
                "SELECT attempts, window_started_at, locked_until FROM login_throttle WHERE key_hash = ? FOR UPDATE",
                (rs, i) -> new Row(rs.getInt(1), instantOf(rs, 2), instantOf(rs, 3)),
                key);
        // Empty only if a successful login deleted the row between the two statements: start from nothing.
        Row row = rows.isEmpty() ? new Row(0, now, null) : rows.get(0);

        if (row.lockedUntil() != null && row.lockedUntil().isAfter(now)) {
            return new Decision(false, false, secondsUntil(now, row.lockedUntil()));
        }

        int attempts = row.attempts();
        Instant windowStart = row.windowStart();
        if (!windowStart.plus(properties.window()).isAfter(now)) {   // the window ended: start a new one
            attempts = 0;
            windowStart = now;
        }
        attempts++;

        if (attempts > properties.maxAttempts()) {
            Instant until = now.plus(properties.lockDuration());
            save(key, 0, now, until);   // a fresh allowance once the lock ends
            return new Decision(false, true, secondsUntil(now, until));
        }
        save(key, attempts, windowStart, null);
        return Decision.allow();
    }

    /** A correct password ends the story: the next attempts start from a clean slate. */
    @Transactional
    public void succeeded(String normalizedEmail) {
        jdbc.update("DELETE FROM login_throttle WHERE key_hash = ?", keyOf(normalizedEmail));
    }

    /**
     * Removes rows whose window ended long ago and that are not locked. Without this the table would hold one row
     * for every email anyone ever typed, and anyone can type anything. Safe to run from every instance.
     */
    @Scheduled(cron = "${fincore.login-lockout.cleanup-cron}", zone = "UTC")
    @Transactional
    public int purgeStale() {
        Instant now = clock.instant();
        int removed = jdbc.update("DELETE FROM login_throttle WHERE window_started_at < ? "
                + "AND (locked_until IS NULL OR locked_until < ?)", ts(now.minus(properties.window())), ts(now));
        if (removed > 0 && log.isDebugEnabled()) {
            log.debug("Removed {} stale login throttle rows", removed);
        }
        return removed;
    }

    private void save(String key, int attempts, Instant windowStart, Instant lockedUntil) {
        jdbc.update("INSERT INTO login_throttle (key_hash, attempts, window_started_at, locked_until) "
                        + "VALUES (?, ?, ?, ?) AS new ON DUPLICATE KEY UPDATE attempts = new.attempts, "
                        + "window_started_at = new.window_started_at, locked_until = new.locked_until",
                key, attempts, ts(windowStart), lockedUntil == null ? null : ts(lockedUntil));
    }

    /** SHA-256 in hex. RefreshTokens uses it too: a random 256-bit token needs no slow hash. */
    static String keyOf(String normalizedEmail) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalizedEmail.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    /**
     * The database stores every time as UTC wall-clock. Binding a zone-less LocalDateTime sends exactly that,
     * whatever the JVM's time zone or the connection's time-zone settings are. (A java.sql.Timestamp would be
     * converted using those settings, and was off by the zone's offset when they were not both UTC.)
     */
    static LocalDateTime ts(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    static Instant instantOf(ResultSet rs, int column) throws SQLException {
        LocalDateTime value = rs.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static long secondsUntil(Instant now, Instant end) {
        long millis = Duration.between(now, end).toMillis();
        return Math.max(1, (millis + 999) / 1_000);
    }
}
