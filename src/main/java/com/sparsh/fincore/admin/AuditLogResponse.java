package com.sparsh.fincore.admin;

import com.sparsh.fincore.audit.AuditAction;
import com.sparsh.fincore.audit.AuditLog;
import java.time.Instant;
import java.util.Map;

public record AuditLogResponse(Long id, Long userId, AuditAction action, String ipAddress,
                               Map<String, Object> metadata, Instant createdAt) {

    public static AuditLogResponse from(AuditLog a) {
        return new AuditLogResponse(a.getId(), a.getUserId(), a.getAction(), a.getIpAddress(),
                a.getMetadata(), a.getCreatedAt());
    }
}
