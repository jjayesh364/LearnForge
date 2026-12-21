package com.assessment.platform.repository;

import com.assessment.platform.dto.ControlPlaneDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Pure Faculty-pool SQL repository. Every method strictly requires a {@link JdbcTemplate}
 * bound to {@code facultyDataSource} inside an active {@code ActorDbContextExecutor}
 * transaction so {@code SESSION_USER = 'assessment_faculty'} and PostgreSQL RLS remain authoritative.
 */
@Repository
public class FacultyCourseJdbcRepository {

    private static final int REORDER_OFFSET = 100_000;

    private static final String COURSE_SUMMARY_SELECT = """
            SELECT c.id, c.code, c.title, c.description, c.owner_admin_user_id,
                   c.creation_source, c.status, c.created_at, c.updated_at,
                   (SELECT COUNT(*) FROM public.course_versions cv WHERE cv.course_id = c.id) AS version_count,
                   lv.version_number AS latest_version_number,
                   lv.status AS latest_version_status
            FROM public.courses c
            LEFT JOIN LATERAL (
                SELECT cv2.version_number, cv2.status
                FROM public.course_versions cv2
                WHERE cv2.course_id = c.id
                ORDER BY cv2.version_number DESC
                LIMIT 1
            ) lv ON TRUE
            """;

    private static final String OFFERING_SELECT = """
            SELECT co.id, co.course_id, c.code AS course_code, c.title AS course_title,
                   co.current_offering_version_id, cov.course_version_id AS current_course_version_id,
                   cv.version_number AS current_version_number, co.title, co.academic_term,
                   co.created_by_user_id, co.created_by_role, co.status, co.created_at, co.updated_at
            FROM public.course_offerings co
            JOIN public.courses c ON c.id = co.course_id
            JOIN public.course_offering_versions cov ON cov.id = co.current_offering_version_id
            JOIN public.course_versions cv ON cv.id = cov.course_version_id
            """;

    private static final String ENROLLMENT_SELECT = """
            SELECT e.id, e.offering_id, e.course_id, e.student_user_id, e.status,
                   e.enrolled_at, e.ended_at, e.ended_reason,
                   EXISTS (
                       SELECT 1 FROM public.course_offering_enrollment_sources es
                       WHERE es.enrollment_id = e.id AND es.source_type = 'DIRECT' AND es.is_active = TRUE
                   ) AS has_direct_source,
                   (
                       SELECT COUNT(*) FROM public.course_offering_enrollment_sources es
                       WHERE es.enrollment_id = e.id AND es.source_type = 'GROUP' AND es.is_active = TRUE
                   ) AS active_group_source_count
            FROM public.course_offering_enrollments e
            """;

    public List<CourseStudioDtos.CourseSummaryResponse> listVisibleCourses(JdbcTemplate jdbc) {
        return jdbc.query(
                COURSE_SUMMARY_SELECT + " ORDER BY c.updated_at DESC, c.code ASC",
                (rs, i) -> JdbcRowMappers.mapCourseSummary(rs));
    }

    public List<CourseStudioDtos.CourseVersionResponse> listVisibleVersions(JdbcTemplate jdbc, UUID courseId) {
        return jdbc.query("""
                SELECT id, course_id, version_number, title, description, creation_source,
                       review_status, status, created_by_user_id, published_by_admin_user_id,
                       published_at, archived_by_admin_user_id, archived_at, created_at, updated_at
                FROM public.course_versions
                WHERE course_id = ?
                ORDER BY version_number DESC
                """,
                (rs, i) -> JdbcRowMappers.mapCourseVersion(rs),
                courseId);
    }

    public Optional<CourseStudioDtos.CourseVersionResponse> findVisibleVersion(JdbcTemplate jdbc, UUID versionId) {
        List<CourseStudioDtos.CourseVersionResponse> rows = jdbc.query("""
                SELECT id, course_id, version_number, title, description, creation_source,
                       review_status, status, created_by_user_id, published_by_admin_user_id,
                       published_at, archived_by_admin_user_id, archived_at, created_at, updated_at
                FROM public.course_versions
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapCourseVersion(rs),
                versionId);
        return rows.stream().findFirst();
    }

    public Optional<CourseStudioDtos.CourseSummaryResponse> findVisibleCourse(JdbcTemplate jdbc, UUID courseId) {
        List<CourseStudioDtos.CourseSummaryResponse> rows = jdbc.query(
                COURSE_SUMMARY_SELECT + " WHERE c.id = ?",
                (rs, i) -> JdbcRowMappers.mapCourseSummary(rs),
                courseId);
        return rows.stream().findFirst();
    }

    public List<CourseStudioDtos.EditPermissionResponse> listMyEditPermissions(JdbcTemplate jdbc) {
        return jdbc.query("""
                SELECT id, course_id, course_version_id, faculty_user_id, granted_by_admin_user_id, status,
                       granted_at, expires_at, revoked_at, revoked_by_admin_user_id, notes
                FROM public.course_edit_permissions
                ORDER BY granted_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapEditPermission(rs));
    }

