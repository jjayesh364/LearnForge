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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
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
    private JdbcTemplate jdbcTemplate;

    @Autowired(required = false)
    public void setJdbcTemplate(@Qualifier("jdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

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

        List<AuditDtos.AuditLogResponse> items = enrichAuditResponses(
                result.getContent().stream()
                        .map(auditLogMapper::toResponse)
                        .toList());

        return new AuditDtos.PagedResponse<>(
                items,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages());
    }

    private List<AuditDtos.AuditLogResponse> enrichAuditResponses(List<AuditDtos.AuditLogResponse> items) {
        if (items.isEmpty() || jdbcTemplate == null) {
            return items;
        }
        try {
            java.util.Set<UUID> userIds = new java.util.HashSet<>();
            java.util.Set<UUID> courseIds = new java.util.HashSet<>();
            java.util.Set<UUID> versionIds = new java.util.HashSet<>();
            java.util.Set<UUID> offeringIds = new java.util.HashSet<>();
            java.util.Set<UUID> groupIds = new java.util.HashSet<>();

            for (AuditDtos.AuditLogResponse item : items) {
                if (item.actorUserId() != null) {
                    userIds.add(item.actorUserId());
                }
                UUID entityUuid = parseUuidOrNull(item.entityId());
                if (entityUuid == null || item.entityType() == null) {
                    continue;
                }
                switch (item.entityType().trim().toUpperCase(Locale.ROOT)) {
                    case "USER", "STUDENT", "FACULTY" -> userIds.add(entityUuid);
                    case "COURSE" -> courseIds.add(entityUuid);
                    case "COURSE_VERSION" -> versionIds.add(entityUuid);
                    case "COURSE_OFFERING" -> offeringIds.add(entityUuid);
                    case "STUDENT_GROUP" -> groupIds.add(entityUuid);
                    default -> {
                    }
                }
            }

            Map<UUID, String> userLabels = loadUserLabels(userIds);
            Map<UUID, String> courseLabels = loadLabels(
                    "SELECT id, code FROM public.courses WHERE id IN (%s)",
                    courseIds,
                    rs -> rs.getString("code"));
            Map<UUID, String> versionLabels = loadLabels(
                    "SELECT cv.id, c.code || ' v' || cv.version_number AS lbl FROM public.course_versions cv JOIN public.courses c ON c.id = cv.course_id WHERE cv.id IN (%s)",
                    versionIds,
                    rs -> rs.getString("lbl"));
            Map<UUID, String> offeringLabels = loadLabels(
                    "SELECT co.id, c.code || ' · ' || co.title AS lbl FROM public.course_offerings co JOIN public.courses c ON c.id = co.course_id WHERE co.id IN (%s)",
                    offeringIds,
                    rs -> rs.getString("lbl"));
            Map<UUID, String> groupLabels = loadLabels(
                    "SELECT id, code || ' · ' || name AS lbl FROM public.student_groups WHERE id IN (%s)",
                    groupIds,
                    rs -> rs.getString("lbl"));

            return items.stream()
                    .map(item -> {
                        String actorLabel = item.actorUserId() == null
                                ? "System / Anonymous"
                                : userLabels.getOrDefault(item.actorUserId(), "Platform account");
                        String entityLabel = resolveEntityLabel(
                                item.entityType(), item.entityId(),
                                userLabels, courseLabels, versionLabels, offeringLabels, groupLabels);
                        return item.withDisplayLabels(actorLabel, entityLabel);
                    })
                    .toList();
        } catch (RuntimeException ex) {
            log.debug("Skipping audit log label enrichment: {}", ex.getMessage());
            return items;
        }
    }

    private static String resolveEntityLabel(
            String entityType,
            String entityId,
            Map<UUID, String> userLabels,
            Map<UUID, String> courseLabels,
            Map<UUID, String> versionLabels,
            Map<UUID, String> offeringLabels,
            Map<UUID, String> groupLabels) {
        if (entityType == null || entityType.isBlank()) {
            return "Internal record";
        }
        UUID entityUuid = parseUuidOrNull(entityId);
        if (entityUuid == null) {
            return (entityId != null && !entityId.isBlank()) ? entityId : entityType;
        }
        String normalized = entityType.trim().toUpperCase(Locale.ROOT);
        String resolved = switch (normalized) {
            case "USER", "STUDENT", "FACULTY" -> userLabels.get(entityUuid);
            case "COURSE" -> courseLabels.get(entityUuid);
            case "COURSE_VERSION" -> versionLabels.get(entityUuid);
            case "COURSE_OFFERING" -> offeringLabels.get(entityUuid);
            case "STUDENT_GROUP" -> groupLabels.get(entityUuid);
            default -> null;
        };
        if (resolved != null && !resolved.isBlank()) {
            return resolved;
        }
        return switch (normalized) {
            case "COURSE_OFFERING_ENROLLMENT" -> "Enrollment record";
            case "COURSE_OFFERING_TRANSFER" -> "Offering transfer record";
            case "COURSE_OFFERING_FACULTY" -> "Faculty assignment record";
            case "COURSE_OFFERING_GROUP_MAPPING" -> "Group mapping record";
            case "COURSE_EDIT_PERMISSION" -> "Edit permission record";
            case "ASSESSMENT_ATTEMPT" -> "Quiz attempt record";
            case "CODING_SUBMISSION" -> "Coding submission record";
            case "CHAPTER_DEADLINE" -> "Chapter deadline record";
            case "BULK_IMPORT_JOB" -> "Bulk import job";
            default -> "Recorded " + normalized.toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    private Map<UUID, String> loadUserLabels(Set<UUID> userIds) {
        return loadLabels(
                "SELECT id, role, name, registration_number, faculty_identifier FROM public.users WHERE id IN (%s)",
                userIds,
                rs -> {
                    String role = rs.getString("role");
                    String reg = rs.getString("registration_number");
                    String fac = rs.getString("faculty_identifier");
                    String name = rs.getString("name");
                    if ("STUDENT".equals(role) && reg != null && !reg.isBlank()) {
                        return name != null && !name.isBlank() ? reg + " (" + name + ")" : reg;
                    }
                    if ("FACULTY".equals(role) && fac != null && !fac.isBlank()) {
                        return name != null && !name.isBlank() ? fac + " (" + name + ")" : fac;
                    }
                    if (reg != null && !reg.isBlank()) return reg;
                    if (fac != null && !fac.isBlank()) return fac;
                    return (name != null && !name.isBlank()) ? name : "Platform user";
                });
    }

    private Map<UUID, String> loadLabels(
            String sqlTemplate,
            Set<UUID> ids,
            SqlStringExtractor extractor) {
        return loadLabelsInternal(sqlTemplate, ids, extractor);
    }

    @FunctionalInterface
    private interface SqlStringExtractor {
        String extract(java.sql.ResultSet rs) throws java.sql.SQLException;
    }

    private Map<UUID, String> loadLabelsInternal(
            String sqlTemplate,
            Set<UUID> ids,
            SqlStringExtractor extractor) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        Map<UUID, String> out = new java.util.HashMap<>();
        jdbcTemplate.query(
                String.format(sqlTemplate, placeholders),
                (rs, i) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    String lbl = extractor.extract(rs);
                    if (id != null && lbl != null && !lbl.isBlank()) {
                        out.put(id, lbl);
                    }
                    return null;
                },
                ids.toArray());
        return out;
    }

    private static UUID parseUuidOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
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
