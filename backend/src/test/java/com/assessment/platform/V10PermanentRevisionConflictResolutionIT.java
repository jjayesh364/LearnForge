package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.assessment.platform.ai.AiProvider;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.repository.AssessmentRevisionJdbcRepository;
import com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository;
import com.assessment.platform.service.AdminCodingValidationService;
import com.assessment.platform.service.AdminCourseVersionService;
import com.assessment.platform.service.AdminReviewStudioService;
import com.assessment.platform.service.AiCourseGenerationService;
import com.assessment.platform.service.AssessmentRevisionService;
import com.assessment.platform.service.AssessmentThreeWayMerge;
import com.assessment.platform.service.CodingAssessmentRepairService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Disposable PostgreSQL 16 verification of V10 permanent content-revision tracking,
 * 3-way conflict resolution, platform-wide QUIZ + CODING support, concurrency, and RLS.
 */
@Testcontainers(disabledWithoutDocker = true)
class V10PermanentRevisionConflictResolutionIT {

    private static final String MIGRATOR = "migv10_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP = "appv10_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT = "stuv10_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY = "facv10_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER = "wrkv10_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_v10_revision")
            .withUsername("postgres").withPassword("postgres_v10_revision");

    @BeforeAll
    static void migrateDisposableDatabase() throws Exception {
        try (Connection c = dba(); Statement s = c.createStatement()) {
            role(s, "assessment_migrator", MIGRATOR);
            role(s, "assessment_app", APP);
            role(s, "assessment_student", STUDENT);
            role(s, "assessment_faculty", FACULTY);
            role(s, "assessment_worker", WORKER);
            s.execute("CREATE ROLE assessment_proc_owner NOLOGIN NOINHERIT NOSUPERUSER NOBYPASSRLS");
            s.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
            s.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator");
            s.execute("GRANT USAGE ON SCHEMA public TO assessment_app, assessment_student, assessment_faculty, assessment_worker, assessment_proc_owner");
            s.execute("CREATE SCHEMA security_internal AUTHORIZATION assessment_migrator");
            s.execute("REVOKE ALL ON SCHEMA security_internal FROM PUBLIC");
            s.execute("GRANT USAGE ON SCHEMA security_internal TO assessment_app, assessment_student, assessment_faculty, assessment_proc_owner");
            s.execute("CREATE EXTENSION pgcrypto WITH SCHEMA security_internal");
            s.execute("REVOKE ALL ON ALL FUNCTIONS IN SCHEMA security_internal FROM PUBLIC");
            s.execute("GRANT EXECUTE ON FUNCTION security_internal.hmac(bytea, bytea, text) TO assessment_proc_owner");
        }
        Flyway.configure().dataSource(PG.getJdbcUrl(), "assessment_migrator", MIGRATOR)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql").load().migrate();
    }

    @Test
    void v10EnforcesRlsAndLeastPrivilegeOnPlatformWideRevisionTables() throws Exception {
        try (Connection c = dba(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("""
                SELECT relname, relrowsecurity, relforcerowsecurity FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE n.nspname='public' AND relname IN ('assessment_revisions','assessment_repair_proposals') ORDER BY relname""")) {
            int count = 0;
            while (rs.next()) {
                assertTrue(rs.getBoolean(2));
                assertTrue(rs.getBoolean(3));
                count++;
            }
            assertEquals(2, count);
        }
        try (Connection c = dba(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("""
                SELECT count(*) FROM information_schema.table_privileges WHERE table_schema='public'
                AND table_name IN ('assessment_revisions','assessment_repair_proposals','coding_assessment_repair_proposals')
                AND grantee IN ('PUBLIC','assessment_student','assessment_faculty','assessment_worker','assessment_proc_owner')""")) {
            rs.next();
            assertEquals(0, rs.getInt(1));
        }
    }

    @Test
    void codingThreeWayMergeHandlesUnrelatedEditsSameValueConflictsAndConcurrentAdmins() throws Exception {
        UUID admin1 = UUID.randomUUID(), admin2 = UUID.randomUUID(), course = UUID.randomUUID(), version = UUID.randomUUID();
        UUID chapter = UUID.randomUUID(), problem = UUID.randomUUID(), assessment = UUID.randomUUID();
        UUID pubCase = UUID.randomUUID(), hidCase = UUID.randomUUID(), sub = UUID.randomUUID();
        String starter = "public class Main { public static void main(String[] args){} }";
        String ref1 = "public class Main { public static void main(String[] args){ System.out.println(\"Characters: 43\\nWords: 5\"); } }";
        String hiddenInput = "Object Oriented Programming\nCSC2104 Streams";

        try (Connection c = dba(); Statement s = c.createStatement()) {
            s.execute("INSERT INTO public.users (id,name,email,password_hash,role,status,must_change_password,created_at,updated_at) VALUES "
                    + "('" + admin1 + "','A1','v10a1" + admin1.toString().substring(0, 6) + "@unit.test','x','ADMIN','ACTIVE',false,NOW(),NOW()),"
                    + "('" + admin2 + "','A2','v10a2" + admin2.toString().substring(0, 6) + "@unit.test','x','ADMIN','ACTIVE',false,NOW(),NOW())");
            s.execute("INSERT INTO public.courses (id,code,title,owner_admin_user_id,status) VALUES ('" + course + "','V10C" + course.toString().substring(0, 4) + "','V10','" + admin1 + "','ACTIVE')");
            s.execute("INSERT INTO public.course_versions (id,course_id,version_number,title,status,created_by_user_id) VALUES ('" + version + "','" + course + "',1,'V10','DRAFT','" + admin1 + "')");
            s.execute("INSERT INTO public.chapters (id,course_version_id,lineage_id,chapter_order,title) VALUES ('" + chapter + "','" + version + "',gen_random_uuid(),1,'C1')");
            s.execute("INSERT INTO public.coding_problems (id,chapter_id,title,prompt_markdown,input_format,output_format,constraints_text,difficulty,starter_code,passing_score_percent,time_limit_ms,memory_limit_mb,created_by_user_id,created_at,updated_at) VALUES ('"
                    + problem + "','" + chapter + "','Original Title','Original Prompt','In','Out','Cons','MEDIUM','" + starter + "',70,2000,256,'" + admin1 + "',NOW(),NOW())");
            s.execute("INSERT INTO public.coding_problem_solutions (problem_id,reference_solution_code,updated_by_user_id,created_at,updated_at) VALUES ('" + problem + "','" + ref1.replace("'", "''") + "','" + admin1 + "',NOW(),NOW())");
            s.execute("INSERT INTO public.assessments (id,course_version_id,chapter_id,assessment_type,title,coding_problem_id,passing_score_percent,is_required,is_active,created_at,updated_at) VALUES ('"
                    + assessment + "','" + version + "','" + chapter + "','CODING','Original Title','" + problem + "',70,true,true,NOW(),NOW())");
            s.execute("INSERT INTO public.coding_test_cases (id,problem_id,case_order,is_public,input_data,expected_output,weight,created_at) VALUES "
                    + "('" + pubCase + "','" + problem + "',1,true,'Hello World\nJava File Handling','Characters: 30\nWords: 5',50,NOW()),"
                    + "('" + hidCase + "','" + problem + "',2,false,'" + hiddenInput + "','Characters: 41\nWords: 5',50,NOW())");
            s.execute("INSERT INTO public.coding_submissions (id,problem_id,student_user_id,file_name,source_code,idempotency_key,status,passed_count,total_count,score_percent,passed,submitted_at,submission_kind) VALUES ('"
                    + sub + "','" + problem + "','" + admin1 + "','Main.java','public class Main{}','idem-v10-" + sub + "','FAILED',1,2,50,false,NOW(),'ADMIN_VALIDATION')");
            s.execute("INSERT INTO public.coding_test_case_results (id,submission_id,test_case_id,case_order,is_public,outcome,passed,weight) VALUES "
                    + "(gen_random_uuid(),'" + sub + "','" + pubCase + "',1,true,'PASSED',true,50),"
                    + "(gen_random_uuid(),'" + sub + "','" + hidCase + "',2,false,'WRONG_ANSWER',false,50)");
        }

        DriverManagerDataSource appDs = new DriverManagerDataSource(PG.getJdbcUrl(), "assessment_app", APP);
        JdbcTemplate jdbc = new JdbcTemplate(appDs);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        AiCourseStudioJdbcRepository studioRepo = new AiCourseStudioJdbcRepository(jdbc, mapper);
        CodingAssessmentRepairJdbcRepository repairRepo = new CodingAssessmentRepairJdbcRepository(jdbc, mapper);
        AuditService audit = Mockito.mock(AuditService.class);
        AdminReviewStudioService reviewService = new AdminReviewStudioService(
                new AdminCourseJdbcRepository(jdbc), new AdminCurriculumJdbcRepository(jdbc), new AdminAssessmentJdbcRepository(jdbc),
                studioRepo, Mockito.mock(AdminCodingValidationService.class), Mockito.mock(AiCourseGenerationService.class),
                Mockito.mock(AdminCourseVersionService.class), audit, repairRepo);
        CodingAssessmentRepairService repairService = new CodingAssessmentRepairService(
                studioRepo, repairRepo, Mockito.mock(AiProvider.class), reviewService, audit);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(appDs));

        // 1. Create proposal changing Hidden Case #2 expected output (41 -> 43)
        AiCourseStudioDtos.SaveFullCodingProblemRequest fixHidden = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "Original Title", "Original Prompt", "In", "Out", "Cons", "MEDIUM",
                starter, ref1, 70, 2000, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "Hello World\nJava File Handling", "Characters: 30\nWords: 5", 50)),
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, hiddenInput, "Characters: 43\nWords: 5", 50)));
        var proposal1 = tx.execute(st -> repairService.manual(
                problem, new AiCourseStudioDtos.CreateManualCodingRepairProposalRequest("HIDDEN_TEST_CASES", fixHidden), admin1, "127.0.0.1"));
        assertEquals(1L, proposal1.baseRevisionNumber());

        // 2. Worker validation progress/outcome updates must NOT increment content_revision
        long revBeforeValidation = repairRepo.findContentRevision(problem);
        tx.executeWithoutResult(st -> {
            studioRepo.updateCodingProblemValidationProgress(problem, "Queued in worker");
            studioRepo.updateCodingProblemValidationOutcome(problem, "INVALID", "Hidden case failed");
        });
        assertEquals(revBeforeValidation, repairRepo.findContentRevision(problem));
        assertFalse(repairRepo.isLatestValidationCurrent(problem));

        // 3. Another Admin manually edits an unrelated field (title + timeLimitMs) -> content_revision advances to 2
        AiCourseStudioDtos.SaveFullCodingProblemRequest unrelatedEdit = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "Updated Title By Admin 2", "Original Prompt", "In", "Out", "Cons", "MEDIUM",
                starter, ref1, 70, 1500, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "Hello World\nJava File Handling", "Characters: 30\nWords: 5", 50)),
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, hiddenInput, "Characters: 41\nWords: 5", 50)));
        var afterManual = tx.execute(st -> reviewService.saveFullCodingProblem(problem, unrelatedEdit, admin2, "127.0.0.1"));

        // Stale proposal must NEVER silently overwrite newer revision
        assertThrows(ResourceConflictException.class, () ->
                tx.executeWithoutResult(st -> repairService.accept(proposal1.id(), afterManual.updatedAt(), admin1, "127.0.0.1")));

        // 3. Refresh detects REBASE_AVAILABLE, persists conflict report (survives reload!)
        var refreshed = tx.execute(st -> repairService.refresh(proposal1.id(), admin1, "127.0.0.1"));
        assertEquals("REBASE_AVAILABLE", refreshed.status());
        assertFalse(refreshed.conflictReport().hasConflicts());
        assertThat(refreshed.conflictReport().changedInCurrent()).contains("title", "timeLimitMs");
        assertThat(refreshed.conflictReport().autoMergedFields()).contains("hiddenTestCases");
        assertEquals("REBASE_AVAILABLE", repairService.pendingProposal(problem).orElseThrow().status());

        // 4. Safe rebase preserves Admin 2's title & timeLimitMs while keeping Hidden Case #2 fix
        var rebased = tx.execute(st -> repairService.rebase(proposal1.id(), afterManual.updatedAt(), admin1, "127.0.0.1"));
        assertEquals("PENDING", rebased.status());
        assertEquals(2L, rebased.baseRevisionNumber());
        assertEquals("Updated Title By Admin 2", rebased.proposedAssessment().title());
        assertEquals(1500, rebased.proposedAssessment().timeLimitMs());
        assertEquals("Characters: 43\nWords: 5", rebased.proposedAssessment().hiddenTestCases().get(0).expectedOutput());

        // 5. Concurrent Admins attempting to accept the same proposal: first succeeds, second fails with 409
        var accepted = tx.execute(st -> repairService.accept(rebased.id(), afterManual.updatedAt(), admin1, "127.0.0.1"));
        assertEquals("Characters: 43\nWords: 5", accepted.hiddenTestCases().get(0).expectedOutput());
        assertEquals("Updated Title By Admin 2", accepted.title());
        assertThrows(ResourceConflictException.class, () ->
                tx.executeWithoutResult(st -> repairService.accept(rebased.id(), afterManual.updatedAt(), admin2, "127.0.0.1")));

        // 6. Real conflict: both current and proposal change promptMarkdown to DIFFERENT values -> CONFLICT_REVIEW_REQUIRED
        AiCourseStudioDtos.SaveFullCodingProblemRequest baseForConflict = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                accepted.title(), accepted.promptMarkdown(), "In", "Out", "Cons", "MEDIUM",
                starter, ref1, 70, 1500, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "Hello World\nJava File Handling", "Characters: 30\nWords: 5", 50)),
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, hiddenInput, "Characters: 43\nWords: 5", 50)));
        AiCourseStudioDtos.SaveFullCodingProblemRequest proposalPromptEdit = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                accepted.title(), "Prompt From Proposal", "In", "Out", "Cons", "MEDIUM",
                starter, ref1, 70, 1500, 256,
                baseForConflict.publicTestCases(), baseForConflict.hiddenTestCases());
        var conflictProposal = tx.execute(st -> repairService.manual(
                problem, new AiCourseStudioDtos.CreateManualCodingRepairProposalRequest("PROBLEM_STATEMENT", proposalPromptEdit), admin1, "127.0.0.1"));

        AiCourseStudioDtos.SaveFullCodingProblemRequest concurrentPromptEdit = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                accepted.title(), "Prompt From Admin 2", "In", "Out", "Cons", "MEDIUM",
                starter, ref1, 70, 1500, 256,
                baseForConflict.publicTestCases(), baseForConflict.hiddenTestCases());
        var afterConflictEdit = tx.execute(st -> reviewService.saveFullCodingProblem(problem, concurrentPromptEdit, admin2, "127.0.0.1"));

        // Auto-rebase without resolution must fail with ResourceConflictException & mark CONFLICT_REVIEW_REQUIRED
        assertThrows(ResourceConflictException.class, () ->
                tx.executeWithoutResult(st -> repairService.rebase(conflictProposal.id(), afterConflictEdit.updatedAt(), admin1, "127.0.0.1")));
        var reloadedConflict = repairService.pendingProposal(problem).orElseThrow();
        assertEquals("CONFLICT_REVIEW_REQUIRED", reloadedConflict.status());
        assertThat(reloadedConflict.conflictReport().conflictedFields()).hasSize(1);
        assertEquals("problemStatement", reloadedConflict.conflictReport().conflictedFields().get(0).field());

        // Resolving conflict explicitly with PROPOSED allows rebase -> accept
        var resolvedRebase = tx.execute(st -> repairService.rebase(
                conflictProposal.id(), afterConflictEdit.updatedAt(), Map.of("problemStatement", "PROPOSED"), admin1, "127.0.0.1"));
        assertEquals("PENDING", resolvedRebase.status());
        assertEquals("Prompt From Proposal", resolvedRebase.proposedAssessment().promptMarkdown());

        // Historical coding_test_case_results remain intact
        try (Connection c = dba(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM public.coding_test_case_results r JOIN public.coding_test_cases tc ON tc.id=r.test_case_id WHERE tc.problem_id='" + problem + "'")) {
            rs.next();
            assertEquals(2, rs.getInt(1));
        }
    }

    @Test
    void quizAssessmentsSupportRevisionTrackingThreeWayMergeAndConflictResolution() throws Exception {
        UUID admin = UUID.randomUUID(), course = UUID.randomUUID(), version = UUID.randomUUID();
        UUID chapter = UUID.randomUUID(), quizAssessment = UUID.randomUUID(), qId = UUID.randomUUID();
        try (Connection c = dba(); Statement s = c.createStatement()) {
            s.execute("INSERT INTO public.users (id,name,email,password_hash,role,status,must_change_password,created_at,updated_at) VALUES ('"
                    + admin + "','Admin','v10q" + admin.toString().substring(0, 6) + "@unit.test','x','ADMIN','ACTIVE',false,NOW(),NOW())");
            s.execute("INSERT INTO public.courses (id,code,title,owner_admin_user_id,status) VALUES ('" + course + "','V10Q" + course.toString().substring(0, 4) + "','V10Q','" + admin + "','ACTIVE')");
            s.execute("INSERT INTO public.course_versions (id,course_id,version_number,title,status,created_by_user_id) VALUES ('" + version + "','" + course + "',1,'V10Q','DRAFT','" + admin + "')");
            s.execute("INSERT INTO public.chapters (id,course_version_id,lineage_id,chapter_order,title) VALUES ('" + chapter + "','" + version + "',gen_random_uuid(),1,'C1')");
            s.execute("INSERT INTO public.assessments (id,course_version_id,chapter_id,assessment_type,title,instructions_markdown,passing_score_percent,is_required,is_active,created_at,updated_at) VALUES ('"
                    + quizAssessment + "','" + version + "','" + chapter + "','QUIZ','Java Quiz','Answer all',70,true,true,NOW(),NOW())");
            s.execute("INSERT INTO public.assessment_questions (id,assessment_id,question_order,question_type,prompt_markdown,points,explanation_markdown,is_active,created_at,updated_at) VALUES ('"
                    + qId + "','" + quizAssessment + "',1,'SINGLE_CHOICE','What is 2+2?',10,'Basic math',true,NOW(),NOW())");
            s.execute("INSERT INTO public.question_options (id,question_id,option_order,option_text,is_correct,is_active,created_at) VALUES "
                    + "(gen_random_uuid(),'" + qId + "',1,'4',true,true,NOW()),"
                    + "(gen_random_uuid(),'" + qId + "',2,'5',false,true,NOW())");
        }

        DriverManagerDataSource appDs = new DriverManagerDataSource(PG.getJdbcUrl(), "assessment_app", APP);
        JdbcTemplate jdbc = new JdbcTemplate(appDs);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        AssessmentRevisionJdbcRepository quizRepo = new AssessmentRevisionJdbcRepository(jdbc, mapper);
        AssessmentRevisionService quizService = new AssessmentRevisionService(quizRepo, Mockito.mock(AuditService.class));
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(appDs));

        var initial = quizRepo.findAssessmentState(quizAssessment).orElseThrow();
        var proposedQuiz = new AssessmentThreeWayMerge.AssessmentSnapshot(
                "Java Quiz", "Answer all carefully", 80, "PENDING_REVIEW", initial.snapshot().questions());
        var quizProposal = tx.execute(st -> quizService.createManualProposal(
                quizAssessment, new AiCourseStudioDtos.CreateManualAssessmentRepairProposalRequest(proposedQuiz), admin, "127.0.0.1"));

        // Direct update advances content_revision on assessments
        jdbc.update("UPDATE public.assessments SET title = 'Java Quiz v2', content_revision = content_revision + 1, updated_at = updated_at + INTERVAL '5 seconds' WHERE id = ?", quizAssessment);
        var updatedState = quizRepo.findAssessmentState(quizAssessment).orElseThrow();

        // Stale quiz proposal cannot be accepted directly
        assertThrows(ResourceConflictException.class, () ->
                tx.executeWithoutResult(st -> quizService.accept(quizProposal.id(), updatedState.updatedAt(), admin, "127.0.0.1")));

        // Safe rebase preserves 'Java Quiz v2' and retains passingScorePercent=80 & instructionsMarkdown
        var rebasedQuiz = tx.execute(st -> quizService.rebase(
                quizProposal.id(), updatedState.updatedAt(), Map.of(), admin, "127.0.0.1"));
        assertEquals("PENDING", rebasedQuiz.status());
        assertEquals("Java Quiz v2", rebasedQuiz.proposedAssessment().title());
        assertEquals(80, rebasedQuiz.proposedAssessment().passingScorePercent());

        long rev = tx.execute(st -> quizService.accept(rebasedQuiz.id(), updatedState.updatedAt(), admin, "127.0.0.1"));
        assertEquals(3L, rev);
        assertThat(quizService.revisions(quizAssessment)).hasSize(1);
    }

    private static Connection dba() throws SQLException {
        return DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
    }

    private static void role(Statement s, String name, String password) throws SQLException {
        s.execute("CREATE ROLE " + name + " LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + password + "'");
    }
}