    public List<CourseStudioDtos.ChapterResponse> listChapters(JdbcTemplate jdbc, UUID versionId) {
        return jdbc.query("""
                SELECT id, course_version_id, lineage_id, chapter_order, title, summary, created_at, updated_at
                FROM public.chapters
                WHERE course_version_id = ?
                ORDER BY chapter_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapChapter(rs),
                versionId);
    }

    public Optional<CourseStudioDtos.ChapterResponse> findChapter(JdbcTemplate jdbc, UUID chapterId) {
        List<CourseStudioDtos.ChapterResponse> rows = jdbc.query("""
                SELECT id, course_version_id, lineage_id, chapter_order, title, summary, created_at, updated_at
                FROM public.chapters
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapChapter(rs),
                chapterId);
        return rows.stream().findFirst();
    }

    public List<CourseStudioDtos.LessonResponse> listLessons(JdbcTemplate jdbc, UUID chapterId) {
        return jdbc.query("""
                SELECT id, chapter_id, lesson_order, title, content_markdown, created_at, updated_at
                FROM public.lessons
                WHERE chapter_id = ?
                ORDER BY lesson_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapLesson(rs),
                chapterId);
    }

    public Optional<CourseStudioDtos.LessonResponse> findLesson(JdbcTemplate jdbc, UUID lessonId) {
        List<CourseStudioDtos.LessonResponse> rows = jdbc.query("""
                SELECT id, chapter_id, lesson_order, title, content_markdown, created_at, updated_at
                FROM public.lessons
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapLesson(rs),
                lessonId);
        return rows.stream().findFirst();
    }

    public List<CourseStudioDtos.MaterialResponse> listMaterials(JdbcTemplate jdbc, UUID lessonId) {
        return jdbc.query("""
                SELECT id, lesson_id, material_order, material_type, title, content_url, content_text, created_at, updated_at
                FROM public.learning_materials
                WHERE lesson_id = ?
                ORDER BY material_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapMaterial(rs),
                lessonId);
    }

    public List<CourseStudioDtos.AssessmentResponse> listAssessments(JdbcTemplate jdbc, UUID chapterId) {
        List<CourseStudioDtos.AssessmentResponse> baseList = jdbc.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title,
                       instructions_markdown, passing_score_percent, is_required,
                       is_active, coding_problem_id, created_at, updated_at
                FROM public.assessments
                WHERE chapter_id = ?
                ORDER BY created_at ASC, title ASC
                """,
                (rs, i) -> JdbcRowMappers.mapAssessment(rs, null, List.of()),
                chapterId);

        List<CourseStudioDtos.AssessmentResponse> hydrated = new ArrayList<>(baseList.size());
        for (CourseStudioDtos.AssessmentResponse base : baseList) {
            CourseStudioDtos.CodingProblemResponse cp = base.codingProblemId() == null
                    ? null
                    : findCodingProblem(jdbc, base.codingProblemId()).orElse(null);
            List<CourseStudioDtos.QuestionResponse> questions = "QUIZ".equals(base.assessmentType())
                    ? listQuestions(jdbc, base.id())
                    : List.of();
            hydrated.add(new CourseStudioDtos.AssessmentResponse(
                    base.id(), base.courseVersionId(), base.chapterId(), base.assessmentType(),
                    base.title(), base.instructionsMarkdown(), base.passingScorePercent(),
                    base.isRequired(), base.isActive(), base.codingProblemId(), cp, questions,
                    base.createdAt(), base.updatedAt()));
        }
        return hydrated;
    }

    public Optional<CourseStudioDtos.CodingProblemResponse> findCodingProblem(JdbcTemplate jdbc, UUID problemId) {
        List<CourseStudioDtos.CodingProblemResponse> rows = jdbc.query("""
                SELECT id, chapter_id, title, prompt_markdown, starter_code,
                       passing_score_percent, time_limit_ms, memory_limit_mb,
                       created_by_user_id, created_at, updated_at
                FROM public.coding_problems
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapCodingProblem(rs, listTestCases(jdbc, problemId)),
                problemId);
        return rows.stream().findFirst();
    }

    public List<CourseStudioDtos.CodingTestCaseResponse> listTestCases(JdbcTemplate jdbc, UUID problemId) {
        return jdbc.query("""
                SELECT id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at
                FROM public.coding_test_cases
                WHERE problem_id = ?
                  AND is_public = TRUE
                ORDER BY case_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapCodingTestCase(rs),
                problemId);
    }

    public List<CourseStudioDtos.QuestionResponse> listQuestions(JdbcTemplate jdbc, UUID assessmentId) {
        List<CourseStudioDtos.QuestionResponse> baseList = jdbc.query("""
                SELECT id, assessment_id, question_order, question_type, prompt_markdown,
                       points, explanation_markdown, is_active, created_at, updated_at
                FROM public.assessment_questions
                WHERE assessment_id = ?
                ORDER BY question_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapQuestion(rs, List.of()),
                assessmentId);
        return baseList.stream()
                .map(q -> new CourseStudioDtos.QuestionResponse(
                        q.id(), q.assessmentId(), q.questionOrder(), q.questionType(),
                        q.promptMarkdown(), q.points(), q.explanationMarkdown(), q.isActive(),
                        q.createdAt(), q.updatedAt(), listOptions(jdbc, q.id())))
                .toList();
    }

    public List<CourseStudioDtos.QuestionOptionResponse> listOptions(JdbcTemplate jdbc, UUID questionId) {
        return jdbc.query("""
                SELECT id, question_id, option_order, option_text, is_correct, is_active, created_at
                FROM public.question_options
                WHERE question_id = ?
                ORDER BY option_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapQuestionOption(rs),
                questionId);
    }

