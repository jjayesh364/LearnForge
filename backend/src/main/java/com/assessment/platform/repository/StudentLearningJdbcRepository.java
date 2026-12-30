package com.assessment.platform.repository;

import com.assessment.platform.ai.CodingTextFormatter;
import com.assessment.platform.dto.StudentLearningDtos;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Pure Student-pool SQL repository. Every method strictly requires a {@link JdbcTemplate}
 * bound to {@code studentDataSource} inside an active {@code ActorDbContextExecutor}
 * transaction so {@code SESSION_USER = 'assessment_student'} and PostgreSQL RLS remain authoritative.
 */
@Repository
public class StudentLearningJdbcRepository {

    private static final TypeReference<List<UUID>> UUID_LIST_TYPE = new TypeReference<>() {};

    private static final String OFFERING_SUMMARY_SELECT = """
            SELECT co.id AS offering_id,
                   co.course_id,
                   c.code AS course_code,
                   c.title AS course_title,
                   co.title AS offering_title,
                   co.academic_term,
                   co.status AS offering_status,
                   co.current_offering_version_id AS offering_version_id,
                   cov.course_version_id,
                   cv.version_number,
                   cv.status AS course_version_status,
                   e.id AS enrollment_id,
                   e.status AS enrollment_status,
                   e.enrolled_at,
                   e.ended_at,
                   e.ended_reason,
                   (SELECT COUNT(*) FROM public.chapters ch WHERE ch.course_version_id = cov.course_version_id) AS total_chapters,
                   (SELECT COUNT(*)
                    FROM public.chapters ch
                    WHERE ch.course_version_id = cov.course_version_id
                      AND (
                          (ch.chapter_order = 1
                           AND e.status = 'ACTIVE'
                           AND co.status = 'ACTIVE'
                           AND cov.status = 'ACTIVE'
                           AND cv.status = 'PUBLISHED')
                          OR EXISTS (
                              SELECT 1 FROM public.student_chapter_unlocks scu
                              WHERE scu.enrollment_id = e.id
                                AND (scu.chapter_id = ch.id OR scu.chapter_lineage_id = ch.lineage_id)
                          )
                      )) AS unlocked_chapters,
                   (SELECT MIN(cd.due_at)
                    FROM public.chapter_deadlines cd
                    WHERE cd.offering_version_id = cov.id
                      AND cd.due_at >= NOW()) AS next_deadline_at,
                   (e.status = 'ACTIVE'
                    AND co.status = 'ACTIVE'
                    AND cov.status = 'ACTIVE'
                    AND cv.status = 'PUBLISHED') AS accessible_for_learning
            FROM public.course_offering_enrollments e
            JOIN public.course_offerings co ON co.id = e.offering_id
            JOIN public.course_offering_versions cov ON cov.id = co.current_offering_version_id
            LEFT JOIN public.courses c ON c.id = co.course_id
            LEFT JOIN public.course_versions cv ON cv.id = cov.course_version_id
            """;

    private final ObjectMapper objectMapper;

    public StudentLearningJdbcRepository(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public List<StudentLearningDtos.StudentOfferingSummaryResponse> listStudentOfferings(JdbcTemplate jdbc) {
        return jdbc.query(
                OFFERING_SUMMARY_SELECT
                        + " ORDER BY CASE WHEN e.status = 'ACTIVE' AND co.status = 'ACTIVE' THEN 0 ELSE 1 END, e.enrolled_at DESC",
                (rs, i) -> mapOfferingSummary(rs));
    }

    public Optional<StudentLearningDtos.StudentOfferingSummaryResponse> findStudentOffering(
            JdbcTemplate jdbc,
            UUID offeringId) {
        List<StudentLearningDtos.StudentOfferingSummaryResponse> rows = jdbc.query(
                OFFERING_SUMMARY_SELECT + " WHERE e.offering_id = ?",
                (rs, i) -> mapOfferingSummary(rs),
                offeringId);
        return rows.stream().findFirst();
    }

    public List<ChapterRow> listVisibleChapters(JdbcTemplate jdbc, UUID courseVersionId, UUID enrollmentId) {
        return jdbc.query("""
                SELECT c.id,
                       c.course_version_id,
                       c.lineage_id,
                       c.chapter_order,
                       c.title,
                       c.summary,
                       scu.unlocked_at,
                       scu.unlock_reason
                FROM public.v_student_chapters c
                LEFT JOIN public.student_chapter_unlocks scu
                  ON scu.enrollment_id = ?
                 AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id)
                WHERE c.course_version_id = ?
                ORDER BY c.chapter_order ASC
                """,
                (rs, i) -> new ChapterRow(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "course_version_id"),
                        JdbcRowMappers.getUuid(rs, "lineage_id"),
                        rs.getInt("chapter_order"),
                        rs.getString("title"),
                        rs.getString("summary"),
                        JdbcRowMappers.toInstant(rs, "unlocked_at"),
                        rs.getString("unlock_reason")),
                enrollmentId,
                courseVersionId);
    }

