package com.sparsh.fincore.audit;

import java.time.Clock;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {

    private final AuditLogRepository repository;
    private final Clock clock;

    public AuditService(AuditLogRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * Joins the caller's transaction if there is one (so a movement and its audit row commit together),
     * otherwise starts its own.
     */
    @Transactional
    public void record(AuditAction action, Long userId, String ipAddress, Map<String, Object> metadata) {
        repository.save(new AuditLog(userId, action, ipAddress, metadata, clock.instant()));
    }
}
