package com.assessment.platform.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AuditDtos {

    private AuditDtos() {
    }

    public record AuditLogResponse(
            UUID id,
            UUID actorUserId,
            String action,
            String entityType,
            String entityId,
            String details,
            String ipAddress,
            Instant createdAt,
            String actorDisplay,
            String entityDisplay) {
        public AuditLogResponse(
                UUID id,
                UUID actorUserId,
                String action,
                String entityType,
                String entityId,
                String details,
                String ipAddress,
                Instant createdAt) {
            this(id, actorUserId, action, entityType, entityId, details, ipAddress, createdAt, null, null);
        }

        public AuditLogResponse withDisplayLabels(String actorDisplay, String entityDisplay) {
            return new AuditLogResponse(
                    id, actorUserId, action, entityType, entityId, details, ipAddress, createdAt,
                    actorDisplay, entityDisplay);
        }
    }

    public record PagedResponse<T>(
            List<T> items,
            int page,
            int size,
            long totalElements,
            int totalPages) {
    }
}