    public Optional<ChapterRow> findVisibleChapter(
            JdbcTemplate jdbc,
            UUID courseVersionId,
            UUID chapterId,
            UUID enrollmentId) {
        List<ChapterRow> rows = jdbc.query("""
                SELECT c.id,
                       c.course_version_id,
                       c.lineage_id,
                       c.chapter_order,
                       c.title,
                       c.summary,
                       scu.unlocked_at,
                       scu.unlock_reason
                FROM public.v_student_chapters c
                LEFT JOIN public.student_chapter_unlocks scu
                  ON scu.enrollment_id = ?
                 AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id)
                WHERE c.id = ?
                  AND c.course_version_id = ?
                """,
                (rs, i) -> new ChapterRow(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "course_version_id"),
                        JdbcRowMappers.getUuid(rs, "lineage_id"),
                        rs.getInt("chapter_order"),
                        rs.getString("title"),
                        rs.getString("summary"),
                        JdbcRowMappers.toInstant(rs, "unlocked_at"),
                        rs.getString("unlock_reason")),
                enrollmentId,
                chapterId,
                courseVersionId);
        return rows.stream().findFirst();
    }

    public Optional<UUID> findNextChapterIdToUnlock(
            JdbcTemplate jdbc,
            UUID courseVersionId,
            UUID enrollmentId,
            int currentChapterOrder) {
        List<UUID> rows = jdbc.query("""
                SELECT next_ch.id
                FROM public.v_student_chapters next_ch
                WHERE next_ch.course_version_id = ?
                  AND next_ch.chapter_order = ?
                  AND NOT EXISTS (
                      SELECT 1
                      FROM public.student_chapter_unlocks scu
                      WHERE scu.enrollment_id = ?
                        AND (scu.chapter_id = next_ch.id OR scu.chapter_lineage_id = next_ch.lineage_id)
                  )
                """,
                (rs, i) -> JdbcRowMappers.getUuid(rs, "id"),
                courseVersionId,
                currentChapterOrder + 1,
                enrollmentId);
        return rows.stream().findFirst();
    }

    public Map<UUID, StudentLearningDtos.StudentChapterDeadlineResponse> mapDeadlinesByChapter(
            JdbcTemplate jdbc,
            UUID offeringVersionId) {
        List<Map.Entry<UUID, StudentLearningDtos.StudentChapterDeadlineResponse>> rows = jdbc.query("""
                SELECT id, chapter_id, due_at, block_after_deadline
                FROM public.chapter_deadlines
                WHERE offering_version_id = ?
                """,
                (rs, i) -> Map.entry(
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        new StudentLearningDtos.StudentChapterDeadlineResponse(
                                JdbcRowMappers.getUuid(rs, "id"),
                                JdbcRowMappers.toInstant(rs, "due_at"),
                                rs.getBoolean("block_after_deadline"))),
                offeringVersionId);
        Map<UUID, StudentLearningDtos.StudentChapterDeadlineResponse> map = new LinkedHashMap<>();
        for (var entry : rows) {
            map.put(entry.getKey(), entry.getValue());
        }
        return map;
    }

    public Optional<StudentLearningDtos.StudentChapterDeadlineResponse> findDeadline(
            JdbcTemplate jdbc,
            UUID offeringVersionId,
            UUID chapterId) {
        List<StudentLearningDtos.StudentChapterDeadlineResponse> rows = jdbc.query("""
                SELECT id, due_at, block_after_deadline
                FROM public.chapter_deadlines
                WHERE offering_version_id = ?
                  AND chapter_id = ?
                """,
                (rs, i) -> new StudentLearningDtos.StudentChapterDeadlineResponse(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.toInstant(rs, "due_at"),
                        rs.getBoolean("block_after_deadline")),
                offeringVersionId,
                chapterId);
        return rows.stream().findFirst();
    }

    public List<AssessmentRow> listVisibleAssessmentsForCourseVersion(JdbcTemplate jdbc, UUID courseVersionId) {
        return jdbc.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title,
                       instructions_markdown, passing_score_percent, is_required, is_active, coding_problem_id
                FROM public.v_student_assessments
                WHERE course_version_id = ?
                ORDER BY assessment_type DESC, title ASC
                """,
                (rs, i) -> mapAssessmentRow(rs),
                courseVersionId);
    }

    public List<AssessmentRow> listVisibleAssessmentsForChapter(JdbcTemplate jdbc, UUID chapterId) {
        return jdbc.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title,
                       instructions_markdown, passing_score_percent, is_required, is_active, coding_problem_id
                FROM public.v_student_assessments
                WHERE chapter_id = ?
                ORDER BY assessment_type DESC, title ASC
                """,
                (rs, i) -> mapAssessmentRow(rs),
                chapterId);
    }

    public Optional<AssessmentRow> findVisibleAssessment(
            JdbcTemplate jdbc,
            UUID assessmentId,
            String assessmentType) {
        List<AssessmentRow> rows = jdbc.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title,
                       instructions_markdown, passing_score_percent, is_required, is_active, coding_problem_id
                FROM public.v_student_assessments
                WHERE id = ?
                  AND assessment_type = ?
                """,
                (rs, i) -> mapAssessmentRow(rs),
                assessmentId,
                assessmentType);
        return rows.stream().findFirst();
    }

    public List<StudentLearningDtos.StudentQuizAttemptSummaryResponse> listQuizAttemptsForOffering(
            JdbcTemplate jdbc,
            UUID offeringId) {
        return jdbc.query("""
                SELECT aa.id,
                       aa.assessment_id,
                       aa.offering_id,
                       aa.offering_version_id,
                       aa.enrollment_id,
                       aa.attempt_key,
                       aa.status,
                       aa.raw_score,
                       aa.max_score,
                       aa.score_percent,
                       aa.passed,
                       COALESCE(adj.new_score_percent, aa.score_percent) AS effective_score_percent,
                       COALESCE(adj.new_passed, aa.passed) AS effective_passed,
                       adj.adjusted_at,
                       adj.adjustment_reason,
                       aa.started_at,
                       aa.submitted_at
                FROM public.assessment_attempts aa
                LEFT JOIN LATERAL (
                    SELECT a2.new_score_percent, a2.new_passed, a2.adjusted_at, a2.adjustment_reason
                    FROM public.assessment_attempt_adjustments a2
                    WHERE a2.attempt_id = aa.id
                    ORDER BY a2.adjusted_at DESC
                    LIMIT 1
                ) adj ON TRUE
                WHERE aa.offering_id = ?
                ORDER BY aa.started_at DESC
                """,
                (rs, i) -> mapQuizAttemptSummary(rs),
                offeringId);
    }

    public List<StudentLearningDtos.StudentQuizAttemptSummaryResponse> listQuizAttemptsForAssessment(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID assessmentId) {
        return jdbc.query("""
                SELECT aa.id,
                       aa.assessment_id,
                       aa.offering_id,
                       aa.offering_version_id,
                       aa.enrollment_id,
                       aa.attempt_key,
                       aa.status,
                       aa.raw_score,
                       aa.max_score,
                       aa.score_percent,
                       aa.passed,
                       COALESCE(adj.new_score_percent, aa.score_percent) AS effective_score_percent,
                       COALESCE(adj.new_passed, aa.passed) AS effective_passed,
                       adj.adjusted_at,
                       adj.adjustment_reason,
                       aa.started_at,
                       aa.submitted_at
                FROM public.assessment_attempts aa
                LEFT JOIN LATERAL (
                    SELECT a2.new_score_percent, a2.new_passed, a2.adjusted_at, a2.adjustment_reason
                    FROM public.assessment_attempt_adjustments a2
                    WHERE a2.attempt_id = aa.id
                    ORDER BY a2.adjusted_at DESC
                    LIMIT 1
                ) adj ON TRUE
                WHERE aa.offering_id = ?
                  AND aa.assessment_id = ?
                ORDER BY aa.started_at DESC
                """,
                (rs, i) -> mapQuizAttemptSummary(rs),
                offeringId,
                assessmentId);
    }

    public Optional<AttemptDetailRow> findQuizAttemptDetail(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID assessmentId,
            UUID attemptId) {
        List<AttemptDetailRow> rows = jdbc.query("""
                SELECT aa.id,
                       aa.assessment_id,
                       aa.chapter_id,
                       aa.course_version_id,
                       aa.offering_id,
                       aa.offering_version_id,
                       aa.enrollment_id,
                       aa.attempt_key,
                       aa.status,
                       aa.raw_score,
                       aa.max_score,
                       aa.score_percent,
                       aa.passed,
                       COALESCE(adj.new_score_percent, aa.score_percent) AS effective_score_percent,
                       COALESCE(adj.new_passed, aa.passed) AS effective_passed,
                       aa.started_at,
                       aa.submitted_at
                FROM public.assessment_attempts aa
                LEFT JOIN LATERAL (
                    SELECT a2.new_score_percent, a2.new_passed
                    FROM public.assessment_attempt_adjustments a2
                    WHERE a2.attempt_id = aa.id
                    ORDER BY a2.adjusted_at DESC
                    LIMIT 1
                ) adj ON TRUE
                WHERE aa.id = ?
                  AND aa.offering_id = ?
                  AND aa.assessment_id = ?
                """,
                (rs, i) -> new AttemptDetailRow(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "assessment_id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        JdbcRowMappers.getUuid(rs, "course_version_id"),
                        JdbcRowMappers.getUuid(rs, "offering_id"),
                        JdbcRowMappers.getUuid(rs, "offering_version_id"),
                        JdbcRowMappers.getUuid(rs, "enrollment_id"),
                        JdbcRowMappers.getUuid(rs, "attempt_key"),
                        rs.getString("status"),
                        rs.getBigDecimal("raw_score"),
                        rs.getBigDecimal("max_score"),
                        rs.getInt("score_percent"),
                        rs.getBoolean("passed"),
                        rs.getInt("effective_score_percent"),
                        rs.getBoolean("effective_passed"),
                        JdbcRowMappers.toInstant(rs, "started_at"),
                        JdbcRowMappers.toInstant(rs, "submitted_at")),
                attemptId,
                offeringId,
                assessmentId);
        return rows.stream().findFirst();
    }

    public List<StudentLearningDtos.StudentAttemptAdjustmentResponse> listAttemptAdjustments(
            JdbcTemplate jdbc,
            UUID attemptId) {
        return jdbc.query("""
                SELECT id, previous_score_percent, new_score_percent, previous_passed, new_passed,
                       adjustment_reason, adjusted_at
                FROM public.assessment_attempt_adjustments
                WHERE attempt_id = ?
                ORDER BY adjusted_at DESC
                """,
                (rs, i) -> new StudentLearningDtos.StudentAttemptAdjustmentResponse(
                        JdbcRowMappers.getUuid(rs, "id"),
                        rs.getInt("previous_score_percent"),
                        rs.getInt("new_score_percent"),
                        rs.getBoolean("previous_passed"),
                        rs.getBoolean("new_passed"),
                        rs.getString("adjustment_reason"),
                        JdbcRowMappers.toInstant(rs, "adjusted_at")),
                attemptId);
    }

    public List<StudentLearningDtos.StudentAttemptAnswerResultResponse> listAttemptAnswerResults(
            JdbcTemplate jdbc,
            UUID attemptId) {
        return jdbc.query("""
                SELECT id, attempt_id, question_id, selected_option_ids::text AS selected_option_ids_json,
                       question_points, earned_points, is_fully_correct, answered_at
                FROM public.v_student_attempt_answer_results
                WHERE attempt_id = ?
                ORDER BY answered_at ASC
                """,
                (rs, i) -> new StudentLearningDtos.StudentAttemptAnswerResultResponse(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "attempt_id"),
                        JdbcRowMappers.getUuid(rs, "question_id"),
                        parseUuidList(rs.getString("selected_option_ids_json")),
                        rs.getBigDecimal("question_points"),
                        rs.getBigDecimal("earned_points"),
                        rs.getBoolean("is_fully_correct"),
                        JdbcRowMappers.toInstant(rs, "answered_at")),
                attemptId);
    }

    public List<StudentLearningDtos.StudentLessonResponse> listLessonsWithMaterials(
            JdbcTemplate jdbc,
            UUID chapterId) {
        List<StudentLearningDtos.StudentLessonResponse> lessons = jdbc.query("""
                SELECT id, chapter_id, lesson_order, title, content_markdown
                FROM public.v_student_lessons
                WHERE chapter_id = ?
                ORDER BY lesson_order ASC
                """,
                (rs, i) -> new StudentLearningDtos.StudentLessonResponse(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        rs.getInt("lesson_order"),
                        rs.getString("title"),
                        rs.getString("content_markdown"),
                        List.of()),
                chapterId);

        if (lessons.isEmpty()) {
            return List.of();
        }
        List<UUID> lessonIds = lessons.stream().map(StudentLearningDtos.StudentLessonResponse::id).toList();
        Map<UUID, List<StudentLearningDtos.StudentMaterialResponse>> materialsByLesson = new LinkedHashMap<>();
        jdbc.query(
                con -> {
                    var ps = con.prepareStatement("""
                            SELECT id, lesson_id, material_order, material_type, title, content_url, content_text
                            FROM public.v_student_materials
                            WHERE lesson_id = ANY (?)
                            ORDER BY material_order ASC
                            """);
                    Array arr = con.createArrayOf("uuid", lessonIds.toArray());
                    ps.setArray(1, arr);
                    return ps;
                },
                rs -> {
                    UUID lessonId = JdbcRowMappers.getUuid(rs, "lesson_id");
                    materialsByLesson.computeIfAbsent(lessonId, k -> new ArrayList<>())
                            .add(new StudentLearningDtos.StudentMaterialResponse(
                                    JdbcRowMappers.getUuid(rs, "id"),
                                    lessonId,
                                    rs.getInt("material_order"),
                                    rs.getString("material_type"),
                                    rs.getString("title"),
                                    rs.getString("content_url"),
                                    rs.getString("content_text")));
                });

        return lessons.stream()
                .map(l -> new StudentLearningDtos.StudentLessonResponse(
                        l.id(),
                        l.chapterId(),
                        l.lessonOrder(),
                        l.title(),
                        l.contentMarkdown(),
                        List.copyOf(materialsByLesson.getOrDefault(l.id(), List.of()))))
                .toList();
    }

    public List<StudentLearningDtos.StudentQuizQuestionResponse> listQuizQuestionsWithRedactedOptions(
            JdbcTemplate jdbc,
            UUID assessmentId) {
        List<StudentLearningDtos.StudentQuizQuestionResponse> questions = jdbc.query("""
                SELECT id, assessment_id, question_order, question_type, prompt_markdown, points
                FROM public.assessment_questions
                WHERE assessment_id = ?
                  AND is_active = TRUE
                ORDER BY question_order ASC
                """,
                (rs, i) -> new StudentLearningDtos.StudentQuizQuestionResponse(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "assessment_id"),
                        rs.getInt("question_order"),
                        rs.getString("question_type"),
                        rs.getString("prompt_markdown"),
                        rs.getBigDecimal("points"),
                        List.of()),
                assessmentId);

        if (questions.isEmpty()) {
            return List.of();
        }
        List<UUID> qIds = questions.stream().map(StudentLearningDtos.StudentQuizQuestionResponse::id).toList();
        Map<UUID, List<StudentLearningDtos.StudentQuizOptionResponse>> optsByQuestion = new LinkedHashMap<>();
        jdbc.query(
                con -> {
                    var ps = con.prepareStatement("""
                            SELECT id, question_id, option_order, option_text
                            FROM public.v_student_quiz_options
                            WHERE question_id = ANY (?)
                            ORDER BY option_order ASC
                            """);
                    Array arr = con.createArrayOf("uuid", qIds.toArray());
                    ps.setArray(1, arr);
                    return ps;
                },
                rs -> {
                    UUID qId = JdbcRowMappers.getUuid(rs, "question_id");
                    optsByQuestion.computeIfAbsent(qId, k -> new ArrayList<>())
                            .add(new StudentLearningDtos.StudentQuizOptionResponse(
                                    JdbcRowMappers.getUuid(rs, "id"),
                                    qId,
                                    rs.getInt("option_order"),
                                    rs.getString("option_text")));
                });

        return questions.stream()
                .map(q -> new StudentLearningDtos.StudentQuizQuestionResponse(
                        q.id(),
                        q.assessmentId(),
                        q.questionOrder(),
                        q.questionType(),
                        q.promptMarkdown(),
                        q.points(),
                        List.copyOf(optsByQuestion.getOrDefault(q.id(), List.of()))))
                .toList();
    }

    public Optional<StudentLearningDtos.StudentCodingProblemResponse> findCodingProblemWithPublicTestCases(
            JdbcTemplate jdbc,
            UUID problemId) {
        List<StudentLearningDtos.StudentCodingProblemResponse> problems = jdbc.query("""
                SELECT id, chapter_id, title, prompt_markdown, starter_code,
                       passing_score_percent, time_limit_ms, memory_limit_mb
                FROM public.coding_problems
                WHERE id = ?
                """,
                (rs, i) -> new StudentLearningDtos.StudentCodingProblemResponse(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "chapter_id"),
                        rs.getString("title"),
                        CodingTextFormatter.formatProse(rs.getString("prompt_markdown")),
                        rs.getString("starter_code"),
                        rs.getInt("passing_score_percent"),
                        rs.getInt("time_limit_ms"),
                        rs.getInt("memory_limit_mb"),
                        List.of()),
                problemId);
        if (problems.isEmpty()) {
            return Optional.empty();
        }
        StudentLearningDtos.StudentCodingProblemResponse base = problems.get(0);
        List<StudentLearningDtos.StudentPublicTestCaseResponse> testCases = jdbc.query("""
                SELECT id, problem_id, case_order, input_data, expected_output, weight
                FROM public.v_student_public_coding_test_cases
                WHERE problem_id = ?
                ORDER BY case_order ASC
                """,
                (rs, i) -> new StudentLearningDtos.StudentPublicTestCaseResponse(
                        JdbcRowMappers.getUuid(rs, "id"),
                        JdbcRowMappers.getUuid(rs, "problem_id"),
                        rs.getInt("case_order"),
                        rs.getString("input_data"),
                        rs.getString("expected_output"),
                        rs.getInt("weight")),
                problemId);

        return Optional.of(new StudentLearningDtos.StudentCodingProblemResponse(
                base.id(),
                base.chapterId(),
                base.title(),
                base.promptMarkdown(),
                base.starterCode(),
                base.passingScorePercent(),
                base.timeLimitMs(),
                base.memoryLimitMb(),
                testCases));
    }

    public List<StudentLearningDtos.StudentCodingSubmissionSummaryResponse> listCodingSubmissionsForOffering(
            JdbcTemplate jdbc,
            UUID offeringId) {
        return jdbc.query("""
                SELECT id, assessment_id, problem_id, offering_id, offering_version_id, enrollment_id,
                       file_name, status, score_percent, passed, compiler_output,
                       submitted_at, started_at, completed_at, source_code
                FROM public.v_student_coding_submission_summaries
                WHERE offering_id = ?
                ORDER BY submitted_at DESC
                """,
                (rs, i) -> mapCodingSubmissionSummary(rs),
                offeringId);
    }

    public List<StudentLearningDtos.StudentCodingSubmissionSummaryResponse> listCodingSubmissionsForAssessment(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID assessmentId) {
        return jdbc.query("""
                SELECT id, assessment_id, problem_id, offering_id, offering_version_id, enrollment_id,
                       file_name, status, score_percent, passed, compiler_output,
                       submitted_at, started_at, completed_at, source_code
                FROM public.v_student_coding_submission_summaries
                WHERE offering_id = ?
                  AND assessment_id = ?
                ORDER BY submitted_at DESC
                """,
                (rs, i) -> mapCodingSubmissionSummary(rs),
                offeringId,
                assessmentId);
    }

    public Optional<StudentLearningDtos.StudentCodingSubmissionSummaryResponse> findCodingSubmissionSummary(
            JdbcTemplate jdbc,
            UUID submissionId) {
        List<StudentLearningDtos.StudentCodingSubmissionSummaryResponse> rows = jdbc.query("""
                SELECT id, assessment_id, problem_id, offering_id, offering_version_id, enrollment_id,
                       file_name, status, score_percent, passed, compiler_output,
                       submitted_at, started_at, completed_at, source_code
                FROM public.v_student_coding_submission_summaries
                WHERE id = ?
                """,
                (rs, i) -> mapCodingSubmissionSummary(rs),
                submissionId);
        return rows.stream().findFirst();
    }

    public Map<UUID, List<StudentLearningDtos.StudentPublicTestCaseResultResponse>> mapPublicTestCaseResultsBySubmission(
            JdbcTemplate jdbc,
            List<UUID> submissionIds) {
        if (submissionIds == null || submissionIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<UUID, List<StudentLearningDtos.StudentPublicTestCaseResultResponse>> grouped = new LinkedHashMap<>();
        jdbc.query(
                con -> {
                    var ps = con.prepareStatement("""
                            SELECT id, submission_id, test_case_id, case_order, outcome, passed,
                                   execution_time_ms, actual_output_excerpt, error_excerpt
                            FROM public.v_student_public_coding_test_case_results
                            WHERE submission_id = ANY (?)
                            ORDER BY case_order ASC
                            """);
                    Array arr = con.createArrayOf("uuid", submissionIds.toArray());
                    ps.setArray(1, arr);
                    return ps;
                },
                rs -> {
                    UUID subId = JdbcRowMappers.getUuid(rs, "submission_id");
                    Integer execMs = (Integer) rs.getObject("execution_time_ms");
                    grouped.computeIfAbsent(subId, k -> new ArrayList<>())
                            .add(new StudentLearningDtos.StudentPublicTestCaseResultResponse(
                                    JdbcRowMappers.getUuid(rs, "id"),
                                    subId,
                                    JdbcRowMappers.getUuid(rs, "test_case_id"),
                                    rs.getInt("case_order"),
                                    rs.getString("outcome"),
                                    rs.getBoolean("passed"),
                                    execMs,
                                    rs.getString("actual_output_excerpt"),
                                    rs.getString("error_excerpt")));
                });
        return grouped;
    }

    public UUID submitQuizAttempt(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID assessmentId,
            UUID attemptKey,
            String answersJson) {
        return jdbc.queryForObject(
                "SELECT security_internal.fn_submit_quiz_attempt(?, ?, ?, ?::jsonb)",
                UUID.class,
                offeringId,
                assessmentId,
                attemptKey,
                answersJson);
    }

    public UUID enqueueCodingSubmission(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID assessmentId,
            String fileName,
            String sourceCode,
            UUID idempotencyKey) {
        return jdbc.queryForObject(
                "SELECT security_internal.fn_enqueue_coding_submission(?, ?, ?, ?, ?)",
                UUID.class,
                offeringId,
                assessmentId,
                fileName,
                sourceCode,
                idempotencyKey);
    }

    public boolean cancelCodingSubmission(JdbcTemplate jdbc, UUID submissionId) {
        Boolean res = jdbc.queryForObject(
                "SELECT security_internal.fn_cancel_student_submission(?)",
                Boolean.class,
                submissionId);
        return Boolean.TRUE.equals(res);
    }

    public StudentLearningDtos.StudentChapterUnlockResponse evaluateChapterUnlock(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID targetChapterId) {
        String rawJson = jdbc.queryForObject(
                "SELECT security_internal.fn_evaluate_chapter_unlock(?, ?)::text",
                String.class,
                offeringId,
                targetChapterId);
        try {
            JsonNode node = objectMapper.readTree(rawJson);
            boolean unlocked = node.path("unlocked").asBoolean(false);
            JsonNode tsNode = node.get("unlocked_at");
            Instant unlockedAt = (tsNode != null && !tsNode.isNull() && !tsNode.asText().isBlank())
                    ? Instant.parse(tsNode.asText())
                    : null;
            String reasonCode = node.path("reason_code").asText("UNKNOWN");
            return new StudentLearningDtos.StudentChapterUnlockResponse(
                    offeringId, targetChapterId, unlocked, unlockedAt, reasonCode);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to parse chapter unlock evaluation JSON response", e);
        }
    }

    public Optional<Integer> findChapterOrder(JdbcTemplate jdbc, UUID chapterId) {
        List<Integer> rows = jdbc.query(
                "SELECT chapter_order FROM public.v_student_chapters WHERE id = ?",
                (rs, i) -> rs.getInt("chapter_order"),
                chapterId);
        return rows.stream().findFirst();
    }

    public boolean isChapterUnlockedForStudent(
            StudentLearningDtos.StudentOfferingSummaryResponse offering,
            ChapterRow chapter) {
        if (chapter.unlockedAt() != null) {
            return true;
        }
        return offering.accessibleForLearning() && chapter.chapterOrder() == 1;
    }

    private List<UUID> parseUuidList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, UUID_LIST_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to parse selected_option_ids JSONB", e);
        }
    }

    private static StudentLearningDtos.StudentOfferingSummaryResponse mapOfferingSummary(ResultSet rs) throws SQLException {
        return new StudentLearningDtos.StudentOfferingSummaryResponse(
                JdbcRowMappers.getUuid(rs, "offering_id"),
                JdbcRowMappers.getUuid(rs, "course_id"),
                rs.getString("course_code"),
                rs.getString("course_title"),
                rs.getString("offering_title"),
                rs.getString("academic_term"),
                rs.getString("offering_status"),
                JdbcRowMappers.getUuid(rs, "offering_version_id"),
                JdbcRowMappers.getUuid(rs, "course_version_id"),
                (Integer) rs.getObject("version_number"),
                rs.getString("course_version_status"),
                JdbcRowMappers.getUuid(rs, "enrollment_id"),
                rs.getString("enrollment_status"),
                JdbcRowMappers.toInstant(rs, "enrolled_at"),
                JdbcRowMappers.toInstant(rs, "ended_at"),
                rs.getString("ended_reason"),
                rs.getInt("total_chapters"),
                rs.getInt("unlocked_chapters"),
                JdbcRowMappers.toInstant(rs, "next_deadline_at"),
                rs.getBoolean("accessible_for_learning"));
    }

    private static AssessmentRow mapAssessmentRow(ResultSet rs) throws SQLException {
        return new AssessmentRow(
                JdbcRowMappers.getUuid(rs, "id"),
                JdbcRowMappers.getUuid(rs, "course_version_id"),
                JdbcRowMappers.getUuid(rs, "chapter_id"),
                rs.getString("assessment_type"),
                rs.getString("title"),
                rs.getString("instructions_markdown"),
                rs.getInt("passing_score_percent"),
                rs.getBoolean("is_required"),
                rs.getBoolean("is_active"),
                JdbcRowMappers.getUuid(rs, "coding_problem_id"));
    }

    private static StudentLearningDtos.StudentQuizAttemptSummaryResponse mapQuizAttemptSummary(ResultSet rs)
            throws SQLException {
        return new StudentLearningDtos.StudentQuizAttemptSummaryResponse(
                JdbcRowMappers.getUuid(rs, "id"),
                JdbcRowMappers.getUuid(rs, "assessment_id"),
                JdbcRowMappers.getUuid(rs, "offering_id"),
                JdbcRowMappers.getUuid(rs, "offering_version_id"),
                JdbcRowMappers.getUuid(rs, "enrollment_id"),
                JdbcRowMappers.getUuid(rs, "attempt_key"),
                rs.getString("status"),
                rs.getBigDecimal("raw_score"),
                rs.getBigDecimal("max_score"),
                rs.getInt("score_percent"),
                rs.getBoolean("passed"),
                rs.getInt("effective_score_percent"),
                rs.getBoolean("effective_passed"),
                JdbcRowMappers.toInstant(rs, "adjusted_at"),
                rs.getString("adjustment_reason"),
                JdbcRowMappers.toInstant(rs, "started_at"),
                JdbcRowMappers.toInstant(rs, "submitted_at"));
    }

    private static StudentLearningDtos.StudentCodingSubmissionSummaryResponse mapCodingSubmissionSummary(ResultSet rs)
            throws SQLException {
        return new StudentLearningDtos.StudentCodingSubmissionSummaryResponse(
                JdbcRowMappers.getUuid(rs, "id"),
                JdbcRowMappers.getUuid(rs, "assessment_id"),
                JdbcRowMappers.getUuid(rs, "problem_id"),
                JdbcRowMappers.getUuid(rs, "offering_id"),
                JdbcRowMappers.getUuid(rs, "offering_version_id"),
                JdbcRowMappers.getUuid(rs, "enrollment_id"),
                rs.getString("file_name"),
                rs.getString("status"),
                rs.getInt("score_percent"),
                rs.getBoolean("passed"),
                rs.getString("compiler_output"),
                JdbcRowMappers.toInstant(rs, "submitted_at"),
                JdbcRowMappers.toInstant(rs, "started_at"),
                JdbcRowMappers.toInstant(rs, "completed_at"),
                rs.getString("source_code"));
    }

    public List<CodingTestCaseSpec> listAllCodingTestCasesForProblem(JdbcTemplate jdbc, UUID problemId) {
        return jdbc.query(
                """
                SELECT id, case_order, is_public, input_data, expected_output, weight
                FROM public.coding_test_cases
                WHERE problem_id = ?
                ORDER BY case_order ASC
                """,
                (rs, i) -> new CodingTestCaseSpec(
                        JdbcRowMappers.getUuid(rs, "id"),
                        rs.getInt("case_order"),
                        rs.getBoolean("is_public"),
                        rs.getString("input_data"),
                        rs.getString("expected_output"),
                        rs.getInt("weight")),
                problemId);
    }

    public boolean persistOnlineCompilerSubmissionResult(
            JdbcTemplate jdbc,
            UUID submissionId,
            String status,
            String compilerOutput,
            int passedCount,
            int totalCount,
            int earnedWeight,
            int totalWeight,
            int scorePercent,
            boolean passed,
            Instant startedAt,
            Instant completedAt,
            List<CodingTestCaseResultInsert> results,
            String jobStatus,
            String lastErrorCode) {
        List<Map<String, Object>> payloadItems = new ArrayList<>(results != null ? results.size() : 0);
        if (results != null) {
            for (CodingTestCaseResultInsert r : results) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("testCaseId", r.testCaseId() != null ? r.testCaseId().toString() : null);
                item.put("outcome", r.outcome());
                item.put("passed", r.passed());
                item.put("executionTimeMs", r.executionTimeMs());
                item.put("exitCode", r.exitCode());
                // Never include actual_output_excerpt or error_excerpt for hidden test cases.
                item.put("actualOutputExcerpt", r.isPublic() ? r.actualOutputExcerpt() : null);
                item.put("errorExcerpt", r.isPublic() ? r.errorExcerpt() : null);
                payloadItems.add(item);
            }
        }
        String resultsJson;
        try {
            resultsJson = objectMapper.writeValueAsString(payloadItems);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize coding test case results JSONB", e);
        }

        Boolean recorded = jdbc.queryForObject(
                "SELECT security_internal.fn_record_onlinecompiler_submission_result(?, ?, ?, ?::timestamptz, ?::timestamptz, ?::jsonb, ?, ?)",
                Boolean.class,
                submissionId,
                status,
                compilerOutput,
                startedAt != null ? startedAt.toString() : null,
                completedAt != null ? completedAt.toString() : null,
                resultsJson,
                jobStatus,
                lastErrorCode);
        return Boolean.TRUE.equals(recorded);
    }

    public record CodingTestCaseSpec(
            UUID id,
            int caseOrder,
            boolean isPublic,
            String inputData,
            String expectedOutput,
            int weight) {
    }

    public record CodingTestCaseResultInsert(
            UUID testCaseId,
            int caseOrder,
            boolean isPublic,
            int weight,
            String outcome,
            boolean passed,
            Integer executionTimeMs,
            Integer exitCode,
            String actualOutputExcerpt,
            String errorExcerpt) {
    }

    public record ChapterRow(
            UUID id,
            UUID courseVersionId,
            UUID lineageId,
            int chapterOrder,
            String title,
            String summary,
            Instant unlockedAt,
            String unlockReason) {
    }

    public record AssessmentRow(
            UUID id,
            UUID courseVersionId,
            UUID chapterId,
            String assessmentType,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            boolean required,
            boolean active,
            UUID codingProblemId) {
    }

    public record AttemptDetailRow(
            UUID id,
            UUID assessmentId,
            UUID chapterId,
            UUID courseVersionId,
            UUID offeringId,
            UUID offeringVersionId,
            UUID enrollmentId,
            UUID attemptKey,
            String status,
            java.math.BigDecimal rawScore,
            java.math.BigDecimal maxScore,
            int scorePercent,
            boolean passed,
            int effectiveScorePercent,
            boolean effectivePassed,
            Instant startedAt,
            Instant submittedAt) {
    }
}
