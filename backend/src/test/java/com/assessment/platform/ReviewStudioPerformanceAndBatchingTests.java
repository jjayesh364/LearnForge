package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.assessment.platform.audit.AuditService;
import com.assessment.platform.controller.AdminAiCourseStudioController;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.dto.CourseStudioDtos;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository;
import com.assessment.platform.service.AdminCodingValidationService;
import com.assessment.platform.service.AdminCourseVersionService;
import com.assessment.platform.service.AdminReviewStudioService;
import com.assessment.platform.service.AiCourseGenerationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;

class ReviewStudioPerformanceAndBatchingTests {

    private static JdbcDataSource createReviewStudioSchemaDataSource(String dbName) {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + dbName + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        JdbcTemplate ddl = new JdbcTemplate(ds);
        ddl.execute("""
                CREATE TABLE public.chapters (
                    id UUID PRIMARY KEY,
                    course_version_id UUID NOT NULL,
                    lineage_id UUID NOT NULL,
                    chapter_order INT NOT NULL,
                    title VARCHAR(255) NOT NULL,
                    summary VARCHAR(2000),
                    learning_objectives VARCHAR(4000),
                    topics_covered VARCHAR(4000),
                    estimated_learning_minutes INT,
                    review_status VARCHAR(40) NOT NULL,
                    review_notes VARCHAR(2000),
                    reviewed_at TIMESTAMP WITH TIME ZONE,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
                );
                CREATE TABLE public.lessons (
                    id UUID PRIMARY KEY,
                    chapter_id UUID NOT NULL,
                    lesson_order INT NOT NULL,
                    title VARCHAR(255) NOT NULL,
                    content_markdown TEXT,
                    learning_objectives VARCHAR(4000),
                    review_status VARCHAR(40) NOT NULL,
                    review_notes VARCHAR(2000),
                    reviewed_at TIMESTAMP WITH TIME ZONE,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
                );
                CREATE TABLE public.learning_materials (
                    id UUID PRIMARY KEY,
                    lesson_id UUID NOT NULL,
                    material_order INT NOT NULL,
                    material_type VARCHAR(40) NOT NULL,
                    title VARCHAR(255) NOT NULL,
                    content_url VARCHAR(1000),
                    content_text TEXT,
                    source_filename VARCHAR(255),
                    source_reference VARCHAR(255),
                    verification_status VARCHAR(40) NOT NULL,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
                );
                CREATE TABLE public.coding_problems (
                    id UUID PRIMARY KEY,
                    chapter_id UUID NOT NULL,
                    title VARCHAR(255) NOT NULL,
                    prompt_markdown TEXT,
                    input_format TEXT,
                    output_format TEXT,
                    constraints_text TEXT,
                    difficulty VARCHAR(20),
                    starter_code TEXT,
                    passing_score_percent INT NOT NULL,
                    time_limit_ms INT NOT NULL,
                    memory_limit_mb INT NOT NULL,
                    validation_status VARCHAR(40),
                    validation_stage VARCHAR(40),
                    starter_validation_submission_id UUID,
                    last_validation_submission_id UUID,
                    last_validation_summary VARCHAR(1000),
                    last_validated_at TIMESTAMP WITH TIME ZONE,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
                );
                CREATE TABLE public.coding_problem_solutions (
                    problem_id UUID PRIMARY KEY,
                    reference_solution_code TEXT NOT NULL
                );
                CREATE TABLE public.coding_test_cases (
                    id UUID PRIMARY KEY,
                    problem_id UUID NOT NULL,
                    case_order INT NOT NULL,
                    is_public BOOLEAN NOT NULL,
                    input_data TEXT,
                    expected_output TEXT,
                    weight INT NOT NULL,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL
                );
                CREATE TABLE public.coding_submissions (
                    id UUID PRIMARY KEY,
                    submission_kind VARCHAR(40) NOT NULL,
                    status VARCHAR(40) NOT NULL,
                    compiler_output TEXT,
                    passed_count INT NOT NULL,
                    total_count INT NOT NULL
                );
                CREATE TABLE public.coding_test_case_results (
                    id UUID PRIMARY KEY,
                    submission_id UUID NOT NULL,
                    case_order INT NOT NULL,
                    is_public BOOLEAN NOT NULL,
                    outcome VARCHAR(40) NOT NULL,
                    actual_output_excerpt TEXT,
                    error_excerpt TEXT,
                    execution_time_ms INT
                );
                CREATE TABLE public.execution_jobs (
                    id UUID PRIMARY KEY,
                    submission_id UUID NOT NULL,
                    status VARCHAR(40) NOT NULL,
                    worker_id VARCHAR(100),
                    attempt_count INT NOT NULL,
                    max_attempts INT NOT NULL,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    job_started_at TIMESTAMP WITH TIME ZONE,
                    locked_until TIMESTAMP WITH TIME ZONE,
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    last_error_code VARCHAR(100)
                );
                CREATE TABLE public.assessments (
                    id UUID PRIMARY KEY,
                    course_version_id UUID NOT NULL,
                    chapter_id UUID NOT NULL,
                    assessment_type VARCHAR(30) NOT NULL,
                    title VARCHAR(255) NOT NULL,
                    instructions_markdown TEXT,
                    passing_score_percent INT NOT NULL,
                    is_required BOOLEAN NOT NULL,
                    is_active BOOLEAN NOT NULL,
                    review_status VARCHAR(40) NOT NULL,
                    review_notes VARCHAR(2000),
                    reviewed_at TIMESTAMP WITH TIME ZONE,
                    coding_problem_id UUID,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
                );
                CREATE TABLE public.assessment_questions (
                    id UUID PRIMARY KEY,
                    assessment_id UUID NOT NULL,
                    question_order INT NOT NULL,
                    question_type VARCHAR(30) NOT NULL,
                    prompt_markdown TEXT,
                    points DECIMAL(8,2) NOT NULL,
                    explanation_markdown TEXT,
                    is_active BOOLEAN NOT NULL,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
                );
                CREATE TABLE public.question_options (
                    id UUID PRIMARY KEY,
                    question_id UUID NOT NULL,
                    option_order INT NOT NULL,
                    option_text TEXT NOT NULL,
                    is_correct BOOLEAN NOT NULL,
                    is_active BOOLEAN NOT NULL,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL
                );
                """);
        return ds;
    }

