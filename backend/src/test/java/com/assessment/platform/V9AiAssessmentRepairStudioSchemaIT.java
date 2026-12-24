package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.assessment.platform.audit.AuditService;
import com.assessment.platform.ai.AiProvider;
import com.assessment.platform.dto.AiCourseStudioDtos;
import com.assessment.platform.exception.ResourceConflictException;
import com.assessment.platform.exception.ResourceNotFoundException;
import com.assessment.platform.repository.AdminAssessmentJdbcRepository;
import com.assessment.platform.repository.AdminCourseJdbcRepository;
import com.assessment.platform.repository.AdminCurriculumJdbcRepository;
import com.assessment.platform.repository.AiCourseStudioJdbcRepository;
import com.assessment.platform.repository.CodingAssessmentRepairJdbcRepository;
import com.assessment.platform.service.AdminCodingValidationService;
import com.assessment.platform.service.AdminCourseVersionService;
import com.assessment.platform.service.AdminReviewStudioService;
import com.assessment.platform.service.AiCourseGenerationService;
import com.assessment.platform.service.CodingAssessmentRepairService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Disposable PostgreSQL 16 verification of V9 repair persistence and least-privilege controls. */
@Testcontainers(disabledWithoutDocker = true)
class V9AiAssessmentRepairStudioSchemaIT {
    private static final String MIGRATOR = "migv9_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP = "appv9_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT = "stuv9_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY = "facv9_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER = "wrkv9_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_v9_repair")
            .withUsername("postgres").withPassword("postgres_v9_repair");

    @BeforeAll
    static void migrateDisposableDatabase() throws Exception {
        try (Connection c = dba(); Statement s = c.createStatement()) {
            role(s, "assessment_migrator", MIGRATOR);
            role(s, "assessment_app", APP); role(s, "assessment_student", STUDENT);
            role(s, "assessment_faculty", FACULTY); role(s, "assessment_worker", WORKER);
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
    void v9CreatesRepairTablesForcedRlsAndLeastPrivilegeGrants() throws Exception {
        try (Connection c = dba(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("""
                SELECT relname, relrowsecurity, relforcerowsecurity FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE n.nspname='public' AND relname IN ('coding_assessment_repair_proposals','coding_assessment_revisions','coding_assessment_revision_validation_runs') ORDER BY relname""")) {
            int count = 0; while (rs.next()) { assertThat(rs.getBoolean(2)).isTrue(); assertThat(rs.getBoolean(3)).isTrue(); count++; }
            assertThat(count).isEqualTo(3);
        }
        try (Connection c = dba(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("""
                SELECT count(*) FROM information_schema.table_privileges WHERE table_schema='public'
                AND table_name IN ('coding_assessment_repair_proposals','coding_assessment_revisions','coding_assessment_revision_validation_runs')
                AND grantee IN ('PUBLIC','assessment_student','assessment_faculty','assessment_worker','assessment_proc_owner')""")) {
            rs.next(); assertThat(rs.getInt(1)).isZero();
        }
    }

    @Test
    void v9EnforcesSinglePendingProposalRevisionPointerAndSubmissionBinding() throws Exception {
        UUID admin = UUID.randomUUID(), course = UUID.randomUUID(), version = UUID.randomUUID(), chapter = UUID.randomUUID(), problem = UUID.randomUUID(), revision = UUID.randomUUID();
        try (Connection c = dba(); Statement s = c.createStatement()) {
            s.execute("INSERT INTO public.users (id,name,email,password_hash,role,status,must_change_password,created_at,updated_at) VALUES ('"+admin+"','Admin','v9admin@unit.test','x','ADMIN','ACTIVE',false,NOW(),NOW())");
            s.execute("INSERT INTO public.courses (id,code,title,owner_admin_user_id,status) VALUES ('"+course+"','V9','V9','"+admin+"','ACTIVE')");
            s.execute("INSERT INTO public.course_versions (id,course_id,version_number,title,status,created_by_user_id) VALUES ('"+version+"','"+course+"',1,'V9','DRAFT','"+admin+"')");
            s.execute("INSERT INTO public.chapters (id,course_version_id,lineage_id,chapter_order,title) VALUES ('"+chapter+"','"+version+"',gen_random_uuid(),1,'C1')");
            s.execute("INSERT INTO public.coding_problems (id,chapter_id,title,prompt_markdown,starter_code,passing_score_percent,created_by_user_id,created_at,updated_at) VALUES ('"+problem+"','"+chapter+"','P','Prompt','public class Main { public static void main(String[] args){} }',70,'"+admin+"',NOW(),NOW())");
            s.execute("INSERT INTO public.coding_assessment_revisions (id,problem_id,course_version_id,revision_number,source,changed_fields,validation_status,approval_status,snapshot,actor_user_id) VALUES ('"+revision+"','"+problem+"','"+version+"',1,'MANUAL','[]','UNVALIDATED','PENDING','{}','"+admin+"')");
            s.execute("UPDATE public.coding_problems SET active_repair_revision_id='"+revision+"' WHERE id='"+problem+"'");
            s.execute("INSERT INTO public.coding_assessment_repair_proposals (id,problem_id,base_updated_at,correction_scope,source,status,proposed_snapshot,changed_fields,created_by_user_id) VALUES (gen_random_uuid(),'"+problem+"',NOW(),'ENTIRE_ASSESSMENT','MANUAL','PENDING','{}','[]','"+admin+"')");
            assertThrows(SQLException.class, () -> s.execute("INSERT INTO public.coding_assessment_repair_proposals (id,problem_id,base_updated_at,correction_scope,source,status,proposed_snapshot,changed_fields,created_by_user_id) VALUES (gen_random_uuid(),'"+problem+"',NOW(),'ENTIRE_ASSESSMENT','MANUAL','PENDING','{}','[]','"+admin+"')"));
            try (ResultSet rs = s.executeQuery("SELECT active_repair_revision_id FROM public.coding_problems WHERE id='"+problem+"'")) { rs.next(); assertThat(rs.getObject(1)).isEqualTo(revision); }
        }
    }

    @Test
    void nonAppRolesAreDeniedDirectAccessToAllV9Tables() throws Exception {
        for (String[] roleCreds : List.of(
                new String[]{"assessment_student", STUDENT},
                new String[]{"assessment_faculty", FACULTY},
                new String[]{"assessment_worker", WORKER})) {
            try (Connection c = DriverManager.getConnection(PG.getJdbcUrl(), roleCreds[0], roleCreds[1]);
                 Statement s = c.createStatement()) {
                for (String table : List.of(
                        "public.coding_assessment_repair_proposals",
                        "public.coding_assessment_revisions",
                        "public.coding_assessment_revision_validation_runs")) {
                    SQLException ex = assertThrows(SQLException.class, () -> s.executeQuery("SELECT 1 FROM " + table + " LIMIT 1"));
                    assertEquals("42501", ex.getSQLState(), roleCreds[0] + " must be denied SELECT on " + table);
                }
            }
        }
    }

    @Test
    void appRoleRepositoryRoundTripImmutabilityAndStaleRevisionBindingWorkOnPostgres16() throws Exception {
        UUID admin = UUID.randomUUID(), course = UUID.randomUUID(), version = UUID.randomUUID();
        UUID chapter = UUID.randomUUID(), problem = UUID.randomUUID(), assessment = UUID.randomUUID();
        UUID subA = UUID.randomUUID(), subB = UUID.randomUUID();
        Instant initialUpdatedAt;
        try (Connection c = dba(); Statement s = c.createStatement()) {
            s.execute("INSERT INTO public.users (id,name,email,password_hash,role,status,must_change_password,created_at,updated_at) VALUES ('"
                    + admin + "','Admin','v9repo" + admin.toString().substring(0, 6) + "@unit.test','x','ADMIN','ACTIVE',false,NOW(),NOW())");
            s.execute("INSERT INTO public.courses (id,code,title,owner_admin_user_id,status) VALUES ('"
                    + course + "','V9R" + course.toString().substring(0, 4) + "','V9R','" + admin + "','ACTIVE')");
            s.execute("INSERT INTO public.course_versions (id,course_id,version_number,title,status,created_by_user_id) VALUES ('"
                    + version + "','" + course + "',1,'V9R','DRAFT','" + admin + "')");
            s.execute("INSERT INTO public.chapters (id,course_version_id,lineage_id,chapter_order,title,learning_objectives) VALUES ('"
                    + chapter + "','" + version + "',gen_random_uuid(),1,'C1','[\"Obj 1\",\"Obj 2\"]'::jsonb)");
            s.execute("INSERT INTO public.coding_problems (id,chapter_id,title,prompt_markdown,starter_code,passing_score_percent,created_by_user_id,created_at,updated_at) VALUES ('"
                    + problem + "','" + chapter + "','P','Prompt','public class Main { public static void main(String[] args){} }',70,'" + admin + "',NOW(),NOW())");
            s.execute("INSERT INTO public.assessments (id,course_version_id,chapter_id,assessment_type,title,coding_problem_id,passing_score_percent,is_required,is_active,created_at,updated_at) VALUES ('"
                    + assessment + "','" + version + "','" + chapter + "','CODING','Lab','" + problem + "',70,true,true,NOW(),NOW())");
            s.execute("INSERT INTO public.coding_submissions (id,problem_id,student_user_id,file_name,source_code,idempotency_key,status,passed_count,total_count,score_percent,passed,submitted_at,submission_kind) VALUES ('"
                    + subA + "','" + problem + "','" + admin + "','Main.java','public class Main{}','idem-a-" + subA + "','QUEUED',0,2,0,false,NOW(),'ADMIN_VALIDATION')");
            s.execute("INSERT INTO public.coding_submissions (id,problem_id,student_user_id,file_name,source_code,idempotency_key,status,passed_count,total_count,score_percent,passed,submitted_at,submission_kind) VALUES ('"
                    + subB + "','" + problem + "','" + admin + "','Main.java','public class Main{}','idem-b-" + subB + "','PASSED',2,2,100,true,NOW(),'ADMIN_VALIDATION')");
            try (ResultSet rs = s.executeQuery("SELECT updated_at FROM public.coding_problems WHERE id='" + problem + "'")) {
                rs.next();
                initialUpdatedAt = rs.getTimestamp(1).toInstant();
            }
        }

        DriverManagerDataSource appDs = new DriverManagerDataSource(PG.getJdbcUrl(), "assessment_app", APP);
        CodingAssessmentRepairJdbcRepository repo = new CodingAssessmentRepairJdbcRepository(
                new JdbcTemplate(appDs), new ObjectMapper().findAndRegisterModules());
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(appDs));

        AiCourseStudioDtos.SaveFullCodingProblemRequest snapA = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "Lab A", "Prompt A", "In", "Out", "Cons", "MEDIUM",
                "public class Main { public static void main(String[] args){} }",
                "public class Main { public static void main(String[] args){ System.out.println(1); } }",
                70, 2000, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "1", "1", 1)),
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, "2", "2", 1)));
        AiCourseStudioDtos.SaveFullCodingProblemRequest snapB = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "Lab B", "Prompt B", "In", "Out", "Cons", "MEDIUM",
                "public class Main { public static void main(String[] args){} }",
                "public class Main { public static void main(String[] args){ System.out.println(2); } }",
                70, 2000, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "1", "2", 1)),
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, "2", "2", 1)));

        UUID proposalId = UUID.randomUUID();
        tx.executeWithoutResult(status -> {
            repo.assertCurrent(problem, initialUpdatedAt);
            assertThrows(ResourceConflictException.class, () -> repo.assertCurrent(problem, initialUpdatedAt.plusSeconds(1)));
            assertThrows(ResourceNotFoundException.class, () -> repo.assertCurrent(UUID.randomUUID(), initialUpdatedAt));
            repo.insertProposal(proposalId, problem, initialUpdatedAt, "ENTIRE_ASSESSMENT", "AI", snapA, List.of("title"), admin);
            assertTrue(repo.hasPendingProposal(problem));
            assertEquals("PENDING", repo.findProposal(proposalId).orElseThrow().status());
            assertEquals(proposalId, repo.findPendingProposalByProblemId(problem).orElseThrow().id());
            var aiCtx = repo.findRepairAiContext(problem).orElseThrow();
            assertThat(aiCtx.courseCode()).startsWith("V9R");
            assertThat(aiCtx.chapterObjectives()).containsExactly("Obj 1", "Obj 2");
        });

        // Revision A inserted and activated; submission A bound
        AiCourseStudioDtos.CodingAssessmentRevisionDto revA = tx.execute(status -> {
            AiCourseStudioDtos.CodingAssessmentRevisionDto r = repo.insertRevision(problem, version, "AI", List.of("title"), "UNVALIDATED", admin, snapA);
            repo.makeActive(problem, r.id());
            repo.resolveProposal(proposalId, "ACCEPTED", admin);
            assertThrows(ResourceConflictException.class, () -> repo.resolveProposal(proposalId, "REJECTED", admin));
            repo.bindValidationSubmission(problem, subA);
            return r;
        });
        assertTrue(repo.findPendingProposalByProblemId(problem).isEmpty());
        assertFalse(repo.approveActiveRevisionIfValid(problem), "Unvalidated revision must not approve");
        assertEquals(1, revA.revisionNumber());
        assertTrue(repo.isSubmissionCurrentForProblem(problem, subA));

        // Revision B becomes active BEFORE submission A finishes
        AiCourseStudioDtos.CodingAssessmentRevisionDto revB = tx.execute(status -> {
            AiCourseStudioDtos.CodingAssessmentRevisionDto r = repo.insertRevision(problem, version, "MANUAL", List.of("referenceSolution"), "UNVALIDATED", admin, snapB);
            repo.makeActive(problem, r.id());
            return r;
        });
        assertEquals(2, revB.revisionNumber());
        assertFalse(repo.isSubmissionCurrentForProblem(problem, subA));
        assertFalse(repo.updateBoundRevision(subA, "VALID"));
        assertEquals("UNVALIDATED", repo.findRevision(revB.id()).orElseThrow().validationStatus());
        assertEquals("QUEUED", repo.findRevision(revA.id()).orElseThrow().validationStatus());

        // Bind submission B to active Revision B -> succeeds and updates Revision B only
        tx.executeWithoutResult(status -> {
            repo.bindValidationSubmission(problem, subB);
            assertTrue(repo.isSubmissionCurrentForProblem(problem, subB));
            assertTrue(repo.updateBoundRevision(subB, "VALID"));
        });
        assertEquals("VALID", repo.findRevision(revB.id()).orElseThrow().validationStatus());
        assertEquals("QUEUED", repo.findRevision(revA.id()).orElseThrow().validationStatus());
        assertTrue(repo.approveActiveRevisionIfValid(problem));
        assertEquals("APPROVED", repo.findRevision(revB.id()).orElseThrow().approvalStatus());
        assertEquals("PENDING", repo.findRevision(revA.id()).orElseThrow().approvalStatus());
        assertThat(repo.listRevisions(problem)).extracting(AiCourseStudioDtos.CodingAssessmentRevisionDto::revisionNumber).containsExactly(2, 1);

        // Verify immutability triggers block mutating historical snapshot and resolved proposal
        try (Connection c = dba(); Statement s = c.createStatement()) {
            SQLException revEx = assertThrows(SQLException.class, () ->
                    s.execute("UPDATE public.coding_assessment_revisions SET snapshot = '{}'::jsonb WHERE id = '" + revA.id() + "'"));
            assertEquals("42501", revEx.getSQLState());
            SQLException propEx = assertThrows(SQLException.class, () ->
                    s.execute("UPDATE public.coding_assessment_repair_proposals SET status = 'PENDING' WHERE id = '" + proposalId + "'"));
            assertEquals("42501", propEx.getSQLState());
        }
    }

    @Test
    void acceptProposalSucceedsAfterWorkerValidationWithExistingTestCaseResults() throws Exception {
        UUID admin = UUID.randomUUID(), course = UUID.randomUUID(), version = UUID.randomUUID();
        UUID chapter = UUID.randomUUID(), problem = UUID.randomUUID(), assessment = UUID.randomUUID();
        UUID pubCase = UUID.randomUUID(), hidCase = UUID.randomUUID(), sub = UUID.randomUUID();
        Instant initialUpdatedAt;
        try (Connection c = dba(); Statement s = c.createStatement()) {
            s.execute("INSERT INTO public.users (id,name,email,password_hash,role,status,must_change_password,created_at,updated_at) VALUES ('"
                    + admin + "','Admin','v9acc" + admin.toString().substring(0, 6) + "@unit.test','x','ADMIN','ACTIVE',false,NOW(),NOW())");
            s.execute("INSERT INTO public.courses (id,code,title,owner_admin_user_id,status) VALUES ('"
                    + course + "','V9A" + course.toString().substring(0, 4) + "','V9A','" + admin + "','ACTIVE')");
            s.execute("INSERT INTO public.course_versions (id,course_id,version_number,title,status,created_by_user_id) VALUES ('"
                    + version + "','" + course + "',1,'V9A','DRAFT','" + admin + "')");
            s.execute("INSERT INTO public.chapters (id,course_version_id,lineage_id,chapter_order,title) VALUES ('"
                    + chapter + "','" + version + "',gen_random_uuid(),1,'C1')");
            s.execute("INSERT INTO public.coding_problems (id,chapter_id,title,prompt_markdown,starter_code,passing_score_percent,created_by_user_id,created_at,updated_at) VALUES ('"
                    + problem + "','" + chapter + "','P','Prompt','public class Main { public static void main(String[] args){} }',70,'" + admin + "',NOW(),NOW())");
            s.execute("INSERT INTO public.assessments (id,course_version_id,chapter_id,assessment_type,title,coding_problem_id,passing_score_percent,is_required,is_active,created_at,updated_at) VALUES ('"
                    + assessment + "','" + version + "','" + chapter + "','CODING','Lab','" + problem + "',70,true,true,NOW(),NOW())");
            s.execute("INSERT INTO public.coding_test_cases (id,problem_id,case_order,is_public,input_data,expected_output,weight,created_at) VALUES "
                    + "('" + pubCase + "','" + problem + "',1,true,'1','1',50,NOW()),"
                    + "('" + hidCase + "','" + problem + "',2,false,'2','2',50,NOW())");
            s.execute("INSERT INTO public.coding_submissions (id,problem_id,student_user_id,file_name,source_code,idempotency_key,status,passed_count,total_count,score_percent,passed,submitted_at,submission_kind) VALUES ('"
                    + sub + "','" + problem + "','" + admin + "','Main.java','public class Main{}','idem-acc-" + sub + "','PASSED',2,2,100,true,NOW(),'ADMIN_VALIDATION')");
            // Historical worker results referencing coding_test_cases(id) — previously caused SQLSTATE 23503 on accept!
            s.execute("INSERT INTO public.coding_test_case_results (id,submission_id,test_case_id,case_order,is_public,outcome,passed,weight) VALUES "
                    + "(gen_random_uuid(),'" + sub + "','" + pubCase + "',1,true,'PASSED',true,50),"
                    + "(gen_random_uuid(),'" + sub + "','" + hidCase + "',2,false,'PASSED',true,50)");
            try (ResultSet rs = s.executeQuery("SELECT updated_at FROM public.coding_problems WHERE id='" + problem + "'")) {
                rs.next();
                initialUpdatedAt = rs.getTimestamp(1).toInstant();
            }
        }

        DriverManagerDataSource appDs = new DriverManagerDataSource(PG.getJdbcUrl(), "assessment_app", APP);
        JdbcTemplate jdbc = new JdbcTemplate(appDs);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        AiCourseStudioJdbcRepository studioRepo = new AiCourseStudioJdbcRepository(jdbc, mapper);
        CodingAssessmentRepairJdbcRepository repairRepo = new CodingAssessmentRepairJdbcRepository(jdbc, mapper);
        AuditService audit = Mockito.mock(AuditService.class);
        AdminReviewStudioService reviewService = new AdminReviewStudioService(
                new AdminCourseJdbcRepository(jdbc),
                new AdminCurriculumJdbcRepository(jdbc),
                new AdminAssessmentJdbcRepository(jdbc),
                studioRepo,
                Mockito.mock(AdminCodingValidationService.class),
                Mockito.mock(AiCourseGenerationService.class),
                Mockito.mock(AdminCourseVersionService.class),
                audit,
                repairRepo);
        CodingAssessmentRepairService repairService = new CodingAssessmentRepairService(
                studioRepo, repairRepo, Mockito.mock(AiProvider.class), reviewService, audit);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(appDs));

        AiCourseStudioDtos.SaveFullCodingProblemRequest repaired = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "Repaired Lab", "Updated prompt", "In", "Out", "Cons", "MEDIUM",
                "public class Main { public static void main(String[] args){ /* TODO */ } }",
                "public class Main { public static void main(String[] args){ System.out.println(42); } }",
                70, 2000, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "10", "42", 40)),
                List.of(
                        new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, "20", "42", 30),
                        new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, "30", "42", 30)));

        AiCourseStudioDtos.CodingRepairProposalDto created = tx.execute(st -> repairService.manual(
                problem,
                new AiCourseStudioDtos.CreateManualCodingRepairProposalRequest("ENTIRE_ASSESSMENT", repaired),
                admin, "127.0.0.1"));

        // Accept proposal -> must succeed even with existing coding_test_case_results
        AiCourseStudioDtos.ReviewStudioCodingProblemDto updated = tx.execute(st ->
                repairService.accept(created.id(), initialUpdatedAt, admin, "127.0.0.1"));

        assertEquals("Repaired Lab", updated.title());
        assertEquals("UNVALIDATED", updated.validationStatus());
        assertThat(updated.publicTestCases()).hasSize(1);
        assertThat(updated.hiddenTestCases()).hasSize(2);

        List<AiCourseStudioDtos.CodingAssessmentRevisionDto> revisions = repairRepo.listRevisions(problem);
        assertThat(revisions).hasSize(1);
        UUID revId = revisions.get(0).id();

        try (Connection c = dba(); Statement s = c.createStatement()) {
            try (ResultSet rs = s.executeQuery("SELECT active_repair_revision_id FROM public.coding_problems WHERE id='" + problem + "'")) {
                rs.next();
                assertEquals(revId, rs.getObject(1));
            }
            try (ResultSet rs = s.executeQuery("SELECT status FROM public.coding_assessment_repair_proposals WHERE id='" + created.id() + "'")) {
                rs.next();
                assertEquals("ACCEPTED", rs.getString(1));
            }
            SQLException immEx = assertThrows(SQLException.class, () ->
                    s.execute("UPDATE public.coding_assessment_revisions SET snapshot = '{}'::jsonb WHERE id = '" + revId + "'"));
            assertEquals("42501", immEx.getSQLState());
        }

        // Stale repeat accept rejected with ResourceConflictException
        assertThrows(ResourceConflictException.class, () ->
                tx.executeWithoutResult(st -> repairService.accept(created.id(), initialUpdatedAt, admin, "127.0.0.1")));

        // Invalid problem_id reference still rejected by FK constraint (23503)
        assertThrows(DataIntegrityViolationException.class, () ->
                tx.executeWithoutResult(st -> repairRepo.insertProposal(
                        UUID.randomUUID(), UUID.randomUUID(), Instant.now(),
                        "ENTIRE_ASSESSMENT", "AI", repaired, List.of("title"), admin)));
    }

    @Test
    void staleProposalAfterValidationIsSafelyRebasedAndAccepted() throws Exception {
        UUID admin = UUID.randomUUID(), course = UUID.randomUUID(), version = UUID.randomUUID();
        UUID chapter = UUID.randomUUID(), problem = UUID.randomUUID(), assessment = UUID.randomUUID();
        UUID pubCase = UUID.randomUUID(), hidCase = UUID.randomUUID(), sub = UUID.randomUUID();
        String hiddenInput = "Object Oriented Programming\nCSC2104 Streams";
        String starterCode = "public class Main { public static void main(String[] args){} }";
        String refCode = "public class Main { public static void main(String[] args){ System.out.println(\"Characters: 43\\nWords: 5\"); } }";
        Instant t0;
        Instant t1;
        try (Connection c = dba(); Statement s = c.createStatement()) {
            s.execute("INSERT INTO public.users (id,name,email,password_hash,role,status,must_change_password,created_at,updated_at) VALUES ('"
                    + admin + "','Admin','v9reb" + admin.toString().substring(0, 6) + "@unit.test','x','ADMIN','ACTIVE',false,NOW(),NOW())");
            s.execute("INSERT INTO public.courses (id,code,title,owner_admin_user_id,status) VALUES ('"
                    + course + "','V9B" + course.toString().substring(0, 4) + "','V9B','" + admin + "','ACTIVE')");
            s.execute("INSERT INTO public.course_versions (id,course_id,version_number,title,status,created_by_user_id) VALUES ('"
                    + version + "','" + course + "',1,'V9B','DRAFT','" + admin + "')");
            s.execute("INSERT INTO public.chapters (id,course_version_id,lineage_id,chapter_order,title) VALUES ('"
                    + chapter + "','" + version + "',gen_random_uuid(),1,'C1')");
            s.execute("INSERT INTO public.coding_problems (id,chapter_id,title,prompt_markdown,input_format,output_format,constraints_text,difficulty,starter_code,passing_score_percent,time_limit_ms,memory_limit_mb,created_by_user_id,created_at,updated_at) VALUES ('"
                    + problem + "','" + chapter + "','Text File Word and Character Counter','Prompt','In','Out','Cons','MEDIUM','" + starterCode + "',70,2000,256,'" + admin + "',NOW(),NOW())");
            s.execute("INSERT INTO public.coding_problem_solutions (problem_id,reference_solution_code,updated_by_user_id,created_at,updated_at) VALUES ('"
                    + problem + "','" + refCode.replace("'", "''") + "','" + admin + "',NOW(),NOW())");
            s.execute("INSERT INTO public.assessments (id,course_version_id,chapter_id,assessment_type,title,coding_problem_id,passing_score_percent,is_required,is_active,created_at,updated_at) VALUES ('"
                    + assessment + "','" + version + "','" + chapter + "','CODING','Lab','" + problem + "',70,true,true,NOW(),NOW())");
            s.execute("INSERT INTO public.coding_test_cases (id,problem_id,case_order,is_public,input_data,expected_output,weight,created_at) VALUES "
                    + "('" + pubCase + "','" + problem + "',1,true,'Hello World\nJava File Handling','Characters: 30\nWords: 5',50,NOW()),"
                    + "('" + hidCase + "','" + problem + "',2,false,'" + hiddenInput + "','Characters: 41\nWords: 5',50,NOW())");
            s.execute("INSERT INTO public.coding_submissions (id,problem_id,student_user_id,file_name,source_code,idempotency_key,status,passed_count,total_count,score_percent,passed,submitted_at,submission_kind) VALUES ('"
                    + sub + "','" + problem + "','" + admin + "','Main.java','public class Main{}','idem-reb-" + sub + "','FAILED',1,2,50,false,NOW(),'ADMIN_VALIDATION')");
            s.execute("INSERT INTO public.coding_test_case_results (id,submission_id,test_case_id,case_order,is_public,outcome,passed,weight) VALUES "
                    + "(gen_random_uuid(),'" + sub + "','" + pubCase + "',1,true,'PASSED',true,50),"
                    + "(gen_random_uuid(),'" + sub + "','" + hidCase + "',2,false,'WRONG_ANSWER',false,50)");
            try (ResultSet rs = s.executeQuery("SELECT updated_at FROM public.coding_problems WHERE id='" + problem + "'")) {
                rs.next();
                t0 = rs.getTimestamp(1).toInstant();
            }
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

        AiCourseStudioDtos.SaveFullCodingProblemRequest proposedFix = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                "Text File Word and Character Counter", "Prompt", "In", "Out", "Cons", "MEDIUM",
                starterCode, refCode, 70, 2000, 256,
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(true, "Hello World\nJava File Handling", "Characters: 30\nWords: 5", 50)),
                List.of(new AiCourseStudioDtos.SaveCodingTestCaseItemRequest(false, hiddenInput, "Characters: 43\nWords: 5", 50)));

        AiCourseStudioDtos.CodingRepairProposalDto staleProposal = tx.execute(st -> repairService.manual(
                problem, new AiCourseStudioDtos.CreateManualCodingRepairProposalRequest("HIDDEN_TEST_CASES", proposedFix), admin, "127.0.0.1"));
        assertEquals(t0, staleProposal.baseUpdatedAt());

        // Simulate worker validation completion bumping coding_problems.updated_at without modifying content
        try (Connection c = dba(); Statement s = c.createStatement()) {
            s.execute("UPDATE public.coding_problems SET updated_at = updated_at + INTERVAL '10 seconds', last_validated_at = NOW() WHERE id='" + problem + "'");
            try (ResultSet rs = s.executeQuery("SELECT updated_at FROM public.coding_problems WHERE id='" + problem + "'")) {
                rs.next();
                t1 = rs.getTimestamp(1).toInstant();
            }
        }
        assertThat(t1).isAfter(t0);

        // Stale proposal must still be rejected by optimistic locking
        ResourceConflictException conflict = assertThrows(ResourceConflictException.class, () ->
                tx.executeWithoutResult(st -> repairService.accept(staleProposal.id(), t1, admin, "127.0.0.1")));
        assertEquals("The proposal was created from a different assessment revision.", conflict.getMessage());

        // Rebase creates a fresh PENDING proposal against t1 without modifying staleProposal.base_updated_at or auto-accepting
        AiCourseStudioDtos.CodingRepairProposalDto freshProposal = tx.execute(st ->
                repairService.rebase(staleProposal.id(), t1, admin, "127.0.0.1"));
        assertThat(freshProposal.id()).isNotEqualTo(staleProposal.id());
        assertEquals("PENDING", freshProposal.status());
        assertEquals(t1, freshProposal.baseUpdatedAt());
        assertEquals("HIDDEN_TEST_CASES", freshProposal.correctionScope());
        assertEquals(List.of("hiddenTestCases"), freshProposal.changedFields());
        assertEquals("SUPERSEDED", repairRepo.findProposal(staleProposal.id()).orElseThrow().status());
        assertEquals(t0, repairRepo.findProposal(staleProposal.id()).orElseThrow().baseUpdatedAt());

        // Active hidden test case remains unchanged until Admin explicitly accepts the rebased proposal
        assertEquals("Characters: 41\nWords: 5", studioRepo.findReviewCodingProblem(problem).orElseThrow().hiddenTestCases().get(0).expectedOutput());

        // Admin accepts the fresh proposal -> succeeds and preserves input, weight, public test, starter, ref, and historical results
        AiCourseStudioDtos.ReviewStudioCodingProblemDto accepted = tx.execute(st ->
                repairService.accept(freshProposal.id(), t1, admin, "127.0.0.1"));
        assertEquals("Characters: 43\nWords: 5", accepted.hiddenTestCases().get(0).expectedOutput());
        assertEquals(hiddenInput, accepted.hiddenTestCases().get(0).inputData());
        assertEquals(50, accepted.hiddenTestCases().get(0).weight());
        assertEquals(starterCode, accepted.starterCode());
        assertEquals(refCode, accepted.referenceSolutionCode());
        try (Connection c = dba(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM public.coding_test_case_results r JOIN public.coding_test_cases tc ON tc.id=r.test_case_id WHERE tc.problem_id='" + problem + "'")) {
            rs.next();
            assertEquals(2, rs.getInt(1));
        }
    }

    private static Connection dba() throws SQLException { return DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()); }
    private static void role(Statement s, String name, String password) throws SQLException { s.execute("CREATE ROLE " + name + " LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + password + "'"); }
}
