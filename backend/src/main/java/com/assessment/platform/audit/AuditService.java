package com.assessment.platform.audit;

import com.assessment.platform.dto.AuditDtos;
import com.assessment.platform.entity.AuditLog;
import com.assessment.platform.mapper.AuditLogMapper;
import com.assessment.platform.repository.AuditLogRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private static final int MAX_SANITIZE_DEPTH = 8;
    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password",
            "passwordhash",
            "newpassword",
            "currentpassword",
            "token",
            "rawtoken",
            "tokenhash",
            "secret",
            "sessionid",
            "cookie",
            "authorization",
            "assertion",
            "actorassertion",
            "appactorassertion",
            "hmac",
            "signingkey",
            "keysecret",
            "apikey",
            "xgoogapikey");

    private final AuditLogRepository auditLogRepository;
    private final AuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;

    public AuditService(
            AuditLogRepository auditLogRepository,
            AuditLogMapper auditLogMapper,
            ObjectMapper objectMapper) {
        this.auditLogRepository = auditLogRepository;
        this.auditLogMapper = auditLogMapper;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public AuditDtos.PagedResponse<AuditDtos.AuditLogResponse> searchLogs(
            String action,
            String entityType,
            UUID actorUserId,
            int page,
            int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        String cleanAction = (action != null && !action.isBlank()) ? action.trim() : null;
        String cleanEntityType = (entityType != null && !entityType.isBlank()) ? entityType.trim() : null;

        Page<AuditLog> result = auditLogRepository.searchLogs(
                cleanAction,
                cleanEntityType,
                actorUserId,
                PageRequest.of(safePage, safeSize));

        List<AuditDtos.AuditLogResponse> items = result.getContent().stream()
                .map(auditLogMapper::toResponse)
                .toList();

        return new AuditDtos.PagedResponse<>(
                items,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages());
    }

    /**
     * Records an audit event in its own transaction so failed attempts (e.g., invalid logins)
     * persist even when outer operations roll back or return 401/403.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordEvent(
            UUID actorUserId,
            AuditAction action,
            String entityType,
            String entityId,
            Map<String, Object> details,
            String ipAddress) {
        String serializedDetails = serializeSafely(details);
        String truncatedIp = ipAddress != null && ipAddress.length() > 64
                ? ipAddress.substring(0, 64)
                : ipAddress;

        AuditLog entry = new AuditLog(
                UUID.randomUUID(),
                actorUserId,
                action.name(),
                entityType,
                entityId,
                serializedDetails,
                truncatedIp);
        auditLogRepository.save(entry);
    }

    private String serializeSafely(Map<String, Object> details) {
        if (details == null || details.isEmpty()) {
            return null;
        }
        Map<String, Object> sanitized = sanitizeMap(details, 0);
        try {
            return objectMapper.writeValueAsString(sanitized);
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize audit details for keys={}", sanitized.keySet());
            return "{}";
        }
    }

    private Map<String, Object> sanitizeMap(Map<?, ?> source, int depth) {
        if (depth >= MAX_SANITIZE_DEPTH) {
            return Map.of();
        }
        Map<String, Object> sanitized = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            String key = String.valueOf(entry.getKey());
            String normalizedKey = key.toLowerCase(Locale.ROOT).replaceAll("[_.-]", "");
            if (SENSITIVE_KEYS.contains(normalizedKey)) {
                sanitized.put(key, "[REDACTED]");
            } else {
                sanitized.put(key, sanitizeValue(entry.getValue(), depth + 1));
            }
        }
        return sanitized;
    }

    private Object sanitizeValue(Object value, int depth) {
        if (value == null || depth >= MAX_SANITIZE_DEPTH) {
            return value instanceof Map || value instanceof Collection ? "[TRUNCATED]" : value;
        }
        if (value instanceof Map<?, ?> nestedMap) {
            return sanitizeMap(nestedMap, depth);
        }
        if (value instanceof Collection<?> nestedCollection) {
            List<Object> sanitizedItems = new ArrayList<>(nestedCollection.size());
            for (Object item : nestedCollection) {
                sanitizedItems.add(sanitizeValue(item, depth + 1));
            }
            return sanitizedItems;
        }
        return value;
    }
}
