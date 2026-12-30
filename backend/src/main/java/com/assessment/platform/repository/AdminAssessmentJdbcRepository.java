package com.assessment.platform.repository;

import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.exception.ResourceConflictException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AdminAssessmentJdbcRepository {

    private final JdbcTemplate jdbcTemplate;

    public AdminAssessmentJdbcRepository(@Qualifier("jdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<CourseStudioDtos.AssessmentResponse> listAssessmentsByChapter(UUID chapterId) {
        List<CourseStudioDtos.AssessmentResponse> shallow = jdbcTemplate.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title,
                       instructions_markdown, passing_score_percent, is_required,
                       is_active, coding_problem_id, created_at, updated_at
                FROM public.assessments
                WHERE chapter_id = ?
                ORDER BY created_at ASC, title ASC
                """,
                (rs, i) -> JdbcRowMappers.mapAssessment(rs, null, List.of()),
                chapterId);
        return shallow.stream().map(this::hydrateAssessment).toList();
    }

    public Optional<CourseStudioDtos.AssessmentResponse> findAssessmentById(UUID assessmentId) {
        List<CourseStudioDtos.AssessmentResponse> rows = jdbcTemplate.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title,
                       instructions_markdown, passing_score_percent, is_required,
                       is_active, coding_problem_id, created_at, updated_at
                FROM public.assessments
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapAssessment(rs, null, List.of()),
                assessmentId);
        return rows.stream().findFirst().map(this::hydrateAssessment);
    }

    private CourseStudioDtos.AssessmentResponse hydrateAssessment(CourseStudioDtos.AssessmentResponse base) {
        CourseStudioDtos.CodingProblemResponse problem = base.codingProblemId() == null
                ? null
                : findCodingProblemById(base.codingProblemId()).orElse(null);
        List<CourseStudioDtos.QuestionResponse> questions = "QUIZ".equals(base.assessmentType())
                ? listQuestionsByAssessment(base.id())
                : List.of();
        return new CourseStudioDtos.AssessmentResponse(
                base.id(),
                base.courseVersionId(),
                base.chapterId(),
                base.assessmentType(),
                base.title(),
                base.instructionsMarkdown(),
                base.passingScorePercent(),
                base.isRequired(),
                base.isActive(),
                base.codingProblemId(),
                problem,
                questions,
                base.createdAt(),
                base.updatedAt());
    }

    public CourseStudioDtos.AssessmentResponse insertAssessment(
            UUID assessmentId,
            UUID courseVersionId,
            UUID chapterId,
            String assessmentType,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            boolean isRequired,
            boolean isActive,
            UUID codingProblemId) {
        jdbcTemplate.update("""
                INSERT INTO public.assessments (
                    id, course_version_id, chapter_id, assessment_type, title,
                    instructions_markdown, passing_score_percent, is_required,
                    is_active, coding_problem_id, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                assessmentId, courseVersionId, chapterId, assessmentType, title,
                instructionsMarkdown, passingScorePercent, isRequired, isActive, codingProblemId);
        return findAssessmentById(assessmentId).orElseThrow();
    }

    public CourseStudioDtos.AssessmentResponse updateAssessment(
            UUID assessmentId,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            boolean isRequired,
            boolean isActive) {
        jdbcTemplate.update("""
                UPDATE public.assessments
                SET title = ?, instructions_markdown = ?, passing_score_percent = ?,
                    is_required = ?, is_active = ?, updated_at = NOW()
                WHERE id = ?
                """,
                title, instructionsMarkdown, passingScorePercent, isRequired, isActive, assessmentId);
        return findAssessmentById(assessmentId).orElseThrow();
    }

    public int deleteAssessment(UUID assessmentId) {
        return jdbcTemplate.update("DELETE FROM public.assessments WHERE id = ?", assessmentId);
    }

    public Optional<CourseStudioDtos.CodingProblemResponse> findCodingProblemById(UUID problemId) {
        List<CourseStudioDtos.CodingProblemResponse> rows = jdbcTemplate.query("""
                SELECT id, chapter_id, title, prompt_markdown, starter_code,
                       passing_score_percent, time_limit_ms, memory_limit_mb,
                       created_by_user_id, created_at, updated_at
                FROM public.coding_problems
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapCodingProblem(rs, listTestCasesByProblem(problemId)),
                problemId);
        return rows.stream().findFirst();
    }

    public CourseStudioDtos.CodingProblemResponse insertCodingProblem(
            UUID problemId,
            UUID chapterId,
            String title,
            String promptMarkdown,
            String starterCode,
            int passingScorePercent,
            int timeLimitMs,
            int memoryLimitMb,
            UUID createdByUserId) {
        jdbcTemplate.update("""
                INSERT INTO public.coding_problems (
                    id, chapter_id, title, prompt_markdown, starter_code,
                    passing_score_percent, time_limit_ms, memory_limit_mb,
                    created_by_user_id, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                problemId, chapterId, title, promptMarkdown, starterCode,
                passingScorePercent, timeLimitMs, memoryLimitMb, createdByUserId);
        return findCodingProblemById(problemId).orElseThrow();
    }

    public CourseStudioDtos.CodingProblemResponse updateCodingProblem(
            UUID problemId,
            String title,
            String promptMarkdown,
            String starterCode,
            int passingScorePercent,
            int timeLimitMs,
            int memoryLimitMb) {
        jdbcTemplate.update("""
                UPDATE public.coding_problems
                SET title = ?, prompt_markdown = ?, starter_code = ?,
                    passing_score_percent = ?, time_limit_ms = ?, memory_limit_mb = ?,
                    validation_status = CASE WHEN validation_status = 'NOT_REQUIRED' THEN 'NOT_REQUIRED' ELSE 'UNVALIDATED' END,
                    validation_stage = NULL,
                    content_revision = content_revision + 1,
                    updated_at = NOW()
                WHERE id = ?
                """,
                title, promptMarkdown, starterCode, passingScorePercent, timeLimitMs, memoryLimitMb, problemId);
        return findCodingProblemById(problemId).orElseThrow();
    }

    public int deleteCodingProblem(UUID problemId) {
        return jdbcTemplate.update("DELETE FROM public.coding_problems WHERE id = ?", problemId);
    }

    public List<CourseStudioDtos.CodingTestCaseResponse> listTestCasesByProblem(UUID problemId) {
        return jdbcTemplate.query("""
                SELECT id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at
                FROM public.coding_test_cases
                WHERE problem_id = ?
                ORDER BY case_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapCodingTestCase(rs),
                problemId);
    }

    public Optional<CourseStudioDtos.CodingTestCaseResponse> findTestCaseById(UUID testCaseId) {
        List<CourseStudioDtos.CodingTestCaseResponse> rows = jdbcTemplate.query("""
                SELECT id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at
                FROM public.coding_test_cases
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapCodingTestCase(rs),
                testCaseId);
        return rows.stream().findFirst();
    }

    public int nextTestCaseOrder(UUID problemId) {
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(case_order), 0) + 1 FROM public.coding_test_cases WHERE problem_id = ?",
                Integer.class,
                problemId);
        return next == null ? 1 : next;
    }

    public CourseStudioDtos.CodingTestCaseResponse insertTestCase(
            UUID testCaseId,
            UUID problemId,
            int caseOrder,
            boolean isPublic,
            String inputData,
            String expectedOutput,
            int weight) {
        jdbcTemplate.update("""
                INSERT INTO public.coding_test_cases (
                    id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                testCaseId, problemId, caseOrder, isPublic, inputData, expectedOutput, weight);
        jdbcTemplate.update("""
                UPDATE public.coding_problems
                SET validation_status = CASE WHEN validation_status = 'NOT_REQUIRED' THEN 'NOT_REQUIRED' ELSE 'UNVALIDATED' END,
                    validation_stage = NULL,
                    content_revision = content_revision + 1,
                    updated_at = NOW()
                WHERE id = ?
                """, problemId);
        return findTestCaseById(testCaseId).orElseThrow();
    }

    public CourseStudioDtos.CodingTestCaseResponse updateTestCase(
            UUID testCaseId,
            boolean isPublic,
            String inputData,
            String expectedOutput,
            int weight) {
        jdbcTemplate.update("""
                UPDATE public.coding_test_cases
                SET is_public = ?, input_data = ?, expected_output = ?, weight = ?
                WHERE id = ?
                """,
                isPublic, inputData, expectedOutput, weight, testCaseId);
        jdbcTemplate.update("""
                UPDATE public.coding_problems
                SET validation_status = CASE WHEN validation_status = 'NOT_REQUIRED' THEN 'NOT_REQUIRED' ELSE 'UNVALIDATED' END,
                    validation_stage = NULL,
                    content_revision = content_revision + 1,
                    updated_at = NOW()
                WHERE id = (SELECT problem_id FROM public.coding_test_cases WHERE id = ?)
                """, testCaseId);
        return findTestCaseById(testCaseId).orElseThrow();
    }

    public int deleteTestCase(UUID testCaseId) {
        jdbcTemplate.update("""
                UPDATE public.coding_problems
                SET validation_status = CASE WHEN validation_status = 'NOT_REQUIRED' THEN 'NOT_REQUIRED' ELSE 'UNVALIDATED' END,
                    validation_stage = NULL,
                    content_revision = content_revision + 1,
                    updated_at = NOW()
                WHERE id = (SELECT problem_id FROM public.coding_test_cases WHERE id = ?)
                """, testCaseId);
        return jdbcTemplate.update("DELETE FROM public.coding_test_cases WHERE id = ?", testCaseId);
    }

    public List<CourseStudioDtos.QuestionResponse> listQuestionsByAssessment(UUID assessmentId) {
        List<CourseStudioDtos.QuestionResponse> questions = jdbcTemplate.query("""
                SELECT id, assessment_id, question_order, question_type, prompt_markdown,
                       points, explanation_markdown, is_active, created_at, updated_at
                FROM public.assessment_questions
                WHERE assessment_id = ?
                ORDER BY question_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapQuestion(rs, List.of()),
                assessmentId);
        return questions.stream()
                .map(q -> new CourseStudioDtos.QuestionResponse(
                        q.id(), q.assessmentId(), q.questionOrder(), q.questionType(),
                        q.promptMarkdown(), q.points(), q.explanationMarkdown(), q.isActive(),
                        q.createdAt(), q.updatedAt(), listOptionsByQuestion(q.id())))
                .toList();
    }

    public Optional<CourseStudioDtos.QuestionResponse> findQuestionById(UUID questionId) {
        List<CourseStudioDtos.QuestionResponse> rows = jdbcTemplate.query("""
                SELECT id, assessment_id, question_order, question_type, prompt_markdown,
                       points, explanation_markdown, is_active, created_at, updated_at
                FROM public.assessment_questions
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapQuestion(rs, listOptionsByQuestion(questionId)),
                questionId);
        return rows.stream().findFirst();
    }

    public int nextQuestionOrder(UUID assessmentId) {
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(question_order), 0) + 1 FROM public.assessment_questions WHERE assessment_id = ?",
                Integer.class,
                assessmentId);
        return next == null ? 1 : next;
    }

    public CourseStudioDtos.QuestionResponse insertQuestion(
            UUID questionId,
            UUID assessmentId,
            int questionOrder,
            String questionType,
            String promptMarkdown,
            BigDecimal points,
            String explanationMarkdown,
            boolean isActive) {
        jdbcTemplate.update("""
                INSERT INTO public.assessment_questions (
                    id, assessment_id, question_order, question_type, prompt_markdown,
                    points, explanation_markdown, is_active, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                questionId, assessmentId, questionOrder, questionType, promptMarkdown,
                points, explanationMarkdown, isActive);
        return findQuestionById(questionId).orElseThrow();
    }

    public CourseStudioDtos.QuestionResponse updateQuestion(
            UUID questionId,
            String questionType,
            String promptMarkdown,
            BigDecimal points,
            String explanationMarkdown,
            boolean isActive) {
        jdbcTemplate.update("""
                UPDATE public.assessment_questions
                SET question_type = ?, prompt_markdown = ?, points = ?,
                    explanation_markdown = ?, is_active = ?, updated_at = NOW()
                WHERE id = ?
                """,
                questionType, promptMarkdown, points, explanationMarkdown, isActive, questionId);
        return findQuestionById(questionId).orElseThrow();
    }

    public int deleteQuestion(UUID questionId) {
        return jdbcTemplate.update("DELETE FROM public.assessment_questions WHERE id = ?", questionId);
    }

    public List<CourseStudioDtos.QuestionOptionResponse> listOptionsByQuestion(UUID questionId) {
        return jdbcTemplate.query("""
                SELECT id, question_id, option_order, option_text, is_correct, is_active, created_at
                FROM public.question_options
                WHERE question_id = ?
                ORDER BY option_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapQuestionOption(rs),
                questionId);
    }

    public int nextOptionOrder(UUID questionId) {
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(option_order), 0) + 1 FROM public.question_options WHERE question_id = ?",
                Integer.class,
                questionId);
        return next == null ? 1 : next;
    }

    public void insertOption(
            UUID optionId,
            UUID questionId,
            int optionOrder,
            String optionText,
            boolean isCorrect,
            boolean isActive) {
        jdbcTemplate.update("""
                INSERT INTO public.question_options (
                    id, question_id, option_order, option_text, is_correct, is_active, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, NOW())
                """,
                optionId, questionId, optionOrder, optionText, isCorrect, isActive);
    }

    public int deleteOption(UUID optionId) {
        return jdbcTemplate.update("DELETE FROM public.question_options WHERE id = ?", optionId);
    }

    public Optional<UUID> findVersionIdByQuestionId(UUID questionId) {
        List<UUID> ids = jdbcTemplate.query("""
                SELECT a.course_version_id
                FROM public.assessment_questions aq
                JOIN public.assessments a ON a.id = aq.assessment_id
                WHERE aq.id = ?
                """,
                (rs, i) -> rs.getObject(1, UUID.class),
                questionId);
        return ids.stream().findFirst();
    }

    public Optional<UUID> findVersionIdByOptionId(UUID optionId) {
        List<UUID> ids = jdbcTemplate.query("""
                SELECT a.course_version_id
                FROM public.question_options qo
                JOIN public.assessment_questions aq ON aq.id = qo.question_id
                JOIN public.assessments a ON a.id = aq.assessment_id
                WHERE qo.id = ?
                """,
                (rs, i) -> rs.getObject(1, UUID.class),
                optionId);
        return ids.stream().findFirst();
    }

    public Optional<UUID> findVersionIdByProblemId(UUID problemId) {
        List<UUID> ids = jdbcTemplate.query("""
                SELECT c.course_version_id
                FROM public.coding_problems cp
                JOIN public.chapters c ON c.id = cp.chapter_id
                WHERE cp.id = ?
                """,
                (rs, i) -> rs.getObject(1, UUID.class),
                problemId);
        return ids.stream().findFirst();
    }

    public Optional<UUID> findVersionIdByTestCaseId(UUID testCaseId) {
        List<UUID> ids = jdbcTemplate.query("""
                SELECT c.course_version_id
                FROM public.coding_test_cases tc
                JOIN public.coding_problems cp ON cp.id = tc.problem_id
                JOIN public.chapters c ON c.id = cp.chapter_id
                WHERE tc.id = ?
                """,
                (rs, i) -> rs.getObject(1, UUID.class),
                testCaseId);
        return ids.stream().findFirst();
    }

    public List<CourseStudioDtos.AiJobResponse> listAiJobsByVersion(UUID versionId) {
        List<CourseStudioDtos.AiJobResponse> jobs = jdbcTemplate.query("""
                SELECT id, target_course_version_id, requested_by_user_id, provider_name,
                       source_type, sanitized_filename, source_title, source_text, source_file_sha256,
                       status, created_at, updated_at
                FROM public.ai_generation_jobs
                WHERE target_course_version_id = ?
                ORDER BY created_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapAiJob(rs, List.of()),
                versionId);
        return jobs.stream()
                .map(job -> new CourseStudioDtos.AiJobResponse(
                        job.id(), job.targetCourseVersionId(), job.requestedByUserId(), job.providerName(),
                        job.sourceType(), job.sanitizedFilename(), job.sourceTitle(), job.sourceText(),
                        job.sourceFileSha256(), job.status(), job.createdAt(), job.updatedAt(),
                        listProposalsByJob(job.id())))
                .toList();
    }

    public Optional<CourseStudioDtos.AiJobResponse> findAiJobById(UUID jobId) {
        List<CourseStudioDtos.AiJobResponse> rows = jdbcTemplate.query("""
                SELECT id, target_course_version_id, requested_by_user_id, provider_name,
                       source_type, sanitized_filename, source_title, source_text, source_file_sha256,
                       status, created_at, updated_at
                FROM public.ai_generation_jobs
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapAiJob(rs, listProposalsByJob(jobId)),
                jobId);
        return rows.stream().findFirst();
    }

    public CourseStudioDtos.AiJobResponse insertAiJob(
            UUID jobId,
            UUID versionId,
            UUID requestedByUserId,
            String providerName,
            String sourceType,
            String sanitizedFilename,
            String sourceTitle,
            String sourceText,
            String sourceSha256,
            String status) {
        jdbcTemplate.update("""
                INSERT INTO public.ai_generation_jobs (
                    id, target_course_version_id, requested_by_user_id, provider_name,
                    source_type, sanitized_filename, source_title, source_text, source_file_sha256,
                    status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                jobId, versionId, requestedByUserId, providerName,
                sourceType, sanitizedFilename, sourceTitle, sourceText, sourceSha256, status);
        return findAiJobById(jobId).orElseThrow();
    }

    public void updateAiJobStatus(UUID jobId, String status) {
        jdbcTemplate.update(
                "UPDATE public.ai_generation_jobs SET status = ?, updated_at = NOW() WHERE id = ?",
                status,
                jobId);
    }

    public List<CourseStudioDtos.AiProposalResponse> listProposalsByJob(UUID jobId) {
        return jdbcTemplate.query("""
                SELECT id, job_id, proposal_type, proposal_order,
                       proposed_payload::text AS proposed_payload_text,
                       edited_payload::text AS edited_payload_text,
                       source_trace, review_status, applied_entity_id, created_at, updated_at
                FROM public.ai_generation_proposals
                WHERE job_id = ?
                ORDER BY proposal_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapAiProposal(rs),
                jobId);
    }

    public Optional<CourseStudioDtos.AiProposalResponse> findProposalById(UUID proposalId) {
        List<CourseStudioDtos.AiProposalResponse> rows = jdbcTemplate.query("""
                SELECT id, job_id, proposal_type, proposal_order,
                       proposed_payload::text AS proposed_payload_text,
                       edited_payload::text AS edited_payload_text,
                       source_trace, review_status, applied_entity_id, created_at, updated_at
                FROM public.ai_generation_proposals
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapAiProposal(rs),
                proposalId);
        return rows.stream().findFirst();
    }

    public void insertProposal(
            UUID proposalId,
            UUID jobId,
            String proposalType,
            int order,
            String proposedPayloadJson,
            String sourceTrace) {
        jdbcTemplate.update("""
                INSERT INTO public.ai_generation_proposals (
                    id, job_id, proposal_type, proposal_order, proposed_payload,
                    source_trace, review_status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, CAST(? AS JSONB), ?, 'PENDING', NOW(), NOW())
                """,
                proposalId, jobId, proposalType, order, proposedPayloadJson, sourceTrace);
    }

    public CourseStudioDtos.AiProposalResponse reviewProposal(
            UUID proposalId,
            String newStatus,
            String editedPayloadJson,
            UUID appliedEntityId,
            String previousStatus,
            Instant expectedUpdatedAt,
            UUID reviewerUserId,
            String reviewNotes) {
        int updated = jdbcTemplate.update("""
                UPDATE public.ai_generation_proposals
                SET review_status = ?,
                    edited_payload = CASE WHEN CAST(? AS TEXT) IS NULL THEN edited_payload ELSE CAST(? AS JSONB) END,
                    applied_entity_id = COALESCE(CAST(? AS UUID), applied_entity_id),
                    updated_at = NOW()
                WHERE id = ?
                  AND review_status = ?
                  AND updated_at = ?
                """,
                newStatus, editedPayloadJson, editedPayloadJson, appliedEntityId,
                proposalId, previousStatus, JdbcRowMappers.toTimestamp(expectedUpdatedAt));
        if (updated == 0) {
            throw new ResourceConflictException("AI proposal was modified concurrently; refresh and retry.");
        }

        jdbcTemplate.update("""
                INSERT INTO public.ai_proposal_review_history (
                    id, proposal_id, previous_status, new_status, reviewer_user_id, reviewer_role, review_notes, reviewed_at
                ) VALUES (?, ?, ?, ?, ?, 'ADMIN', ?, NOW())
                """,
                UUID.randomUUID(), proposalId, previousStatus, newStatus, reviewerUserId, reviewNotes);
        return findProposalById(proposalId).orElseThrow();
    }

    public List<CourseStudioDtos.AiProposalReviewHistoryResponse> listProposalReviewHistory(UUID proposalId) {
        return jdbcTemplate.query("""
                SELECT id, proposal_id, previous_status, new_status,
                       reviewer_user_id, reviewer_role, review_notes, reviewed_at
                FROM public.ai_proposal_review_history
                WHERE proposal_id = ?
                ORDER BY reviewed_at ASC, id ASC
                """,
                (rs, i) -> JdbcRowMappers.mapAiProposalReviewHistory(rs),
                proposalId);
    }

    public Optional<AttemptScoreSnapshot> findAttemptSnapshot(UUID attemptId) {
        List<AttemptScoreSnapshot> rows = jdbcTemplate.query("""
                SELECT id, score_percent, passed, status
                FROM public.assessment_attempts
                WHERE id = ?
                """,
                (rs, i) -> new AttemptScoreSnapshot(
                        rs.getObject("id", UUID.class),
                        rs.getInt("score_percent"),
                        rs.getBoolean("passed"),
                        rs.getString("status")),
                attemptId);
        return rows.stream().findFirst();
    }

    public ControlPlaneDtos.AttemptAdjustmentResponse insertAttemptAdjustment(
            UUID attemptId,
            int prevScorePercent,
            int newScorePercent,
            boolean prevPassed,
            boolean newPassed,
            String reason,
            UUID adminUserId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO public.assessment_attempt_adjustments (
                    id, attempt_id, previous_score_percent, new_score_percent,
                    previous_passed, new_passed, adjustment_reason, adjusted_by_admin_user_id, adjusted_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                id, attemptId, prevScorePercent, newScorePercent, prevPassed, newPassed, reason, adminUserId);
        return listAttemptAdjustments(attemptId).stream()
                .filter(adj -> adj.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    public List<ControlPlaneDtos.AttemptAdjustmentResponse> listAttemptAdjustments(UUID attemptId) {
        return jdbcTemplate.query("""
                SELECT id, attempt_id, previous_score_percent, new_score_percent,
                       previous_passed, new_passed, adjustment_reason, adjusted_by_admin_user_id, adjusted_at
                FROM public.assessment_attempt_adjustments
                WHERE attempt_id = ?
                ORDER BY adjusted_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapAttemptAdjustment(rs),
                attemptId);
    }

    public List<ControlPlaneDtos.AdminAttemptLookupResponse> listSubmittedAttemptsForOfferingByStudent(
            UUID offeringId,
            UUID studentUserId) {
        return jdbcTemplate.query("""
                SELECT aa.id,
                       u.registration_number AS student_registration_number,
                       u.name AS student_name,
                       c.code AS course_code,
                       co.title AS offering_title,
                       ch.title AS chapter_title,
                       a.title AS assessment_title,
                       aa.score_percent,
                       aa.passed,
                       aa.submitted_at
                FROM public.assessment_attempts aa
                JOIN public.users u ON u.id = aa.student_user_id
                JOIN public.course_offerings co ON co.id = aa.offering_id
                JOIN public.courses c ON c.id = co.course_id
                JOIN public.chapters ch ON ch.id = aa.chapter_id
                JOIN public.assessments a ON a.id = aa.assessment_id
                WHERE aa.offering_id = ?
                  AND aa.student_user_id = ?
                  AND aa.status = 'SUBMITTED'
                ORDER BY aa.submitted_at DESC NULLS LAST, aa.started_at DESC
                """,
                (rs, i) -> new ControlPlaneDtos.AdminAttemptLookupResponse(
                        rs.getObject("id", UUID.class),
                        rs.getString("student_registration_number"),
                        rs.getString("student_name"),
                        rs.getString("course_code"),
                        rs.getString("offering_title"),
                        rs.getString("chapter_title"),
                        rs.getString("assessment_title"),
                        rs.getInt("score_percent"),
                        rs.getBoolean("passed"),
                        rs.getTimestamp("submitted_at") != null
                                ? rs.getTimestamp("submitted_at").toInstant()
                                : null),
                offeringId,
                studentUserId);
    }

    public record AttemptScoreSnapshot(UUID id, int scorePercent, boolean passed, String status) {
    }
}
