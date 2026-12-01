package com.assessment.platform.repository;

import com.assessment.platform.entity.AuditLog;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

    @Query("""
            SELECT a FROM AuditLog a
            WHERE (:action IS NULL OR a.action = :action)
              AND (:entityType IS NULL OR a.entityType = :entityType)
              AND (:actorUserId IS NULL OR a.actorUserId = :actorUserId)
            ORDER BY a.createdAt DESC
            """)
    Page<AuditLog> searchLogs(
            @Param("action") String action,
            @Param("entityType") String entityType,
            @Param("actorUserId") UUID actorUserId,
            Pageable pageable);
}
