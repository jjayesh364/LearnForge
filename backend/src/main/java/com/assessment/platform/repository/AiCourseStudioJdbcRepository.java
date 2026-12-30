package com.assessment.platform.repository;

import com.assessment.platform.ai.CodingTextFormatter;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Admin-only repository for V8 AI-first course generation, structured review state,
 * reference solution persistence, and isolated worker coding validation.
 */
@Repository
public class AiCourseStudioJdbcRepository {

    private static final Logger log = LoggerFactory.getLogger(AiCourseStudioJdbcRepository.class);
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public AiCourseStudioJdbcRepository(
            @Qualifier("jdbcTemplate") JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    // -------------------------------------------------------------------------
    // Generation Jobs & Persisted Source Documents
    // -------------------------------------------------------------------------

    public void insertCourseGenerationJob(
            UUID jobId,
            UUID versionId,
            UUID adminUserId,
            String providerName,
            String jobScope,
            UUID targetChapterId,
            String sourceType,
            String sanitizedFilename,
            String sourceTitle,
            String sourceText,
            String sha256,
            String courseLanguage,
            String difficultyLevel,
            String programmingLanguage,
            boolean useUploadedDocuments,
            boolean useOnlineMaterials,
            String currentStage,
            String stageMessage) {
        jdbcTemplate.update("""
                INSERT INTO public.ai_generation_jobs (
                    id, target_course_version_id, requested_by_user_id, provider_name,
                    job_scope, target_chapter_id, source_type, sanitized_filename, source_title,
                    source_text, source_file_sha256, status, course_language, difficulty_level,
                    programming_language, use_uploaded_documents, use_online_materials,
                    current_stage, stage_message, chapters_planned, chapters_completed,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'RUNNING', ?, ?, ?, ?, ?, ?, ?, 0, 0, NOW(), NOW())
                """,
                jobId, versionId, adminUserId, providerName,
                jobScope, targetChapterId, sourceType, sanitizedFilename, sourceTitle,
                sourceText, sha256, courseLanguage, difficultyLevel,
                programmingLanguage, useUploadedDocuments, useOnlineMaterials,
                currentStage, stageMessage);
    }

    public void insertJobSource(
            UUID sourceId,
            UUID jobId,
            int order,
            String role,
            String sourceType,
            String sanitizedFilename,
            String sourceTitle,
            String fileSha256,
            int unitCount,
            int extractedCharCount,
            String extractedText,
            List<String> boundaries,
            List<String> warnings) {
        jdbcTemplate.update("""
                INSERT INTO public.ai_generation_job_sources (
                    id, job_id, source_order, source_role, source_type, sanitized_filename,
                    source_title, file_sha256, unit_count, extracted_char_count,
                    extracted_text, unit_boundaries_json, warnings_json, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, NOW())
                """,
                sourceId, jobId, order, role, sourceType, sanitizedFilename,
                sourceTitle, fileSha256, unitCount, extractedCharCount,
                extractedText, toJson(boundaries), toJson(warnings));
    }

    public void updateJobProgress(
            UUID jobId,
            String status,
            String stage,
            String stageMessage,
            Integer chaptersPlanned,
            Integer chaptersCompleted) {
        jdbcTemplate.update("""
                UPDATE public.ai_generation_jobs
                SET status = COALESCE(?, status),
                    current_stage = ?,
                    stage_message = ?,
                    chapters_planned = COALESCE(?, chapters_planned),
                    chapters_completed = COALESCE(?, chapters_completed),
                    error_category = NULL,
                    error_message = NULL,
                    completed_at = CASE WHEN ? IN ('COMPLETED', 'GENERATED_PENDING_REVIEW') THEN NOW() ELSE completed_at END,
                    updated_at = NOW()
                WHERE id = ?
                """,
                status, stage, truncate(stageMessage, 500),
                chaptersPlanned, chaptersCompleted, status, jobId);
    }

    public void markJobFailed(UUID jobId, String stage, String errorCategory, String errorMessage) {
        jdbcTemplate.update("""
                UPDATE public.ai_generation_jobs
                SET status = 'FAILED',
                    current_stage = ?,
                    stage_message = ?,
                    error_category = ?,
                    error_message = ?,
                    updated_at = NOW()
                WHERE id = ?
                """,
                stage,
                truncate(errorMessage, 500),
                truncate(errorCategory, 60),
                truncate(errorMessage, 1000),
                jobId);
    }

    public int prepareJobForRetry(UUID jobId, String stage, String message) {
        return jdbcTemplate.update("""
                UPDATE public.ai_generation_jobs
                SET status = 'RUNNING',
                    current_stage = ?,
                    stage_message = ?,
                    error_category = NULL,
                    error_message = NULL,
                    completed_at = NULL,
                    updated_at = NOW()
                WHERE id = ?
                  AND status = 'FAILED'
                  AND job_scope = 'FULL_COURSE_DRAFT'
                """,
                stage, truncate(message, 500), jobId);
    }

    public int prepareStaleRunningJobForRetry(UUID jobId, String stage, String message, int staleTimeoutSeconds) {
        int boundedTimeout = Math.max(30, staleTimeoutSeconds);
        return jdbcTemplate.update("""
                UPDATE public.ai_generation_jobs
                SET status = 'RUNNING',
                    current_stage = ?,
                    stage_message = ?,
                    error_category = NULL,
                    error_message = NULL,
                    completed_at = NULL,
                    updated_at = NOW()
                WHERE id = ?
                  AND status = 'RUNNING'
                  AND job_scope = 'FULL_COURSE_DRAFT'
                  AND updated_at <= NOW() - (? * INTERVAL '1 second')
                """,
                stage, truncate(message, 500), jobId, boundedTimeout);
    }

    public int markOrphanedRunningJobsFailed(String errorMessage) {
        return jdbcTemplate.update("""
                UPDATE public.ai_generation_jobs
                SET status = 'FAILED',
                    current_stage = 'INTERRUPTED',
                    stage_message = ?,
                    error_category = 'SERVER_RESTART',
                    error_message = ?,
                    updated_at = NOW()
                WHERE status = 'RUNNING'
                  AND job_scope = 'FULL_COURSE_DRAFT'
                """,
                truncate(errorMessage, 500),
                truncate(errorMessage, 1000));
    }

    public record JobRecord(
            UUID id,
            UUID targetCourseVersionId,
            UUID courseId,
            UUID requestedByUserId,
            String providerName,
            String jobScope,
            UUID targetChapterId,
            String status,
            String currentStage,
            String stageMessage,
            int chaptersPlanned,
            int chaptersCompleted,
            String courseLanguage,
            String difficultyLevel,
            String programmingLanguage,
            boolean useUploadedDocuments,
            boolean useOnlineMaterials,
            String errorCategory,
            String errorMessage,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt) {
    }

    public record JobSourceRecord(
            UUID id,
            int sourceOrder,
            String sourceRole,
            String sourceType,
            String sanitizedFilename,
            String sourceTitle,
            String fileSha256,
            int unitCount,
            int extractedCharCount,
            String extractedText,
            List<String> unitBoundaries,
            List<String> warnings,
            Instant createdAt) {
    }

    public Optional<JobRecord> findJobRecord(UUID jobId) {
        List<JobRecord> rows = jdbcTemplate.query("""
                SELECT aj.id, aj.target_course_version_id, cv.course_id, aj.requested_by_user_id,
                       aj.provider_name, aj.job_scope, aj.target_chapter_id, aj.status,
                       aj.current_stage, aj.stage_message, aj.chapters_planned, aj.chapters_completed,
                       aj.course_language, aj.difficulty_level, aj.programming_language,
                       aj.use_uploaded_documents, aj.use_online_materials,
                       aj.error_category, aj.error_message, aj.created_at, aj.updated_at, aj.completed_at
                FROM public.ai_generation_jobs aj
                JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
                WHERE aj.id = ?
                """,
                (rs, i) -> mapJobRecord(rs),
                jobId);
        return rows.stream().findFirst();
    }

    public Optional<JobRecord> findLatestJobForVersion(UUID versionId) {
        List<JobRecord> rows = jdbcTemplate.query("""
                SELECT aj.id, aj.target_course_version_id, cv.course_id, aj.requested_by_user_id,
                       aj.provider_name, aj.job_scope, aj.target_chapter_id, aj.status,
                       aj.current_stage, aj.stage_message, aj.chapters_planned, aj.chapters_completed,
                       aj.course_language, aj.difficulty_level, aj.programming_language,
                       aj.use_uploaded_documents, aj.use_online_materials,
                       aj.error_category, aj.error_message, aj.created_at, aj.updated_at, aj.completed_at
                FROM public.ai_generation_jobs aj
                JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
                WHERE aj.target_course_version_id = ?
                ORDER BY aj.created_at DESC
                LIMIT 1
                """,
                (rs, i) -> mapJobRecord(rs),
                versionId);
        return rows.stream().findFirst();
    }

    public Optional<JobRecord> findLatestFullCourseJobForVersion(UUID versionId) {
        List<JobRecord> rows = jdbcTemplate.query("""
                SELECT aj.id, aj.target_course_version_id, cv.course_id, aj.requested_by_user_id,
                       aj.provider_name, aj.job_scope, aj.target_chapter_id, aj.status,
                       aj.current_stage, aj.stage_message, aj.chapters_planned, aj.chapters_completed,
                       aj.course_language, aj.difficulty_level, aj.programming_language,
                       aj.use_uploaded_documents, aj.use_online_materials,
                       aj.error_category, aj.error_message, aj.created_at, aj.updated_at, aj.completed_at
                FROM public.ai_generation_jobs aj
                JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
                WHERE aj.target_course_version_id = ?
                  AND aj.job_scope = 'FULL_COURSE_DRAFT'
                ORDER BY aj.created_at DESC
                LIMIT 1
                """,
                (rs, i) -> mapJobRecord(rs),
                versionId);
        return rows.stream().findFirst();
    }

    public List<JobSourceRecord> listJobSourceSummaries(UUID jobId) {
        return jdbcTemplate.query("""
                SELECT id, source_order, source_role, source_type, sanitized_filename, source_title,
                       file_sha256, unit_count, extracted_char_count,
                       unit_boundaries_json::text AS boundaries_text,
                       warnings_json::text AS warnings_text,
                       created_at
                FROM public.ai_generation_job_sources
                WHERE job_id = ?
                ORDER BY source_order ASC
                """,
                (rs, i) -> new JobSourceRecord(
                        JdbcRowMappers.getUuid(rs, "id"),
                        rs.getInt("source_order"),
                        rs.getString("source_role"),
                        rs.getString("source_type"),
                        rs.getString("sanitized_filename"),
                        rs.getString("source_title"),
                        rs.getString("file_sha256"),
                        rs.getInt("unit_count"),
                        rs.getInt("extracted_char_count"),
                        null,
                        fromJsonList(rs.getString("boundaries_text")),
                        fromJsonList(rs.getString("warnings_text")),
                        JdbcRowMappers.toInstant(rs, "created_at")),
                jobId);
    }

    public List<JobSourceRecord> listJobSources(UUID jobId) {
        return jdbcTemplate.query("""
                SELECT id, source_order, source_role, source_type, sanitized_filename, source_title,
                       file_sha256, unit_count, extracted_char_count, extracted_text,
                       unit_boundaries_json::text AS boundaries_text,
                       warnings_json::text AS warnings_text,
                       created_at
                FROM public.ai_generation_job_sources
                WHERE job_id = ?
                ORDER BY source_order ASC
                """,
                (rs, i) -> new JobSourceRecord(
                        JdbcRowMappers.getUuid(rs, "id"),
                        rs.getInt("source_order"),
                        rs.getString("source_role"),
                        rs.getString("source_type"),
                        rs.getString("sanitized_filename"),
                        rs.getString("source_title"),
                        rs.getString("file_sha256"),
                        rs.getInt("unit_count"),
                        rs.getInt("extracted_char_count"),
                        rs.getString("extracted_text"),
                        fromJsonList(rs.getString("boundaries_text")),
                        fromJsonList(rs.getString("warnings_text")),
                        JdbcRowMappers.toInstant(rs, "created_at")),
                jobId);
    }

    private static JobRecord mapJobRecord(ResultSet rs) throws SQLException {
        return new JobRecord(
                JdbcRowMappers.getUuid(rs, "id"),
                JdbcRowMappers.getUuid(rs, "target_course_version_id"),
                JdbcRowMappers.getUuid(rs, "course_id"),
                JdbcRowMappers.getUuid(rs, "requested_by_user_id"),
                rs.getString("provider_name"),
                rs.getString("job_scope"),
                JdbcRowMappers.getUuid(rs, "target_chapter_id"),
                rs.getString("status"),
                rs.getString("current_stage"),
                rs.getString("stage_message"),
                rs.getInt("chapters_planned"),
                rs.getInt("chapters_completed"),
                rs.getString("course_language"),
                rs.getString("difficulty_level"),
                rs.getString("programming_language"),
                rs.getBoolean("use_uploaded_documents"),
                rs.getBoolean("use_online_materials"),
                rs.getString("error_category"),
                rs.getString("error_message"),
                JdbcRowMappers.toInstant(rs, "created_at"),
                JdbcRowMappers.toInstant(rs, "updated_at"),
                JdbcRowMappers.toInstant(rs, "completed_at"));
    }

    // -------------------------------------------------------------------------
    // Chapter / Lesson / Material / Assessment / Coding Persistence
    // -------------------------------------------------------------------------

    public record PersistedBlueprintChapter(
            UUID id,
            int chapterOrder,
            String title,
            String summary,
            List<String> learningObjectives,
            List<String> topicsCovered,
            Integer estimatedLearningMinutes) {
    }

    public List<PersistedBlueprintChapter> listPersistedBlueprintChapters(UUID versionId) {
        return jdbcTemplate.query("""
                SELECT id, chapter_order, title, summary,
                       learning_objectives::text AS objectives_text,
                       topics_covered::text AS topics_text,
                       estimated_learning_minutes
                FROM public.chapters
                WHERE course_version_id = ?
                ORDER BY chapter_order ASC
                """,
                (rs, rowNum) -> {
                    int mins = rs.getInt("estimated_learning_minutes");
                    Integer estimatedMinutes = rs.wasNull() ? null : mins;
                    return new PersistedBlueprintChapter(
                            rs.getObject("id", UUID.class),
                            rs.getInt("chapter_order"),
                            rs.getString("title"),
                            rs.getString("summary"),
                            fromJsonList(rs.getString("objectives_text")),
                            fromJsonList(rs.getString("topics_text")),
                            estimatedMinutes);
                },
                versionId);
    }

    public UUID insertAiChapterIfAbsent(
            UUID versionId,
            int chapterOrder,
            String title,
            String summary,
            List<String> learningObjectives,
            List<String> topicsCovered,
            Integer estimatedLearningMinutes) {
        List<UUID> existing = jdbcTemplate.queryForList(
                "SELECT id FROM public.chapters WHERE course_version_id = ? AND chapter_order = ?",
                UUID.class, versionId, chapterOrder);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        UUID chapterId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.chapters (
                    id, course_version_id, lineage_id, chapter_order, title, summary,
                    learning_objectives, topics_covered, estimated_learning_minutes,
                    review_status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, 'PENDING_REVIEW', NOW(), NOW())
                """,
                chapterId, versionId, UUID.randomUUID(), chapterOrder, title, summary,
                toJson(learningObjectives), toJson(topicsCovered), estimatedLearningMinutes);
        return chapterId;
    }

    public boolean chapterHasGeneratedContent(UUID chapterId) {
        Integer lessons = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.lessons WHERE chapter_id = ?", Integer.class, chapterId);
        Integer assessments = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.assessments WHERE chapter_id = ?", Integer.class, chapterId);
        return (lessons != null && lessons > 0) && (assessments != null && assessments >= 2);
    }

    public void clearChapterChildrenForRegeneration(UUID chapterId) {
        List<UUID> problemIds = jdbcTemplate.queryForList(
                "SELECT coding_problem_id FROM public.assessments WHERE chapter_id = ? AND coding_problem_id IS NOT NULL",
                UUID.class, chapterId);
        jdbcTemplate.update("DELETE FROM public.assessments WHERE chapter_id = ?", chapterId);
        for (UUID pid : problemIds) {
            jdbcTemplate.update("DELETE FROM public.coding_problems WHERE id = ?", pid);
        }
        jdbcTemplate.update("DELETE FROM public.lessons WHERE chapter_id = ?", chapterId);
        jdbcTemplate.update("""
                UPDATE public.chapters
                SET review_status = 'PENDING_REVIEW', review_notes = NULL, reviewed_by_user_id = NULL, reviewed_at = NULL, updated_at = NOW()
                WHERE id = ?
                """, chapterId);
    }

    public UUID insertAiLesson(
            UUID chapterId,
            int lessonOrder,
            String title,
            String contentMarkdown,
            List<String> learningObjectives) {
        UUID lessonId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.lessons (
                    id, chapter_id, lesson_order, title, content_markdown,
                    learning_objectives, review_status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?::jsonb, 'PENDING_REVIEW', NOW(), NOW())
                """,
                lessonId, chapterId, lessonOrder, title, contentMarkdown, toJson(learningObjectives));
        return lessonId;
    }

