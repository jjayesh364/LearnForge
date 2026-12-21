package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.ai.AiRateLimiter;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.security.LoginRateLimiter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.hslf.usermodel.HSLFSlide;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFPictureData;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.springframework.mock.web.MockMultipartFile;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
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
class Stage33B2ControlPlaneIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");
    private static final byte[] SIGNING_KEY_1_BYTES = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final String SIGNING_KEY_1_B64 = Base64.getEncoder().encodeToString(SIGNING_KEY_1_BYTES);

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

        String postV3DbaSql = readResource("/db/dba/post_v3_transfer_proc_ownership.sql");
        String postV4DbaSql = readResource("/db/dba/post_v4_transfer_proc_ownership.sql");
        String postV5DbaSql = readResource("/db/dba/post_v5_transfer_proc_ownership.sql");

        try (Connection dba = DriverManager.getConnection(
                     postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(postV3DbaSql);
            st.execute(postV4DbaSql);
            st.execute(postV5DbaSql);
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
        registry.add("app.ai.rate-limit.max-requests", () -> "5");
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

    @Autowired
    @Qualifier("facultyJdbcTemplate")
    private JdbcTemplate facultyJdbcTemplate;

    private Cookie adminCookie;
    private Cookie facultyACookie;
    private Cookie facultyBCookie;
    private Cookie student1Cookie;
    private UUID facultyAId;
    private UUID facultyBId;
    private UUID student1Id;
    private UUID student2Id;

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
        testSupport.createActiveUser("Registrar Admin", "admin@u.edu", "PassStrong#1234", UserRole.ADMIN, false);
        facultyAId = testSupport.createActiveUser("Dr. Kavita Iyer", "facultyA@u.edu", "PassStrong#1234", UserRole.FACULTY, false).getId();
        facultyBId = testSupport.createActiveUser("Prof. Arvind Menon", "facultyB@u.edu", "PassStrong#1234", UserRole.FACULTY, false).getId();
        student1Id = testSupport.createActiveUser("Ananya Sharma", "student1@u.edu", "PassStrong#1234", UserRole.STUDENT, false).getId();
        student2Id = testSupport.createActiveUser("Rohan Deshmukh", "student2@u.edu", "PassStrong#1234", UserRole.STUDENT, false).getId();

        adminCookie = login("admin@u.edu", "PassStrong#1234");
        facultyACookie = login("facultyA@u.edu", "PassStrong#1234");
        facultyBCookie = login("facultyB@u.edu", "PassStrong#1234");
        student1Cookie = login("student1@u.edu", "PassStrong#1234");
    }

    @Test
    void endToEndAdminCourseStudioAiDualGatePublishAndImmutability() throws Exception {
        // 1. Create Master Course + duplicate code 409 check
        MvcResult courseRes = mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CS-301\",\"title\":\"Algorithms Studio\",\"description\":\"Canonical Studio\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("CS-301"))
                .andReturn();
        String courseId = jsonField(courseRes, "id");

        mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"cs-301\",\"title\":\"Duplicate\"}"))
                .andExpect(status().isConflict());

        // 2. Create DRAFT v1 + Chapters + Reorder + Lesson + Materials (unsafe URL rejected)
        MvcResult v1Res = mockMvc.perform(post("/api/v1/admin/courses/{cid}/versions", courseId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Fall Edition\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.versionNumber").value(1))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn();
        String v1Id = jsonField(v1Res, "id");

        String ch1Id = jsonField(mockMvc.perform(post("/api/v1/admin/versions/{vid}/chapters", v1Id)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Asymptotics\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        String ch2Id = jsonField(mockMvc.perform(post("/api/v1/admin/versions/{vid}/chapters", v1Id)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"AVL Trees\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        mockMvc.perform(put("/api/v1/admin/versions/{vid}/chapters/reorder", v1Id)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderedIds\":[\"" + ch2Id + "\",\"" + ch1Id + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(ch2Id))
                .andExpect(jsonPath("$[0].chapterOrder").value(1));

        String lessonId = jsonField(mockMvc.perform(post("/api/v1/admin/chapters/{ch}/lessons", ch1Id)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Big-O Proof\",\"contentMarkdown\":\"# Proof\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        mockMvc.perform(post("/api/v1/admin/lessons/{lid}/materials", lessonId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"materialType\":\"REFERENCE_LINK\",\"title\":\"Bad\",\"contentUrl\":\"javascript:alert(1)\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/admin/lessons/{lid}/materials", lessonId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"materialType\":\"REFERENCE_LINK\",\"title\":\"Reference Notes\",\"contentUrl\":\"https://learnforge.edu/notes\"}"))
                .andExpect(status().isCreated());

        // 3. Dual-gate publish rejection while assessments are missing
        mockMvc.perform(post("/api/v1/admin/versions/{vid}/publish", v1Id)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isBadRequest());

        // Add required Quiz & Coding for both chapters
        for (String ch : new String[]{ch1Id, ch2Id}) {
            addRequiredQuizAndCoding(v1Id, ch);
        }

        // 4. Launch AI Generation Job -> publish blocked while AI proposal PENDING
        MvcResult aiJobRes = mockMvc.perform(post("/api/v1/admin/versions/{vid}/ai-jobs", v1Id)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"SYLLABUS_TEXT\",\"sourceTitle\":\"Trees Syllabus\",\"sourceText\":\"Balanced Search Trees\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode aiTree = objectMapper.readTree(aiJobRes.getResponse().getContentAsString());
        assertThat(aiTree.get("proposals").size()).isGreaterThanOrEqualTo(2);

        mockMvc.perform(post("/api/v1/admin/versions/{vid}/publish", v1Id)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isBadRequest());

        // Accept first proposal (CHAPTER_OUTLINE -> creates Ch 3 — must satisfy dual gate or reject/accept cleanly)
        // Reject chapter-level outline proposal and accept question proposal onto ch1, OR accept all then add quiz/coding.
        for (JsonNode prop : aiTree.get("proposals")) {
            String propId = prop.get("id").asText();
            String decision = "CHAPTER_OUTLINE".equals(prop.get("proposalType").asText()) ? "REJECTED" : "ACCEPTED";
            mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", propId)
                            .cookie(adminCookie).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"decision\":\"" + decision + "\",\"targetChapterId\":\"" + ch1Id + "\"}"))
                    .andExpect(status().isOk());
        }

        // 5. Publish v1 now succeeds & enforces immutability
        mockMvc.perform(post("/api/v1/admin/versions/{vid}/publish", v1Id)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        mockMvc.perform(post("/api/v1/admin/versions/{vid}/chapters", v1Id)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Illegal After Publish\"}"))
                .andExpect(status().isBadRequest());

        // Student role blocked on Admin endpoint
        mockMvc.perform(get("/api/v1/admin/courses").cookie(student1Cookie))
                .andExpect(status().isForbidden());
    }

    @Test
    void facultyScopedDraftEditPermissionsActiveExpiredAndRevokedEnforcedByRls() throws Exception {
        String courseId = jsonField(mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CS-310\",\"title\":\"Systems\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        String draftV1 = jsonField(mockMvc.perform(post("/api/v1/admin/courses/{cid}/versions", courseId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Draft v1\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        // Unpermitted faculty blocked by RLS
        mockMvc.perform(post("/api/v1/faculty/versions/{vid}/chapters", draftV1)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Unauthorized Chapter\"}"))
                .andExpect(status().isForbidden());

        // Grant ACTIVE permission with expiry 1h ahead
        String futureExpiry = Instant.now().plusSeconds(3600).toString();
        MvcResult permRes = mockMvc.perform(post("/api/v1/admin/courses/{cid}/edit-permissions", courseId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"facultyUserId\":\"" + facultyAId + "\",\"expiresAt\":\"" + futureExpiry + "\",\"notes\":\"Lab updates\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String permId = jsonField(permRes, "id");

        // Faculty A can now create & edit in DRAFT v1 via assessment_faculty pool
        String facChapterId = jsonField(mockMvc.perform(post("/api/v1/faculty/versions/{vid}/chapters", draftV1)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Concurrency Lab\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        mockMvc.perform(put("/api/v1/faculty/chapters/{chid}", facChapterId)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Concurrency Lab Revised\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Concurrency Lab Revised"));

        // Faculty B (still unpermitted) cannot edit Faculty A's permitted DRAFT
        mockMvc.perform(put("/api/v1/faculty/chapters/{chid}", facChapterId)
                        .cookie(facultyBCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Faculty B Intrusion\"}"))
                .andExpect(status().isForbidden());

        // Expire permission by adjusting expires_at in DB (preserving expires_at > granted_at CHECK!)
        jdbcTemplate.update(
                "UPDATE public.course_edit_permissions SET granted_at = NOW() - INTERVAL '2 hours', expires_at = NOW() - INTERVAL '1 hour' WHERE id = ?",
                UUID.fromString(permId));

        mockMvc.perform(post("/api/v1/faculty/chapters/{chid}/lessons", facChapterId)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Blocked Expired Lesson\"}"))
                .andExpect(status().isForbidden());

        // Admin grants non-expiring permission, verifies edit works, then revokes -> blocked immediately
        String perm2Id = jsonField(mockMvc.perform(post("/api/v1/admin/courses/{cid}/edit-permissions", courseId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"facultyUserId\":\"" + facultyAId + "\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        mockMvc.perform(post("/api/v1/faculty/chapters/{chid}/lessons", facChapterId)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Permitted Lesson\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/admin/courses/{cid}/edit-permissions/{pid}/revoke", courseId, perm2Id)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"Work completed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVOKED"));

        mockMvc.perform(post("/api/v1/faculty/chapters/{chid}/lessons", facChapterId)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Blocked Revoked Lesson\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void offeringsV4UpgradeGroupsAutoSyncDeadlinesTransferAndDirectoryIsolation() throws Exception {
        // Seed published v1 + v2 of Master Course
        String courseId = jsonField(mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CS-320\",\"title\":\"Operating Systems\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        String v1Id = createAndPublishMinimalVersion(courseId, "v1");
        String v2Id = createAndPublishMinimalVersion(courseId, "v2");

        // Faculty A browses published courses & previews v1
        mockMvc.perform(get("/api/v1/faculty/courses").cookie(facultyACookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("CS-320"));

        MvcResult previewV1Res = mockMvc.perform(get("/api/v1/faculty/versions/{vid}/preview", v1Id)
                        .cookie(facultyACookie))
                .andExpect(status().isOk())
                .andReturn();
        String v1ChId = objectMapper.readTree(previewV1Res.getResponse().getContentAsString())
                .get("chapters").get(0).get("chapter").get("id").asText();

        // Faculty A creates Offering 1 on v1 (fn_create_faculty_offering)
        String off1Id = jsonField(mockMvc.perform(post("/api/v1/faculty/offerings")
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"courseVersionId\":\"" + v1Id + "\",\"title\":\"Section A\",\"academicTerm\":\"Fall 2026\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currentVersionNumber").value(1))
                .andReturn(), "id");

        // Faculty B is isolated from Faculty A's offering
        mockMvc.perform(get("/api/v1/faculty/offerings/{oid}", off1Id).cookie(facultyBCookie))
                .andExpect(status().isForbidden());

        // Faculty A upgrades Offering 1 to PUBLISHED v2 via V4 fn_upgrade_faculty_offering
        mockMvc.perform(post("/api/v1/faculty/offerings/{oid}/upgrade", off1Id)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetCourseVersionId\":\"" + v2Id + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.versionNumber").value(2))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        mockMvc.perform(get("/api/v1/faculty/offerings/{oid}/versions", off1Id).cookie(facultyACookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // Admin creates Group + adds Student 1 & Student 2 -> Faculty A maps Group -> both ACTIVE automatically
        String groupId = jsonField(mockMvc.perform(post("/api/v1/admin/groups")
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"COHORT-1\",\"name\":\"Honors Cohort\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        mockMvc.perform(post("/api/v1/admin/groups/{gid}/members", groupId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentUserId\":\"" + student1Id + "\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/admin/groups/{gid}/members", groupId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentUserId\":\"" + student2Id + "\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/faculty/offerings/{oid}/groups", off1Id)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groupId\":\"" + groupId + "\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/faculty/offerings/{oid}/enrollments", off1Id)
                        .cookie(facultyACookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // Removing student2 from group marks student2 DROPPED cleanly
        mockMvc.perform(delete("/api/v1/admin/groups/{gid}/members/{sid}", groupId, student2Id)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/faculty/offerings/{oid}/enrollments", off1Id)
                        .cookie(facultyACookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.studentUserId=='" + student2Id + "')].status").value("DROPPED"));

        // Chapter deadline upsert + history check (v2 chapter needed for v2 offering; fetch v2 chapter)
        MvcResult previewV2Res = mockMvc.perform(get("/api/v1/faculty/versions/{vid}/preview", v2Id)
                        .cookie(facultyACookie))
                .andExpect(status().isOk()).andReturn();
        String v2ChId = objectMapper.readTree(previewV2Res.getResponse().getContentAsString())
                .get("chapters").get(0).get("chapter").get("id").asText();

        mockMvc.perform(put("/api/v1/faculty/offerings/{oid}/deadlines", off1Id)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chapterId\":\"" + v2ChId + "\",\"dueAt\":\"2026-12-20T23:59:00Z\",\"blockAfterDeadline\":false,\"changeReason\":\"Initial schedule\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/faculty/offerings/{oid}/deadlines", off1Id)
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chapterId\":\"" + v2ChId + "\",\"dueAt\":\"2026-12-24T23:59:00Z\",\"blockAfterDeadline\":true,\"changeReason\":\"Extended\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/faculty/offerings/{oid}/deadlines/{chid}/history", off1Id, v2ChId)
                        .cookie(facultyACookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // Joint offering transfer by Faculty A between two offerings she owns
        String off2Id = jsonField(mockMvc.perform(post("/api/v1/faculty/offerings")
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"courseVersionId\":\"" + v2Id + "\",\"title\":\"Section B\",\"academicTerm\":\"Fall 2026\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        mockMvc.perform(post("/api/v1/faculty/offerings/transfer")
                        .cookie(facultyACookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentUserId\":\"" + student1Id + "\",\"fromOfferingId\":\"" + off1Id + "\",\"toOfferingId\":\"" + off2Id + "\",\"reason\":\"Lab rebalance\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fromOfferingId").value(off1Id))
                .andExpect(jsonPath("$.toOfferingId").value(off2Id));

        // Faculty progress response preserves Student UUIDs only & zero public.users access
        mockMvc.perform(get("/api/v1/faculty/offerings/{oid}/progress", off2Id)
                        .cookie(facultyACookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrollments[0].studentUserId").value(student1Id.toString()))
                .andExpect(jsonPath("$.enrollments[0].email").doesNotExist());

        assertThatThrownBy(() -> facultyJdbcTemplate.queryForList("SELECT id, email FROM public.users"))
                .satisfies(ex -> {
                    Throwable cause = ex.getCause();
                    assertThat(cause).isInstanceOf(SQLException.class);
                    assertThat(((SQLException) cause).getSQLState()).isEqualTo("42501");
                });

        // Audit logs recorded end-to-end
        Long auditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.audit_logs WHERE action IN ('COURSE_CREATED','COURSE_VERSION_PUBLISHED','FACULTY_OFFERING_CREATED','OFFERING_CREATED','OFFERING_VERSION_UPGRADED','FACULTY_OFFERING_VERSION_UPGRADED','ENROLLMENT_TRANSFERRED')",
                Long.class);
        assertThat(auditCount).isGreaterThanOrEqualTo(5L);

        // Ensure v1ChId wasn't left unused & confirm admin assignment/removal revokes Faculty access
        assertThat(v1ChId).isNotBlank();
        String adminOffId = jsonField(mockMvc.perform(post("/api/v1/admin/offerings")
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"courseVersionId\":\"" + v1Id + "\",\"title\":\"Admin Unassigned Section\",\"academicTerm\":\"Fall 2026\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        mockMvc.perform(get("/api/v1/faculty/offerings/{oid}", adminOffId).cookie(facultyBCookie))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/admin/offerings/{oid}/faculty", adminOffId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"facultyUserId\":\"" + facultyBId + "\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/faculty/offerings/{oid}", adminOffId).cookie(facultyBCookie))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/admin/offerings/{oid}/faculty/{fid}", adminOffId, facultyBId)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/faculty/offerings/{oid}", adminOffId).cookie(facultyBCookie))
                .andExpect(status().isForbidden());
    }

    @Test
    void aiEditedProposalsValidateStrictMultipleChoiceHiddenTestsAndRateLimiting() throws Exception {
        String courseId = jsonField(mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CS-AI-34A\",\"title\":\"AI Curriculum Lab\",\"creationSource\":\"AI_GENERATED\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        String versionId = jsonField(mockMvc.perform(post("/api/v1/admin/courses/{cid}/versions", courseId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"AI Draft v1\",\"creationSource\":\"AI_GENERATED\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reviewStatus").value("PENDING_REVIEW"))
                .andReturn(), "id");

        MvcResult jobRes = mockMvc.perform(post("/api/v1/admin/versions/{vid}/ai-jobs", versionId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"SYLLABUS_TEXT\",\"sourceTitle\":\"Stacks & Queues\",\"sourceText\":\"LIFO stack and FIFO queue operations\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("GENERATED_PENDING_REVIEW"))
                .andExpect(jsonPath("$.providerName").value("MOCK_DETERMINISTIC"))
                .andReturn();

        JsonNode jobJson = objectMapper.readTree(jobRes.getResponse().getContentAsString());
        JsonNode proposals = jobJson.get("proposals");
        assertThat(proposals.size()).isEqualTo(5);

        String chapterPropId = proposals.get(0).get("id").asText();
        String lessonPropId = proposals.get(1).get("id").asText();
        String singleMcqPropId = proposals.get(2).get("id").asText();
        String multiMcqPropId = proposals.get(3).get("id").asText();
        String codingPropId = proposals.get(4).get("id").asText();

        // Accept chapter first
        String appliedChapterId = jsonField(mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", chapterPropId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("ACCEPTED"))
                .andReturn(), "appliedEntityId");

        // Accept lesson (with learning material persisted)
        String appliedLessonId = jsonField(mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", lessonPropId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"targetChapterId\":\"" + appliedChapterId + "\"}"))
                .andExpect(status().isOk())
                .andReturn(), "appliedEntityId");
        Long materialCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.learning_materials WHERE lesson_id = ?::uuid",
                Long.class,
                appliedLessonId);
        assertThat(materialCount).isEqualTo(1L);

        // Reject invalid EDITED_ACCEPTED MCQ (0 correct options) cleanly with 400
        String badMcqEdit = objectMapper.writeValueAsString(java.util.Map.of(
                "decision", "EDITED_ACCEPTED",
                "targetChapterId", appliedChapterId,
                "editedPayloadJson", """
                        {
                          "questionType":"MULTIPLE_CHOICE",
                          "promptMarkdown":"Broken question",
                          "options":[
                            {"optionText":"Opt 1","isCorrect":false},
                            {"optionText":"Opt 2","isCorrect":false}
                          ],
                          "partialCreditEnabled":true,
                          "explanationMarkdown":"Explain",
                          "difficulty":"MEDIUM",
                          "topicTag":"Stacks",
                          "points":10
                        }"""));
        mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", singleMcqPropId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badMcqEdit))
                .andExpect(status().isBadRequest());

        // Reject invalid EDITED_ACCEPTED Coding Problem (missing hiddenTestCases) cleanly with 400
        String badCodingEdit = objectMapper.writeValueAsString(java.util.Map.of(
                "decision", "EDITED_ACCEPTED",
                "targetChapterId", appliedChapterId,
                "editedPayloadJson", """
                        {
                          "title":"Broken Coding",
                          "promptMarkdown":"Read stdin",
                          "inputFormat":"1 int",
                          "outputFormat":"1 int",
                          "constraints":"N <= 10",
                          "starterCode":"public class Main { public static void main(String[] a) {} }",
                          "passingScorePercent":70,
                          "timeLimitMs":2000,
                          "memoryLimitMb":256,
                          "publicTestCases":[{"inputData":"1","expectedOutput":"1","weight":100}],
                          "hiddenTestCases":[]
                        }"""));
        mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", codingPropId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badCodingEdit))
                .andExpect(status().isBadRequest());

        // Accept valid single-choice MCQ
        mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", singleMcqPropId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"targetChapterId\":\"" + appliedChapterId + "\"}"))
                .andExpect(status().isOk());

        // Valid EDITED_ACCEPTED MULTIPLE_CHOICE persisted as MULTIPLE_CHOICE
        String validMultiEdit = objectMapper.writeValueAsString(java.util.Map.of(
                "decision", "EDITED_ACCEPTED",
                "targetChapterId", appliedChapterId,
                "editedPayloadJson", """
                        {
                          "questionType":"MULTIPLE_CHOICE",
                          "promptMarkdown":"Which structures allow O(1) push?",
                          "options":[
                            {"optionText":"Array-backed stack","isCorrect":true},
                            {"optionText":"Linked-list stack","isCorrect":true},
                            {"optionText":"Linear scan priority list","isCorrect":false}
                          ],
                          "partialCreditEnabled":true,
                          "explanationMarkdown":"Both contiguous and linked stacks push at the head in O(1).",
                          "difficulty":"MEDIUM",
                          "topicTag":"Stacks",
                          "points":15
                        }"""));
        String appliedMultiId = jsonField(mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", multiMcqPropId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validMultiEdit))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("EDITED_ACCEPTED"))
                .andReturn(), "appliedEntityId");
        String qType = jdbcTemplate.queryForObject(
                "SELECT question_type FROM public.assessment_questions WHERE id = ?::uuid",
                String.class,
                appliedMultiId);
        assertThat(qType).isEqualTo("MULTIPLE_CHOICE");

        // Valid EDITED_ACCEPTED Java 21 Main.java CODING_PROBLEM with both public & hidden test cases
        String validCodingEdit = objectMapper.writeValueAsString(java.util.Map.of(
                "decision", "EDITED_ACCEPTED",
                "targetChapterId", appliedChapterId,
                "editedPayloadJson", """
                        {
                          "title":"Stack Top Echo",
                          "promptMarkdown":"Read integer N and print N*2.",
                          "inputFormat":"Single integer N.",
                          "outputFormat":"Single integer 2*N.",
                          "constraints":"1 <= N <= 1000",
                          "starterCode":"import java.util.*;\\npublic class Main {\\n  public static void main(String[] args) {\\n    Scanner s = new Scanner(System.in);\\n    System.out.println(s.nextInt() * 2);\\n  }\\n}",
                          "passingScorePercent":75,
                          "timeLimitMs":1500,
                          "memoryLimitMb":256,
                          "publicTestCases":[{"inputData":"3\\n","expectedOutput":"6\\n","weight":40}],
                          "hiddenTestCases":[{"inputData":"21\\n","expectedOutput":"42\\n","weight":60}]
                        }"""));
        String appliedProblemId = jsonField(mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", codingPropId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validCodingEdit))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("EDITED_ACCEPTED"))
                .andReturn(), "appliedEntityId");

        Long publicTcCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.coding_test_cases WHERE problem_id = ?::uuid AND is_public = TRUE",
                Long.class, appliedProblemId);
        Long hiddenTcCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.coding_test_cases WHERE problem_id = ?::uuid AND is_public = FALSE",
                Long.class, appliedProblemId);
        assertThat(publicTcCount).isEqualTo(1L);
        assertThat(hiddenTcCount).isEqualTo(1L);

        // Publish remains blocked while version reviewStatus=PENDING_REVIEW, succeeds after Admin approves
        mockMvc.perform(post("/api/v1/admin/versions/{vid}/publish", versionId)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/v1/admin/versions/{vid}", versionId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"AI Draft v1\",\"description\":\"Approved\",\"reviewStatus\":\"APPROVED\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/admin/versions/{vid}/publish", versionId)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        // AI-specific rate limiting: max-requests=5 -> 4 consumed earlier? 1 consumed above, consume remaining 4 -> 6th hits 429!
        String draftV2 = jsonField(mockMvc.perform(post("/api/v1/admin/courses/{cid}/versions", courseId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"AI Draft v2\",\"creationSource\":\"AI_GENERATED\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(post("/api/v1/admin/versions/{vid}/ai-jobs", draftV2)
                            .cookie(adminCookie).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"sourceType\":\"SYLLABUS_TEXT\",\"sourceTitle\":\"Batch " + i + "\",\"sourceText\":\"Topic " + i + "\"}"))
                    .andExpect(status().isCreated());
        }
        mockMvc.perform(post("/api/v1/admin/versions/{vid}/ai-jobs", draftV2)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"SYLLABUS_TEXT\",\"sourceTitle\":\"Over limit\",\"sourceText\":\"Rate limit test\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("AI_RATE_LIMIT_EXCEEDED"));
    }

    @Test
    void multiFormatPdfAndPowerPointAiUploadWorkflow() throws Exception {
        String courseId = jsonField(mockMvc.perform(post("/api/v1/admin/courses")
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CS-AI-34B\",\"title\":\"Stage 3.4B Document Ingestion\",\"creationSource\":\"AI_GENERATED\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        String versionId = jsonField(mockMvc.perform(post("/api/v1/admin/courses/{cid}/versions", courseId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Multi-Format AI Draft v1\",\"creationSource\":\"AI_GENERATED\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        MockMultipartFile pdfFile = new MockMultipartFile(
                "file", "syllabus-cs34b.pdf", "application/pdf", buildPdfBytes("Week 1 Sorting", "Week 2 Graphs"));
        MockMultipartFile pptxFile = new MockMultipartFile(
                "file",
                "lectures-cs34b.pptx",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                buildPptxBytes());
        MockMultipartFile pptFile = new MockMultipartFile(
                "file",
                "legacy-cs34b.ppt",
                "application/vnd.ms-powerpoint",
                buildLegacyPptBytes());

        // Enforce unauthenticated 401, Faculty 403, and missing CSRF 403 on multipart endpoints
        mockMvc.perform(multipart("/api/v1/admin/versions/{vid}/ai-jobs/pdf", versionId).file(pdfFile).with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(multipart("/api/v1/admin/versions/{vid}/ai-jobs/presentation", versionId)
                        .file(pptxFile).cookie(facultyACookie).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/v1/admin/versions/{vid}/ai-jobs/pdf", versionId)
                        .file(pdfFile).cookie(adminCookie))
                .andExpect(status().isForbidden());

        Path sysTmp = Path.of(System.getProperty("java.io.tmpdir"));
        long tempCountBefore = countSyllabusTempFiles(sysTmp);

        // 1. Valid PDF upload -> persisted with PDF_UPLOAD + SHA-256 + page:1; provenance
        MvcResult pdfRes = mockMvc.perform(multipart("/api/v1/admin/versions/{vid}/ai-jobs/pdf", versionId)
                        .file(pdfFile)
                        .param("sourceTitle", "Uploaded PDF Syllabus")
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.detectedSourceType").value("PDF_UPLOAD"))
                .andExpect(jsonPath("$.sanitizedFilename").value("syllabus-cs34b.pdf"))
                .andExpect(jsonPath("$.unitCount").value(2))
                .andExpect(jsonPath("$.unitBoundaries[0]").value("Page 1"))
                .andExpect(jsonPath("$.job.sourceType").value("PDF_UPLOAD"))
                .andExpect(jsonPath("$.job.proposals[0].sourceTrace").value(org.hamcrest.Matchers.startsWith("page:1;")))
                .andReturn();
        JsonNode pdfJson = objectMapper.readTree(pdfRes.getResponse().getContentAsString());
        String pdfJobId = pdfJson.get("job").get("id").asText();
        String pdfChapterPropId = pdfJson.get("job").get("proposals").get(0).get("id").asText();
        String pdfSha = jdbcTemplate.queryForObject(
                "SELECT source_file_sha256 FROM public.ai_generation_jobs WHERE id = ?::uuid",
                String.class, pdfJobId);
        assertThat(pdfSha).hasSize(64);

        // Accepting the PDF-extracted chapter proposal inserts a chapter into the DRAFT version
        mockMvc.perform(post("/api/v1/admin/ai-proposals/{pid}/review", pdfChapterPropId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("ACCEPTED"));

        // 2. Valid PPTX upload -> persisted as PPTX_UPLOAD, image warning surfaced, slide:1; provenance, SHA-256 + audit saved
        MvcResult pptxRes = mockMvc.perform(multipart("/api/v1/admin/versions/{vid}/ai-jobs/presentation", versionId)
                        .file(pptxFile)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.detectedSourceType").value("PPTX_UPLOAD"))
                .andExpect(jsonPath("$.sanitizedFilename").value("lectures-cs34b.pptx"))
                .andExpect(jsonPath("$.unitCount").value(2))
                .andExpect(jsonPath("$.warnings[0]").value(org.hamcrest.Matchers.containsString("image shapes")))
                .andExpect(jsonPath("$.job.sourceType").value("PPTX_UPLOAD"))
                .andExpect(jsonPath("$.job.proposals[0].sourceTrace").value(org.hamcrest.Matchers.startsWith("slide:1;")))
                .andReturn();
        String pptxJobId = objectMapper.readTree(pptxRes.getResponse().getContentAsString())
                .get("job").get("id").asText();
        String pptxDbSourceType = jdbcTemplate.queryForObject(
                "SELECT source_type FROM public.ai_generation_jobs WHERE id = ?::uuid",
                String.class, pptxJobId);
        String pptxSha = jdbcTemplate.queryForObject(
                "SELECT source_file_sha256 FROM public.ai_generation_jobs WHERE id = ?::uuid",
                String.class, pptxJobId);
        String pptxAuditDetails = jdbcTemplate.queryForObject(
                "SELECT details::text FROM public.audit_logs WHERE action = 'AI_GENERATION_JOB_CREATED' AND entity_id = ?",
                String.class, pptxJobId);
        assertThat(pptxDbSourceType).isEqualTo("PPTX_UPLOAD");
        assertThat(pptxSha).hasSize(64);
        JsonNode pptxAuditJson = objectMapper.readTree(pptxAuditDetails);
        assertThat(pptxAuditJson.get("sourceType").asText()).isEqualTo("PPTX_UPLOAD");
        assertThat(pptxAuditJson.get("documentSourceType").asText()).isEqualTo("PPTX_UPLOAD");
        assertThat(pptxAuditJson.get("sanitizedFilename").asText()).isEqualTo("lectures-cs34b.pptx");

        // 3. Valid legacy PPT upload -> persisted as PPT_UPLOAD with SHA-256 & audit metadata
        MvcResult pptRes = mockMvc.perform(multipart("/api/v1/admin/versions/{vid}/ai-jobs/presentation", versionId)
                        .file(pptFile)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.detectedSourceType").value("PPT_UPLOAD"))
                .andExpect(jsonPath("$.sanitizedFilename").value("legacy-cs34b.ppt"))
                .andExpect(jsonPath("$.unitCount").value(1))
                .andExpect(jsonPath("$.job.sourceType").value("PPT_UPLOAD"))
                .andExpect(jsonPath("$.job.proposals.length()").value(5))
                .andReturn();
        String pptJobId = objectMapper.readTree(pptRes.getResponse().getContentAsString())
                .get("job").get("id").asText();
        String pptDbSourceType = jdbcTemplate.queryForObject(
                "SELECT source_type FROM public.ai_generation_jobs WHERE id = ?::uuid",
                String.class, pptJobId);
        String pptSha = jdbcTemplate.queryForObject(
                "SELECT source_file_sha256 FROM public.ai_generation_jobs WHERE id = ?::uuid",
                String.class, pptJobId);
        String pptAuditDetails = jdbcTemplate.queryForObject(
                "SELECT details::text FROM public.audit_logs WHERE action = 'AI_GENERATION_JOB_CREATED' AND entity_id = ?",
                String.class, pptJobId);
        JsonNode pptAuditJson = objectMapper.readTree(pptAuditDetails);
        assertThat(pptDbSourceType).isEqualTo("PPT_UPLOAD");
        assertThat(pptSha).hasSize(64);
        assertThat(pptAuditJson.get("sourceType").asText()).isEqualTo("PPT_UPLOAD");
        assertThat(pptAuditJson.get("documentSourceType").asText()).isEqualTo("PPT_UPLOAD");
        assertThat(pptAuditJson.get("sanitizedFilename").asText()).isEqualTo("legacy-cs34b.ppt");

        // Retrieved job listing preserves distinct PPT_UPLOAD / PPTX_UPLOAD / PDF_UPLOAD source types
        MvcResult listedJobs = mockMvc.perform(get("/api/v1/admin/versions/{vid}/ai-jobs", versionId)
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode listedArray = objectMapper.readTree(listedJobs.getResponse().getContentAsString());
        assertThat(listedArray.size()).isEqualTo(3);
        java.util.List<String> listedSourceTypes = new java.util.ArrayList<>();
        listedArray.forEach(node -> listedSourceTypes.add(node.get("sourceType").asText()));
        assertThat(listedSourceTypes).containsExactlyInAnyOrder("PDF_UPLOAD", "PPTX_UPLOAD", "PPT_UPLOAD");

        // 4. Malformed PDF rejected cleanly (400), zero orphaned AI jobs inserted, temp files cleaned up
        MockMultipartFile malformedPdf = new MockMultipartFile(
                "file", "bad.pdf", "application/pdf", "%PDF-1.4\ncorrupted".getBytes(StandardCharsets.US_ASCII));
        mockMvc.perform(multipart("/api/v1/admin/versions/{vid}/ai-jobs/pdf", versionId)
                        .file(malformedPdf)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isBadRequest());

        // 5. Invalid explicit sourceType on text endpoint rejected (400)
        mockMvc.perform(post("/api/v1/admin/versions/{vid}/ai-jobs", versionId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceType\":\"HTML_SCRAPE\",\"sourceTitle\":\"Bad\",\"sourceText\":\"Topic\"}"))
                .andExpect(status().isBadRequest());

        Long totalJobsForVersion = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.ai_generation_jobs WHERE target_course_version_id = ?::uuid",
                Long.class, versionId);
        assertThat(totalJobsForVersion).isEqualTo(3L);
        assertThat(countSyllabusTempFiles(sysTmp)).isEqualTo(tempCountBefore);
    }

    private static long countSyllabusTempFiles(Path dir) throws Exception {
        try (var stream = Files.list(dir)) {
            return stream.filter(p -> p.getFileName().toString().startsWith("learnforge-syllabus-")).count();
        }
    }

    private static byte[] buildPdfBytes(String page1, String page2) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String line : java.util.List.of(page1, page2)) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    cs.newLineAtOffset(50, 700);
                    cs.showText(line);
                    cs.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildPptxBytes() throws Exception {
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide s1 = ppt.createSlide();
            s1.createTextBox().setText("Binary Trees and Traversals");
            XSLFSlide s2 = ppt.createSlide();
            s2.createTextBox().setText("Heaps and Priority Queues");
            BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setColor(Color.YELLOW);
            g.fillRect(0, 0, 8, 8);
            g.dispose();
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(img, "png", png);
            XSLFPictureData pd = ppt.addPicture(png.toByteArray(), PictureData.PictureType.PNG);
            s2.createPicture(pd).setAnchor(new Rectangle(10, 80, 60, 40));
            ppt.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildLegacyPptBytes() throws Exception {
        try (HSLFSlideShow ppt = new HSLFSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            HSLFSlide s1 = ppt.createSlide();
            s1.createTextBox().setText("Legacy Object Oriented Principles");
            ppt.write(out);
            return out.toByteArray();
        }
    }

    private String createAndPublishMinimalVersion(String courseId, String title) throws Exception {
        String vid = jsonField(mockMvc.perform(post("/api/v1/admin/courses/{cid}/versions", courseId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        String chId = jsonField(mockMvc.perform(post("/api/v1/admin/versions/{vid}/chapters", vid)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Ch1 " + title + "\"}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        addRequiredQuizAndCoding(vid, chId);

        mockMvc.perform(post("/api/v1/admin/versions/{vid}/publish", vid)
                        .cookie(adminCookie).with(csrf()))
                .andExpect(status().isOk());
        return vid;
    }

    private void addRequiredQuizAndCoding(String versionId, String chapterId) throws Exception {
        String quizId = jsonField(mockMvc.perform(post("/api/v1/admin/chapters/{ch}/assessments", chapterId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assessmentType\":\"QUIZ\",\"title\":\"Ch Quiz\",\"passingScorePercent\":70}"))
                .andExpect(status().isCreated()).andReturn(), "id");

        mockMvc.perform(post("/api/v1/admin/assessments/{aid}/questions", quizId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "questionType":"SINGLE_CHOICE",
                                  "promptMarkdown":"What is O(1)?",
                                  "points":1,
                                  "options":[
                                    {"optionText":"Constant","isCorrect":true,"optionOrder":1},
                                    {"optionText":"Linear","isCorrect":false,"optionOrder":2}
                                  ]
                                }
                                """))
                .andExpect(status().isCreated());

        MvcResult codingRes = mockMvc.perform(post("/api/v1/admin/chapters/{ch}/assessments", chapterId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "assessmentType":"CODING",
                                  "title":"Java Lab",
                                  "passingScorePercent":70,
                                  "codingProblem":{
                                    "title":"Echo",
                                    "promptMarkdown":"Print hello",
                                    "starterCode":"public class Solution {}",
                                    "passingScorePercent":70
                                  }
                                }
                                """))
                .andExpect(status().isCreated()).andReturn();
        String problemId = objectMapper.readTree(codingRes.getResponse().getContentAsString())
                .get("codingProblemId").asText();

        mockMvc.perform(post("/api/v1/admin/coding-problems/{pid}/test-cases", problemId)
                        .cookie(adminCookie).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isPublic\":true,\"inputData\":\"hi\",\"expectedOutput\":\"hi\",\"weight\":1}"))
                .andExpect(status().isCreated());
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
        try (var in = Stage33B2ControlPlaneIT.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