    private static void seedCourseVersion(JdbcTemplate jdbc, UUID versionId, int chapterCount) {
        Instant now = Instant.now();
        for (int c = 1; c <= chapterCount; c++) {
            UUID chId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title, summary,
                        learning_objectives, topics_covered, estimated_learning_minutes, review_status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, '["Obj 1"]', '["Topic 1"]', 90, 'PENDING_REVIEW', ?, ?)
                    """, chId, versionId, chId, c, "Chapter " + c, "Summary " + c, now, now);

            for (int l = 1; l <= 2; l++) {
                UUID lessonId = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO public.lessons (id, chapter_id, lesson_order, title, content_markdown,
                            learning_objectives, review_status, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, '["LObj"]', 'PENDING_REVIEW', ?, ?)
                        """, lessonId, chId, l, "Ch" + c + " Lesson " + l, "## Body", now, now);

                jdbc.update("""
                        INSERT INTO public.learning_materials (id, lesson_id, material_order, material_type, title,
                            content_text, source_filename, source_reference, verification_status, created_at, updated_at)
                        VALUES (?, ?, 1, 'SLIDES', ?, 'Notes', ?, 'Slide 1', 'VERIFIED', ?, ?)
                        """, UUID.randomUUID(), lessonId, "Ch" + c + " Mat " + l, "deck" + c + ".pptx", now, now);
            }

            UUID quizId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title,
                        instructions_markdown, passing_score_percent, is_required, is_active, review_status, created_at, updated_at)
                    VALUES (?, ?, ?, 'QUIZ', ?, 'Answer all', 70, TRUE, TRUE, 'PENDING_REVIEW', ?, ?)
                    """, quizId, versionId, chId, "Ch" + c + " Quiz", now, now);

            for (int q = 1; q <= 3; q++) {
                UUID qId = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO public.assessment_questions (id, assessment_id, question_order, question_type,
                            prompt_markdown, points, explanation_markdown, is_active, created_at, updated_at)
                        VALUES (?, ?, ?, 'SINGLE_CHOICE', ?, 10.00, 'Exp', TRUE, ?, ?)
                        """, qId, quizId, q, "Ch" + c + " Q" + q, now, now);
                for (int o = 1; o <= 4; o++) {
                    jdbc.update("""
                            INSERT INTO public.question_options (id, question_id, option_order, option_text, is_correct, is_active, created_at)
                            VALUES (?, ?, ?, ?, ?, TRUE, ?)
                            """, UUID.randomUUID(), qId, o, "Opt " + o, o == 1, now);
                }
            }

            UUID probId = UUID.randomUUID();
            UUID subId = (c == 1) ? null : UUID.randomUUID(); // verify both null and non-null submission IDs
            if (subId != null) {
                jdbc.update("""
                        INSERT INTO public.coding_submissions (id, submission_kind, status, compiler_output, passed_count, total_count)
                        VALUES (?, 'ADMIN_VALIDATION', 'PASSED', '', 2, 2)
                        """, subId);
                jdbc.update("""
                        INSERT INTO public.coding_test_case_results (id, submission_id, case_order, is_public, outcome, actual_output_excerpt, execution_time_ms)
                        VALUES (?, ?, 1, TRUE, 'PASSED', '5', 12)
                        """, UUID.randomUUID(), subId);
                jdbc.update("""
                        INSERT INTO public.execution_jobs (id, submission_id, status, worker_id, attempt_count, max_attempts, created_at, updated_at)
                        VALUES (?, ?, 'COMPLETED', 'worker-1', 1, 3, ?, ?)
                        """, UUID.randomUUID(), subId, now, now);
            }
            jdbc.update("""
                    INSERT INTO public.coding_problems (id, chapter_id, title, prompt_markdown, input_format, output_format,
                        constraints_text, difficulty, starter_code, passing_score_percent, time_limit_ms, memory_limit_mb,
                        validation_status, validation_stage, last_validation_submission_id, last_validation_summary, created_at, updated_at)
                    VALUES (?, ?, ?, 'Prompt', 'In', 'Out', 'None', 'MEDIUM', 'class Main {}', 70, 2000, 256,
                        ?, 'COMPLETED', ?, 'Validated', ?, ?)
                    """, probId, chId, "Ch" + c + " Lab", subId == null ? "QUEUED" : "VALID", subId, now, now);
            jdbc.update("INSERT INTO public.coding_problem_solutions (problem_id, reference_solution_code) VALUES (?, ?)",
                    probId, "class Main { public static void main(String[] a) {} }");
            jdbc.update("""
                    INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at)
                    VALUES (?, ?, 1, TRUE, '1', '1', 50, ?)
                    """, UUID.randomUUID(), probId, now);
            jdbc.update("""
                    INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at)
                    VALUES (?, ?, 2, FALSE, '2', '2', 50, ?)
                    """, UUID.randomUUID(), probId, now);
            jdbc.update("""
                    INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title,
                        instructions_markdown, passing_score_percent, is_required, is_active, review_status, coding_problem_id, created_at, updated_at)
                    VALUES (?, ?, ?, 'CODING', ?, 'Solve', 70, TRUE, TRUE, 'PENDING_REVIEW', ?, ?, ?)
                    """, UUID.randomUUID(), versionId, chId, "Ch" + c + " Coding", probId, now, now);
        }
    }

    @Test
    void loadReviewChaptersExecutesConstantBatchedQueriesAcross1And9ChaptersAndPreservesAllRelations() {
        JdbcDataSource ds = createReviewStudioSchemaDataSource("review_batching_" + UUID.randomUUID());
        JdbcTemplate seedJdbc = new JdbcTemplate(ds);

        UUID v2Chapters = UUID.randomUUID();
        UUID v9Chapters = UUID.randomUUID();
        seedCourseVersion(seedJdbc, v2Chapters, 2);
        seedCourseVersion(seedJdbc, v9Chapters, 9);

        AtomicInteger queryCounter = new AtomicInteger(0);
        JdbcTemplate countingJdbc = spy(new JdbcTemplate(ds));
        org.mockito.Mockito.doAnswer(inv -> {
            queryCounter.incrementAndGet();
            return inv.callRealMethod();
        }).when(countingJdbc).query(any(String.class), any(org.springframework.jdbc.core.RowMapper.class), any());

        AiCourseStudioJdbcRepository repo = new AiCourseStudioJdbcRepository(countingJdbc, new ObjectMapper());

        queryCounter.set(0);
        List<AiCourseStudioDtos.ReviewStudioChapterDto> two = repo.loadReviewChapters(v2Chapters);
        int queriesFor2 = queryCounter.get();

        queryCounter.set(0);
        List<AiCourseStudioDtos.ReviewStudioChapterDto> nine = repo.loadReviewChapters(v9Chapters);
        int queriesFor9 = queryCounter.get();

        // Exact O(1) constant query count regardless of chapter/question/coding count (11 queries total)
        assertThat(queriesFor2).isEqualTo(11);
        assertThat(queriesFor9).isEqualTo(11);
        assertThat(two).hasSize(2);
        assertThat(nine).hasSize(9);

        // Verify full parent-child integrity on all 9 chapters
        for (int i = 0; i < 9; i++) {
            AiCourseStudioDtos.ReviewStudioChapterDto ch = nine.get(i);
            int num = i + 1;
            assertThat(ch.chapterOrder()).isEqualTo(num);
            assertThat(ch.title()).isEqualTo("Chapter " + num);
            assertThat(ch.lessons()).hasSize(2);
            assertThat(ch.lessons().get(0).materials()).hasSize(1);
            assertThat(ch.lessons().get(0).materials().get(0).sourceFilename()).isEqualTo("deck" + num + ".pptx");

            assertThat(ch.assessments()).hasSize(2);
            AiCourseStudioDtos.ReviewStudioAssessmentDto quiz = ch.assessments().stream()
                    .filter(a -> "QUIZ".equals(a.assessmentType())).findFirst().orElseThrow();
            assertThat(quiz.questions()).hasSize(3);
            assertThat(quiz.questions().get(0).options()).hasSize(4);

            AiCourseStudioDtos.ReviewStudioAssessmentDto coding = ch.assessments().stream()
                    .filter(a -> "CODING".equals(a.assessmentType())).findFirst().orElseThrow();
            AiCourseStudioDtos.ReviewStudioCodingProblemDto cp = coding.codingProblem();
            assertThat(cp).isNotNull();
            assertThat(cp.publicTestCases()).hasSize(1);
            assertThat(cp.hiddenTestCases()).hasSize(1);
            if (num == 1) {
                // Null submission ID handled cleanly
                assertThat(cp.latestValidationResults()).isEmpty();
                assertThat(cp.latestSubmissionStatus()).isNull();
                assertThat(cp.executionJobStatus()).isNull();
            } else {
                // Non-null validation results and statuses preserved from batched queries
                assertThat(cp.latestValidationResults()).hasSize(1);
                assertThat(cp.latestValidationResults().get(0).outcome()).isEqualTo("PASSED");
                assertThat(cp.latestSubmissionStatus()).isEqualTo("PASSED");
                assertThat(cp.executionJobStatus()).isEqualTo("COMPLETED");
            }
        }
    }

    @Test
    void getReviewStudioWorkspaceLoadsChaptersOnceAndSkipsExtractedText() {
        AdminCourseJdbcRepository courseRepo = mock(AdminCourseJdbcRepository.class);
        AdminCurriculumJdbcRepository curriculumRepo = mock(AdminCurriculumJdbcRepository.class);
        AdminAssessmentJdbcRepository assessmentRepo = mock(AdminAssessmentJdbcRepository.class);
        AiCourseStudioJdbcRepository aiStudioRepo = mock(AiCourseStudioJdbcRepository.class);
        AdminCodingValidationService codingVal = mock(AdminCodingValidationService.class);
        AiCourseGenerationService aiGenService = mock(AiCourseGenerationService.class);
        AdminCourseVersionService versionService = mock(AdminCourseVersionService.class);
        AuditService auditService = mock(AuditService.class);
        CodingAssessmentRepairJdbcRepository repairRepo = mock(CodingAssessmentRepairJdbcRepository.class);

        AdminReviewStudioService service = new AdminReviewStudioService(
                courseRepo, curriculumRepo, assessmentRepo, aiStudioRepo,
                codingVal, aiGenService, versionService, auditService, repairRepo);

        UUID courseId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Instant now = Instant.now();

        when(courseRepo.findVersionById(versionId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseVersionResponse(
                        versionId, courseId, 1, "OOP v1", "Desc", "AI_GENERATED",
                        "PENDING_REVIEW", "DRAFT", adminId, null, null, null, null, now, now)));
        when(courseRepo.findCourseById(courseId)).thenReturn(Optional.of(
                new CourseStudioDtos.CourseSummaryResponse(
                        courseId, "CSC2104", "Object Oriented Programming", "Desc",
                        adminId, "AI_GENERATED", "ACTIVE", now, now, 1, 1, "DRAFT")));

        List<AiCourseStudioDtos.ReviewStudioChapterDto> nineChapters = new ArrayList<>();
        for (int i = 1; i <= 9; i++) {
            UUID chId = UUID.randomUUID();
            UUID lId = UUID.randomUUID();
            UUID quizId = UUID.randomUUID();
            UUID codingAssmtId = UUID.randomUUID();
            UUID probId = UUID.randomUUID();

            List<AiCourseStudioDtos.ReviewStudioMaterialDto> mats = List.of(
                    new AiCourseStudioDtos.ReviewStudioMaterialDto(
                            UUID.randomUUID(), lId, 1, "SLIDES", "Deck " + i, null, "Summary",
                            "deck" + i + ".pptx", "Slide 1", "VERIFIED", now, now));
            List<AiCourseStudioDtos.ReviewStudioLessonDto> lessons = List.of(
                    new AiCourseStudioDtos.ReviewStudioLessonDto(
                            lId, chId, 1, "Lesson " + i, "## Body", List.of("Obj"),
                            "PENDING_REVIEW", null, null, mats, now, now));
            List<CourseStudioDtos.QuestionResponse> questions = List.of(
                    new CourseStudioDtos.QuestionResponse(
                            UUID.randomUUID(), quizId, 1, "SINGLE_CHOICE", "Q?",
                            BigDecimal.TEN, "Exp", true, now, now,
                            List.of(
                                    new CourseStudioDtos.QuestionOptionResponse(UUID.randomUUID(), UUID.randomUUID(), 1, "A", true, true, now),
                                    new CourseStudioDtos.QuestionOptionResponse(UUID.randomUUID(), UUID.randomUUID(), 2, "B", false, true, now))));
            AiCourseStudioDtos.ReviewStudioCodingProblemDto cp = new AiCourseStudioDtos.ReviewStudioCodingProblemDto(
                    probId, chId, "Lab " + i, "Prompt", "In", "Out", "Constraints", "MEDIUM",
                    "public class Main {}", "public class Main {}", 70, 2000, 256,
                    "VALID", "COMPLETED", "Passed", now,
                    List.of(new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), probId, 1, true, "1", "1", 50, now)),
                    List.of(new AiCourseStudioDtos.ReviewStudioCodingCaseDto(UUID.randomUUID(), probId, 2, false, "2", "2", 50, now)),
                    List.of(), now, now, "COMPLETED", "COMPLETED", false);

            List<AiCourseStudioDtos.ReviewStudioAssessmentDto> assessments = List.of(
                    new AiCourseStudioDtos.ReviewStudioAssessmentDto(
                            quizId, versionId, chId, "QUIZ", "Quiz " + i, "Instructions", 70,
                            true, true, "PENDING_REVIEW", null, null, null, null, questions, now, now),
                    new AiCourseStudioDtos.ReviewStudioAssessmentDto(
                            codingAssmtId, versionId, chId, "CODING", "Lab " + i, "Instructions", 70,
                            true, true, "PENDING_REVIEW", null, null, probId, cp, List.of(), now, now));

            nineChapters.add(new AiCourseStudioDtos.ReviewStudioChapterDto(
                    chId, versionId, chId, i, "Chapter " + i, "Summary " + i,
                    List.of("Obj " + i), List.of("Topic " + i), 90,
                    "PENDING_REVIEW", null, null, lessons, assessments, List.of(), now, now));
        }

        when(aiStudioRepo.loadReviewChapters(versionId)).thenReturn(nineChapters);
        when(aiStudioRepo.findLatestJobForVersion(versionId)).thenReturn(Optional.of(
                new AiCourseStudioJdbcRepository.JobRecord(
                        jobId, versionId, courseId, adminId, "GEMINI", "FULL_COURSE_DRAFT", null,
                        "COMPLETED", "PREPARING_REVIEW_STUDIO", "Done", 9, 9,
                        "English", "University undergraduate", "Java 21", true, false,
                        null, null, now, now, now)));
        when(aiGenService.getJobStatus(jobId)).thenReturn(
                new AiCourseStudioDtos.AiCourseGenerationStatusResponse(
                        jobId, courseId, versionId, "FULL_COURSE_DRAFT", null,
                        "COMPLETED", "PREPARING_REVIEW_STUDIO", "Done", 9, 9,
                        "English", "University undergraduate", "Java 21", true, false,
                        "GEMINI", null, null, null, List.of(), now, now, now));

        AiCourseStudioDtos.ReviewStudioWorkspaceResponse workspace =
                service.getReviewStudioWorkspace(versionId, adminId);

        assertThat(workspace.chapters()).hasSize(9);
        assertThat(workspace.summary().chaptersTotal()).isEqualTo(9);
        assertThat(workspace.summary().lessonsTotal()).isEqualTo(9);
        assertThat(workspace.summary().quizzesTotal()).isEqualTo(9);
        assertThat(workspace.summary().codingTotal()).isEqualTo(9);

        verify(aiStudioRepo, times(1)).loadReviewChapters(versionId);
        verify(codingVal, never()).syncAndGetValidationStatus(any(), any());
        verify(aiStudioRepo, never()).listJobSources(any());
    }

    @Test
    void adminAiCourseStudioControllerEnforcesAdminRoleAnnotation() {
        PreAuthorize preAuth = AdminAiCourseStudioController.class.getAnnotation(PreAuthorize.class);
        assertThat(preAuth).isNotNull();
        assertThat(preAuth.value()).isEqualTo("hasRole('ADMIN')");
    }
}
