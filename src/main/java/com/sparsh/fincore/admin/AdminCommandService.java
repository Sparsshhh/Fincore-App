package com.sparsh.fincore.admin;

import com.sparsh.fincore.audit.AuditAction;
import com.sparsh.fincore.audit.AuditService;
import com.sparsh.fincore.auth.LoginThrottle;
import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.Emails;
import com.sparsh.fincore.common.ErrorCode;
import com.sparsh.fincore.user.User;
import com.sparsh.fincore.user.UserRepository;
import com.sparsh.fincore.user.UserRole;
import com.sparsh.fincore.user.UserStatus;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The only writes an operator can make (decision 0047). Each one leaves an audit row naming the operator. */
@Service
public class AdminCommandService {

    private final UserRepository users;
    private final LoginThrottle throttle;
    private final AuditService audit;

    public AdminCommandService(UserRepository users, LoginThrottle throttle, AuditService audit) {
        this.users = users;
        this.throttle = throttle;
        this.audit = audit;
    }

    /** Disable, lock or re-activate an ordinary user. Never the operator's own account, an admin or the system user. */
    @Transactional
    public AdminUserResponse setStatus(long operatorId, long userId, UserStatus status) {
        if (operatorId == userId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "You cannot change your own account.");
        }
        User user = users.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (user.getRole() != UserRole.USER) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Only ordinary user accounts can be changed here.");
        }
        UserStatus before = user.getStatus();
        user.changeStatus(status);
        users.saveAndFlush(user);
        audit.record(AuditAction.ADMIN_USER_STATUS_CHANGED, operatorId, null,
                Map.of("userId", userId, "from", before.name(), "to", status.name()));
        return AdminUserResponse.from(user);
    }

    /** Ends a login lockout (and its attempt count) for one email. Works for unknown emails too, and says nothing. */
    @Transactional
    public void clearLoginLockout(long operatorId, String email) {
        throttle.succeeded(Emails.normalize(email));
        audit.record(AuditAction.ADMIN_LOGIN_UNLOCKED, operatorId, null, Map.of());   // no email: it is not ours to log
    }
}
