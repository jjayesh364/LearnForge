package com.assessment.platform.repository;

import com.assessment.platform.dto.BulkImportDtos;
import com.assessment.platform.entity.UserRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class BulkImportJdbcRepository {

    private final JdbcTemplate jdbcTemplate;

    public BulkImportJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean existsByRegistrationNumber(String regNumber) {
        if (regNumber == null || regNumber.isBlank()) return false;
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE LOWER(BTRIM(registration_number)) = LOWER(BTRIM(?))",
                Integer.class,
                regNumber);
        return count != null && count > 0;
    }

    public boolean existsByFacultyIdentifier(String facultyId) {
        if (facultyId == null || facultyId.isBlank()) return false;
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE LOWER(BTRIM(faculty_identifier)) = LOWER(BTRIM(?))",
                Integer.class,
                facultyId);
        return count != null && count > 0;
    }

    public void updateUserProfileMetadata(
            UUID userId,
            UserRole role,
            String identifier,
            String department,
            String programme,
            String semester,
            String sectionGroup,
            String academicYear,
            String designation) {
        if (role == UserRole.STUDENT) {
            jdbcTemplate.update(
                    """
                    UPDATE users
                    SET registration_number = ?,
                        department = ?,
                        programme = ?,
                        semester = ?,
                        section_group = ?,
                        academic_year = ?
                    WHERE id = ?
                    """,
                    trimOrNull(identifier),
                    trimOrNull(department),
                    trimOrNull(programme),
                    trimOrNull(semester),
                    trimOrNull(sectionGroup),
                    trimOrNull(academicYear),
                    userId);
        } else {
            jdbcTemplate.update(
                    """
                    UPDATE users
                    SET faculty_identifier = ?,
                        department = ?,
                        designation = ?
                    WHERE id = ?
                    """,
                    trimOrNull(identifier),
                    trimOrNull(department),
                    trimOrNull(designation),
                    userId);
        }
    }

    public UUID createImportJob(
            UserRole targetRole,
            String filename,
            UUID uploadedByUserId,
            String status,
            int totalRows,
            int createdCount,
            int failedCount,
            int skippedCount) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO user_bulk_imports (
                    id, target_role, original_filename, uploaded_by_user_id, status,
                    total_rows, created_count, failed_count, skipped_count, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id,
                targetRole.name(),
                filename,
                uploadedByUserId,
                status,
                totalRows,
                createdCount,
                failedCount,
                skippedCount,
                Timestamp.from(Instant.now()));
        return id;
    }

    public void insertImportRow(
            UUID importId,
            int rowNumber,
            String fullName,
            String email,
            String identifier,
            String department,
            String programme,
            String semester,
            String sectionGroup,
            String academicYear,
            String designation,
            String rowStatus,
            String errorMessage,
            UUID createdUserId) {
        jdbcTemplate.update(
                """
                INSERT INTO user_bulk_import_rows (
                    id, import_id, row_number, full_name, email, identifier,
                    department, programme, semester, section_group, academic_year, designation,
                    row_status, error_message, created_user_id, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                importId,
                rowNumber,
                truncate(fullName, 150),
                truncate(email, 320),
                truncate(identifier, 64),
                truncate(department, 120),
                truncate(programme, 120),
                truncate(semester, 40),
                truncate(sectionGroup, 60),
                truncate(academicYear, 40),
                truncate(designation, 120),
                rowStatus,
                truncate(errorMessage, 500),
                createdUserId,
                Timestamp.from(Instant.now()));
    }

    public void updateRowResult(UUID rowId, String rowStatus, String errorMessage, UUID createdUserId) {
        jdbcTemplate.update(
                """
                UPDATE user_bulk_import_rows
                SET row_status = ?, error_message = ?, created_user_id = ?
                WHERE id = ?
                """,
                rowStatus,
                truncate(errorMessage, 500),
                createdUserId,
                rowId);
    }

    public void updateJobCounts(UUID importId, String status, int createdCount, int failedCount, int skippedCount) {
        jdbcTemplate.update(
                """
                UPDATE user_bulk_imports
                SET status = ?, created_count = ?, failed_count = ?, skipped_count = ?
                WHERE id = ?
                """,
                status,
                createdCount,
                failedCount,
                skippedCount,
                importId);
    }

    public List<BulkImportDtos.BulkImportJobResponse> listJobs(int limit) {
        return jdbcTemplate.query(
                """
                SELECT id, target_role, original_filename, uploaded_by_user_id, status,
                       total_rows, created_count, failed_count, skipped_count, created_at
                FROM user_bulk_imports
                ORDER BY created_at DESC
                LIMIT ?
                """,
                (rs, rowNum) -> new BulkImportDtos.BulkImportJobResponse(
                        rs.getObject("id", UUID.class),
                        rs.getString("target_role"),
                        rs.getString("original_filename"),
                        rs.getObject("uploaded_by_user_id", UUID.class),
                        rs.getString("status"),
                        rs.getInt("total_rows"),
                        rs.getInt("created_count"),
                        rs.getInt("failed_count"),
                        rs.getInt("skipped_count"),
                        rs.getTimestamp("created_at").toInstant()),
                Math.min(100, Math.max(1, limit)));
    }

    public Optional<BulkImportDtos.BulkImportJobResponse> findJob(UUID importId) {
        return jdbcTemplate.query(
                """
                SELECT id, target_role, original_filename, uploaded_by_user_id, status,
                       total_rows, created_count, failed_count, skipped_count, created_at
                FROM user_bulk_imports
                WHERE id = ?
                """,
                (rs, rowNum) -> new BulkImportDtos.BulkImportJobResponse(
                        rs.getObject("id", UUID.class),
                        rs.getString("target_role"),
                        rs.getString("original_filename"),
                        rs.getObject("uploaded_by_user_id", UUID.class),
                        rs.getString("status"),
                        rs.getInt("total_rows"),
                        rs.getInt("created_count"),
                        rs.getInt("failed_count"),
                        rs.getInt("skipped_count"),
                        rs.getTimestamp("created_at").toInstant()),
                importId).stream().findFirst();
    }

    public List<BulkImportDtos.BulkImportRowResultResponse> listRows(UUID importId) {
        return jdbcTemplate.query(
                """
                SELECT id, row_number, full_name, email, identifier, department, programme,
                       semester, section_group, academic_year, designation,
                       row_status, error_message, created_user_id
                FROM user_bulk_import_rows
                WHERE import_id = ?
                ORDER BY row_number ASC
                """,
                (rs, rowNum) -> new BulkImportDtos.BulkImportRowResultResponse(
                        rs.getObject("id", UUID.class),
                        rs.getInt("row_number"),
                        rs.getString("full_name"),
                        rs.getString("email"),
                        rs.getString("identifier"),
                        rs.getString("department"),
                        rs.getString("programme"),
                        rs.getString("semester"),
                        rs.getString("section_group"),
                        rs.getString("academic_year"),
                        rs.getString("designation"),
                        rs.getString("row_status"),
                        rs.getString("error_message"),
                        rs.getObject("created_user_id", UUID.class)),
                importId);
    }

    private static String trimOrNull(String v) {
        if (v == null || v.isBlank()) return null;
        return v.trim();
    }

    private static String truncate(String v, int max) {
        if (v == null) return null;
        return v.length() <= max ? v : v.substring(0, max);
    }
}