    public CourseStudioDtos.CourseVersionPreviewResponse loadVersionPreview(JdbcTemplate jdbc, UUID versionId) {
        CourseStudioDtos.CourseVersionResponse version = findVisibleVersion(jdbc, versionId).orElse(null);
        if (version == null) {
            return null;
        }
        CourseStudioDtos.CourseSummaryResponse course = findVisibleCourse(jdbc, version.courseId()).orElse(null);
        if (course == null) {
            return null;
        }
        List<CourseStudioDtos.ChapterPreviewResponse> chapters = new ArrayList<>();
        for (CourseStudioDtos.ChapterResponse ch : listChapters(jdbc, versionId)) {
            List<CourseStudioDtos.LessonPreviewResponse> lessons = listLessons(jdbc, ch.id()).stream()
                    .map(l -> new CourseStudioDtos.LessonPreviewResponse(l, listMaterials(jdbc, l.id())))
                    .toList();
            chapters.add(new CourseStudioDtos.ChapterPreviewResponse(ch, lessons, listAssessments(jdbc, ch.id())));
        }
        return new CourseStudioDtos.CourseVersionPreviewResponse(course, version, chapters);
    }

    public int updateDraftVersionMetadata(JdbcTemplate jdbc, UUID versionId, String title, String description) {
        return jdbc.update("""
                UPDATE public.course_versions
                SET title = ?, description = ?, updated_at = NOW()
                WHERE id = ?
                """,
                title, description, versionId);
    }

    public CourseStudioDtos.ChapterResponse insertDraftChapter(
            JdbcTemplate jdbc,
            UUID versionId,
            UUID lineageId,
            Integer chapterOrder,
            String title,
            String summary) {
        int order = chapterOrder != null
                ? chapterOrder
                : Optional.ofNullable(jdbc.queryForObject(
                        "SELECT COALESCE(MAX(chapter_order), 0) + 1 FROM public.chapters WHERE course_version_id = ?",
                        Integer.class, versionId)).orElse(1);
        UUID chapterId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public.chapters (
                    id, course_version_id, lineage_id, chapter_order, title, summary, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                chapterId, versionId, lineageId, order, title, summary);
        return findChapter(jdbc, chapterId).orElseThrow();
    }

    public int updateDraftChapter(JdbcTemplate jdbc, UUID chapterId, String title, String summary) {
        return jdbc.update(
                "UPDATE public.chapters SET title = ?, summary = ?, updated_at = NOW() WHERE id = ?",
                title, summary, chapterId);
    }

    public int deleteDraftChapter(JdbcTemplate jdbc, UUID chapterId) {
        return jdbc.update("DELETE FROM public.chapters WHERE id = ?", chapterId);
    }

    public int reorderDraftChapters(JdbcTemplate jdbc, UUID versionId, List<UUID> orderedIds) {
        int touched = jdbc.update(
                "UPDATE public.chapters SET chapter_order = chapter_order + ? WHERE course_version_id = ?",
                REORDER_OFFSET, versionId);
        if (touched == 0) {
            return 0;
        }
        for (int idx = 0; idx < orderedIds.size(); idx++) {
            jdbc.update(
                    "UPDATE public.chapters SET chapter_order = ?, updated_at = NOW() WHERE id = ? AND course_version_id = ?",
                    idx + 1, orderedIds.get(idx), versionId);
        }
        return touched;
    }

