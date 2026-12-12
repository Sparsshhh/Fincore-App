package com.sparsh.fincore.auth;

import com.sparsh.fincore.audit.AuditAction;
import com.sparsh.fincore.audit.AuditService;
import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.ErrorCode;
import com.sparsh.fincore.user.User;
import com.sparsh.fincore.user.UserRepository;
import com.sparsh.fincore.wallet.Wallet;
import com.sparsh.fincore.wallet.WalletRepository;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database half of registration. A separate bean from AuthService so the transaction proxy applies,
 * and so the slow BCrypt hash is computed BEFORE this transaction opens. A transaction holds its database
 * connection from the start; hashing inside it would tie up a pooled connection for 100-300 ms per
 * registration, and about ten simultaneous registrations would starve deposits and withdrawals.
 */
@Service
public class RegistrationWriter {

    private static final String EMAIL_CONSTRAINT = "uq_users_email";

    private final UserRepository users;
    private final WalletRepository wallets;
    private final AuditService audit;
    private final Clock clock;
    private final String currency;

    public RegistrationWriter(UserRepository users, WalletRepository wallets, AuditService audit, Clock clock,
                              @Value("${fincore.currency}") String currency) {
        this.users = users;
        this.wallets = wallets;
        this.audit = audit;
        this.clock = clock;
        this.currency = currency;
    }

    /** One read-write transaction: the user, their wallet and the audit row commit together or not at all. */
    @Transactional
    public RegisterResponse persist(String email, String passwordHash, String ip) {
        User user;
        try {
            // Flush now so the unique index fails here, in the race where two requests passed the pre-check.
            user = users.saveAndFlush(User.register(email, passwordHash, clock.instant()));
        } catch (DataIntegrityViolationException e) {
            if (mentionsConstraint(e)) {
                throw new BusinessException(ErrorCode.EMAIL_TAKEN);
            }
            throw e;   // any other integrity error is not "email taken"
        }
        wallets.save(Wallet.forUser(user.getId(), currency, clock.instant()));
        audit.record(AuditAction.USER_REGISTERED, user.getId(), ip, null);
        return new RegisterResponse(user.getId(), user.getEmail());
    }

    private static boolean mentionsConstraint(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(EMAIL_CONSTRAINT)) {
                return true;
            }
        }
        return false;
    }
}