    public UUID insertMaterialWithProvenance(
            UUID lessonId,
            int materialOrder,
            String materialType,
            String title,
            String contentUrl,
            String contentText,
            String sourceFilename,
            String sourceReference,
            String verificationStatus) {
        UUID matId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.learning_materials (
                    id, lesson_id, material_order, material_type, title, content_url, content_text,
                    source_filename, source_reference, verification_status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                matId, lessonId, materialOrder, materialType, title, contentUrl, contentText,
                sourceFilename, sourceReference, verificationStatus != null ? verificationStatus : "UNVERIFIED");
        return matId;
    }

    public UUID insertAiAssessment(
            UUID courseVersionId,
            UUID chapterId,
            String assessmentType,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            UUID codingProblemId) {
        UUID assessmentId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.assessments (
                    id, course_version_id, chapter_id, assessment_type, title, instructions_markdown,
                    passing_score_percent, is_required, is_active, coding_problem_id,
                    review_status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, TRUE, TRUE, ?, 'PENDING_REVIEW', NOW(), NOW())
                """,
                assessmentId, courseVersionId, chapterId, assessmentType, title,
                instructionsMarkdown, passingScorePercent, codingProblemId);
        return assessmentId;
    }

    public UUID insertAiCodingProblem(
            UUID chapterId,
            String title,
            String promptMarkdown,
            String inputFormat,
            String outputFormat,
            String constraintsText,
            String difficulty,
            String starterCode,
            String referenceSolutionCode,
            int passingScorePercent,
            int timeLimitMs,
            int memoryLimitMb,
            UUID adminUserId) {
        UUID problemId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.coding_problems (
                    id, chapter_id, title, prompt_markdown, input_format, output_format,
                    constraints_text, difficulty, starter_code, passing_score_percent,
                    time_limit_ms, memory_limit_mb, validation_status,
                    created_by_user_id, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'UNVALIDATED', ?, NOW(), NOW())
                """,
                problemId, chapterId, title, promptMarkdown, inputFormat, outputFormat,
                constraintsText, difficulty, starterCode, passingScorePercent,
                timeLimitMs, memoryLimitMb, adminUserId);
        upsertReferenceSolution(problemId, referenceSolutionCode, adminUserId);
        return problemId;
    }

    public void upsertReferenceSolution(UUID problemId, String referenceSolutionCode, UUID adminUserId) {
        jdbcTemplate.update("""
                INSERT INTO public.coding_problem_solutions (
                    problem_id, reference_solution_code, updated_by_user_id, created_at, updated_at
                ) VALUES (?, ?, ?, NOW(), NOW())
                ON CONFLICT (problem_id) DO UPDATE
                SET reference_solution_code = EXCLUDED.reference_solution_code,
                    updated_by_user_id = EXCLUDED.updated_by_user_id,
                    updated_at = NOW()
                """,
                problemId, referenceSolutionCode, adminUserId);
    }

    public Optional<String> findReferenceSolution(UUID problemId) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT reference_solution_code FROM public.coding_problem_solutions WHERE problem_id = ?",
                String.class, problemId);
        return rows.stream().findFirst();
    }

    // -------------------------------------------------------------------------
    // Review Studio Read Queries & Structured Edits
    // -------------------------------------------------------------------------

    public List<AiCourseStudioDtos.ReviewStudioChapterDto> loadReviewChapters(UUID versionId) {
        long reviewLoadStartedNanos = System.nanoTime();
        long reviewStageStartedNanos = reviewLoadStartedNanos;
        record BaseChapter(
                UUID id, UUID versionId, UUID lineageId, int order, String title, String summary,
                List<String> objectives, List<String> topics, Integer minutes,
                String reviewStatus, String reviewNotes, Instant reviewedAt,
                Instant createdAt, Instant updatedAt) {
        }
        List<BaseChapter> chapters = jdbcTemplate.query("""
                SELECT id, course_version_id, lineage_id, chapter_order, title, summary,
                       learning_objectives::text AS objectives_text,
                       topics_covered::text AS topics_text,
                       estimated_learning_minutes, review_status, review_notes, reviewed_at,
                       created_at, updated_at
                FROM public.chapters
                WHERE course_version_id = ?
                ORDER BY chapter_order ASC
                """,
                (rs, i) -> new BaseChapter(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "course_version_id"),
                        JdbcRowMappers.getUuid(rs, "lineage_id"),
                        rs.getInt("chapter_order"),
                        rs.getString("title"),
                        rs.getString("summary"),
                        fromJsonList(rs.getString("objectives_text")),
                        fromJsonList(rs.getString("topics_text")),
                        (Integer) rs.getObject("estimated_learning_minutes"),
                        rs.getString("review_status"),
                        rs.getString("review_notes"),
                        JdbcRowMappers.toInstant(rs, "reviewed_at"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                versionId);
        log.info("Review Studio query stage=chapters versionId={} rows={} elapsedMs={}", versionId, chapters.size(), elapsedReviewMs(reviewStageStartedNanos));
        reviewStageStartedNanos = System.nanoTime();

        if (chapters.isEmpty()) {
            return List.of();
        }

        // Batch-load all child entities for this version to avoid N+1 queries over remote PostgreSQL.
        List<AiCourseStudioDtos.ReviewStudioMaterialDto> allMaterials = jdbcTemplate.query("""
                SELECT lm.id, lm.lesson_id, lm.material_order, lm.material_type, lm.title, lm.content_url,
                       lm.content_text, lm.source_filename, lm.source_reference, lm.verification_status,
                       lm.created_at, lm.updated_at
                FROM public.learning_materials lm
                JOIN public.lessons l ON l.id = lm.lesson_id
                JOIN public.chapters ch ON ch.id = l.chapter_id
                WHERE ch.course_version_id = ?
                ORDER BY lm.lesson_id, lm.material_order ASC
                """,
                (rs, i) -> new AiCourseStudioDtos.ReviewStudioMaterialDto(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "lesson_id"),
                        rs.getInt("material_order"),
                        rs.getString("material_type"),
                        rs.getString("title"),
                        rs.getString("content_url"),
                        rs.getString("content_text"),
                        rs.getString("source_filename"),
                        rs.getString("source_reference"),
                        rs.getString("verification_status"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                versionId);
        java.util.Map<UUID, List<AiCourseStudioDtos.ReviewStudioMaterialDto>> materialsByLesson = new java.util.HashMap<>();
        for (AiCourseStudioDtos.ReviewStudioMaterialDto mat : allMaterials) {
            materialsByLesson.computeIfAbsent(mat.lessonId(), k -> new java.util.ArrayList<>()).add(mat);
        }

        record BaseLessonRow(
                UUID id, UUID chapterId, int order, String title, String contentMarkdown,
                List<String> objectives, String reviewStatus, String reviewNotes, Instant reviewedAt,
                Instant createdAt, Instant updatedAt) {
        }
        List<BaseLessonRow> allLessonRows = jdbcTemplate.query("""
                SELECT l.id, l.chapter_id, l.lesson_order, l.title, l.content_markdown,
                       l.learning_objectives::text AS objectives_text,
                       l.review_status, l.review_notes, l.reviewed_at, l.created_at, l.updated_at
                FROM public.lessons l
                JOIN public.chapters ch ON ch.id = l.chapter_id
                WHERE ch.course_version_id = ?
                ORDER BY l.chapter_id, l.lesson_order ASC
                """,
                (rs, i) -> new BaseLessonRow(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        rs.getInt("lesson_order"),
                        rs.getString("title"),
                        rs.getString("content_markdown"),
                        fromJsonList(rs.getString("objectives_text")),
                        rs.getString("review_status"),
                        rs.getString("review_notes"),
                        JdbcRowMappers.toInstant(rs, "reviewed_at"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                versionId);
        java.util.Map<UUID, List<AiCourseStudioDtos.ReviewStudioLessonDto>> lessonsByChapter = new java.util.HashMap<>();
        log.info("Review Studio query stage=lessons-and-materials versionId={} lessons={} materials={} elapsedMs={}", versionId, allLessonRows.size(), allMaterials.size(), elapsedReviewMs(reviewStageStartedNanos));
        reviewStageStartedNanos = System.nanoTime();
        for (BaseLessonRow l : allLessonRows) {
            lessonsByChapter.computeIfAbsent(l.chapterId(), k -> new java.util.ArrayList<>())
                    .add(new AiCourseStudioDtos.ReviewStudioLessonDto(
                            l.id(), l.chapterId(), l.order(), l.title(), l.contentMarkdown(),
                            l.objectives(), l.reviewStatus(), l.reviewNotes(), l.reviewedAt(),
                            materialsByLesson.getOrDefault(l.id(), List.of()), l.createdAt(), l.updatedAt()));
        }

        List<CourseStudioDtos.QuestionOptionResponse> allOptions = jdbcTemplate.query("""
                SELECT o.id, o.question_id, o.option_order, o.option_text, o.is_correct, o.is_active, o.created_at
                FROM public.question_options o
                JOIN public.assessment_questions q ON q.id = o.question_id
                JOIN public.assessments a ON a.id = q.assessment_id
                WHERE a.course_version_id = ?
                  AND a.assessment_type = 'QUIZ'
                ORDER BY o.question_id, o.option_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapQuestionOption(rs),
                versionId);
        log.info("Review Studio query stage=quiz-options versionId={} rows={} elapsedMs={}", versionId, allOptions.size(), elapsedReviewMs(reviewStageStartedNanos));
        reviewStageStartedNanos = System.nanoTime();
        java.util.Map<UUID, List<CourseStudioDtos.QuestionOptionResponse>> optionsByQuestion = new java.util.HashMap<>();
        for (CourseStudioDtos.QuestionOptionResponse opt : allOptions) {
            optionsByQuestion.computeIfAbsent(opt.questionId(), k -> new java.util.ArrayList<>()).add(opt);
        }

        List<CourseStudioDtos.QuestionResponse> allQuestions = jdbcTemplate.query("""
                SELECT q.id, q.assessment_id, q.question_order, q.question_type, q.prompt_markdown,
                       q.points, q.explanation_markdown, q.is_active, q.created_at, q.updated_at
                FROM public.assessment_questions q
                JOIN public.assessments a ON a.id = q.assessment_id
                WHERE a.course_version_id = ?
                  AND a.assessment_type = 'QUIZ'
                ORDER BY q.assessment_id, q.question_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapQuestion(rs, List.of()),
                versionId);
        log.info("Review Studio query stage=quiz-questions versionId={} rows={} elapsedMs={}", versionId, allQuestions.size(), elapsedReviewMs(reviewStageStartedNanos));
        reviewStageStartedNanos = System.nanoTime();
        java.util.Map<UUID, List<CourseStudioDtos.QuestionResponse>> questionsByAssessment = new java.util.HashMap<>();
        for (CourseStudioDtos.QuestionResponse q : allQuestions) {
            questionsByAssessment.computeIfAbsent(q.assessmentId(), k -> new java.util.ArrayList<>())
                    .add(new CourseStudioDtos.QuestionResponse(
                            q.id(), q.assessmentId(), q.questionOrder(), q.questionType(),
                            q.promptMarkdown(), q.points(), q.explanationMarkdown(), q.isActive(),
                            q.createdAt(), q.updatedAt(), optionsByQuestion.getOrDefault(q.id(), List.of())));
        }

        List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> allCodingCases = jdbcTemplate.query("""
                SELECT tc.id, tc.problem_id, tc.case_order, tc.is_public, tc.input_data,
                       tc.expected_output, tc.weight, tc.created_at
                FROM public.coding_test_cases tc
                JOIN public.coding_problems cp ON cp.id = tc.problem_id
                JOIN public.chapters ch ON ch.id = cp.chapter_id
                WHERE ch.course_version_id = ?
                ORDER BY tc.problem_id, tc.case_order ASC
                """,
                (rs, i) -> new AiCourseStudioDtos.ReviewStudioCodingCaseDto(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "problem_id"),
                        rs.getInt("case_order"),
                        rs.getBoolean("is_public"),
                        rs.getString("input_data"),
                        rs.getString("expected_output"),
                        rs.getInt("weight"),
                        JdbcRowMappers.toInstant(rs, "created_at")),
                versionId);
        java.util.Map<UUID, List<AiCourseStudioDtos.ReviewStudioCodingCaseDto>> casesByProblem = new java.util.HashMap<>();
        for (AiCourseStudioDtos.ReviewStudioCodingCaseDto tc : allCodingCases) {
            casesByProblem.computeIfAbsent(tc.problemId(), k -> new java.util.ArrayList<>()).add(tc);
        }

        record BaseCodingRow(
                UUID id, UUID chapterId, String title, String promptMarkdown, String inputFormat,
                String outputFormat, String constraintsText, String difficulty, String starterCode,
                String refSolution, int passingScorePercent, int timeLimitMs, int memoryLimitMb,
                String validationStatus, String validationStage,
                UUID starterValSubId, UUID lastValSubId, String lastValidationSummary, Instant lastValidatedAt,
                Instant createdAt, Instant updatedAt) {
        }
        List<BaseCodingRow> allCodingRows = jdbcTemplate.query("""
                SELECT cp.id, cp.chapter_id, cp.title, cp.prompt_markdown, cp.input_format, cp.output_format,
                       cp.constraints_text, cp.difficulty, cp.starter_code,
                       COALESCE(cps.reference_solution_code, '') AS ref_solution,
                       cp.passing_score_percent, cp.time_limit_ms, cp.memory_limit_mb,
                       cp.validation_status, cp.validation_stage,
                       cp.starter_validation_submission_id, cp.last_validation_submission_id,
                       cp.last_validation_summary, cp.last_validated_at, cp.created_at, cp.updated_at
                FROM public.coding_problems cp
                JOIN public.chapters ch ON ch.id = cp.chapter_id
                LEFT JOIN public.coding_problem_solutions cps ON cps.problem_id = cp.id
                WHERE ch.course_version_id = ?
                """,
                (rs, i) -> new BaseCodingRow(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        rs.getString("title"),
                        rs.getString("prompt_markdown"),
                        rs.getString("input_format"),
                        rs.getString("output_format"),
                        rs.getString("constraints_text"),
                        rs.getString("difficulty"),
                        rs.getString("starter_code"),
                        rs.getString("ref_solution"),
                        rs.getInt("passing_score_percent"),
                        rs.getInt("time_limit_ms"),
                        rs.getInt("memory_limit_mb"),
                        rs.getString("validation_status"),
                        rs.getString("validation_stage"),
                        JdbcRowMappers.getUuid(rs, "starter_validation_submission_id"),
                        JdbcRowMappers.getUuid(rs, "last_validation_submission_id"),
                        rs.getString("last_validation_summary"),
                        JdbcRowMappers.toInstant(rs, "last_validated_at"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                versionId);
        log.info("Review Studio query stage=coding-cases-and-problems versionId={} problems={} testCases={} elapsedMs={}", versionId, allCodingRows.size(), allCodingCases.size(), elapsedReviewMs(reviewStageStartedNanos));
        reviewStageStartedNanos = System.nanoTime();
        boolean hasAnyValidationSub = allCodingRows.stream()
                .anyMatch(cp -> cp.lastValSubId() != null || cp.starterValSubId() != null);
        java.util.Map<UUID, List<AiCourseStudioDtos.ReviewStudioCodingValidationCaseResultDto>> valResultsBySubId =
                new java.util.HashMap<>();
        java.util.Map<UUID, SubmissionStatusSnapshot> subStatusBySubId = new java.util.HashMap<>();
        java.util.Map<UUID, ValidationJobSnapshot> execJobBySubId = new java.util.HashMap<>();

        if (hasAnyValidationSub) {
            jdbcTemplate.query("""
                    SELECT ctr.submission_id, ctr.case_order, ctr.is_public, ctr.outcome,
                           ctr.actual_output_excerpt, ctr.error_excerpt, ctr.execution_time_ms
                    FROM public.coding_test_case_results ctr
                    JOIN public.coding_problems cp
                      ON ctr.submission_id = COALESCE(cp.last_validation_submission_id, cp.starter_validation_submission_id)
                    JOIN public.chapters ch ON ch.id = cp.chapter_id
                    WHERE ch.course_version_id = ?
                    ORDER BY ctr.submission_id, ctr.case_order ASC
                    """,
                    (rs, i) -> {
                        UUID subId = JdbcRowMappers.getUuid(rs, "submission_id");
                        valResultsBySubId.computeIfAbsent(subId, k -> new java.util.ArrayList<>())
                                .add(new AiCourseStudioDtos.ReviewStudioCodingValidationCaseResultDto(
                                        rs.getInt("case_order"),
                                        rs.getBoolean("is_public"),
                                        rs.getString("outcome"),
                                        rs.getString("actual_output_excerpt"),
                                        rs.getString("error_excerpt"),
                                        (Integer) rs.getObject("execution_time_ms")));
                        return null;
                    },
                    versionId);

            jdbcTemplate.query("""
                    SELECT cs.id, cs.status, cs.compiler_output, cs.passed_count, cs.total_count
                    FROM public.coding_submissions cs
                    JOIN public.coding_problems cp
                      ON cs.id = COALESCE(cp.last_validation_submission_id, cp.starter_validation_submission_id)
                    JOIN public.chapters ch ON ch.id = cp.chapter_id
                    WHERE ch.course_version_id = ?
                      AND cs.submission_kind = 'ADMIN_VALIDATION'
                    """,
                    (rs, i) -> {
                        SubmissionStatusSnapshot snap = new SubmissionStatusSnapshot(
                                JdbcRowMappers.getUuid(rs, "id"),
                                rs.getString("status"),
                                rs.getString("compiler_output"),
                                rs.getInt("passed_count"),
                                rs.getInt("total_count"));
                        subStatusBySubId.put(snap.id(), snap);
                        return null;
                    },
                    versionId);

            jdbcTemplate.query("""
                    SELECT ej.id, ej.submission_id, ej.status, ej.worker_id,
                           ej.attempt_count, ej.max_attempts,
                           ej.created_at, ej.job_started_at, ej.locked_until, ej.updated_at,
                           NOW() AS db_now, ej.last_error_code
                    FROM public.execution_jobs ej
                    JOIN public.coding_submissions cs ON cs.id = ej.submission_id
                    JOIN public.coding_problems cp
                      ON cs.id = COALESCE(cp.last_validation_submission_id, cp.starter_validation_submission_id)
                    JOIN public.chapters ch ON ch.id = cp.chapter_id
                    WHERE ch.course_version_id = ?
                      AND cs.submission_kind = 'ADMIN_VALIDATION'
                    ORDER BY ej.submission_id, ej.created_at DESC
                    """,
                    (rs, i) -> {
                        ValidationJobSnapshot job = new ValidationJobSnapshot(
                                JdbcRowMappers.getUuid(rs, "id"),
                                JdbcRowMappers.getUuid(rs, "submission_id"),
                                rs.getString("status"),
                                rs.getString("worker_id"),
                                rs.getInt("attempt_count"),
                                rs.getInt("max_attempts"),
                                JdbcRowMappers.toInstant(rs, "created_at"),
                                JdbcRowMappers.toInstant(rs, "job_started_at"),
                                JdbcRowMappers.toInstant(rs, "locked_until"),
                                JdbcRowMappers.toInstant(rs, "updated_at"),
                                JdbcRowMappers.toInstant(rs, "db_now"),
                                rs.getString("last_error_code"));
                        execJobBySubId.putIfAbsent(job.submissionId(), job);
                        return null;
                    },
                    versionId);
        }

        log.info("Review Studio query stage=coding-validation-history versionId={} hasValidationSubmissions={} elapsedMs={}", versionId, hasAnyValidationSub, elapsedReviewMs(reviewStageStartedNanos));
        reviewStageStartedNanos = System.nanoTime();
        java.util.Map<UUID, AiCourseStudioDtos.ReviewStudioCodingProblemDto> codingById = new java.util.HashMap<>();
        for (BaseCodingRow cp : allCodingRows) {
            List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> problemCases =
                    casesByProblem.getOrDefault(cp.id(), List.of());
            List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> publicCases = problemCases.stream()
                    .filter(AiCourseStudioDtos.ReviewStudioCodingCaseDto::isPublic).toList();
            List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> hiddenCases = problemCases.stream()
                    .filter(c -> !c.isPublic()).toList();
            UUID resultSubId = cp.lastValSubId() != null ? cp.lastValSubId() : cp.starterValSubId();
            List<AiCourseStudioDtos.ReviewStudioCodingValidationCaseResultDto> valResults = resultSubId == null
                    ? List.of()
                    : valResultsBySubId.getOrDefault(resultSubId, List.of());
            SubmissionStatusSnapshot subSnap = resultSubId == null
                    ? null
                    : subStatusBySubId.get(resultSubId);
            ValidationJobSnapshot jobSnap = resultSubId == null
                    ? null
                    : execJobBySubId.get(resultSubId);
            boolean workerUnavailable = isWorkerUnavailableSummary(cp.validationStatus(), cp.lastValidationSummary());
            codingById.put(cp.id(), new AiCourseStudioDtos.ReviewStudioCodingProblemDto(
                    cp.id(), cp.chapterId(), cp.title(),
                    CodingTextFormatter.formatProse(cp.promptMarkdown()),
                    CodingTextFormatter.formatProse(cp.inputFormat()),
                    CodingTextFormatter.formatProse(cp.outputFormat()),
                    CodingTextFormatter.formatProse(cp.constraintsText()),
                    cp.difficulty(), cp.starterCode(), cp.refSolution(),
                    cp.passingScorePercent(), cp.timeLimitMs(), cp.memoryLimitMb(),
                    cp.validationStatus(), cp.validationStage(), cp.lastValidationSummary(),
                    cp.lastValidatedAt(), publicCases, hiddenCases, valResults,
                    cp.createdAt(), cp.updatedAt(),
                    subSnap != null ? subSnap.status() : null,
                    jobSnap != null ? jobSnap.status() : null,
                    workerUnavailable));
        }

        record BaseAssessmentRow(
                UUID id, UUID versionId, UUID chapterId, String type, String title, String instructions,
                int passingScore, boolean isRequired, boolean isActive,
                String reviewStatus, String reviewNotes, Instant reviewedAt, UUID codingProblemId,
                Instant createdAt, Instant updatedAt) {
        }
        List<BaseAssessmentRow> allAssessments = jdbcTemplate.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title, instructions_markdown,
                       passing_score_percent, is_required, is_active, review_status, review_notes, reviewed_at,
                       coding_problem_id, created_at, updated_at
                FROM public.assessments
                WHERE course_version_id = ?
                ORDER BY chapter_id, created_at ASC, title ASC
                """,
                (rs, i) -> new BaseAssessmentRow(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "course_version_id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        rs.getString("assessment_type"),
                        rs.getString("title"),
                        rs.getString("instructions_markdown"),
                        rs.getInt("passing_score_percent"),
                        rs.getBoolean("is_required"),
                        rs.getBoolean("is_active"),
                        rs.getString("review_status"),
                        rs.getString("review_notes"),
                        JdbcRowMappers.toInstant(rs, "reviewed_at"),
                        JdbcRowMappers.getUuid(rs, "coding_problem_id"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                versionId);
        log.info("Review Studio mapping stage=coding-dto versionId={} problems={} elapsedMs={}", versionId, codingById.size(), elapsedReviewMs(reviewStageStartedNanos));
        reviewStageStartedNanos = System.nanoTime();
        java.util.Map<UUID, List<AiCourseStudioDtos.ReviewStudioAssessmentDto>> assessmentsByChapter = new java.util.HashMap<>();
        for (BaseAssessmentRow a : allAssessments) {
            AiCourseStudioDtos.ReviewStudioCodingProblemDto cp = a.codingProblemId() == null
                    ? null
                    : codingById.get(a.codingProblemId());
            List<CourseStudioDtos.QuestionResponse> questions = "QUIZ".equals(a.type())
                    ? questionsByAssessment.getOrDefault(a.id(), List.of())
                    : List.of();
            assessmentsByChapter.computeIfAbsent(a.chapterId(), k -> new java.util.ArrayList<>())
                    .add(new AiCourseStudioDtos.ReviewStudioAssessmentDto(
                            a.id(), a.versionId(), a.chapterId(), a.type(), a.title(),
                            CodingTextFormatter.formatProse(a.instructions()),
                            a.passingScore(), a.isRequired(), a.isActive(), a.reviewStatus(), a.reviewNotes(),
                            a.reviewedAt(), a.codingProblemId(), cp, questions, a.createdAt(), a.updatedAt()));
        }

        log.info("Review Studio query stage=assessments versionId={} rows={} elapsedMs={}", versionId, allAssessments.size(), elapsedReviewMs(reviewStageStartedNanos));
        reviewStageStartedNanos = System.nanoTime();
        List<AiCourseStudioDtos.ReviewStudioChapterDto> result = chapters.stream().map(ch -> new AiCourseStudioDtos.ReviewStudioChapterDto(
                ch.id(), ch.versionId(), ch.lineageId(), ch.order(), ch.title(), ch.summary(),
                ch.objectives(), ch.topics(), ch.minutes(), ch.reviewStatus(), ch.reviewNotes(),
                ch.reviewedAt(),
                lessonsByChapter.getOrDefault(ch.id(), List.of()),
                assessmentsByChapter.getOrDefault(ch.id(), List.of()),
                List.of(), ch.createdAt(), ch.updatedAt())).toList();
        int lessonContentChars = result.stream().flatMap(ch -> ch.lessons().stream())
                .mapToInt(l -> l.contentMarkdown() == null ? 0 : l.contentMarkdown().length()).sum();
        int materialContentChars = result.stream().flatMap(ch -> ch.lessons().stream())
                .flatMap(l -> l.materials().stream())
                .mapToInt(m -> m.contentText() == null ? 0 : m.contentText().length()).sum();
        int questionTextChars = result.stream().flatMap(ch -> ch.assessments().stream())
                .flatMap(a -> a.questions().stream())
                .mapToInt(q -> (q.promptMarkdown() == null ? 0 : q.promptMarkdown().length())
                        + (q.explanationMarkdown() == null ? 0 : q.explanationMarkdown().length())).sum();
        int codingTextChars = result.stream().flatMap(ch -> ch.assessments().stream())
                .map(AiCourseStudioDtos.ReviewStudioAssessmentDto::codingProblem).filter(java.util.Objects::nonNull)
                .mapToInt(cp -> (cp.promptMarkdown() == null ? 0 : cp.promptMarkdown().length())
                        + (cp.starterCode() == null ? 0 : cp.starterCode().length())
                        + (cp.referenceSolutionCode() == null ? 0 : cp.referenceSolutionCode().length())).sum();
        log.info("Review Studio load complete versionId={} chapters={} lessons={} assessments={} lessonContentChars={} materialContentChars={} questionTextChars={} codingTextChars={} totalElapsedMs={}",
                versionId, result.size(), result.stream().mapToInt(ch -> ch.lessons().size()).sum(),
                allAssessments.size(), lessonContentChars, materialContentChars, questionTextChars,
                codingTextChars, elapsedReviewMs(reviewLoadStartedNanos));
        return result;
    }

    public record ChapterApprovalBlockers(
            boolean hasUnapprovedLessons,
            boolean hasUnapprovedRequiredAssessments) {
    }

    public ChapterApprovalBlockers findChapterApprovalBlockers(UUID chapterId) {
        return jdbcTemplate.queryForObject("""
                SELECT
                    EXISTS(SELECT 1 FROM public.lessons WHERE chapter_id = ? AND review_status <> 'APPROVED') AS has_unapproved_lessons,
                    EXISTS(SELECT 1 FROM public.assessments WHERE chapter_id = ? AND is_required = TRUE AND is_active = TRUE AND review_status <> 'APPROVED') AS has_unapproved_assessments
                """,
                (rs, i) -> new ChapterApprovalBlockers(
                        rs.getBoolean("has_unapproved_lessons"),
                        rs.getBoolean("has_unapproved_assessments")),
                chapterId, chapterId);
    }

    public Optional<AiCourseStudioDtos.ReviewStudioChapterDto> loadReviewChapterById(UUID chapterId) {
        List<AiCourseStudioDtos.ReviewStudioChapterDto> chapters = jdbcTemplate.query("""
                SELECT id, course_version_id, lineage_id, chapter_order, title, summary,
                       learning_objectives::text AS objectives_text,
                       topics_covered::text AS topics_text,
                       estimated_learning_minutes, review_status, review_notes, reviewed_at,
                       created_at, updated_at
                FROM public.chapters
                WHERE id = ?
                """,
                (rs, i) -> new AiCourseStudioDtos.ReviewStudioChapterDto(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "course_version_id"),
                        JdbcRowMappers.getUuid(rs, "lineage_id"),
                        rs.getInt("chapter_order"),
                        rs.getString("title"),
                        rs.getString("summary"),
                        fromJsonList(rs.getString("objectives_text")),
                        fromJsonList(rs.getString("topics_text")),
                        (Integer) rs.getObject("estimated_learning_minutes"),
                        rs.getString("review_status"),
                        rs.getString("review_notes"),
                        JdbcRowMappers.toInstant(rs, "reviewed_at"),
                        List.of(),
                        List.of(),
                        List.of(),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                chapterId);
        if (chapters.isEmpty()) {
            return Optional.empty();
        }
        AiCourseStudioDtos.ReviewStudioChapterDto ch = chapters.get(0);

        List<AiCourseStudioDtos.ReviewStudioMaterialDto> chapterMaterials = jdbcTemplate.query("""
                SELECT lm.id, lm.lesson_id, lm.material_order, lm.material_type, lm.title, lm.content_url,
                       lm.content_text, lm.source_filename, lm.source_reference, lm.verification_status,
                       lm.created_at, lm.updated_at
                FROM public.learning_materials lm
                JOIN public.lessons l ON l.id = lm.lesson_id
                WHERE l.chapter_id = ?
                ORDER BY lm.lesson_id, lm.material_order ASC
                """,
                (rs, i) -> new AiCourseStudioDtos.ReviewStudioMaterialDto(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "lesson_id"),
                        rs.getInt("material_order"),
                        rs.getString("material_type"),
                        rs.getString("title"),
                        rs.getString("content_url"),
                        rs.getString("content_text"),
                        rs.getString("source_filename"),
                        rs.getString("source_reference"),
                        rs.getString("verification_status"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                chapterId);
        java.util.Map<UUID, List<AiCourseStudioDtos.ReviewStudioMaterialDto>> materialsByLesson = new java.util.HashMap<>();
        for (AiCourseStudioDtos.ReviewStudioMaterialDto mat : chapterMaterials) {
            materialsByLesson.computeIfAbsent(mat.lessonId(), k -> new java.util.ArrayList<>()).add(mat);
        }

        List<AiCourseStudioDtos.ReviewStudioLessonDto> lessons = jdbcTemplate.query("""
                SELECT id, chapter_id, lesson_order, title, content_markdown,
                       learning_objectives::text AS objectives_text,
                       review_status, review_notes, reviewed_at, created_at, updated_at
                FROM public.lessons
                WHERE chapter_id = ?
                ORDER BY lesson_order ASC
                """,
                (rs, i) -> {
                    UUID lessonId = JdbcRowMappers.getUuid(rs, "id");
                    return new AiCourseStudioDtos.ReviewStudioLessonDto(
                            lessonId,
                            JdbcRowMappers.getUuid(rs, "chapter_id"),
                            rs.getInt("lesson_order"),
                            rs.getString("title"),
                            rs.getString("content_markdown"),
                            fromJsonList(rs.getString("objectives_text")),
                            rs.getString("review_status"),
                            rs.getString("review_notes"),
                            JdbcRowMappers.toInstant(rs, "reviewed_at"),
                            materialsByLesson.getOrDefault(lessonId, List.of()),
                            JdbcRowMappers.toInstant(rs, "created_at"),
                            JdbcRowMappers.toInstant(rs, "updated_at"));
                },
                chapterId);

        List<CourseStudioDtos.QuestionOptionResponse> chapterOptions = jdbcTemplate.query("""
                SELECT o.id, o.question_id, o.option_order, o.option_text, o.is_correct, o.is_active, o.created_at
                FROM public.question_options o
                JOIN public.assessment_questions q ON q.id = o.question_id
                JOIN public.assessments a ON a.id = q.assessment_id
                WHERE a.chapter_id = ?
                  AND a.assessment_type = 'QUIZ'
                ORDER BY o.question_id, o.option_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapQuestionOption(rs),
                chapterId);
        java.util.Map<UUID, List<CourseStudioDtos.QuestionOptionResponse>> optionsByQuestion = new java.util.HashMap<>();
        for (CourseStudioDtos.QuestionOptionResponse opt : chapterOptions) {
            optionsByQuestion.computeIfAbsent(opt.questionId(), k -> new java.util.ArrayList<>()).add(opt);
        }

        List<CourseStudioDtos.QuestionResponse> chapterQuestions = jdbcTemplate.query("""
                SELECT q.id, q.assessment_id, q.question_order, q.question_type, q.prompt_markdown,
                       q.points, q.explanation_markdown, q.is_active, q.created_at, q.updated_at
                FROM public.assessment_questions q
                JOIN public.assessments a ON a.id = q.assessment_id
                WHERE a.chapter_id = ?
                  AND a.assessment_type = 'QUIZ'
                ORDER BY q.assessment_id, q.question_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapQuestion(rs, List.of()),
                chapterId);
        java.util.Map<UUID, List<CourseStudioDtos.QuestionResponse>> questionsByAssessment = new java.util.HashMap<>();
        for (CourseStudioDtos.QuestionResponse q : chapterQuestions) {
            questionsByAssessment.computeIfAbsent(q.assessmentId(), k -> new java.util.ArrayList<>())
                    .add(new CourseStudioDtos.QuestionResponse(
                            q.id(), q.assessmentId(), q.questionOrder(), q.questionType(),
                            q.promptMarkdown(), q.points(), q.explanationMarkdown(), q.isActive(),
                            q.createdAt(), q.updatedAt(), optionsByQuestion.getOrDefault(q.id(), List.of())));
        }

        List<AiCourseStudioDtos.ReviewStudioAssessmentDto> assessments = jdbcTemplate.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title, instructions_markdown,
                       passing_score_percent, is_required, is_active, review_status, review_notes, reviewed_at,
                       coding_problem_id, created_at, updated_at
                FROM public.assessments
                WHERE chapter_id = ?
                ORDER BY created_at ASC, title ASC
                """,
                (rs, i) -> {
                    UUID assessmentId = JdbcRowMappers.getUuid(rs, "id");
                    String type = rs.getString("assessment_type");
                    UUID codingProblemId = JdbcRowMappers.getUuid(rs, "coding_problem_id");
                    AiCourseStudioDtos.ReviewStudioCodingProblemDto cp = codingProblemId == null
                            ? null
                            : findReviewCodingProblem(codingProblemId).orElse(null);
                    List<CourseStudioDtos.QuestionResponse> questions = "QUIZ".equals(type)
                            ? questionsByAssessment.getOrDefault(assessmentId, List.of())
                            : List.of();
                    return new AiCourseStudioDtos.ReviewStudioAssessmentDto(
                            assessmentId,
                            JdbcRowMappers.getUuid(rs, "course_version_id"),
                            JdbcRowMappers.getUuid(rs, "chapter_id"),
                            type,
                            rs.getString("title"),
                            CodingTextFormatter.formatProse(rs.getString("instructions_markdown")),
                            rs.getInt("passing_score_percent"),
                            rs.getBoolean("is_required"),
                            rs.getBoolean("is_active"),
                            rs.getString("review_status"),
                            rs.getString("review_notes"),
                            JdbcRowMappers.toInstant(rs, "reviewed_at"),
                            codingProblemId,
                            cp,
                            questions,
                            JdbcRowMappers.toInstant(rs, "created_at"),
                            JdbcRowMappers.toInstant(rs, "updated_at"));
                },
                chapterId);

        return Optional.of(new AiCourseStudioDtos.ReviewStudioChapterDto(
                ch.id(), ch.courseVersionId(), ch.lineageId(), ch.chapterOrder(), ch.title(), ch.summary(),
                ch.learningObjectives(), ch.topicsCovered(), ch.estimatedLearningMinutes(),
                ch.reviewStatus(), ch.reviewNotes(), ch.reviewedAt(),
                lessons, assessments, List.of(), ch.createdAt(), ch.updatedAt()));
    }

    public Optional<AiCourseStudioDtos.ReviewStudioLessonDto> loadReviewLessonById(UUID lessonId) {
        List<AiCourseStudioDtos.ReviewStudioLessonDto> rows = jdbcTemplate.query("""
                SELECT id, chapter_id, lesson_order, title, content_markdown,
                       learning_objectives::text AS objectives_text,
                       review_status, review_notes, reviewed_at, created_at, updated_at
                FROM public.lessons
                WHERE id = ?
                """,
                (rs, i) -> new AiCourseStudioDtos.ReviewStudioLessonDto(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        rs.getInt("lesson_order"),
                        rs.getString("title"),
                        rs.getString("content_markdown"),
                        fromJsonList(rs.getString("objectives_text")),
                        rs.getString("review_status"),
                        rs.getString("review_notes"),
                        JdbcRowMappers.toInstant(rs, "reviewed_at"),
                        List.of(),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                lessonId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        AiCourseStudioDtos.ReviewStudioLessonDto l = rows.get(0);
        return Optional.of(new AiCourseStudioDtos.ReviewStudioLessonDto(
                l.id(), l.chapterId(), l.lessonOrder(), l.title(), l.contentMarkdown(),
                l.learningObjectives(), l.reviewStatus(), l.reviewNotes(), l.reviewedAt(),
                loadReviewMaterials(lessonId), l.createdAt(), l.updatedAt()));
    }

    public Optional<AiCourseStudioDtos.ReviewStudioAssessmentDto> loadReviewAssessmentById(UUID assessmentId) {
        record BaseAssessment(
                UUID id, UUID versionId, UUID chapterId, String type, String title, String instructions,
                int passingScore, boolean isRequired, boolean isActive,
                String reviewStatus, String reviewNotes, Instant reviewedAt, UUID codingProblemId,
                Instant createdAt, Instant updatedAt) {
        }
        List<BaseAssessment> rows = jdbcTemplate.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title, instructions_markdown,
                       passing_score_percent, is_required, is_active, review_status, review_notes, reviewed_at,
                       coding_problem_id, created_at, updated_at
                FROM public.assessments
                WHERE id = ?
                """,
                (rs, i) -> new BaseAssessment(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "course_version_id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        rs.getString("assessment_type"),
                        rs.getString("title"),
                        rs.getString("instructions_markdown"),
                        rs.getInt("passing_score_percent"),
                        rs.getBoolean("is_required"),
                        rs.getBoolean("is_active"),
                        rs.getString("review_status"),
                        rs.getString("review_notes"),
                        JdbcRowMappers.toInstant(rs, "reviewed_at"),
                        JdbcRowMappers.getUuid(rs, "coding_problem_id"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                assessmentId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        BaseAssessment a = rows.get(0);
        AiCourseStudioDtos.ReviewStudioCodingProblemDto cp = a.codingProblemId() == null
                ? null
                : findReviewCodingProblem(a.codingProblemId()).orElse(null);
        List<CourseStudioDtos.QuestionResponse> questions = List.of();
        if ("QUIZ".equals(a.type())) {
            List<CourseStudioDtos.QuestionOptionResponse> allOpts = jdbcTemplate.query("""
                    SELECT o.id, o.question_id, o.option_order, o.option_text, o.is_correct, o.is_active, o.created_at
                    FROM public.question_options o
                    JOIN public.assessment_questions q ON q.id = o.question_id
                    WHERE q.assessment_id = ?
                    ORDER BY o.question_id, o.option_order ASC
                    """,
                    (rs, i) -> JdbcRowMappers.mapQuestionOption(rs),
                    assessmentId);
            java.util.Map<UUID, List<CourseStudioDtos.QuestionOptionResponse>> optsByQ = new java.util.HashMap<>();
            for (CourseStudioDtos.QuestionOptionResponse opt : allOpts) {
                optsByQ.computeIfAbsent(opt.questionId(), k -> new java.util.ArrayList<>()).add(opt);
            }
            questions = jdbcTemplate.query("""
                    SELECT id, assessment_id, question_order, question_type, prompt_markdown,
                           points, explanation_markdown, is_active, created_at, updated_at
                    FROM public.assessment_questions
                    WHERE assessment_id = ?
                    ORDER BY question_order ASC
                    """,
                    (rs, i) -> JdbcRowMappers.mapQuestion(rs, List.of()),
                    assessmentId).stream()
                    .map(q -> new CourseStudioDtos.QuestionResponse(
                            q.id(), q.assessmentId(), q.questionOrder(), q.questionType(),
                            q.promptMarkdown(), q.points(), q.explanationMarkdown(), q.isActive(),
                            q.createdAt(), q.updatedAt(), optsByQ.getOrDefault(q.id(), List.of())))
                    .toList();
        }
        return Optional.of(new AiCourseStudioDtos.ReviewStudioAssessmentDto(
                a.id(), a.versionId(), a.chapterId(), a.type(), a.title(),
                CodingTextFormatter.formatProse(a.instructions()),
                a.passingScore(), a.isRequired(), a.isActive(), a.reviewStatus(), a.reviewNotes(),
                a.reviewedAt(), a.codingProblemId(), cp, questions, a.createdAt(), a.updatedAt()));
    }

    private static long elapsedReviewMs(long startedNanos) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }

    private List<AiCourseStudioDtos.ReviewStudioLessonDto> loadReviewLessons(UUID chapterId) {
        record BaseLesson(
                UUID id, UUID chapterId, int order, String title, String contentMarkdown,
                List<String> objectives, String reviewStatus, String reviewNotes, Instant reviewedAt,
                Instant createdAt, Instant updatedAt) {
        }
        List<BaseLesson> rows = jdbcTemplate.query("""
                SELECT id, chapter_id, lesson_order, title, content_markdown,
                       learning_objectives::text AS objectives_text,
                       review_status, review_notes, reviewed_at, created_at, updated_at
                FROM public.lessons
                WHERE chapter_id = ?
                ORDER BY lesson_order ASC
                """,
                (rs, i) -> new BaseLesson(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        rs.getInt("lesson_order"),
                        rs.getString("title"),
                        rs.getString("content_markdown"),
                        fromJsonList(rs.getString("objectives_text")),
                        rs.getString("review_status"),
                        rs.getString("review_notes"),
                        JdbcRowMappers.toInstant(rs, "reviewed_at"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                chapterId);

        return rows.stream().map(l -> new AiCourseStudioDtos.ReviewStudioLessonDto(
                l.id(), l.chapterId(), l.order(), l.title(), l.contentMarkdown(),
                l.objectives(), l.reviewStatus(), l.reviewNotes(), l.reviewedAt(),
                loadReviewMaterials(l.id()), l.createdAt(), l.updatedAt())).toList();
    }

    public List<AiCourseStudioDtos.ReviewStudioMaterialDto> loadReviewMaterials(UUID lessonId) {
        return jdbcTemplate.query("""
                SELECT id, lesson_id, material_order, material_type, title, content_url, content_text,
                       source_filename, source_reference, verification_status, created_at, updated_at
                FROM public.learning_materials
                WHERE lesson_id = ?
                ORDER BY material_order ASC
                """,
                (rs, i) -> new AiCourseStudioDtos.ReviewStudioMaterialDto(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "lesson_id"),
                        rs.getInt("material_order"),
                        rs.getString("material_type"),
                        rs.getString("title"),
                        rs.getString("content_url"),
                        rs.getString("content_text"),
                        rs.getString("source_filename"),
                        rs.getString("source_reference"),
                        rs.getString("verification_status"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                lessonId);
    }

    private List<AiCourseStudioDtos.ReviewStudioAssessmentDto> loadReviewAssessments(UUID chapterId) {
        record BaseAssessment(
                UUID id, UUID versionId, UUID chapterId, String type, String title, String instructions,
                int passingScore, boolean isRequired, boolean isActive,
                String reviewStatus, String reviewNotes, Instant reviewedAt, UUID codingProblemId,
                Instant createdAt, Instant updatedAt) {
        }
        List<BaseAssessment> rows = jdbcTemplate.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title, instructions_markdown,
                       passing_score_percent, is_required, is_active, review_status, review_notes, reviewed_at,
                       coding_problem_id, created_at, updated_at
                FROM public.assessments
                WHERE chapter_id = ?
                ORDER BY created_at ASC, title ASC
                """,
                (rs, i) -> new BaseAssessment(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "course_version_id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        rs.getString("assessment_type"),
                        rs.getString("title"),
                        rs.getString("instructions_markdown"),
                        rs.getInt("passing_score_percent"),
                        rs.getBoolean("is_required"),
                        rs.getBoolean("is_active"),
                        rs.getString("review_status"),
                        rs.getString("review_notes"),
                        JdbcRowMappers.toInstant(rs, "reviewed_at"),
                        JdbcRowMappers.getUuid(rs, "coding_problem_id"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                chapterId);

        return rows.stream().map(a -> {
            AiCourseStudioDtos.ReviewStudioCodingProblemDto cp = a.codingProblemId() == null
                    ? null
                    : findReviewCodingProblem(a.codingProblemId()).orElse(null);
            List<CourseStudioDtos.QuestionResponse> questions = "QUIZ".equals(a.type())
                    ? loadQuizQuestions(a.id())
                    : List.of();
            return new AiCourseStudioDtos.ReviewStudioAssessmentDto(
                    a.id(), a.versionId(), a.chapterId(), a.type(), a.title(),
                    CodingTextFormatter.formatProse(a.instructions()),
                    a.passingScore(), a.isRequired(), a.isActive(), a.reviewStatus(), a.reviewNotes(),
                    a.reviewedAt(), a.codingProblemId(), cp, questions, a.createdAt(), a.updatedAt());
        }).toList();
    }

    public List<CourseStudioDtos.QuestionResponse> loadQuizQuestions(UUID assessmentId) {
        List<CourseStudioDtos.QuestionResponse> rows = jdbcTemplate.query("""
                SELECT id, assessment_id, question_order, question_type, prompt_markdown,
                       points, explanation_markdown, is_active, created_at, updated_at
                FROM public.assessment_questions
                WHERE assessment_id = ?
                ORDER BY question_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapQuestion(rs, List.of()),
                assessmentId);
        return rows.stream().map(q -> {
            List<CourseStudioDtos.QuestionOptionResponse> opts = jdbcTemplate.query("""
                    SELECT id, question_id, option_order, option_text, is_correct, is_active, created_at
                    FROM public.question_options
                    WHERE question_id = ?
                    ORDER BY option_order ASC
                    """,
                    (rs, i) -> JdbcRowMappers.mapQuestionOption(rs),
                    q.id());
            return new CourseStudioDtos.QuestionResponse(
                    q.id(), q.assessmentId(), q.questionOrder(), q.questionType(),
                    q.promptMarkdown(), q.points(), q.explanationMarkdown(), q.isActive(),
                    q.createdAt(), q.updatedAt(), opts);
        }).toList();
    }

    public Optional<AiCourseStudioDtos.ReviewStudioCodingProblemDto> findReviewCodingProblem(UUID problemId) {
        record BaseCoding(
                UUID id, UUID chapterId, String title, String promptMarkdown, String inputFormat,
                String outputFormat, String constraintsText, String difficulty, String starterCode,
                int passingScorePercent, int timeLimitMs, int memoryLimitMb,
                String validationStatus, String validationStage,
                UUID starterValSubId, UUID lastValSubId, String lastValidationSummary, Instant lastValidatedAt,
                Instant createdAt, Instant updatedAt) {
        }
        List<BaseCoding> rows = jdbcTemplate.query("""
                SELECT id, chapter_id, title, prompt_markdown, input_format, output_format,
                       constraints_text, difficulty, starter_code, passing_score_percent,
                       time_limit_ms, memory_limit_mb, validation_status, validation_stage,
                       starter_validation_submission_id, last_validation_submission_id,
                       last_validation_summary, last_validated_at, created_at, updated_at
                FROM public.coding_problems
                WHERE id = ?
                """,
                (rs, i) -> new BaseCoding(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        rs.getString("title"),
                        rs.getString("prompt_markdown"),
                        rs.getString("input_format"),
                        rs.getString("output_format"),
                        rs.getString("constraints_text"),
                        rs.getString("difficulty"),
                        rs.getString("starter_code"),
                        rs.getInt("passing_score_percent"),
                        rs.getInt("time_limit_ms"),
                        rs.getInt("memory_limit_mb"),
                        rs.getString("validation_status"),
                        rs.getString("validation_stage"),
                        JdbcRowMappers.getUuid(rs, "starter_validation_submission_id"),
                        JdbcRowMappers.getUuid(rs, "last_validation_submission_id"),
                        rs.getString("last_validation_summary"),
                        JdbcRowMappers.toInstant(rs, "last_validated_at"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "updated_at")),
                problemId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        BaseCoding cp = rows.get(0);
        String refSolution = findReferenceSolution(problemId).orElse("");
        List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> allCases = jdbcTemplate.query("""
                SELECT id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at
                FROM public.coding_test_cases
                WHERE problem_id = ?
                ORDER BY case_order ASC
                """,
                (rs, i) -> new AiCourseStudioDtos.ReviewStudioCodingCaseDto(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "problem_id"),
                        rs.getInt("case_order"),
                        rs.getBoolean("is_public"),
                        rs.getString("input_data"),
                        rs.getString("expected_output"),
                        rs.getInt("weight"),
                        JdbcRowMappers.toInstant(rs, "created_at")),
                problemId);

        List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> publicCases = allCases.stream()
                .filter(AiCourseStudioDtos.ReviewStudioCodingCaseDto::isPublic).toList();
        List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> hiddenCases = allCases.stream()
                .filter(c -> !c.isPublic()).toList();
        UUID resultSubId = cp.lastValSubId() != null ? cp.lastValSubId() : cp.starterValSubId();
        List<AiCourseStudioDtos.ReviewStudioCodingValidationCaseResultDto> valResults = resultSubId == null
                ? List.of()
                : listValidationCaseResults(resultSubId);
        SubmissionStatusSnapshot subSnap = resultSubId == null
                ? null
                : findValidationSubmissionStatus(resultSubId).orElse(null);
        ValidationJobSnapshot jobSnap = resultSubId == null
                ? null
                : findValidationExecutionJob(resultSubId).orElse(null);
        boolean workerUnavailable = isWorkerUnavailableSummary(cp.validationStatus(), cp.lastValidationSummary());

        return Optional.of(new AiCourseStudioDtos.ReviewStudioCodingProblemDto(
                cp.id(),
                cp.chapterId(),
                cp.title(),
                CodingTextFormatter.formatProse(cp.promptMarkdown()),
                CodingTextFormatter.formatProse(cp.inputFormat()),
                CodingTextFormatter.formatProse(cp.outputFormat()),
                CodingTextFormatter.formatProse(cp.constraintsText()),
                cp.difficulty(),
                cp.starterCode(),
                refSolution,
                cp.passingScorePercent(),
                cp.timeLimitMs(),
                cp.memoryLimitMb(),
                cp.validationStatus(),
                cp.validationStage(),
                cp.lastValidationSummary(),
                cp.lastValidatedAt(),
                publicCases,
                hiddenCases,
                valResults,
                cp.createdAt(),
                cp.updatedAt(),
                subSnap != null ? subSnap.status() : null,
                jobSnap != null ? jobSnap.status() : null,
                workerUnavailable));
    }

    public List<AiCourseStudioDtos.ReviewStudioCodingValidationCaseResultDto> listValidationCaseResults(UUID submissionId) {
        return jdbcTemplate.query("""
                SELECT case_order, is_public, outcome, actual_output_excerpt, error_excerpt, execution_time_ms
                FROM public.coding_test_case_results
                WHERE submission_id = ?
                ORDER BY case_order ASC
                """,
                (rs, i) -> new AiCourseStudioDtos.ReviewStudioCodingValidationCaseResultDto(
                        rs.getInt("case_order"),
                        rs.getBoolean("is_public"),
                        rs.getString("outcome"),
                        rs.getString("actual_output_excerpt"),
                        rs.getString("error_excerpt"),
                        (Integer) rs.getObject("execution_time_ms")),
                submissionId);
    }

    // -------------------------------------------------------------------------
    // Structured Review & Edit Mutations
    // -------------------------------------------------------------------------

    public void updateChapterReview(
            UUID chapterId,
            String title,
            String summary,
            List<String> learningObjectives,
            List<String> topicsCovered,
            Integer estimatedMinutes,
            String reviewStatus,
            String reviewNotes,
            UUID adminUserId) {
        jdbcTemplate.update("""
                UPDATE public.chapters
                SET title = ?, summary = ?, learning_objectives = ?::jsonb, topics_covered = ?::jsonb,
                    estimated_learning_minutes = ?, review_status = ?, review_notes = ?,
                    reviewed_by_user_id = ?, reviewed_at = NOW(), updated_at = NOW()
                WHERE id = ?
                """,
                title, summary,
                toJson(learningObjectives == null ? List.of() : learningObjectives),
                toJson(topicsCovered == null ? List.of() : topicsCovered),
                estimatedMinutes, reviewStatus, reviewNotes, adminUserId, chapterId);
    }

    public void updateLessonReview(
            UUID lessonId,
            String title,
            String contentMarkdown,
            List<String> learningObjectives,
            String reviewStatus,
            String reviewNotes,
            UUID adminUserId) {
        jdbcTemplate.update("""
                UPDATE public.lessons
                SET title = ?, content_markdown = ?, learning_objectives = ?::jsonb,
                    review_status = ?, review_notes = ?, reviewed_by_user_id = ?,
                    reviewed_at = NOW(), updated_at = NOW()
                WHERE id = ?
                """,
                title, contentMarkdown,
                toJson(learningObjectives == null ? List.of() : learningObjectives),
                reviewStatus, reviewNotes, adminUserId, lessonId);
    }

    public void updateMaterialWithProvenance(
            UUID materialId,
            String materialType,
            String title,
            String contentUrl,
            String contentText,
            String sourceFilename,
            String sourceReference,
            String verificationStatus) {
        jdbcTemplate.update("""
                UPDATE public.learning_materials
                SET material_type = ?, title = ?, content_url = ?, content_text = ?,
                    source_filename = ?, source_reference = ?,
                    verification_status = COALESCE(?, verification_status),
                    updated_at = NOW()
                WHERE id = ?
                """,
                materialType, title, contentUrl, contentText,
                sourceFilename, sourceReference, verificationStatus, materialId);
    }

    public void updateAssessmentReview(
            UUID assessmentId,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            String reviewStatus,
            String reviewNotes,
            UUID adminUserId) {
        jdbcTemplate.update("""
                UPDATE public.assessments
                SET title = ?, instructions_markdown = ?, passing_score_percent = ?,
                    review_status = ?, review_notes = ?, reviewed_by_user_id = ?,
                    content_revision = content_revision + 1,
                    reviewed_at = NOW(), updated_at = NOW()
                WHERE id = ?
                """,
                title, instructionsMarkdown, passingScorePercent,
                reviewStatus, reviewNotes, adminUserId, assessmentId);
    }

    public void saveFullMcqQuestion(
            UUID questionId,
            String promptMarkdown,
            String explanationMarkdown,
            String difficulty,
            BigDecimal points,
            boolean isActive,
            List<AiCourseStudioDtos.FullMcqQuestionOptionSafe> options) {
        String annotatedExplanation = "[" + difficulty + "] " + stripDifficultyPrefix(explanationMarkdown);
        jdbcTemplate.update("""
                UPDATE public.assessment_questions
                SET question_type = 'SINGLE_CHOICE',
                    prompt_markdown = ?,
                    explanation_markdown = ?,
                    points = ?,
                    is_active = ?,
                    updated_at = NOW()
                WHERE id = ?
                """,
                promptMarkdown, annotatedExplanation, points, isActive, questionId);

        jdbcTemplate.update("DELETE FROM public.question_options WHERE question_id = ?", questionId);
        for (int i = 0; i < options.size(); i++) {
            AiCourseStudioDtos.FullMcqQuestionOptionSafe opt = options.get(i);
            jdbcTemplate.update("""
                    INSERT INTO public.question_options (
                        id, question_id, option_order, option_text, is_correct, is_active, created_at
                    ) VALUES (?, ?, ?, ?, ?, TRUE, NOW())
                    """,
                    UUID.randomUUID(), questionId, i + 1, opt.optionText(), opt.isCorrect());
        }
        jdbcTemplate.update("""
                UPDATE public.assessments
                SET content_revision = content_revision + 1, updated_at = NOW()
                WHERE id = (SELECT assessment_id FROM public.assessment_questions WHERE id = ?)
                """, questionId);
    }

    public UUID createFullMcqQuestion(
            UUID assessmentId,
            String promptMarkdown,
            String explanationMarkdown,
            String difficulty,
            BigDecimal points,
            List<AiCourseStudioDtos.FullMcqQuestionOptionSafe> options) {
        Integer nextOrder = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(question_order), 0) + 1 FROM public.assessment_questions WHERE assessment_id = ?",
                Integer.class, assessmentId);
        UUID questionId = UUID.randomUUID();
        String annotatedExplanation = "[" + difficulty + "] " + stripDifficultyPrefix(explanationMarkdown);
        jdbcTemplate.update("""
                INSERT INTO public.assessment_questions (
                    id, assessment_id, question_order, question_type, prompt_markdown,
                    points, explanation_markdown, is_active, created_at, updated_at
                ) VALUES (?, ?, ?, 'SINGLE_CHOICE', ?, ?, ?, TRUE, NOW(), NOW())
                """,
                questionId, assessmentId, nextOrder == null ? 1 : nextOrder,
                promptMarkdown, points, annotatedExplanation);

        for (int i = 0; i < options.size(); i++) {
            AiCourseStudioDtos.FullMcqQuestionOptionSafe opt = options.get(i);
            jdbcTemplate.update("""
                    INSERT INTO public.question_options (
                        id, question_id, option_order, option_text, is_correct, is_active, created_at
                    ) VALUES (?, ?, ?, ?, ?, TRUE, NOW())
                    """,
                    UUID.randomUUID(), questionId, i + 1, opt.optionText(), opt.isCorrect());
        }
        jdbcTemplate.update(
                "UPDATE public.assessments SET content_revision = content_revision + 1, updated_at = NOW() WHERE id = ?",
                assessmentId);
        return questionId;
    }

    public Optional<UUID> findVersionIdForCodingProblem(UUID problemId) {
        List<UUID> rows = jdbcTemplate.queryForList("""
                SELECT c.course_version_id
                FROM public.coding_problems cp
                JOIN public.chapters c ON c.id = cp.chapter_id
                WHERE cp.id = ?
                """, UUID.class, problemId);
        return rows.stream().findFirst();
    }

    public void saveFullCodingProblem(
            UUID problemId,
            String title,
            String promptMarkdown,
            String inputFormat,
            String outputFormat,
            String constraintsText,
            String difficulty,
            String starterCode,
            String referenceSolutionCode,
            int passingScorePercent,
            int timeLimitMs,
            int memoryLimitMb,
            List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> publicCases,
            List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> hiddenCases,
            UUID adminUserId) {
        jdbcTemplate.update("""
                UPDATE public.coding_problems
                SET title = ?, prompt_markdown = ?, input_format = ?, output_format = ?,
                    constraints_text = ?, difficulty = ?, starter_code = ?,
                    passing_score_percent = ?, time_limit_ms = ?, memory_limit_mb = ?,
                    content_revision = content_revision + 1,
                    validation_status = 'UNVALIDATED',
                    validation_stage = NULL,
                    last_validation_summary = 'Edited; re-validation via Java 21 worker required.',
                    updated_at = NOW()
                WHERE id = ?
                """,
                title, promptMarkdown, inputFormat, outputFormat,
                constraintsText, difficulty, starterCode,
                passingScorePercent, timeLimitMs, memoryLimitMb, problemId);

        upsertReferenceSolution(problemId, referenceSolutionCode, adminUserId);

        jdbcTemplate.update("""
                UPDATE public.assessments
                SET title = ?, instructions_markdown = ?, passing_score_percent = ?,
                    content_revision = content_revision + 1,
                    updated_at = NOW()
                WHERE coding_problem_id = ?
                """,
                title, promptMarkdown, passingScorePercent, problemId);

        List<UUID> existingCaseIds = jdbcTemplate.query(
                "SELECT id FROM public.coding_test_cases WHERE problem_id = ? ORDER BY case_order ASC",
                (rs, i) -> JdbcRowMappers.getUuid(rs, "id"),
                problemId);

        List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> combinedCases = new java.util.ArrayList<>(
                publicCases.size() + hiddenCases.size());
        for (AiCourseStudioDtos.SaveCodingTestCaseItemRequest tc : publicCases) {
            combinedCases.add(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(
                    true, tc.inputData(), tc.expectedOutput(), tc.weight()));
        }
        for (AiCourseStudioDtos.SaveCodingTestCaseItemRequest tc : hiddenCases) {
            combinedCases.add(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(
                    false, tc.inputData(), tc.expectedOutput(), tc.weight()));
        }

        if (!existingCaseIds.isEmpty()) {
            // Shift existing case_order values to avoid uq_coding_test_cases_order collisions while updating in place.
            jdbcTemplate.update(
                    "UPDATE public.coding_test_cases SET case_order = case_order + 100000 WHERE problem_id = ?",
                    problemId);
        }

        int sharedCount = Math.min(existingCaseIds.size(), combinedCases.size());
        for (int i = 0; i < sharedCount; i++) {
            AiCourseStudioDtos.SaveCodingTestCaseItemRequest tc = combinedCases.get(i);
            jdbcTemplate.update("""
                    UPDATE public.coding_test_cases
                    SET case_order = ?, is_public = ?, input_data = ?, expected_output = ?, weight = ?
                    WHERE id = ?
                    """,
                    i + 1, tc.isPublic(), tc.inputData(), tc.expectedOutput(), tc.weight(), existingCaseIds.get(i));
        }

        for (int i = sharedCount; i < combinedCases.size(); i++) {
            AiCourseStudioDtos.SaveCodingTestCaseItemRequest tc = combinedCases.get(i);
            jdbcTemplate.update("""
                    INSERT INTO public.coding_test_cases (
                        id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, NOW())
                    """,
                    UUID.randomUUID(), problemId, i + 1, tc.isPublic(), tc.inputData(), tc.expectedOutput(), tc.weight());
        }

        for (int i = sharedCount; i < existingCaseIds.size(); i++) {
            jdbcTemplate.update("DELETE FROM public.coding_test_cases WHERE id = ?", existingCaseIds.get(i));
        }
    }

    public void resetCodingProblemValidationToUnvalidated(UUID problemId, String reason) {
        jdbcTemplate.update("""
                UPDATE public.coding_problems
                SET validation_status = CASE WHEN validation_status = 'NOT_REQUIRED' THEN 'NOT_REQUIRED' ELSE 'UNVALIDATED' END,
                    validation_stage = NULL,
                    last_validation_summary = ?,
                    updated_at = NOW()
                WHERE id = ?
                """,
                truncate(reason, 1000), problemId);
    }

    // -------------------------------------------------------------------------
    // Isolated Worker Coding Validation Queueing & Status Sync
    // -------------------------------------------------------------------------

    public record ValidationProblemSnapshot(
            UUID problemId,
            UUID versionId,
            String versionStatus,
            String starterCode,
            String referenceSolutionCode,
            String validationStatus,
            String validationStage,
            UUID starterValidationSubmissionId,
            UUID lastValidationSubmissionId,
            String lastValidationSummary,
            Instant lastValidatedAt,
            long publicCaseCount,
            long hiddenCaseCount) {
    }

    public Optional<ValidationProblemSnapshot> findValidationSnapshot(UUID problemId) {
        List<ValidationProblemSnapshot> rows = jdbcTemplate.query("""
                SELECT cp.id, c.course_version_id, cv.status AS version_status,
                       cp.starter_code, cps.reference_solution_code,
                       cp.validation_status, cp.validation_stage,
                       cp.starter_validation_submission_id, cp.last_validation_submission_id,
                       cp.last_validation_summary, cp.last_validated_at,
                       (SELECT COUNT(*) FROM public.coding_test_cases tc WHERE tc.problem_id = cp.id AND tc.is_public = TRUE) AS public_cnt,
                       (SELECT COUNT(*) FROM public.coding_test_cases tc WHERE tc.problem_id = cp.id AND tc.is_public = FALSE) AS hidden_cnt
                FROM public.coding_problems cp
                JOIN public.chapters c ON c.id = cp.chapter_id
                JOIN public.course_versions cv ON cv.id = c.course_version_id
                LEFT JOIN public.coding_problem_solutions cps ON cps.problem_id = cp.id
                WHERE cp.id = ?
                """,
                (rs, i) -> new ValidationProblemSnapshot(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "course_version_id"),
                        rs.getString("version_status"),
                        rs.getString("starter_code"),
                        rs.getString("reference_solution_code"),
                        rs.getString("validation_status"),
                        rs.getString("validation_stage"),
                        JdbcRowMappers.getUuid(rs, "starter_validation_submission_id"),
                        JdbcRowMappers.getUuid(rs, "last_validation_submission_id"),
                        rs.getString("last_validation_summary"),
                        JdbcRowMappers.toInstant(rs, "last_validated_at"),
                        rs.getLong("public_cnt"),
                        rs.getLong("hidden_cnt")),
                problemId);
        return rows.stream().findFirst();
    }

    public List<AiCourseStudioDtos.ReviewStudioCodingCaseDto> listCodingTestCases(UUID problemId) {
        return jdbcTemplate.query("""
                SELECT id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at
                FROM public.coding_test_cases
                WHERE problem_id = ?
                ORDER BY case_order ASC
                """,
                (rs, i) -> new AiCourseStudioDtos.ReviewStudioCodingCaseDto(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "problem_id"),
                        rs.getInt("case_order"),
                        rs.getBoolean("is_public"),
                        rs.getString("input_data"),
                        rs.getString("expected_output"),
                        rs.getInt("weight"),
                        JdbcRowMappers.toInstant(rs, "created_at")),
                problemId);
    }

    public Optional<UUID> findInflightAdminValidationSubmission(UUID problemId) {
        List<UUID> rows = jdbcTemplate.queryForList("""
                SELECT id FROM public.coding_submissions
                WHERE problem_id = ?
                  AND submission_kind = 'ADMIN_VALIDATION'
                  AND offering_id IS NULL
                  AND status IN ('QUEUED', 'COMPILING', 'RUNNING')
                ORDER BY submitted_at DESC
                LIMIT 1
                """, UUID.class, problemId);
        return rows.stream().findFirst();
    }

    public UUID enqueueAdminValidationRun(
            UUID problemId,
            UUID adminUserId,
            String sourceCode,
            String validationStage) {
        UUID submissionId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.coding_submissions (
                    id, problem_id, student_user_id, file_name, source_code,
                    status, submitted_at, submission_kind
                ) VALUES (?, ?, ?, 'Main.java', ?, 'QUEUED', NOW(), 'ADMIN_VALIDATION')
                """,
                submissionId, problemId, adminUserId, sourceCode);

        jdbcTemplate.update("""
                INSERT INTO public.execution_jobs (
                    id, submission_id, status, attempt_count, max_attempts,
                    fencing_token, cancel_requested, created_at, updated_at
                ) VALUES (?, ?, 'PENDING', 0, 2, 0, FALSE, NOW(), NOW())
                """,
                jobId, submissionId);

        if ("STARTER_COMPILE".equals(validationStage)) {
            jdbcTemplate.update("""
                    UPDATE public.coding_problems
                    SET validation_status = 'QUEUED',
                        validation_stage = 'STARTER_COMPILE',
                        starter_validation_submission_id = ?,
                        last_validation_submission_id = NULL,
                        last_validation_summary = 'Queued starter code compilation check in isolated Java 21 worker.',
                        updated_at = NOW()
                    WHERE id = ?
                    """, submissionId, problemId);
        } else {
            jdbcTemplate.update("""
                    UPDATE public.coding_problems
                    SET validation_status = 'QUEUED',
                        validation_stage = 'REFERENCE_SOLUTION',
                        last_validation_submission_id = ?,
                        last_validation_summary = 'Starter code compiled cleanly; running reference solution against all public and hidden test cases in Java 21 worker.',
                        updated_at = NOW()
                    WHERE id = ?
                    """, submissionId, problemId);
        }
        return submissionId;
    }

    public record SubmissionStatusSnapshot(
            UUID id,
            String status,
            String compilerOutput,
            int passedCount,
            int totalCount) {
    }

    public Optional<SubmissionStatusSnapshot> findValidationSubmissionStatus(UUID submissionId) {
        List<SubmissionStatusSnapshot> rows = jdbcTemplate.query("""
                SELECT id, status, compiler_output, passed_count, total_count
                FROM public.coding_submissions
                WHERE id = ?
                  AND submission_kind = 'ADMIN_VALIDATION'
                """,
                (rs, i) -> new SubmissionStatusSnapshot(
                        JdbcRowMappers.getUuid(rs, "id"),
                        rs.getString("status"),
                        rs.getString("compiler_output"),
                        rs.getInt("passed_count"),
                        rs.getInt("total_count")),
                submissionId);
        return rows.stream().findFirst();
    }

    public record ValidationJobSnapshot(
            UUID jobId,
            UUID submissionId,
            String status,
            String workerId,
            int attemptCount,
            int maxAttempts,
            Instant createdAt,
            Instant jobStartedAt,
            Instant lockedUntil,
            Instant updatedAt,
            Instant dbNow,
            String lastErrorCode) {
    }

    public Optional<ValidationJobSnapshot> findValidationExecutionJob(UUID submissionId) {
        List<ValidationJobSnapshot> rows = jdbcTemplate.query("""
                SELECT ej.id, ej.submission_id, ej.status, ej.worker_id,
                       ej.attempt_count, ej.max_attempts,
                       ej.created_at, ej.job_started_at, ej.locked_until, ej.updated_at,
                       NOW() AS db_now, ej.last_error_code
                FROM public.execution_jobs ej
                JOIN public.coding_submissions cs ON cs.id = ej.submission_id
                WHERE ej.submission_id = ?
                  AND cs.submission_kind = 'ADMIN_VALIDATION'
                ORDER BY ej.created_at DESC
                LIMIT 1
                """,
                (rs, i) -> new ValidationJobSnapshot(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "submission_id"),
                        rs.getString("status"),
                        rs.getString("worker_id"),
                        rs.getInt("attempt_count"),
                        rs.getInt("max_attempts"),
                        JdbcRowMappers.toInstant(rs, "created_at"),
                        JdbcRowMappers.toInstant(rs, "job_started_at"),
                        JdbcRowMappers.toInstant(rs, "locked_until"),
                        JdbcRowMappers.toInstant(rs, "updated_at"),
                        JdbcRowMappers.toInstant(rs, "db_now"),
                        rs.getString("last_error_code")),
                submissionId);
        return rows.stream().findFirst();
    }

    public int supersedeStaleInflightValidation(UUID problemId) {
        jdbcTemplate.update("""
                UPDATE public.execution_jobs
                SET status = CASE WHEN status = 'PENDING' THEN 'CANCELLED' ELSE status END,
                    cancel_requested = TRUE,
                    locked_until = CASE WHEN status = 'PENDING' THEN NULL ELSE locked_until END,
                    last_error_code = CASE WHEN status = 'PENDING' THEN 'SUPERSEDED_BY_RETRY' ELSE last_error_code END,
                    updated_at = NOW()
                WHERE submission_id IN (
                    SELECT id
                    FROM public.coding_submissions
                    WHERE problem_id = ?
                      AND submission_kind = 'ADMIN_VALIDATION'
                      AND offering_id IS NULL
                      AND status IN ('QUEUED', 'COMPILING', 'RUNNING')
                )
                  AND status IN ('PENDING', 'LEASED')
                """,
                problemId);
        return jdbcTemplate.update("""
                UPDATE public.coding_submissions
                SET status = 'CANCELLED',
                    completed_at = COALESCE(completed_at, NOW())
                WHERE problem_id = ?
                  AND submission_kind = 'ADMIN_VALIDATION'
                  AND offering_id IS NULL
                  AND status IN ('QUEUED', 'COMPILING', 'RUNNING')
                """,
                problemId);
    }

    public void updateCodingProblemValidationProgress(UUID problemId, String summary) {
        jdbcTemplate.update("""
                UPDATE public.coding_problems
                SET validation_status = 'QUEUED',
                    last_validation_summary = ?,
                    updated_at = NOW()
                WHERE id = ?
                """,
                truncate(summary, 1000), problemId);
    }

    public void updateCodingProblemValidationOutcome(
            UUID problemId,
            String validationStatus,
            String summary) {
        jdbcTemplate.update("""
                UPDATE public.coding_problems
                SET validation_status = ?,
                    last_validation_summary = ?,
                    last_validated_at = CASE WHEN ? IN ('VALID', 'INVALID') THEN NOW() ELSE last_validated_at END,
                    updated_at = NOW()
                WHERE id = ?
                """,
                validationStatus, truncate(summary, 1000), validationStatus, problemId);
    }

    public static boolean isWorkerUnavailableSummary(String validationStatus, String summary) {
        if (!"INVALID".equals(validationStatus) || summary == null) {
            return false;
        }
        return summary.contains("worker unavailable") || summary.contains("lease expired");
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private String toJson(List<String> items) {
        try {
            return objectMapper.writeValueAsString(items == null ? List.of() : items);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize JSON list", ex);
        }
    }

    private List<String> fromJsonList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(raw, STRING_LIST_TYPE);
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static String stripDifficultyPrefix(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceFirst("^\\[(EASY|MEDIUM|HARD)\\]\\s*", "").trim();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