    public CourseStudioDtos.LessonResponse insertDraftLesson(
            JdbcTemplate jdbc,
            UUID chapterId,
            Integer lessonOrder,
            String title,
            String contentMarkdown) {
        int order = lessonOrder != null
                ? lessonOrder
                : Optional.ofNullable(jdbc.queryForObject(
                        "SELECT COALESCE(MAX(lesson_order), 0) + 1 FROM public.lessons WHERE chapter_id = ?",
                        Integer.class, chapterId)).orElse(1);
        UUID lessonId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public.lessons (
                    id, chapter_id, lesson_order, title, content_markdown, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, NOW(), NOW())
                """,
                lessonId, chapterId, order, title, contentMarkdown == null ? "" : contentMarkdown);
        return findLesson(jdbc, lessonId).orElseThrow();
    }

    public int updateDraftLesson(JdbcTemplate jdbc, UUID lessonId, String title, String contentMarkdown) {
        return jdbc.update(
                "UPDATE public.lessons SET title = ?, content_markdown = ?, updated_at = NOW() WHERE id = ?",
                title, contentMarkdown == null ? "" : contentMarkdown, lessonId);
    }

    public int deleteDraftLesson(JdbcTemplate jdbc, UUID lessonId) {
        return jdbc.update("DELETE FROM public.lessons WHERE id = ?", lessonId);
    }

    public CourseStudioDtos.MaterialResponse insertDraftMaterial(
            JdbcTemplate jdbc,
            UUID lessonId,
            Integer materialOrder,
            String materialType,
            String title,
            String contentUrl,
            String contentText) {
        int order = materialOrder != null
                ? materialOrder
                : Optional.ofNullable(jdbc.queryForObject(
                        "SELECT COALESCE(MAX(material_order), 0) + 1 FROM public.learning_materials WHERE lesson_id = ?",
                        Integer.class, lessonId)).orElse(1);
        UUID materialId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public.learning_materials (
                    id, lesson_id, material_order, material_type, title, content_url, content_text, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                materialId, lessonId, order, materialType, title, contentUrl, contentText);
        return jdbc.query("""
                SELECT id, lesson_id, material_order, material_type, title, content_url, content_text, created_at, updated_at
                FROM public.learning_materials WHERE id = ?
                """, (rs, i) -> JdbcRowMappers.mapMaterial(rs), materialId).get(0);
    }

    public int updateDraftMaterial(
            JdbcTemplate jdbc, UUID materialId, String materialType, String title, String contentUrl, String contentText) {
        return jdbc.update("""
                UPDATE public.learning_materials
                SET material_type = ?, title = ?, content_url = ?, content_text = ?, updated_at = NOW()
                WHERE id = ?
                """,
                materialType, title, contentUrl, contentText, materialId);
    }

    public int deleteDraftMaterial(JdbcTemplate jdbc, UUID materialId) {
        return jdbc.update("DELETE FROM public.learning_materials WHERE id = ?", materialId);
    }

    public CourseStudioDtos.AssessmentResponse insertDraftAssessment(
            JdbcTemplate jdbc,
            UUID versionId,
            UUID chapterId,
            String assessmentType,
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            boolean isRequired,
            boolean isActive,
            CourseStudioDtos.UpsertCodingProblemRequest codingProblemReq,
            UUID facultyUserId) {
        UUID codingProblemId = null;
        if ("CODING".equals(assessmentType) && codingProblemReq != null) {
            codingProblemId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO public.coding_problems (
                        id, chapter_id, title, prompt_markdown, starter_code,
                        passing_score_percent, time_limit_ms, memory_limit_mb,
                        created_by_user_id, created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                    """,
                    codingProblemId, chapterId, codingProblemReq.title(), codingProblemReq.promptMarkdown(),
                    codingProblemReq.starterCode(), codingProblemReq.passingScorePercent(),
                    codingProblemReq.timeLimitMs() != null ? codingProblemReq.timeLimitMs() : 2000,
                    codingProblemReq.memoryLimitMb() != null ? codingProblemReq.memoryLimitMb() : 256,
                    facultyUserId);
        }

        UUID assessmentId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public.assessments (
                    id, course_version_id, chapter_id, assessment_type, title,
                    instructions_markdown, passing_score_percent, is_required,
                    is_active, coding_problem_id, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                assessmentId, versionId, chapterId, assessmentType, title,
                instructionsMarkdown, passingScorePercent, isRequired, isActive, codingProblemId);

        return jdbc.query("""
                SELECT id, course_version_id, chapter_id, assessment_type, title,
                       instructions_markdown, passing_score_percent, is_required,
                       is_active, coding_problem_id, created_at, updated_at
                FROM public.assessments WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapAssessment(rs, null, List.of()),
                assessmentId).get(0);
    }

    public CourseStudioDtos.QuestionResponse insertDraftQuestion(
            JdbcTemplate jdbc,
            UUID assessmentId,
            CourseStudioDtos.CreateQuestionRequest req) {
        int order = req.questionOrder() != null
                ? req.questionOrder()
                : Optional.ofNullable(jdbc.queryForObject(
                        "SELECT COALESCE(MAX(question_order), 0) + 1 FROM public.assessment_questions WHERE assessment_id = ?",
                        Integer.class, assessmentId)).orElse(1);
        UUID questionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public.assessment_questions (
                    id, assessment_id, question_order, question_type, prompt_markdown,
                    points, explanation_markdown, is_active, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                questionId, assessmentId, order, req.questionType(), req.promptMarkdown(),
                req.points(), req.explanationMarkdown(), req.isActive() == null || req.isActive());

        int optOrder = 1;
        for (CourseStudioDtos.QuestionOptionRequest opt : req.options()) {
            jdbc.update("""
                    INSERT INTO public.question_options (
                        id, question_id, option_order, option_text, is_correct, is_active, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, NOW())
                    """,
                    UUID.randomUUID(), questionId,
                    opt.optionOrder() != null ? opt.optionOrder() : optOrder,
                    opt.optionText(), opt.isCorrect(), opt.isActive() == null || opt.isActive());
            optOrder++;
        }

        return listQuestions(jdbc, assessmentId).stream()
                .filter(q -> q.id().equals(questionId))
                .findFirst()
                .orElseThrow();
    }

    public CourseStudioDtos.CodingTestCaseResponse insertDraftTestCase(
            JdbcTemplate jdbc,
            UUID problemId,
            CourseStudioDtos.UpsertCodingTestCaseRequest req) {
        int order = req.caseOrder() != null
                ? req.caseOrder()
                : Optional.ofNullable(jdbc.queryForObject(
                        "SELECT COALESCE(MAX(case_order), 0) + 1 FROM public.coding_test_cases WHERE problem_id = ?",
                        Integer.class, problemId)).orElse(1);
        UUID tcId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public.coding_test_cases (
                    id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                tcId, problemId, order, req.isPublic(), req.inputData(), req.expectedOutput(),
                req.weight() != null ? req.weight() : 10);
        return listTestCases(jdbc, problemId).stream()
                .filter(tc -> tc.id().equals(tcId))
                .findFirst()
                .orElseThrow();
    }

    public List<ControlPlaneDtos.OfferingResponse> listAuthorizedOfferings(JdbcTemplate jdbc) {
        return jdbc.query(
                OFFERING_SELECT + " ORDER BY co.created_at DESC",
                (rs, i) -> JdbcRowMappers.mapOffering(rs));
    }

    public Optional<ControlPlaneDtos.OfferingResponse> findAuthorizedOffering(JdbcTemplate jdbc, UUID offeringId) {
        List<ControlPlaneDtos.OfferingResponse> rows = jdbc.query(
                OFFERING_SELECT + " WHERE co.id = ?",
                (rs, i) -> JdbcRowMappers.mapOffering(rs),
                offeringId);
        return rows.stream().findFirst();
    }

    public UUID callFnCreateFacultyOffering(
            JdbcTemplate jdbc,
            UUID courseVersionId,
            String title,
            String academicTerm) {
        return jdbc.queryForObject(
                "SELECT security_internal.fn_create_faculty_offering(?, ?, ?)",
                UUID.class,
                courseVersionId, title, academicTerm);
    }

    public UUID callFnUpgradeFacultyOffering(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID targetCourseVersionId) {
        return jdbc.queryForObject(
                "SELECT security_internal.fn_upgrade_faculty_offering(?, ?)",
                UUID.class,
                offeringId, targetCourseVersionId);
    }

    public List<ControlPlaneDtos.OfferingVersionHistoryResponse> listOfferingVersions(JdbcTemplate jdbc, UUID offeringId) {
        return jdbc.query("""
                SELECT cov.id, cov.offering_id, cov.course_id, cov.course_version_id,
                       cv.version_number, cv.title AS version_title, cov.assignment_sequence,
                       cov.status, cov.assigned_by_user_id, cov.assigned_at, cov.superseded_at
                FROM public.course_offering_versions cov
                JOIN public.course_versions cv ON cv.id = cov.course_version_id
                WHERE cov.offering_id = ?
                ORDER BY cov.assignment_sequence DESC
                """,
                (rs, i) -> JdbcRowMappers.mapOfferingVersion(rs),
                offeringId);
    }

    public List<ControlPlaneDtos.StudentGroupResponse> listActiveGroupsForSelection(JdbcTemplate jdbc) {
        return jdbc.query("""
                SELECT sg.id, sg.code, sg.name, sg.academic_term, sg.status,
                       sg.created_by_user_id, sg.created_at, sg.updated_at,
                       0::bigint AS active_member_count
                FROM public.student_groups sg
                ORDER BY sg.name ASC
                """,
                (rs, i) -> JdbcRowMappers.mapGroup(rs));
    }

    public List<ControlPlaneDtos.OfferingGroupMappingResponse> listOfferingGroupMappings(JdbcTemplate jdbc, UUID offeringId) {
        return jdbc.query("""
                SELECT cogm.id, cogm.offering_id, cogm.group_id, sg.code AS group_code, sg.name AS group_name,
                       cogm.status, cogm.mapped_by_user_id, cogm.mapped_at, cogm.unmapped_at
                FROM public.course_offering_group_mappings cogm
                JOIN public.student_groups sg ON sg.id = cogm.group_id
                WHERE cogm.offering_id = ?
                ORDER BY cogm.mapped_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapGroupMapping(rs),
                offeringId);
    }

    public List<ControlPlaneDtos.StudentGroupMemberResponse> listMappedGroupMembers(JdbcTemplate jdbc, UUID groupId) {
        return jdbc.query("""
                SELECT id, group_id, student_user_id, status, added_by_user_id, added_at, removed_at
                FROM public.student_group_members
                WHERE group_id = ? AND status = 'ACTIVE'
                ORDER BY added_at ASC
                """,
                (rs, i) -> JdbcRowMappers.mapGroupMember(rs),
                groupId);
    }

    public ControlPlaneDtos.OfferingGroupMappingResponse mapGroupToOfferingAndSync(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID courseId,
            UUID groupId,
            UUID facultyUserId) {
        UUID mappingId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public.course_offering_group_mappings (
                    id, offering_id, group_id, status, mapped_by_user_id, mapped_at
                ) VALUES (?, ?, ?, 'ACTIVE', ?, NOW())
                """,
                mappingId, offeringId, groupId, facultyUserId);

        // Now that ACTIVE course_offering_group_mappings exists, p_sgm_faculty_sel authorizes reading active members
        List<UUID> studentIds = jdbc.queryForList("""
                SELECT student_user_id
                FROM public.student_group_members
                WHERE group_id = ? AND status = 'ACTIVE'
                """,
                UUID.class,
                groupId);

        for (UUID studentId : studentIds) {
            upsertEnrollmentWithSource(jdbc, offeringId, courseId, studentId, "GROUP", groupId, facultyUserId);
        }

        return listOfferingGroupMappings(jdbc, offeringId).stream()
                .filter(m -> m.id().equals(mappingId))
                .findFirst()
                .orElseThrow();
    }

    public int unmapGroupFromOfferingAndSync(JdbcTemplate jdbc, UUID offeringId, UUID groupId) {
        int updated = jdbc.update("""
                UPDATE public.course_offering_group_mappings
                SET status = 'UNMAPPED', unmapped_at = NOW()
                WHERE offering_id = ? AND group_id = ? AND status = 'ACTIVE'
                """,
                offeringId, groupId);
        if (updated == 0) {
            return 0;
        }

        List<UUID> affectedEnrollments = jdbc.queryForList("""
                SELECT e.id
                FROM public.course_offering_enrollments e
                JOIN public.course_offering_enrollment_sources es ON es.enrollment_id = e.id
                WHERE e.offering_id = ? AND e.status = 'ACTIVE'
                  AND es.source_type = 'GROUP' AND es.group_id = ? AND es.is_active = TRUE
                """,
                UUID.class,
                offeringId, groupId);

        for (UUID enrollmentId : affectedEnrollments) {
            jdbc.update("""
                    UPDATE public.course_offering_enrollment_sources
                    SET is_active = FALSE, removed_at = NOW()
                    WHERE enrollment_id = ? AND source_type = 'GROUP' AND group_id = ? AND is_active = TRUE
                    """,
                    enrollmentId, groupId);
            dropEnrollmentIfNoActiveSources(jdbc, enrollmentId, "GROUP_UNMAPPED");
        }
        return updated;
    }

    public List<ControlPlaneDtos.EnrollmentResponse> listEnrollments(JdbcTemplate jdbc, UUID offeringId) {
        return jdbc.query(
                ENROLLMENT_SELECT + " WHERE e.offering_id = ? ORDER BY e.enrolled_at DESC",
                (rs, i) -> JdbcRowMappers.mapEnrollment(rs),
                offeringId);
    }

    public Optional<ControlPlaneDtos.EnrollmentResponse> findEnrollment(JdbcTemplate jdbc, UUID enrollmentId) {
        List<ControlPlaneDtos.EnrollmentResponse> rows = jdbc.query(
                ENROLLMENT_SELECT + " WHERE e.id = ?",
                (rs, i) -> JdbcRowMappers.mapEnrollment(rs),
                enrollmentId);
        return rows.stream().findFirst();
    }

    public ControlPlaneDtos.EnrollmentResponse upsertEnrollmentWithSource(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID courseId,
            UUID studentUserId,
            String sourceType,
            UUID groupId,
            UUID facultyUserId) {
        List<UUID> existingActive = jdbc.queryForList("""
                SELECT id FROM public.course_offering_enrollments
                WHERE offering_id = ? AND student_user_id = ? AND status = 'ACTIVE'
                """,
                UUID.class,
                offeringId, studentUserId);

        UUID enrollmentId;
        if (existingActive.isEmpty()) {
            enrollmentId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO public.course_offering_enrollments (
                        id, offering_id, course_id, student_user_id, status, enrolled_at
                    ) VALUES (?, ?, ?, ?, 'ACTIVE', NOW())
                    """,
                    enrollmentId, offeringId, courseId, studentUserId);
        } else {
            enrollmentId = existingActive.get(0);
        }

        if ("DIRECT".equals(sourceType)) {
            Integer existingDirect = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM public.course_offering_enrollment_sources
                    WHERE enrollment_id = ? AND source_type = 'DIRECT' AND is_active = TRUE
                    """,
                    Integer.class,
                    enrollmentId);
            if (existingDirect == null || existingDirect == 0) {
                jdbc.update("""
                        INSERT INTO public.course_offering_enrollment_sources (
                            id, enrollment_id, source_type, group_id, is_active, added_by_user_id, created_at
                        ) VALUES (?, ?, 'DIRECT', NULL, TRUE, ?, NOW())
                        """,
                        UUID.randomUUID(), enrollmentId, facultyUserId);
            }
        } else {
            Integer existingGroup = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM public.course_offering_enrollment_sources
                    WHERE enrollment_id = ? AND source_type = 'GROUP' AND group_id = ? AND is_active = TRUE
                    """,
                    Integer.class,
                    enrollmentId, groupId);
            if (existingGroup == null || existingGroup == 0) {
                jdbc.update("""
                        INSERT INTO public.course_offering_enrollment_sources (
                            id, enrollment_id, source_type, group_id, is_active, added_by_user_id, created_at
                        ) VALUES (?, ?, 'GROUP', ?, TRUE, ?, NOW())
                        """,
                        UUID.randomUUID(), enrollmentId, groupId, facultyUserId);
            }
        }
        return findEnrollment(jdbc, enrollmentId).orElseThrow();
    }

    public Optional<ControlPlaneDtos.EnrollmentResponse> dropEnrollment(JdbcTemplate jdbc, UUID offeringId, UUID enrollmentId, String reason) {
        int updated = jdbc.update("""
                UPDATE public.course_offering_enrollments
                SET status = 'DROPPED', ended_at = NOW(), ended_reason = ?
                WHERE id = ? AND offering_id = ? AND status = 'ACTIVE'
                """,
                reason, enrollmentId, offeringId);
        if (updated == 0) {
            return Optional.empty();
        }
        jdbc.update("""
                UPDATE public.course_offering_enrollment_sources
                SET is_active = FALSE, removed_at = NOW()
                WHERE enrollment_id = ? AND is_active = TRUE
                """,
                enrollmentId);
        return findEnrollment(jdbc, enrollmentId);
    }

    public ControlPlaneDtos.EnrollmentTransferResponse initiateJointTransfer(
            JdbcTemplate jdbc,
            UUID studentUserId,
            UUID fromOfferingId,
            UUID toOfferingId,
            UUID courseId,
            UUID facultyUserId,
            String reason) {
        // Lock [1]: source enrollment FOR UPDATE inside Faculty transaction (also enforces active cof RLS)
        List<UUID> locked = jdbc.queryForList("""
                SELECT id FROM public.course_offering_enrollments
                WHERE student_user_id = ? AND offering_id = ? AND status = 'ACTIVE'
                ORDER BY id
                FOR UPDATE
                """,
                UUID.class,
                studentUserId, fromOfferingId);
        if (locked.isEmpty()) {
            return null;
        }
        UUID fromEnrollmentId = locked.get(0);

        jdbc.update("""
                UPDATE public.course_offering_enrollments
                SET status = 'TRANSFERRED_OUT', ended_at = NOW(), ended_reason = ?
                WHERE id = ? AND status = 'ACTIVE'
                """,
                reason == null || reason.isBlank() ? "FACULTY_JOINT_TRANSFER" : reason, fromEnrollmentId);

        jdbc.update("""
                UPDATE public.course_offering_enrollment_sources
                SET is_active = FALSE, removed_at = NOW()
                WHERE enrollment_id = ? AND is_active = TRUE
                """,
                fromEnrollmentId);

        UUID toEnrollmentId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public.course_offering_enrollments (
                    id, offering_id, course_id, student_user_id, status, enrolled_at
                ) VALUES (?, ?, ?, ?, 'ACTIVE', NOW())
                """,
                toEnrollmentId, toOfferingId, courseId, studentUserId);

        jdbc.update("""
                INSERT INTO public.course_offering_enrollment_sources (
                    id, enrollment_id, source_type, group_id, is_active, added_by_user_id, created_at
                ) VALUES (?, ?, 'DIRECT', NULL, TRUE, ?, NOW())
                """,
                UUID.randomUUID(), toEnrollmentId, facultyUserId);

        UUID transferId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public.course_offering_transfers (
                    id, course_id, student_user_id, from_offering_id, to_offering_id,
                    from_enrollment_id, to_enrollment_id, initiated_by_user_id, reason, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                transferId, courseId, studentUserId, fromOfferingId, toOfferingId,
                fromEnrollmentId, toEnrollmentId, facultyUserId, reason);

        return jdbc.query("""
                SELECT id, course_id, student_user_id, from_offering_id, to_offering_id,
                       from_enrollment_id, to_enrollment_id, initiated_by_user_id, reason, created_at
                FROM public.course_offering_transfers
                WHERE id = ?
                """, (rs, i) -> JdbcRowMappers.mapTransfer(rs), transferId).get(0);
    }

    public List<ControlPlaneDtos.DeadlineResponse> listDeadlines(JdbcTemplate jdbc, UUID offeringId) {
        return jdbc.query("""
                SELECT cd.id, cd.offering_id, cd.offering_version_id, cd.course_version_id, cd.chapter_id,
                       c.chapter_order, c.title AS chapter_title, cd.due_at, cd.block_after_deadline,
                       cd.updated_by_user_id, cd.created_at, cd.updated_at
                FROM public.chapter_deadlines cd
                JOIN public.course_offerings co ON co.current_offering_version_id = cd.offering_version_id
                JOIN public.chapters c ON c.id = cd.chapter_id
                WHERE cd.offering_id = ?
                ORDER BY c.chapter_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapDeadline(rs),
                offeringId);
    }

    public ControlPlaneDtos.DeadlineResponse upsertDeadline(
            JdbcTemplate jdbc,
            UUID offeringId,
            UUID offeringVersionId,
            UUID courseVersionId,
            UUID chapterId,
            Instant dueAt,
            boolean blockAfterDeadline,
            UUID facultyUserId,
            String changeReason) {
        List<ControlPlaneDtos.DeadlineResponse> existing = jdbc.query("""
                SELECT cd.id, cd.offering_id, cd.offering_version_id, cd.course_version_id, cd.chapter_id,
                       c.chapter_order, c.title AS chapter_title, cd.due_at, cd.block_after_deadline,
                       cd.updated_by_user_id, cd.created_at, cd.updated_at
                FROM public.chapter_deadlines cd
                JOIN public.chapters c ON c.id = cd.chapter_id
                WHERE cd.offering_version_id = ? AND cd.chapter_id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapDeadline(rs),
                offeringVersionId, chapterId);

        Timestamp dueTs = JdbcRowMappers.toTimestamp(dueAt);
        UUID deadlineId;
        Instant prevDue = null;
        Boolean prevBlock = null;
        if (existing.isEmpty()) {
            deadlineId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO public.chapter_deadlines (
                        id, offering_id, offering_version_id, course_version_id, chapter_id,
                        due_at, block_after_deadline, updated_by_user_id, created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                    """,
                    deadlineId, offeringId, offeringVersionId, courseVersionId, chapterId,
                    dueTs, blockAfterDeadline, facultyUserId);
        } else {
            ControlPlaneDtos.DeadlineResponse prev = existing.get(0);
            deadlineId = prev.id();
            prevDue = prev.dueAt();
            prevBlock = prev.blockAfterDeadline();
            jdbc.update("""
                    UPDATE public.chapter_deadlines
                    SET due_at = ?, block_after_deadline = ?, updated_by_user_id = ?, updated_at = NOW()
                    WHERE id = ?
                    """,
                    dueTs, blockAfterDeadline, facultyUserId, deadlineId);
        }

        jdbc.update("""
                INSERT INTO public.chapter_deadline_history (
                    id, chapter_deadline_id, previous_due_at, new_due_at,
                    previous_block_after_deadline, new_block_after_deadline,
                    change_reason, changed_by_user_id, changed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                UUID.randomUUID(), deadlineId, JdbcRowMappers.toTimestamp(prevDue), dueTs,
                prevBlock, blockAfterDeadline, changeReason, facultyUserId);

        return listDeadlines(jdbc, offeringId).stream()
                .filter(d -> d.id().equals(deadlineId))
                .findFirst()
                .orElseThrow();
    }

    public List<ControlPlaneDtos.DeadlineHistoryResponse> listDeadlineHistory(
            JdbcTemplate jdbc, UUID offeringId, UUID chapterId) {
        return jdbc.query("""
                SELECT cdh.id, cdh.chapter_deadline_id, cdh.previous_due_at, cdh.new_due_at,
                       cdh.previous_block_after_deadline, cdh.new_block_after_deadline,
                       cdh.change_reason, cdh.changed_by_user_id, cdh.changed_at
                FROM public.chapter_deadline_history cdh
                JOIN public.chapter_deadlines cd ON cd.id = cdh.chapter_deadline_id
                WHERE cd.offering_id = ? AND cd.chapter_id = ?
                ORDER BY cdh.changed_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapDeadlineHistory(rs),
                offeringId, chapterId);
    }

    public ControlPlaneDtos.OfferingProgressResponse loadOfferingProgress(
            JdbcTemplate jdbc,
            ControlPlaneDtos.OfferingResponse offering) {
        List<ControlPlaneDtos.EnrollmentResponse> enrollments = listEnrollments(jdbc, offering.id());
        List<ControlPlaneDtos.StudentUnlockProgressResponse> unlocks = jdbc.query("""
                SELECT id, enrollment_id, student_user_id, offering_id, offering_version_id,
                       course_version_id, chapter_id, chapter_lineage_id, unlock_reason, unlocked_at
                FROM public.student_chapter_unlocks
                WHERE offering_id = ?
                ORDER BY unlocked_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapUnlock(rs),
                offering.id());

        List<ControlPlaneDtos.AttemptMonitoringResponse> attempts = jdbc.query("""
                SELECT aa.id, aa.assessment_id, aa.chapter_id, aa.offering_id, aa.offering_version_id,
                       aa.enrollment_id, aa.student_user_id, aa.status, aa.raw_score, aa.max_score,
                       aa.score_percent, aa.passed,
                       adj.new_score_percent AS adjusted_score_percent,
                       adj.new_passed AS adjusted_passed,
                       aa.started_at, aa.submitted_at
                FROM public.assessment_attempts aa
                LEFT JOIN LATERAL (
                    SELECT aaa.new_score_percent, aaa.new_passed
                    FROM public.assessment_attempt_adjustments aaa
                    WHERE aaa.attempt_id = aa.id
                    ORDER BY aaa.adjusted_at DESC
                    LIMIT 1
                ) adj ON TRUE
                WHERE aa.offering_id = ?
                ORDER BY aa.started_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapAttemptMonitoring(rs),
                offering.id());

        List<ControlPlaneDtos.CodingSubmissionMonitoringResponse> submissions = jdbc.query("""
                SELECT id, problem_id, assessment_id, student_user_id, offering_id, offering_version_id,
                       enrollment_id, file_name, status, passed_count, total_count,
                       score_percent, passed, submitted_at, started_at, completed_at
                FROM public.coding_submissions
                WHERE offering_id = ?
                ORDER BY submitted_at DESC
                """,
                (rs, i) -> JdbcRowMappers.mapCodingMonitoring(rs),
                offering.id());

        return new ControlPlaneDtos.OfferingProgressResponse(offering, enrollments, unlocks, attempts, submissions);
    }

    private void dropEnrollmentIfNoActiveSources(JdbcTemplate jdbc, UUID enrollmentId, String reason) {
        Integer activeSources = jdbc.queryForObject(
                "SELECT COUNT(*) FROM public.course_offering_enrollment_sources WHERE enrollment_id = ? AND is_active = TRUE",
                Integer.class,
                enrollmentId);
        if (activeSources == null || activeSources == 0) {
            jdbc.update("""
                    UPDATE public.course_offering_enrollments
                    SET status = 'DROPPED', ended_at = NOW(), ended_reason = ?
                    WHERE id = ? AND status = 'ACTIVE'
                    """,
                    reason, enrollmentId);
        }
    }
}
