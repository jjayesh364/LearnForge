package com.assessment.platform.mapper;

import com.assessment.platform.dto.AuditDtos;
import com.assessment.platform.entity.AuditLog;
import org.springframework.stereotype.Component;

@Component
public class AuditLogMapper {

    public AuditDtos.AuditLogResponse toResponse(AuditLog logEntry) {
        return new AuditDtos.AuditLogResponse(
                logEntry.getId(),
                logEntry.getActorUserId(),
                logEntry.getAction(),
                logEntry.getEntityType(),
                logEntry.getEntityId(),
                logEntry.getDetails(),
                logEntry.getIpAddress(),
                logEntry.getCreatedAt());
    }
}
