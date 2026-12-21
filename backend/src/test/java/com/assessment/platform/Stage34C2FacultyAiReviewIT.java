package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.ai.AiRateLimiter;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.security.LoginRateLimiter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class Stage34C2FacultyAiReviewIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");
    private static final byte[] SIGNING_KEY_1_BYTES = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final String SIGNING_KEY_1_B64 = Base64.getEncoder().encodeToString(SIGNING_KEY_1_BYTES);

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform_34c2")
            .withUsername("postgres")
            .withPassword("postgres_dba_pass_34c2");

    @BeforeAll
    static void bootstrapAndMigrate() throws Exception {
        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = dba.createStatement()) {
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
        registry.add("app.ai.provider", () -> "mock");
        registry.add("app.ai.rate-limit.max-requests", () -> "25");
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
    private AiRateLimiter aiRateLimiter;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Cookie adminCookie;
    private Cookie facultyACookie;
    private Cookie facultyBCookie;
    private UUID facultyAId;
    private UUID facultyBId;

    @BeforeEach
    void setUp() throws Exception {
        loginRateLimiter.clearAll();
        aiRateLimiter.clearAll();
        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("""
                    TRUNCATE TABLE
                        public.spring_session_attributes,
                        public.spring_session,
                        security_internal.used_identity_nonces,
                        public.audit_logs,
                        public.ai_proposal_review_history,
                        public.ai_generation_proposals,
                        public.ai_generation_jobs,
                        public.course_edit_permissions,
                        public.assessment_attempt_adjustments,
                        public.student_chapter_unlocks,
                        public.coding_test_case_results,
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
                        public.question_options,
                        public.assessment_questions,
                        public.coding_test_cases,
                        public.assessments,
                        public.coding_problems,
                        public.learning_materials,
                        public.lessons,
                        public.chapters,
                        public.course_versions,
                        public.courses,
                        public.account_locks,
                        public.auth_tokens,
                        public.users
                    CASCADE
                    """);
        }
        testSupport.createActiveUser("Admin 34C", "admin34c@u.edu", "AdminPass#2026!", UserRole.ADMIN, false);
        facultyAId = testSupport.createActiveUser("Faculty A", "facA34c@u.edu", "FacultyPass#2026!", UserRole.FACULTY, false).getId();
        facultyBId = testSupport.createActiveUser("Faculty B", "facB34c@u.edu", "FacultyPass#2026!", UserRole.FACULTY, false).getId();

        adminCookie = login("admin34c@u.edu", "AdminPass#2026!");
        facultyACookie = login("facA34c@u.edu", "FacultyPass#2026!");
        facultyBCookie = login("facB34c@u.edu", "FacultyPass#2026!");
    }

    @Test
    void twoStageFacultyAiReviewIsolationConcurrencyAndAdminFinalResolution() throws Exception {
        // 1. Setup Course A: Published v1 (Faculty A has an offering on v1 ONLY) + AI Draft v2 + AI Draft v3; Setup Course B: Draft v1
        String courseA = createCourse("CS-34C", "AI Assisted Systems");
        String publishedA1 = createAndPublishMinimalVersion(courseA, "v1 Published");
        String draftA2 = createAiDraftVersion(courseA, "v2 AI Draft");
        String draftA3 = createAiDraftVersion(courseA, "v3 AI Draft");
        String courseB = createCourse("CS-OTHER", "Other Course");
        String draftB1 = createAiDraftVersion(courseB, "Other Draft");

        // Faculty A creates an offering on publishedA1 — must NOT grant AI/DRAFT access to draftA2 or draftA3!
        mockMvc.perform(post("/api/v1/faculty/offerings")
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"courseVersionId\":\"" + publishedA1 + "\",\"title\":\"Sec A\",\"academicTerm\":\"Fall 2026\"}"))
                .andExpect(status().isCreated());

        // Admin creates AI PPTX job on draftA2 and text AI jobs on draftA3 and draftB1
        MockMultipartFile pptxFile = new MockMultipartFile(
                "file",
                "../../evil/week1-deck.pptx",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                buildSimplePptxBytes("Slide 1 Distributed Consensus"));
        MvcResult uploadRes = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/v1/admin/versions/{vid}/ai-jobs/presentation", draftA2)
                        .file(pptxFile).cookie(adminCookie).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sanitizedFilename").value("week1-deck.pptx"))
                .andExpect(jsonPath("$.job.sanitizedFilename").value("week1-deck.pptx"))
                .andReturn();
        JsonNode jobA2Node = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).get("job");
        String jobA2Id = jobA2Node.get("id").asText();
        JsonNode propsA2 = jobA2Node.get("proposals");
        assertThat(propsA2.size()).isEqualTo(5);

        String jobA3Id = jsonField(mockMvc.perform(post("/api/v1/admin/versions/{vid}/ai-jobs", draftA3)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"SYLLABUS_TEXT\",\"sourceTitle\":\"v3 Syllabus\",\"sourceText\":\"Paxos\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");
        String jobB1Id = jsonField(mockMvc.perform(post("/api/v1/admin/versions/{vid}/ai-jobs", draftB1)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"SYLLABUS_TEXT\",\"sourceTitle\":\"B1 Syllabus\",\"sourceText\":\"Compilers\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        String propA2ChapterId = propsA2.get(0).get("id").asText();
        String propA2LessonId = propsA2.get(1).get("id").asText();
        String propA2SingleMcqId = propsA2.get(2).get("id").asText();
        String propA2MultiMcqId = propsA2.get(3).get("id").asText();
        String propA2CodingId = propsA2.get(4).get("id").asText();
        String propA2ChapterTs = propsA2.get(0).get("updatedAt").asText();

        // 2. Offering-only Faculty A (without edit permission) & cross-course Faculty B receive consistent 403
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", draftA2).cookie(facultyACookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", publishedA1).cookie(facultyACookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/faculty/ai-jobs/{jid}", jobA2Id).cookie(facultyACookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/faculty/ai-proposals/{pid}/history", propA2ChapterId).cookie(facultyACookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", UUID.randomUUID()).cookie(facultyACookie))
                .andExpect(status().isForbidden());

        // 3. Grant VERSION-SPECIFIC permission to Faculty A strictly on draftA2
        String futureExpiry = Instant.now().plusSeconds(3600).toString();
        String verPermId = jsonField(mockMvc.perform(post("/api/v1/admin/courses/{cid}/edit-permissions", courseA)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"facultyUserId\":\"" + facultyAId + "\",\"courseVersionId\":\"" + draftA2 + "\",\"expiresAt\":\"" + futureExpiry + "\",\"notes\":\"Review v2 only\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.courseVersionId").value(draftA2))
                .andReturn(), "id");

        // Faculty A can access draftA2 jobs/details/history, CANNOT access draftA3 (cross-version) or draftB1 (cross-course); Faculty B still blocked on draftA2
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", draftA2).cookie(facultyACookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(jobA2Id))
                .andExpect(jsonPath("$[0].sanitizedFilename").value("week1-deck.pptx"))
                .andExpect(jsonPath("$[0].sourceType").value("PPTX_UPLOAD"))
                .andExpect(jsonPath("$[0].proposalCount").value(5));
        mockMvc.perform(get("/api/v1/faculty/ai-jobs/{jid}", jobA2Id).cookie(facultyACookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sanitizedFilename").value("week1-deck.pptx"))
                .andExpect(jsonPath("$.proposals[0].sourceTrace").value(org.hamcrest.Matchers.startsWith("slide:1;")));

        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", draftA3).cookie(facultyACookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/faculty/ai-jobs/{jid}", jobA3Id).cookie(facultyACookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", draftB1).cookie(facultyACookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/faculty/ai-jobs/{jid}", jobB1Id).cookie(facultyACookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/faculty/ai-jobs/{jid}", jobA2Id).cookie(facultyBCookie))
                .andExpect(status().isForbidden());

        // Faculty A cannot approve/publish version or hit Admin AI generation endpoints
        mockMvc.perform(MockMvcRequestBuilders.put("/api/v1/faculty/versions/{vid}", draftA2)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Renamed v2\",\"description\":\"Desc\",\"reviewStatus\":\"APPROVED\"}"))
                .andExpect(status().isOk());
        String cvReviewStatusAfterFacEdit = jdbcTemplate.queryForObject(
                "SELECT review_status FROM public.course_versions WHERE id = ?::uuid", String.class, draftA2);
        assertThat(cvReviewStatusAfterFacEdit).isEqualTo("PENDING_REVIEW");

        mockMvc.perform(post("/api/v1/admin/versions/{vid}/publish", draftA2).cookie(facultyACookie).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/versions/{vid}/ai-jobs", draftA2)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"SYLLABUS_TEXT\",\"sourceText\":\"Forbidden\"}"))
                .andExpect(status().isForbidden());

        // 4. Concurrency race: two concurrent Faculty reviews of propA2ChapterId with identical expectedUpdatedAt -> one 200 OK, one 409 CONFLICT
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<Integer> reviewCall = () -> {
            ready.countDown();
            go.await();
            return mockMvc.perform(post("/api/v1/faculty/ai-proposals/{pid}/review", propA2ChapterId)
                            .cookie(facultyACookie).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"decision\":\"FACULTY_ACCEPTED\",\"reviewNotes\":\"Concurrent sign-off\",\"expectedUpdatedAt\":\"" + propA2ChapterTs + "\"}"))
                    .andReturn()
                    .getResponse()
                    .getStatus();
        };
        Future<Integer> r1 = pool.submit(reviewCall);
        Future<Integer> r2 = pool.submit(reviewCall);
        ready.await();
        go.countDown();
        List<Integer> raceStatuses = List.of(r1.get(), r2.get());
        pool.shutdownNow();
        assertThat(raceStatuses).containsExactlyInAnyOrder(200, 409);

        // 5. Complete Faculty staging across remaining proposals (FACULTY_EDITED + FACULTY_REJECTED + FACULTY_ACCEPTED)
        String facEditedLessonJson = objectMapper.writeValueAsString(Map.of(
                "title", "Faculty Revised Consensus Lesson",
                "contentMarkdown", "## Raft Overview\n\nLeader election and log replication.",
                "learningObjectives", List.of("Explain term invariants"),
                "suggestedMaterials", List.of()));
        String lessonTs = propsA2.get(1).get("updatedAt").asText();
        mockMvc.perform(post("/api/v1/faculty/ai-proposals/{pid}/review", propA2LessonId)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "FACULTY_EDITED",
                                "editedPayloadJson", facEditedLessonJson,
                                "reviewNotes", "Clarified Raft terms",
                                "expectedUpdatedAt", lessonTs))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("FACULTY_EDITED"))
                .andExpect(jsonPath("$.appliedEntityId").doesNotExist());

        mockMvc.perform(post("/api/v1/faculty/ai-proposals/{pid}/review", propA2SingleMcqId)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"FACULTY_REJECTED\",\"reviewNotes\":\"Too easy\",\"expectedUpdatedAt\":\"" + propsA2.get(2).get("updatedAt").asText() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("FACULTY_REJECTED"));
        mockMvc.perform(post("/api/v1/faculty/ai-proposals/{pid}/review", propA2MultiMcqId)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"FACULTY_ACCEPTED\",\"expectedUpdatedAt\":\"" + propsA2.get(3).get("updatedAt").asText() + "\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/faculty/ai-proposals/{pid}/review", propA2CodingId)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"FACULTY_ACCEPTED\",\"expectedUpdatedAt\":\"" + propsA2.get(4).get("updatedAt").asText() + "\"}"))
                .andExpect(status().isOk());

        // Verify staging-only invariants: zero chapters inserted, applied_entity_id ALL NULL, job status PARTIALLY_REVIEWED (NOT COMPLETED!)
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.chapters WHERE course_version_id = ?::uuid", Long.class, draftA2)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.ai_generation_proposals WHERE job_id = ?::uuid AND applied_entity_id IS NOT NULL", Long.class, jobA2Id)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM public.ai_generation_jobs WHERE id = ?::uuid", String.class, jobA2Id)).isEqualTo("PARTIALLY_REVIEWED");

        // Faculty review history readable by Faculty AND Admin; append-only enforced
        mockMvc.perform(get("/api/v1/faculty/ai-proposals/{pid}/history", propA2LessonId).cookie(facultyACookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].reviewerRole").value("FACULTY"))
                .andExpect(jsonPath("$[0].previousStatus").value("PENDING"))
                .andExpect(jsonPath("$[0].newStatus").value("FACULTY_EDITED"))
                .andExpect(jsonPath("$[0].reviewNotes").value("Clarified Raft terms"));

        // Faculty regeneration request logs audit event cleanly without creating new AI jobs
        long jobsBeforeRegen = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM public.ai_generation_jobs", Long.class);
        mockMvc.perform(post("/api/v1/faculty/ai-jobs/{jid}/request-regeneration", jobA2Id)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Add Byzantine fault tolerance examples\",\"targetProposalId\":\"" + propA2SingleMcqId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.requestedByRole").value("FACULTY"));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM public.ai_generation_jobs", Long.class)).isEqualTo(jobsBeforeRegen);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.audit_logs WHERE action = 'AI_REGENERATION_REQUESTED' AND entity_id = ?",
                Long.class, jobA2Id)).isEqualTo(1L);

        // Course-wide permission (courseVersionId = NULL) allows access to both draftA2 & draftA3; expired & revoked grants fail closed
        jdbcTemplate.update("UPDATE public.course_edit_permissions SET status = 'REVOKED', revoked_at = NOW(), revoked_by_admin_user_id = ?::uuid WHERE id = ?::uuid",
                jdbcTemplate.queryForObject("SELECT id FROM public.users WHERE email = 'admin34c@u.edu'", String.class), verPermId);
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", draftA2).cookie(facultyACookie))
                .andExpect(status().isForbidden());

        String courseWidePermId = jsonField(mockMvc.perform(post("/api/v1/admin/courses/{cid}/edit-permissions", courseA)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"facultyUserId\":\"" + facultyAId + "\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", draftA3).cookie(facultyACookie))
                .andExpect(status().isOk());

        jdbcTemplate.update("UPDATE public.course_edit_permissions SET granted_at = NOW() - INTERVAL '2 hours', expires_at = NOW() - INTERVAL '1 second' WHERE id = ?::uuid",
                courseWidePermId);
        mockMvc.perform(get("/api/v1/faculty/versions/{vid}/ai-jobs", draftA3).cookie(facultyACookie))
                .andExpect(status().isForbidden());

        // 6. Publication MUST fail while Faculty-stage proposals remain unresolved by Admin
        mockMvc.perform(MockMvcRequestBuilders.put("/api/v1/admin/versions/{vid}", draftA2)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"v2 AI Draft\",\"description\":\"Approved pending proposals\",\"reviewStatus\":\"APPROVED\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/versions/{vid}/publish", draftA2).cookie(adminCookie).with(csrf()))
                .andExpect(status().isBadRequest());

        // Admin inspects Faculty history and performs final resolution (including overriding FACULTY_REJECTED & applying FACULTY_EDITED payload!)
        mockMvc.perform(get("/api/v1/admin/ai-proposals/{pid}/history", propA2LessonId).cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].reviewerRole").value("FACULTY"))
                .andExpect(jsonPath("$[0].newStatus").value("FACULTY_EDITED"));

        mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", propA2ChapterId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"reviewNotes\":\"Admin confirms\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("ACCEPTED"));

        // Accepting FACULTY_EDITED without re-sending JSON applies Faculty's edited title into lessons table!
        String appliedLessonId = jsonField(mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", propA2LessonId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"reviewNotes\":\"Applying faculty edit\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("ACCEPTED"))
                .andReturn(), "appliedEntityId");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT title FROM public.lessons WHERE id = ?::uuid", String.class, appliedLessonId))
                .isEqualTo("Faculty Revised Consensus Lesson");

        // Admin can override FACULTY_REJECTED via REJECTED or EDITED_ACCEPTED; resolve remaining 3 proposals cleanly
        mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", propA2SingleMcqId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"REJECTED\",\"reviewNotes\":\"Confirmed drop\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", propA2MultiMcqId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", propA2CodingId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\"}"))
                .andExpect(status().isOk());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM public.ai_generation_jobs WHERE id = ?::uuid", String.class, jobA2Id))
                .isEqualTo("COMPLETED");
        mockMvc.perform(get("/api/v1/admin/ai-proposals/{pid}/history", propA2LessonId).cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].reviewerRole").value("FACULTY"))
                .andExpect(jsonPath("$[1].reviewerRole").value("ADMIN"));

        // Publish succeeds now that all Faculty-staged proposals are finally resolved and dual-gate assessments are present!
        mockMvc.perform(post("/api/v1/admin/versions/{vid}/publish", draftA2).cookie(adminCookie).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        // Append-only history cannot be deleted even by assessment_app
        assertThrows(org.springframework.dao.DataAccessException.class, () ->
                jdbcTemplate.update("DELETE FROM public.ai_proposal_review_history WHERE proposal_id = ?::uuid", UUID.fromString(propA2LessonId)));
    }

    @FunctionalInterface
    private interface ActionRunner {
        void run() throws Exception;
    }

    private static void mockMvc(ActionRunner runner) throws Exception {
        runner.run();
    }

    private String createCourse(String code, String title) throws Exception {
        return jsonField(mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"title\":\"" + title + "\",\"creationSource\":\"AI_GENERATED\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");
    }

    private String createAiDraftVersion(String courseId, String title) throws Exception {
        return jsonField(mockMvc.perform(post("/api/v1/admin/courses/{cid}/versions", courseId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\",\"creationSource\":\"AI_GENERATED\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");
    }

    private String createAndPublishMinimalVersion(String courseId, String title) throws Exception {
        String vid = jsonField(mockMvc.perform(post("/api/v1/admin/courses/{cid}/versions", courseId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\",\"creationSource\":\"MANUAL\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");
        String chId = jsonField(mockMvc.perform(post("/api/v1/admin/versions/{vid}/chapters", vid)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Ch 1\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");
        String quizId = jsonField(mockMvc.perform(post("/api/v1/admin/chapters/{ch}/assessments", chId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assessmentType\":\"QUIZ\",\"title\":\"Q\",\"passingScorePercent\":70}"))
                .andExpect(status().isCreated()).andReturn(), "id");
        mockMvc.perform(post("/api/v1/admin/assessments/{aid}/questions", quizId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionType\":\"SINGLE_CHOICE\",\"promptMarkdown\":\"Q?\",\"points\":1,\"options\":[{\"optionText\":\"A\",\"isCorrect\":true,\"optionOrder\":1},{\"optionText\":\"B\",\"isCorrect\":false,\"optionOrder\":2}]}"))
                .andExpect(status().isCreated());
        MvcResult codingRes = mockMvc.perform(post("/api/v1/admin/chapters/{ch}/assessments", chId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assessmentType\":\"CODING\",\"title\":\"C\",\"passingScorePercent\":70,\"codingProblem\":{\"title\":\"P\",\"promptMarkdown\":\"M\",\"starterCode\":\"class Main{}\",\"passingScorePercent\":70}}"))
                .andExpect(status().isCreated()).andReturn();
        String probId = objectMapper.readTree(codingRes.getResponse().getContentAsString()).get("codingProblemId").asText();
        mockMvc.perform(post("/api/v1/admin/coding-problems/{pid}/test-cases", probId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isPublic\":true,\"inputData\":\"1\",\"expectedOutput\":\"1\",\"weight\":1}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/admin/versions/{vid}/publish", vid).cookie(adminCookie).with(csrf()))
                .andExpect(status().isOk());
        return vid;
    }

    private static byte[] buildSimplePptxBytes(String slideText) throws Exception {
        try (var ppt = new org.apache.poi.xslf.usermodel.XMLSlideShow();
             var out = new java.io.ByteArrayOutputStream()) {
            var s1 = ppt.createSlide();
            s1.createTextBox().setText(slideText);
            ppt.write(out);
            return out.toByteArray();
        }
    }

    private Cookie login(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getCookie("ASSESSMENT_SESSION");
    }

    private String jsonField(MvcResult result, String field) throws Exception {
        JsonNode node = objectMapper.readTree(result.getResponse().getContentAsString());
        return node.get(field).asText();
    }

    private static String readResource(String path) throws Exception {
        try (var in = Stage34C2FacultyAiReviewIT.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
