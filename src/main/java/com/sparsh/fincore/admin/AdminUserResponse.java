package com.sparsh.fincore.admin;

import com.sparsh.fincore.user.User;
import com.sparsh.fincore.user.UserRole;
import com.sparsh.fincore.user.UserStatus;
import java.time.Instant;

/** Deliberately has no password hash field: an entity is never returned directly. */
public record AdminUserResponse(Long id, String email, UserRole role, UserStatus status, Instant createdAt) {

    public static AdminUserResponse from(User u) {
        return new AdminUserResponse(u.getId(), u.getEmail(), u.getRole(), u.getStatus(), u.getCreatedAt());
    }
}
