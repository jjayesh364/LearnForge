package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.entity.UserRole;
import com.assessment.platform.repository.UserRepository;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.LoginRateLimiter;
import com.assessment.platform.security.PlatformUserDetails;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class Stage33B3StudentLearningIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");
    private static final byte[] SIGNING_KEY_1_BYTES =
            "stage33b3_pg16_hmac_signing_key!".getBytes(StandardCharsets.UTF_8);
    private static final String SIGNING_KEY_1_B64 =
            Base64.getEncoder().encodeToString(SIGNING_KEY_1_BYTES);

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform")
            .withUsername("postgres")
            .withPassword("postgres_dba_pass");

    @BeforeAll
    static void bootstrapAndMigrate() throws Exception {
        try (Connection admin = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = admin.createStatement()) {
            st.execute("CREATE ROLE assessment_migrator LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + MIGRATOR_PASS + "'");
            st.execute("CREATE ROLE assessment_app LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + APP_PASS + "'");
            st.execute("CREATE ROLE assessment_worker LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + WORKER_PASS + "'");
            st.execute("CREATE ROLE assessment_student LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + STUDENT_PASS + "'");
            st.execute("CREATE ROLE assessment_faculty LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + FACULTY_PASS + "'");
            st.execute("CREATE ROLE assessment_proc_owner NOLOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS");

            st.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
            st.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator");
            st.execute("GRANT USAGE ON SCHEMA public TO assessment_app, assessment_worker, assessment_proc_owner, assessment_student, assessment_faculty");

            st.execute("CREATE SCHEMA IF NOT EXISTS security_internal AUTHORIZATION assessment_migrator");
            st.execute("REVOKE ALL ON SCHEMA security_internal FROM PUBLIC");
            st.execute("GRANT USAGE ON SCHEMA security_internal TO assessment_proc_owner, assessment_student, assessment_faculty, assessment_app");
            st.execute("CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA security_internal");
            st.execute("REVOKE ALL ON ALL FUNCTIONS IN SCHEMA security_internal FROM PUBLIC");
            st.execute("GRANT EXECUTE ON FUNCTION security_internal.hmac(bytea, bytea, text) TO assessment_proc_owner");
        }

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .baselineOnMigrate(false)
                .load()
                .migrate();

        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(readResource("/db/dba/post_v3_transfer_proc_ownership.sql"));
            st.execute(readResource("/db/dba/post_v4_transfer_proc_ownership.sql"));
            st.execute(readResource("/db/dba/post_v5_transfer_proc_ownership.sql"));
            try (PreparedStatement ps = dba.prepareStatement(
                    "INSERT INTO security_internal.signing_keys (key_version, key_secret, status) VALUES (1, ?, 'ACTIVE')")) {
                ps.setBytes(1, SIGNING_KEY_1_BYTES);
                ps.executeUpdate();
            }
        }

        try (Connection mig = DriverManager.getConnection(
                     postgres.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS);
             Statement st = mig.createStatement()) {
            st.execute("GRANT SELECT, INSERT, UPDATE ON public.users, public.auth_tokens, public.account_locks TO assessment_app");
            st.execute("GRANT SELECT, INSERT ON public.audit_logs TO assessment_app");
            st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON public.spring_session, public.spring_session_attributes TO assessment_app");
            st.execute("GRANT SELECT ON public.flyway_schema_history TO assessment_app");
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "assessment_app");
        registry.add("spring.datasource.password", () -> APP_PASS);
        registry.add("app.datasource.triple-pool.enabled", () -> "true");
        registry.add("app.datasource.faculty.url", postgres::getJdbcUrl);
        registry.add("app.datasource.faculty.username", () -> "assessment_faculty");
        registry.add("app.datasource.faculty.password", () -> FACULTY_PASS);
        registry.add("app.datasource.student.url", postgres::getJdbcUrl);
        registry.add("app.datasource.student.username", () -> "assessment_student");
        registry.add("app.datasource.student.password", () -> STUDENT_PASS);
        registry.add("app.db-assertion.enabled", () -> "true");
        registry.add("app.db-assertion.active-key-version", () -> "1");
        registry.add("app.db-assertion.database-name", postgres::getDatabaseName);
        registry.add("app.db-assertion.hmac-keys.1", () -> SIGNING_KEY_1_B64);
        registry.add("app.nonce-purge.enabled", () -> "true");
        registry.add("app.nonce-purge.batch-size", () -> "100");
        registry.add("spring.flyway.enabled", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestSupport testSupport;

    @Autowired
    private LoginRateLimiter loginRateLimiter;

    @Autowired
    private ActorDbContextExecutor actorDbContextExecutor;

    @Autowired
    private UserRepository userRepository;

    private Cookie adminCookie;
    private Cookie facultyCookie;
    private Cookie student1Cookie;
    private Cookie student2Cookie;
    private Cookie student3Cookie;
    private UUID student1Id;
    private UUID student3Id;

    @BeforeEach
    void setUp() throws Exception {
        loginRateLimiter.clearAll();
        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("""
                    TRUNCATE TABLE
                        public.spring_session_attributes,
                        public.spring_session,
                        security_internal.used_identity_nonces,
                        public.audit_logs,
                        public.assessment_attempt_adjustments,
                        public.student_chapter_unlocks,
                        public.coding_test_case_results,
                        public.execution_jobs,
                        public.coding_submissions,
                        public.attempt_answers,
                        public.assessment_attempts,
                        public.chapter_deadline_history,
                        public.chapter_deadlines,
                        public.course_offering_transfers,
                        public.course_offering_enrollment_sources,
                        public.course_offering_enrollments,
                        public.course_offering_group_mappings,
                        public.student_group_members,
                        public.student_groups,
                        public.course_offering_faculty,
                        public.course_offering_versions,
                        public.course_offerings,
                        public.ai_proposal_review_history,
                        public.ai_generation_proposals,
                        public.ai_generation_jobs,
                        public.question_options,
                        public.assessment_questions,
                        public.coding_test_cases,
                        public.coding_problems,
                        public.assessments,
                        public.learning_materials,
                        public.lessons,
                        public.chapters,
                        public.course_edit_permissions,
                        public.course_versions,
                        public.courses,
                        public.account_locks,
                        public.auth_tokens,
                        public.users
                    RESTART IDENTITY CASCADE
                    """);
        }

        testSupport.createActiveUser("Admin", "s3b_adm@u.edu", "PassStrong#1234", UserRole.ADMIN, false);
        testSupport.createActiveUser("Faculty", "s3b_fac@u.edu", "PassStrong#1234", UserRole.FACULTY, false);
        var s1 = testSupport.createActiveUser("Student One", "s3b_stu1@u.edu", "PassStrong#1234", UserRole.STUDENT, false);
        testSupport.createActiveUser("Student Two", "s3b_stu2@u.edu", "PassStrong#1234", UserRole.STUDENT, false);
        var s3 = testSupport.createActiveUser("Student Three", "s3b_stu3@u.edu", "PassStrong#1234", UserRole.STUDENT, false);
        student1Id = s1.getId();
        student3Id = s3.getId();

        adminCookie = login("s3b_adm@u.edu", "PassStrong#1234");
        facultyCookie = login("s3b_fac@u.edu", "PassStrong#1234");
        student1Cookie = login("s3b_stu1@u.edu", "PassStrong#1234");
        student2Cookie = login("s3b_stu2@u.edu", "PassStrong#1234");
        student3Cookie = login("s3b_stu3@u.edu", "PassStrong#1234");
    }

    @Test
    void studentLearningQuizzesDualGateUnlockCodingAndSecurityEnforcedEndToEnd() throws Exception {
        // Verify Student read-only pool rejects writes with SQLSTATE 25006 & binds as assessment_student
        var stuUser = userRepository.findById(student1Id).orElseThrow();
        PlatformUserDetails stuPrincipal = new PlatformUserDetails(stuUser);
        MockHttpSession mockSess = new MockHttpSession();
        String dbUser = actorDbContextExecutor.inStudentReadTx(
                stuPrincipal, mockSess, jdbc -> jdbc.queryForObject("SELECT SESSION_USER::text", String.class));
        assertEquals("assessment_student", dbUser);
        DataAccessException readOnlyEx = assertThrows(DataAccessException.class, () ->
                actorDbContextExecutor.inStudentReadTx(stuPrincipal, mockSess, jdbc -> {
                    jdbc.queryForObject(
                            "SELECT security_internal.fn_evaluate_chapter_unlock(?, ?)::text",
                            String.class, UUID.randomUUID(), UUID.randomUUID());
                    return null;
                }));
        assertEquals("25006", extractSqlState(readOnlyEx));

        // 1. Seed Course (2 chapters) via Admin & Offering via Faculty
        CourseData d = seedTwoChapterPublishedCourseAndOffering();

        // 2. Unauthenticated 401; Admin/Faculty 403 on Student routes
        mockMvc.perform(get("/api/v1/student/offerings")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/student/offerings").cookie(adminCookie)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/student/offerings").cookie(facultyCookie)).andExpect(status().isForbidden());

        // 3. Student1 sees offering; workspace shows Ch1 unlocked, Ch2 locked (0 Ch2 assessments leaked)
        mockMvc.perform(get("/api/v1/student/offerings").cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].offeringId").value(d.offeringId.toString()))
                .andExpect(jsonPath("$[0].unlockedChapters").value(1))
                .andExpect(jsonPath("$[0].accessibleForLearning").value(true));

        MvcResult wsRes = mockMvc.perform(get("/api/v1/student/offerings/{o}/workspace", d.offeringId)
                        .cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chapters[0].unlocked").value(true))
                .andExpect(jsonPath("$.chapters[1].unlocked").value(false))
                .andExpect(jsonPath("$.chapters[1].assessments").isEmpty())
                .andReturn();
        assertThat(wsRes.getResponse().getContentAsString()).doesNotContain("SECRET_CH2_MATERIAL");

        // 4. Direct access to locked Ch2 content/quiz/coding returns 403
        mockMvc.perform(get("/api/v1/student/offerings/{o}/chapters/{c}", d.offeringId, d.ch2Id).cookie(student1Cookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/student/offerings/{o}/quizzes/{q}", d.offeringId, d.quiz2Id).cookie(student1Cookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/student/offerings/{o}/coding/{c}/submissions", d.offeringId, d.code2Id).cookie(student1Cookie))
                .andExpect(status().isForbidden());

        // 5. Student2 (unenrolled) cross-student IDOR blocked with 403
        mockMvc.perform(get("/api/v1/student/offerings/{o}/workspace", d.offeringId).cookie(student2Cookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/student/offerings/{o}/chapters/{c}", d.offeringId, d.ch1Id).cookie(student2Cookie))
                .andExpect(status().isForbidden());

        // 6. Ch1 detail & Quiz1 retrieval omit hidden test cases and option correctness flags
        MvcResult ch1Res = mockMvc.perform(get("/api/v1/student/offerings/{o}/chapters/{c}", d.offeringId, d.ch1Id)
                        .cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lessons[0].materials[0].title").value("Ch1 Notes"))
                .andExpect(jsonPath("$.codingAssessments[0].problem.publicTestCases.length()").value(1))
                .andReturn();
        assertThat(ch1Res.getResponse().getContentAsString())
                .doesNotContain("SECRET_HIDDEN_IN")
                .doesNotContain("SECRET_HIDDEN_OUT");

        MvcResult q1Res = mockMvc.perform(get("/api/v1/student/offerings/{o}/quizzes/{q}", d.offeringId, d.quiz1Id)
                        .cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canSubmit").value(true))
                .andExpect(jsonPath("$.questions.length()").value(2))
                .andReturn();
        assertThat(q1Res.getResponse().getContentAsString())
                .doesNotContain("isCorrect")
                .doesNotContain("is_correct")
                .doesNotContain("Q1_SECRET_EXPLANATION");

        // 7. Quiz1 partial-credit grading (SINGLE correct = 10, MULTIPLE partial 1 of 2 = 5 => 15/20 = 75%, set passing 80 -> false)
        UUID attemptKey1 = UUID.randomUUID();
        MvcResult partialRes = mockMvc.perform(post("/api/v1/student/offerings/{o}/quizzes/{q}/attempts", d.offeringId, d.quiz1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "attemptKey", attemptKey1,
                                "answers", Map.of(
                                        d.q1SingleId, List.of(d.q1SingleOkId),
                                        d.q1MultiId, List.of(d.q1MultiOk1Id))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.scorePercent").value(75))
                .andExpect(jsonPath("$.passed").value(false))
                .andReturn();
        String attempt1Id = objectMapper.readTree(partialRes.getResponse().getContentAsString()).get("id").asText();

        // Identical retry returns same attemptId without creating duplicate attempt
        mockMvc.perform(post("/api/v1/student/offerings/{o}/quizzes/{q}/attempts", d.offeringId, d.quiz1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "attemptKey", attemptKey1,
                                "answers", Map.of(
                                        d.q1SingleId, List.of(d.q1SingleOkId),
                                        d.q1MultiId, List.of(d.q1MultiOk1Id))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(attempt1Id));

        // Retake with 100% pass; quiz-only MUST NOT unlock Ch2 yet
        UUID attemptKey2 = UUID.randomUUID();
        MvcResult passQuizRes = mockMvc.perform(post("/api/v1/student/offerings/{o}/quizzes/{q}/attempts", d.offeringId, d.quiz1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "attemptKey", attemptKey2,
                                "answers", Map.of(
                                        d.q1SingleId, List.of(d.q1SingleOkId),
                                        d.q1MultiId, List.of(d.q1MultiOk1Id, d.q1MultiOk2Id))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.scorePercent").value(100))
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.nextChapterUnlock.unlocked").value(false))
                .andExpect(jsonPath("$.nextChapterUnlock.reasonCode").value("DUAL_GATE_INCOMPLETE"))
                .andReturn();
        String attempt2Id = objectMapper.readTree(passQuizRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(get("/api/v1/student/offerings/{o}/chapters/{c}", d.offeringId, d.ch2Id).cookie(student1Cookie))
                .andExpect(status().isForbidden());

        // Cross-student attempt IDOR rejected with 403
        mockMvc.perform(get("/api/v1/student/offerings/{o}/quizzes/{q}/attempts/{a}",
                        d.offeringId, d.quiz1Id, attempt2Id).cookie(student2Cookie))
                .andExpect(status().isForbidden());

        // 8. Coding submission validation (bad filename, >64KB), enqueue, idempotency, conflict (409), cancel
        mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{c}/submissions", d.offeringId, d.code1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Other.java",
                                "sourceCode", "class Other {}",
                                "idempotencyKey", UUID.randomUUID()))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{c}/submissions", d.offeringId, d.code1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Main.java",
                                "sourceCode", "x".repeat(65_537),
                                "idempotencyKey", UUID.randomUUID()))))
                .andExpect(status().isBadRequest());

        UUID subKey1 = UUID.randomUUID();
        String submittedSource1 = "public class Main { public static void main(String[] a){ System.out.println(1); } }";
        MvcResult sub1Res = mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{c}/submissions", d.offeringId, d.code1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Main.java",
                                "sourceCode", submittedSource1,
                                "idempotencyKey", subKey1))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.sourceCode").value(submittedSource1))
                .andReturn();
        UUID sub1Id = UUID.fromString(objectMapper.readTree(sub1Res.getResponse().getContentAsString()).get("id").asText());

        // Identical idempotencyKey retry returns same submissionId; distinct key returns 409 conflict while QUEUED
        mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{c}/submissions", d.offeringId, d.code1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Main.java",
                                "sourceCode", submittedSource1,
                                "idempotencyKey", subKey1))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(sub1Id.toString()));

        mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{c}/submissions", d.offeringId, d.code1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Main.java",
                                "sourceCode", submittedSource1,
                                "idempotencyKey", UUID.randomUUID()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("STATE_CONFLICT"));

        // Cross-student cancel/view blocked (403); owner cancel succeeds
        mockMvc.perform(post("/api/v1/student/coding-submissions/{s}/cancel", sub1Id)
                        .cookie(student2Cookie).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/student/coding-submissions/{s}", sub1Id).cookie(student2Cookie))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/student/coding-submissions/{s}/cancel", sub1Id)
                        .cookie(student1Cookie).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelledOrSignalled").value(true))
                .andExpect(jsonPath("$.submission.status").value("CANCELLED"));

        // 9. Enqueue new submission sub2 -> worker grades PASSED -> polling triggers unlock -> Ch2 accessible!
        String submittedSource2 = "public class Main { public static void main(String[] a){ System.out.println(\"OK\"); } }";
        MvcResult sub2Res = mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{c}/submissions", d.offeringId, d.code1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Main.java",
                                "sourceCode", submittedSource2,
                                "idempotencyKey", UUID.randomUUID()))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID sub2Id = UUID.fromString(objectMapper.readTree(sub2Res.getResponse().getContentAsString()).get("id").asText());

        simulateWorkerPassWithPublicAndHiddenResults(sub2Id, d.pubTcId, d.hidTcId);

        // Poll submission -> auto-evaluates dual-gate unlock and redacts hidden counts/weights/results!
        MvcResult pollRes = mockMvc.perform(get("/api/v1/student/coding-submissions/{s}", sub2Id)
                        .cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PASSED"))
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.sourceCode").value(submittedSource2))
                .andExpect(jsonPath("$.publicTestCaseResults.length()").value(1))
                .andExpect(jsonPath("$.publicTestCaseResults[0].actualOutputExcerpt").value("PUB_ACTUAL"))
                .andExpect(jsonPath("$.nextChapterUnlock.unlocked").value(true))
                .andExpect(jsonPath("$.nextChapterUnlock.reasonCode").value("UNLOCKED"))
                .andReturn();
        String pollBody = pollRes.getResponse().getContentAsString();
        assertThat(pollBody)
                .doesNotContain("SECRET_HIDDEN_OUT")
                .doesNotContain("HID_SECRET_ACTUAL")
                .doesNotContain("passedCount")
                .doesNotContain("totalCount")
                .doesNotContain("earnedWeight")
                .doesNotContain("totalWeight");

        // Now Chapter 2 is unlocked!
        mockMvc.perform(get("/api/v1/student/offerings/{o}/chapters/{c}", d.offeringId, d.ch2Id).cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lessons[0].contentMarkdown").value("SECRET_CH2_MATERIAL"));

        // Coding history endpoint returns both submissions with own sourceCode
        mockMvc.perform(get("/api/v1/student/offerings/{o}/coding/{c}/submissions", d.offeringId, d.code1Id)
                        .cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submissions.length()").value(2))
                .andExpect(jsonPath("$.submissions[0].sourceCode").value(submittedSource2));

        // 10. Student3: coding-only does NOT unlock Ch2; Admin score adjustment -> evaluate-unlock unlocks Ch2!
        MvcResult s3FailQuiz = mockMvc.perform(post("/api/v1/student/offerings/{o}/quizzes/{q}/attempts", d.offeringId, d.quiz1Id)
                        .cookie(student3Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "attemptKey", UUID.randomUUID(),
                                "answers", Map.of(
                                        d.q1SingleId, List.of(d.q1SingleOkId),
                                        d.q1MultiId, List.of(d.q1MultiOk1Id))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.passed").value(false))
                .andReturn();
        UUID s3AttemptId = UUID.fromString(objectMapper.readTree(s3FailQuiz.getResponse().getContentAsString()).get("id").asText());

        MvcResult s3SubRes = mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{c}/submissions", d.offeringId, d.code1Id)
                        .cookie(student3Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Main.java",
                                "sourceCode", "class Main {}",
                                "idempotencyKey", UUID.randomUUID()))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID s3SubId = UUID.fromString(objectMapper.readTree(s3SubRes.getResponse().getContentAsString()).get("id").asText());
        simulateWorkerPassWithPublicAndHiddenResults(s3SubId, d.pubTcId, d.hidTcId);

        // Polling with coding-only pass leaves Ch2 locked
        mockMvc.perform(get("/api/v1/student/coding-submissions/{s}", s3SubId).cookie(student3Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextChapterUnlock.unlocked").value(false))
                .andExpect(jsonPath("$.nextChapterUnlock.reasonCode").value("DUAL_GATE_INCOMPLETE"));
        mockMvc.perform(get("/api/v1/student/offerings/{o}/chapters/{c}", d.offeringId, d.ch2Id).cookie(student3Cookie))
                .andExpect(status().isForbidden());

        // Admin adjusts Student3's quiz attempt to passed=true
        mockMvc.perform(post("/api/v1/admin/attempts/{a}/adjustments", s3AttemptId)
                        .cookie(adminCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "newScorePercent", 85,
                                "newPassed", true,
                                "adjustmentReason", "Approved regrade"))))
                .andExpect(status().isCreated());

        // Student3's attempt detail reflects effective adjusted score/passed
        mockMvc.perform(get("/api/v1/student/offerings/{o}/quizzes/{q}/attempts/{a}",
                        d.offeringId, d.quiz1Id, s3AttemptId).cookie(student3Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(false))
                .andExpect(jsonPath("$.effectiveScorePercent").value(85))
                .andExpect(jsonPath("$.effectivePassed").value(true));

        // Explicit unlock-recheck unlocks Ch2 and is idempotent on repeat calls
        mockMvc.perform(post("/api/v1/student/offerings/{o}/chapters/{c}/evaluate-unlock", d.offeringId, d.ch2Id)
                        .cookie(student3Cookie).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unlocked").value(true))
                .andExpect(jsonPath("$.reasonCode").value("UNLOCKED"));

        mockMvc.perform(post("/api/v1/student/offerings/{o}/chapters/{c}/evaluate-unlock", d.offeringId, d.ch2Id)
                        .cookie(student3Cookie).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unlocked").value(true))
                .andExpect(jsonPath("$.reasonCode").value("ALREADY_UNLOCKED"));

        // 11. Dropped student cannot submit new quiz/coding attempts, but retains historical results & source
        mockMvc.perform(post("/api/v1/faculty/offerings/{o}/enrollments/{e}/drop", d.offeringId, d.enrollment1Id)
                        .cookie(facultyCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Withdrawn\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/student/offerings/{o}/quizzes/{q}/attempts", d.offeringId, d.quiz1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "attemptKey", UUID.randomUUID(),
                                "answers", Map.of(d.q1SingleId, List.of(d.q1SingleOkId))))))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/student/offerings/{o}/coding/{c}/submissions", d.offeringId, d.code1Id)
                        .cookie(student1Cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fileName", "Main.java",
                                "sourceCode", "class Main {}",
                                "idempotencyKey", UUID.randomUUID()))))
                .andExpect(status().isForbidden());

        // Historical results + own sourceCode remain accessible after drop
        mockMvc.perform(get("/api/v1/student/coding-submissions/{s}", sub2Id).cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceCode").value(submittedSource2));
        mockMvc.perform(get("/api/v1/student/offerings/{o}/quizzes/{q}/attempts/{a}",
                        d.offeringId, d.quiz1Id, attempt2Id).cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectivePassed").value(true));
    }

    private void simulateWorkerPassWithPublicAndHiddenResults(UUID subId, UUID pubTcId, UUID hidTcId) throws Exception {
        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = dba.createStatement()) {
            st.executeUpdate("UPDATE public.execution_jobs SET status = 'COMPLETED', updated_at = NOW() WHERE submission_id = '" + subId + "'");
            st.executeUpdate("UPDATE public.coding_submissions SET status = 'PASSED', passed_count = " + (hidTcId != null ? 2 : 1)
                    + ", total_count = " + (hidTcId != null ? 2 : 1) + ", "
                    + "earned_weight = 100, total_weight = 100, score_percent = 100, passed = TRUE, "
                    + "compiler_output = 'Compiled clean', started_at = NOW(), completed_at = NOW() WHERE id = '" + subId + "'");
            st.executeUpdate("INSERT INTO public.coding_test_case_results "
                    + "(id, submission_id, test_case_id, case_order, is_public, weight, outcome, passed, execution_time_ms, actual_output_excerpt, error_excerpt) VALUES "
                    + "(gen_random_uuid(), '" + subId + "', '" + pubTcId + "', 1, TRUE, 40, 'PASSED', TRUE, 11, 'PUB_ACTUAL', NULL)");
            if (hidTcId != null) {
                st.executeUpdate("INSERT INTO public.coding_test_case_results "
                        + "(id, submission_id, test_case_id, case_order, is_public, weight, outcome, passed, execution_time_ms, actual_output_excerpt, error_excerpt) VALUES "
                        + "(gen_random_uuid(), '" + subId + "', '" + hidTcId + "', 2, FALSE, 60, 'PASSED', TRUE, 14, 'HID_SECRET_ACTUAL', NULL)");
            }
        }
    }

    private CourseData seedTwoChapterPublishedCourseAndOffering() throws Exception {
        UUID courseId = postAndId("/api/v1/admin/courses", adminCookie, Map.of(
                "code", "CS-3B3", "title", "Student Algorithms", "description", "Desc"));
        UUID cvId = postAndId("/api/v1/admin/courses/" + courseId + "/versions", adminCookie, Map.of(
                "title", "Version 1", "description", "v1"));
        MvcResult ch1Res = mockMvc.perform(post("/api/v1/admin/versions/{v}/chapters", cvId)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "chapterOrder", 1, "title", "Chapter 1", "summary", "Basics"))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode ch1Node = objectMapper.readTree(ch1Res.getResponse().getContentAsString());
        UUID ch1Id = UUID.fromString(ch1Node.get("id").asText());
        UUID ch1LineageId = UUID.fromString(ch1Node.get("lineageId").asText());

        MvcResult ch2Res = mockMvc.perform(post("/api/v1/admin/versions/{v}/chapters", cvId)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "chapterOrder", 2, "title", "Chapter 2", "summary", "Advanced"))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode ch2Node = objectMapper.readTree(ch2Res.getResponse().getContentAsString());
        UUID ch2Id = UUID.fromString(ch2Node.get("id").asText());
        UUID ch2LineageId = UUID.fromString(ch2Node.get("lineageId").asText());

        UUID l1Id = postAndId("/api/v1/admin/chapters/" + ch1Id + "/lessons", adminCookie, Map.of(
                "lessonOrder", 1, "title", "Ch1 Lesson", "contentMarkdown", "Ch1 Lesson Body"));
        postAndId("/api/v1/admin/lessons/" + l1Id + "/materials", adminCookie, Map.of(
                "materialOrder", 1, "materialType", "DOCUMENT", "title", "Ch1 Notes", "contentText", "Public notes"));

        UUID l2Id = postAndId("/api/v1/admin/chapters/" + ch2Id + "/lessons", adminCookie, Map.of(
                "lessonOrder", 1, "title", "Ch2 Lesson", "contentMarkdown", "SECRET_CH2_MATERIAL"));
        postAndId("/api/v1/admin/lessons/" + l2Id + "/materials", adminCookie, Map.of(
                "materialOrder", 1, "materialType", "DOCUMENT", "title", "Ch2 Notes", "contentText", "Secret notes"));

        UUID quiz1Id = postAndId("/api/v1/admin/chapters/" + ch1Id + "/assessments", adminCookie, Map.of(
                "assessmentType", "QUIZ", "title", "Ch1 Quiz", "instructionsMarkdown", "Pass >= 80%",
                "passingScorePercent", 80, "isRequired", true, "isActive", true));

        MvcResult code1Res = mockMvc.perform(post("/api/v1/admin/chapters/{ch}/assessments", ch1Id)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "assessmentType", "CODING",
                                "title", "Ch1 Lab",
                                "instructionsMarkdown", "Submit Main.java",
                                "passingScorePercent", 70,
                                "isRequired", true,
                                "isActive", true,
                                "codingProblem", Map.of(
                                        "title", "Ch1 Code",
                                        "promptMarkdown", "Print OK",
                                        "starterCode", "public class Main {}",
                                        "passingScorePercent", 70,
                                        "timeLimitMs", 2000,
                                        "memoryLimitMb", 256)))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode code1Node = objectMapper.readTree(code1Res.getResponse().getContentAsString());
        UUID code1Id = UUID.fromString(code1Node.get("id").asText());
        UUID prob1Id = UUID.fromString(code1Node.get("codingProblemId").asText());
        UUID pubTcId = postAndId("/api/v1/admin/coding-problems/" + prob1Id + "/test-cases", adminCookie, Map.of(
                "caseOrder", 1, "isPublic", true, "inputData", "1", "expectedOutput", "OK", "weight", 40));
        UUID hidTcId = postAndId("/api/v1/admin/coding-problems/" + prob1Id + "/test-cases", adminCookie, Map.of(
                "caseOrder", 2, "isPublic", false, "inputData", "SECRET_HIDDEN_IN", "expectedOutput", "SECRET_HIDDEN_OUT", "weight", 60));

        UUID quiz2Id = postAndId("/api/v1/admin/chapters/" + ch2Id + "/assessments", adminCookie, Map.of(
                "assessmentType", "QUIZ", "title", "Ch2 Quiz", "instructionsMarkdown", "Quiz 2",
                "passingScorePercent", 70, "isRequired", true, "isActive", true));
        MvcResult code2Res = mockMvc.perform(post("/api/v1/admin/chapters/{ch}/assessments", ch2Id)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "assessmentType", "CODING",
                                "title", "Ch2 Lab",
                                "instructionsMarkdown", "Code 2",
                                "passingScorePercent", 70,
                                "isRequired", true,
                                "isActive", true,
                                "codingProblem", Map.of(
                                        "title", "Ch2 Code",
                                        "promptMarkdown", "Solve 2",
                                        "starterCode", "public class Main {}",
                                        "passingScorePercent", 70,
                                        "timeLimitMs", 2000,
                                        "memoryLimitMb", 256)))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode code2Node = objectMapper.readTree(code2Res.getResponse().getContentAsString());
        UUID code2Id = UUID.fromString(code2Node.get("id").asText());
        UUID prob2Id = UUID.fromString(code2Node.get("codingProblemId").asText());
        postAndId("/api/v1/admin/coding-problems/" + prob2Id + "/test-cases", adminCookie, Map.of(
                "caseOrder", 1, "isPublic", true, "inputData", "2", "expectedOutput", "2", "weight", 100));

        // Questions on Quiz1 (Single + Multiple choice) & Quiz2
        MvcResult q1S = mockMvc.perform(post("/api/v1/admin/assessments/{a}/questions", quiz1Id)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "questionOrder", 1, "questionType", "SINGLE_CHOICE",
                                "promptMarkdown", "Q1?", "points", 10, "explanationMarkdown", "Q1_SECRET_EXPLANATION",
                                "options", List.of(
                                        Map.of("optionOrder", 1, "optionText", "Correct", "isCorrect", true),
                                        Map.of("optionOrder", 2, "optionText", "Wrong", "isCorrect", false))))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode q1SNode = objectMapper.readTree(q1S.getResponse().getContentAsString());
        UUID q1SingleId = UUID.fromString(q1SNode.get("id").asText());
        UUID q1SingleOkId = UUID.fromString(q1SNode.get("options").get(0).get("id").asText());

        MvcResult q1M = mockMvc.perform(post("/api/v1/admin/assessments/{a}/questions", quiz1Id)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "questionOrder", 2, "questionType", "MULTIPLE_CHOICE",
                                "promptMarkdown", "Pick both A & B", "points", 10,
                                "options", List.of(
                                        Map.of("optionOrder", 1, "optionText", "A", "isCorrect", true),
                                        Map.of("optionOrder", 2, "optionText", "B", "isCorrect", true),
                                        Map.of("optionOrder", 3, "optionText", "C", "isCorrect", false))))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode q1MNode = objectMapper.readTree(q1M.getResponse().getContentAsString());
        UUID q1MultiId = UUID.fromString(q1MNode.get("id").asText());
        UUID q1MultiOk1Id = UUID.fromString(q1MNode.get("options").get(0).get("id").asText());
        UUID q1MultiOk2Id = UUID.fromString(q1MNode.get("options").get(1).get("id").asText());

        mockMvc.perform(post("/api/v1/admin/assessments/{a}/questions", quiz2Id)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "questionOrder", 1, "questionType", "SINGLE_CHOICE",
                                "promptMarkdown", "Q2?", "points", 10,
                                "options", List.of(
                                        Map.of("optionOrder", 1, "optionText", "Yes", "isCorrect", true),
                                        Map.of("optionOrder", 2, "optionText", "No", "isCorrect", false))))))
                .andExpect(status().isCreated());

        // Publish version
        mockMvc.perform(post("/api/v1/admin/versions/{v}/publish", cvId)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isOk());

        // Faculty creates offering and enrolls student1 & student3 (leaving student2 unenrolled)
        UUID offeringId = postAndId("/api/v1/faculty/offerings", facultyCookie, Map.of(
                "courseVersionId", cvId, "title", "Fall 2026 Section A", "academicTerm", "Fall 2026"));

        UUID enr1Id = postAndId("/api/v1/faculty/offerings/" + offeringId + "/enrollments", facultyCookie, Map.of(
                "studentUserId", student1Id));
        postAndId("/api/v1/faculty/offerings/" + offeringId + "/enrollments", facultyCookie, Map.of(
                "studentUserId", student3Id));

        return new CourseData(
                courseId, offeringId, ch1Id, ch1LineageId, ch2Id, ch2LineageId, quiz1Id, code1Id, quiz2Id, code2Id,
                q1SingleId, q1SingleOkId, q1MultiId, q1MultiOk1Id, q1MultiOk2Id,
                pubTcId, hidTcId, enr1Id);
    }

    @Test
    void offeringUpgradePreservesEarnedUnlocksAndEvaluatesUnfinishedDualGateAgainstCurrentVersion() throws Exception {
        CourseData d = seedTwoChapterPublishedCourseAndOffering();

        // Student1 completes both Quiz1 (100%) and Code1 on v1 -> earns unlock on Ch2
        mockMvc.perform(post("/api/v1/student/offerings/{o}/quizzes/{q}/attempts", d.offeringId, d.quiz1Id)
                        .cookie(student1Cookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "attemptKey", UUID.randomUUID(),
                                "answers", Map.of(
                                        d.q1SingleId, List.of(d.q1SingleOkId),
                                        d.q1MultiId, List.of(d.q1MultiOk1Id, d.q1MultiOk2Id))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.passed").value(true));

        UUID s1Sub = postAndId("/api/v1/student/offerings/" + d.offeringId + "/coding/" + d.code1Id + "/submissions",
                student1Cookie, Map.of(
                        "fileName", "Main.java", "sourceCode", "class Main {}", "idempotencyKey", UUID.randomUUID()));
        simulateWorkerPassWithPublicAndHiddenResults(s1Sub, d.pubTcId, d.hidTcId);
        mockMvc.perform(get("/api/v1/student/coding-submissions/{s}", s1Sub).cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextChapterUnlock.unlocked").value(true));

        // Student3 ONLY passes Quiz1 on v1 (does NOT earn Ch2 unlock yet)
        mockMvc.perform(post("/api/v1/student/offerings/{o}/quizzes/{q}/attempts", d.offeringId, d.quiz1Id)
                        .cookie(student3Cookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "attemptKey", UUID.randomUUID(),
                                "answers", Map.of(
                                        d.q1SingleId, List.of(d.q1SingleOkId),
                                        d.q1MultiId, List.of(d.q1MultiOk1Id, d.q1MultiOk2Id))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.passed").value(true));

        // Admin creates v2 preserving Ch1 & Ch2 lineageIds, publishes v2, and Faculty upgrades offering v1 -> v2
        UUID v2Id = postAndId("/api/v1/admin/courses/" + d.courseId + "/versions", adminCookie, Map.of(
                "title", "Version 2", "description", "v2"));
        UUID v2Ch1Id = postAndId("/api/v1/admin/versions/" + v2Id + "/chapters", adminCookie, Map.of(
                "chapterOrder", 1, "title", "Chapter 1 v2", "summary", "Updated", "lineageId", d.ch1LineageId));
        UUID v2Ch2Id = postAndId("/api/v1/admin/versions/" + v2Id + "/chapters", adminCookie, Map.of(
                "chapterOrder", 2, "title", "Chapter 2 v2", "summary", "Updated 2", "lineageId", d.ch2LineageId));

        UUID v2Quiz1 = postAndId("/api/v1/admin/chapters/" + v2Ch1Id + "/assessments", adminCookie, Map.of(
                "assessmentType", "QUIZ", "title", "Ch1 Quiz v2", "passingScorePercent", 70));
        mockMvc.perform(post("/api/v1/admin/assessments/{a}/questions", v2Quiz1)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "questionOrder", 1, "questionType", "SINGLE_CHOICE", "promptMarkdown", "v2?", "points", 10,
                                "options", List.of(
                                        Map.of("optionOrder", 1, "optionText", "Yes", "isCorrect", true),
                                        Map.of("optionOrder", 2, "optionText", "No", "isCorrect", false))))))
                .andExpect(status().isCreated());
        MvcResult v2Code1Res = mockMvc.perform(post("/api/v1/admin/chapters/{c}/assessments", v2Ch1Id)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "assessmentType", "CODING", "title", "Ch1 Code v2", "passingScorePercent", 70,
                                "codingProblem", Map.of("title", "Code v2", "promptMarkdown", "Solve v2",
                                        "starterCode", "class Main {}", "passingScorePercent", 70)))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode v2Code1Node = objectMapper.readTree(v2Code1Res.getResponse().getContentAsString());
        UUID v2Code1Id = UUID.fromString(v2Code1Node.get("id").asText());
        UUID v2Prob1Id = UUID.fromString(v2Code1Node.get("codingProblemId").asText());
        UUID v2PubTc = postAndId("/api/v1/admin/coding-problems/" + v2Prob1Id + "/test-cases", adminCookie, Map.of(
                "caseOrder", 1, "isPublic", true, "inputData", "1", "expectedOutput", "1", "weight", 10));

        UUID v2Quiz2 = postAndId("/api/v1/admin/chapters/" + v2Ch2Id + "/assessments", adminCookie, Map.of(
                "assessmentType", "QUIZ", "title", "Ch2 Quiz v2", "passingScorePercent", 70));
        mockMvc.perform(post("/api/v1/admin/assessments/{a}/questions", v2Quiz2)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "questionOrder", 1, "questionType", "SINGLE_CHOICE", "promptMarkdown", "v2c2?", "points", 10,
                                "options", List.of(
                                        Map.of("optionOrder", 1, "optionText", "Yes", "isCorrect", true),
                                        Map.of("optionOrder", 2, "optionText", "No", "isCorrect", false))))))
                .andExpect(status().isCreated());
        MvcResult v2Code2Res = mockMvc.perform(post("/api/v1/admin/chapters/{c}/assessments", v2Ch2Id)
                        .cookie(adminCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "assessmentType", "CODING", "title", "Ch2 Code v2", "passingScorePercent", 70,
                                "codingProblem", Map.of("title", "Code 2 v2", "promptMarkdown", "Solve 2 v2",
                                        "starterCode", "class Main {}", "passingScorePercent", 70)))))
                .andExpect(status().isCreated()).andReturn();
        UUID v2Prob2Id = UUID.fromString(objectMapper.readTree(v2Code2Res.getResponse().getContentAsString())
                .get("codingProblemId").asText());
        postAndId("/api/v1/admin/coding-problems/" + v2Prob2Id + "/test-cases", adminCookie, Map.of(
                "caseOrder", 1, "isPublic", true, "inputData", "2", "expectedOutput", "2", "weight", 10));

        mockMvc.perform(post("/api/v1/admin/versions/{v}/publish", v2Id).cookie(adminCookie).with(csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/faculty/offerings/{o}/upgrade", d.offeringId)
                        .cookie(facultyCookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetCourseVersionId", v2Id))))
                .andExpect(status().isOk());

        // Student1 retains earned Chapter 2 unlock on v2!
        mockMvc.perform(get("/api/v1/student/offerings/{o}/chapters/{c}", d.offeringId, v2Ch2Id).cookie(student1Cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Chapter 2 v2"))
                .andExpect(jsonPath("$.unlocked").value(true));

        // Student3 passes v2 coding ONLY (without passing v2 quiz): v1 quiz pass does NOT carry unfinished gate into v2!
        UUID s3v2Sub = postAndId("/api/v1/student/offerings/" + d.offeringId + "/coding/" + v2Code1Id + "/submissions",
                student3Cookie, Map.of(
                        "fileName", "Main.java", "sourceCode", "class Main {}", "idempotencyKey", UUID.randomUUID()));
        simulateWorkerPassWithPublicAndHiddenResults(s3v2Sub, v2PubTc, null);
        mockMvc.perform(post("/api/v1/student/offerings/{o}/chapters/{c}/evaluate-unlock", d.offeringId, v2Ch2Id)
                        .cookie(student3Cookie).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unlocked").value(false))
                .andExpect(jsonPath("$.reasonCode").value("DUAL_GATE_INCOMPLETE"));
    }

    private UUID postAndId(String path, Cookie cookie, Map<String, Object> body) throws Exception {
        MvcResult res = mockMvc.perform(post(path)
                        .cookie(cookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText());
    }

    private Cookie login(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return res.getResponse().getCookie("ASSESSMENT_SESSION");
    }

    private static String extractSqlState(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof SQLException sqlEx && sqlEx.getSQLState() != null) {
                return sqlEx.getSQLState();
            }
            cur = cur.getCause();
        }
        return null;
    }

    private static String readResource(String path) throws Exception {
        try (var in = Stage33B3StudentLearningIT.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private record CourseData(
            UUID courseId, UUID offeringId, UUID ch1Id, UUID ch1LineageId, UUID ch2Id, UUID ch2LineageId,
            UUID quiz1Id, UUID code1Id, UUID quiz2Id, UUID code2Id,
            UUID q1SingleId, UUID q1SingleOkId, UUID q1MultiId, UUID q1MultiOk1Id, UUID q1MultiOk2Id,
            UUID pubTcId, UUID hidTcId, UUID enrollment1Id) {
    }
}
