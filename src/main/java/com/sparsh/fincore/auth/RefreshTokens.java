package com.sparsh.fincore.auth;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Decision 0058: staying signed in. A sign-in gets a refresh token, which the browser keeps in a cookie that scripts
 * cannot read and trades for a new access token. The database holds only its hash.
 * <p>
 * A token works once, and is replaced each time. So a stolen copy shows itself: whoever comes second, the thief or the
 * user, brings a token that was already used, and then every token of that sign-in is deleted. Two tabs that open at
 * the same moment, or a reply lost on the way, bring one too, so a used token still works for a few seconds.
 * The end is fixed at the sign-in: being used does not make it later.
 */
@Service
public class RefreshTokens {

    /** How long one sign-in lasts at most. */
    static final Duration LIFETIME = Duration.ofDays(7);
    static final Duration GRACE = Duration.ofSeconds(30);

    private static final Logger log = LoggerFactory.getLogger(RefreshTokens.class);

    /** @param token the token itself, for the browser only: it is stored nowhere and must not be logged */
    public record Issued(String token, long userId, Instant expiresAt) {

        @Override
        public String toString() {
            return "Issued[userId=" + userId + "]";
        }
    }

    private record Row(String family, long userId, Instant expiresAt, Instant usedAt) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokens(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The first token of a new sign-in. */
    @Transactional
    public Issued start(long userId) {
        return issue(UUID.randomUUID().toString(), userId, clock.instant().plus(LIFETIME));
    }

    /** Trades a token for the next one. Empty when it is unknown, over, or was used before. */
    @Transactional
    public Optional<Issued> rotate(String token) {
        Instant now = clock.instant();
        String hash = LoginThrottle.keyOf(token);
        List<Row> rows = jdbc.query("SELECT family_id, user_id, expires_at, used_at FROM refresh_tokens "
                        + "WHERE token_hash = ? FOR UPDATE",
                (rs, i) -> new Row(rs.getString(1), rs.getLong(2), LoginThrottle.instantOf(rs, 3),
                        LoginThrottle.instantOf(rs, 4)), hash);
        if (rows.isEmpty() || !rows.get(0).expiresAt().isAfter(now)) {
            return Optional.empty();
        }
        Row row = rows.get(0);
        if (row.usedAt() == null) {
            jdbc.update("UPDATE refresh_tokens SET used_at = ? WHERE token_hash = ?", LoginThrottle.ts(now), hash);
        } else if (row.usedAt().plus(GRACE).isBefore(now)) {
            // Returned, not thrown: an exception would roll the deletion back.
            log.warn("A refresh token of user {} was used twice; that sign-in is over", row.userId());
            deleteFamily(row.family());
            return Optional.empty();
        }
        return Optional.of(issue(row.family(), row.userId(), row.expiresAt()));
    }

    /** Signing out: every token of this sign-in stops working. Other browsers of the same user stay signed in. */
    @Transactional
    public void end(String token) {
        jdbc.queryForList("SELECT family_id FROM refresh_tokens WHERE token_hash = ?", String.class,
                LoginThrottle.keyOf(token)).forEach(this::deleteFamily);
    }

    /** Safe to run from every instance. */
    @Scheduled(cron = "${fincore.login-lockout.cleanup-cron}", zone = "UTC")
    @Transactional
    public int purgeExpired() {
        return jdbc.update("DELETE FROM refresh_tokens WHERE expires_at < ?", LoginThrottle.ts(clock.instant()));
    }

    private Issued issue(String family, long userId, Instant expiresAt) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("INSERT INTO refresh_tokens (token_hash, family_id, user_id, expires_at) VALUES (?, ?, ?, ?)",
                LoginThrottle.keyOf(token), family, userId, LoginThrottle.ts(expiresAt));
        return new Issued(token, userId, expiresAt);
    }

    private void deleteFamily(String family) {
        jdbc.update("DELETE FROM refresh_tokens WHERE family_id = ?", family);
    }
}
