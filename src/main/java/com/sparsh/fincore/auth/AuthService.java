package com.sparsh.fincore.auth;

import com.sparsh.fincore.audit.AuditAction;
import com.sparsh.fincore.audit.AuditService;
import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.Emails;
import com.sparsh.fincore.common.FincoreMetrics;
import com.sparsh.fincore.common.ErrorCode;
import com.sparsh.fincore.common.TooManyAttemptsException;
import com.sparsh.fincore.user.User;
import com.sparsh.fincore.user.UserRepository;
import com.sparsh.fincore.user.UserStatus;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** Not transactional itself: the database work lives in RegistrationWriter and AuditService. */
@Service
public class AuthService {

    /** Only something shaped like an email is written to the audit log; see auditableIdentifier. */
    private static final Pattern LOOKS_LIKE_EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");

    private final UserRepository users;
    private final RegistrationWriter registration;
    private final AuditService audit;
    private final PasswordEncoder encoder;
    private final TokenService tokens;
    private final RefreshTokens refreshTokens;
    private final LoginThrottle throttle;
    private final FincoreMetrics metrics;

    /** Compared against when the email is unknown, so response time does not reveal which emails exist. */
    private final String dummyHash;

    public AuthService(UserRepository users, RegistrationWriter registration, AuditService audit,
                       PasswordEncoder encoder, TokenService tokens, RefreshTokens refreshTokens,
                       LoginThrottle throttle, FincoreMetrics metrics) {
        this.refreshTokens = refreshTokens;
        this.throttle = throttle;
        this.metrics = metrics;
        this.users = users;
        this.registration = registration;
        this.audit = audit;
        this.encoder = encoder;
        this.tokens = tokens;
        this.dummyHash = encoder.encode("not-a-real-password");
    }

    public RegisterResponse register(RegisterRequest request, String ip) {
        String email = normalize(request.email());
        if (users.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.EMAIL_TAKEN);
        }
        // BCrypt is slow, so hash here, with no database connection held, then open the transaction.
        String hash = encoder.encode(request.password());
        return registration.persist(email, hash, ip);
    }

    /** No transaction of its own: it reads, verifies the password, then the audit service commits its row. */
    public SignedIn login(LoginRequest request, String ip) {
        String email = normalize(request.email());

        // Decision 0032. Count this attempt first, then refuse it if the email is locked, before any password work.
        // A locked email is refused even with the right password, and an unknown email is treated the same as a
        // known one, so the answer reveals nothing about who is registered.
        LoginThrottle.Decision attempt = throttle.begin(email);
        if (!attempt.allowed()) {
            metrics.login(attempt.newlyLocked() ? "locked" : "blocked");
            if (attempt.newlyLocked()) {
                // Once per lock. The attempts refused while locked are NOT audited one by one: the audit table is
                // append-only, so an attacker must not be able to grow it by hammering a locked email.
                audit.record(AuditAction.LOGIN_LOCKED, users.findByEmail(email).map(User::getId).orElse(null), ip,
                        Map.of("email", auditableIdentifier(email)));
            }
            throw new TooManyAttemptsException(ErrorCode.TOO_MANY_LOGIN_ATTEMPTS, attempt.retryAfterSeconds());
        }

        Optional<User> found = users.findByEmail(email);

        // Always run exactly one password comparison, whether or not the user exists.
        boolean passwordOk = encoder.matches(request.password(), found.map(User::getPasswordHash).orElse(dummyHash));

        if (found.isEmpty() || !passwordOk || found.get().getStatus() != UserStatus.ACTIVE) {
            metrics.login("failed");
            audit.record(AuditAction.LOGIN_FAILED, found.map(User::getId).orElse(null), ip,
                    Map.of("email", auditableIdentifier(email)));
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        User user = found.get();
        audit.record(AuditAction.LOGIN_SUCCESS, user.getId(), ip, null);
        throttle.succeeded(email);
        metrics.login("success");
        return new SignedIn(tokens.issue(user), refreshTokens.start(user.getId()));
    }

    /** Decision 0058. The user is read again each time, so someone who was locked does not get another access token. */
    public Optional<SignedIn> refresh(String refreshToken) {
        return refreshTokens.rotate(refreshToken).flatMap(next -> {
            Optional<User> user = users.findById(next.userId()).filter(u -> u.getStatus() == UserStatus.ACTIVE);
            if (user.isEmpty()) {
                refreshTokens.end(next.token());
            }
            return user.map(u -> new SignedIn(tokens.issue(u), next));
        });
    }

    public void logout(String refreshToken) {
        refreshTokens.end(refreshToken);
    }

    /**
     * People sometimes type their password into the email field. The audit table is append-only and cannot be
     * cleaned, so anything that does not look like an email is not stored.
     */
    private static String auditableIdentifier(String submitted) {
        return LOOKS_LIKE_EMAIL.matcher(submitted).matches() ? submitted : "[not an email]";
    }

    private static String normalize(String email) {
        return Emails.normalize(email);
    }
}
