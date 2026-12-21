package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class V4SchemaAmendmentsIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");
    private static final byte[] SIGNING_KEY = "test_stage_v4_signing_key_32bytes!".getBytes(StandardCharsets.UTF_8);

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform")
            .withUsername("postgres")
            .withPassword("dba_pg_pass");

    @BeforeAll
    static void initCluster() throws Exception {
        try (Connection dba = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("CREATE ROLE assessment_migrator LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + MIGRATOR_PASS + "'");
            st.execute("CREATE ROLE assessment_worker LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + WORKER_PASS + "'");
            st.execute("CREATE ROLE assessment_proc_owner NOLOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS");
            st.execute("CREATE ROLE assessment_app LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + APP_PASS + "'");
            st.execute("CREATE ROLE assessment_student LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + STUDENT_PASS + "'");
            st.execute("CREATE ROLE assessment_faculty LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + FACULTY_PASS + "'");

            st.execute("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
            st.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator");
            st.execute("GRANT USAGE ON SCHEMA public TO assessment_app, assessment_worker, assessment_proc_owner, assessment_student, assessment_faculty");

            st.execute("CREATE SCHEMA security_internal AUTHORIZATION assessment_migrator");
            st.execute("REVOKE ALL ON SCHEMA security_internal FROM PUBLIC");
            st.execute("GRANT USAGE ON SCHEMA security_internal TO assessment_proc_owner, assessment_student, assessment_faculty, assessment_app");
            st.execute("CREATE EXTENSION pgcrypto WITH SCHEMA security_internal");
            st.execute("REVOKE ALL ON ALL FUNCTIONS IN SCHEMA security_internal FROM PUBLIC");
            st.execute("GRANT EXECUTE ON FUNCTION security_internal.hmac(bytea, bytea, text) TO assessment_proc_owner");
        }

        Flyway.configure()
                .dataSource(PG.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .baselineOnMigrate(false)
                .load()
                .migrate();

        String postV3DbaSql = readResource("/db/dba/post_v3_transfer_proc_ownership.sql");
        String postV4DbaSql = readResource("/db/dba/post_v4_transfer_proc_ownership.sql");
        String postV5DbaSql = readResource("/db/dba/post_v5_transfer_proc_ownership.sql");

        try (Connection dba = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(postV3DbaSql);
            st.execute(postV4DbaSql);
            st.execute(postV5DbaSql);
            try (PreparedStatement ps = dba.prepareStatement(
                    "INSERT INTO security_internal.signing_keys (key_version, key_secret, status) VALUES (1, ?, 'ACTIVE')")) {
                ps.setBytes(1, SIGNING_KEY);
                ps.executeUpdate();
            }
        }

        try (Connection mig = DriverManager.getConnection(PG.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS);
             Statement st = mig.createStatement()) {
            st.execute("GRANT SELECT, INSERT, UPDATE ON public.users, public.auth_tokens, public.account_locks TO assessment_app");
            st.execute("GRANT SELECT, INSERT ON public.audit_logs TO assessment_app");
            st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON public.spring_session, public.spring_session_attributes TO assessment_app");
            st.execute("GRANT SELECT ON public.flyway_schema_history TO assessment_app");
        }
    }

    @Test
    void metadataAclsAndSchemaConstraintsEnforcedAfterV4() throws Exception {
        try (Connection dba = connect(PG.getUsername(), PG.getPassword());
             Statement st = dba.createStatement()) {
            try (ResultSet rs = st.executeQuery("""
                    SELECT pg_get_userbyid(p.proowner)::text, p.prosecdef, p.provolatile::text
                    FROM pg_proc p
                    JOIN pg_namespace n ON n.oid = p.pronamespace
                    WHERE n.nspname = 'security_internal'
                      AND p.proname = 'fn_upgrade_faculty_offering'
                    """)) {
                assertTrue(rs.next());
                assertEquals("assessment_proc_owner", rs.getString(1));
                assertTrue(rs.getBoolean(2));
                assertEquals("v", rs.getString(3));
            }

            try (ResultSet rs = st.executeQuery("""
                    SELECT has_table_privilege('assessment_faculty', 'public.course_offering_versions', 'SELECT'),
                           has_table_privilege('assessment_faculty', 'public.course_offering_versions', 'INSERT'),
                           has_table_privilege('assessment_faculty', 'public.course_offering_versions', 'UPDATE'),
                           has_table_privilege('assessment_faculty', 'public.course_offering_versions', 'DELETE')
                    """)) {
                assertTrue(rs.next());
                assertTrue(rs.getBoolean(1));
                assertThat(rs.getBoolean(2)).isFalse();
                assertThat(rs.getBoolean(3)).isFalse();
                assertThat(rs.getBoolean(4)).isFalse();
            }

            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*) FROM pg_policies
                    WHERE schemaname = 'public'
                      AND (COALESCE(qual, '') ILIKE '%course_edit_permissions%' OR COALESCE(with_check, '') ILIKE '%course_edit_permissions%')
                    """)) {
                assertTrue(rs.next());
                assertEquals(42, rs.getInt(1));
            }
        }

        // Non-faculty roles cannot call fn_upgrade_faculty_offering
        UUID dummy = UUID.randomUUID();
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            assertSqlState("42501", () -> st.executeQuery(
                    "SELECT security_internal.fn_upgrade_faculty_offering('" + dummy + "', '" + dummy + "')"));
        }
        try (Connection stu = connect("assessment_student", STUDENT_PASS); Statement st = stu.createStatement()) {
            assertSqlState("42501", () -> st.executeQuery(
                    "SELECT security_internal.fn_upgrade_faculty_offering('" + dummy + "', '" + dummy + "')"));
        }

        // course_edit_permissions check constraint rejects expires_at <= granted_at (23514)
        UUID adminId = insertUser("Admin Check", "ADM_CHK_" + UUID.randomUUID() + "@u.edu", "ADMIN", "ACTIVE");
        UUID facId = insertUser("Fac Check", "FAC_CHK_" + UUID.randomUUID() + "@u.edu", "FACULTY", "ACTIVE");
        UUID courseId = insertCourse(adminId, "V4CHK_" + UUID.randomUUID().toString().substring(0, 6));
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            assertSqlState("23514", () -> st.executeUpdate(
                    "INSERT INTO public.course_edit_permissions (id, course_id, faculty_user_id, granted_by_admin_user_id, status, granted_at, expires_at) VALUES "
                            + "(gen_random_uuid(), '" + courseId + "', '" + facId + "', '" + adminId + "', 'ACTIVE', NOW(), NOW() - INTERVAL '1 minute')"));
        }
    }

    @Test
    void facultyOfferingUpgradeEnforcesScopeLifecycleHistoryAndConcurrency() throws Exception {
        UUID adminId = insertUser("Admin Up", "adm_up_" + UUID.randomUUID() + "@u.edu", "ADMIN", "ACTIVE");
        UUID facAId = insertUser("Fac Up A", "faca_up_" + UUID.randomUUID() + "@u.edu", "FACULTY", "ACTIVE");
        UUID facBId = insertUser("Fac Up B", "facb_up_" + UUID.randomUUID() + "@u.edu", "FACULTY", "ACTIVE");
        UUID facRemovedId = insertUser("Fac Rem", "facrem_up_" + UUID.randomUUID() + "@u.edu", "FACULTY", "ACTIVE");

        UUID courseId = insertCourse(adminId, "V4UP_" + UUID.randomUUID().toString().substring(0, 6));
        UUID otherCourseId = insertCourse(adminId, "V4OT_" + UUID.randomUUID().toString().substring(0, 6));
        UUID v1Id = insertPublishedCourseVersion(courseId, 1, adminId, UUID.randomUUID());
        UUID v2Id = insertPublishedCourseVersion(courseId, 2, adminId, UUID.randomUUID());
        UUID v3Id = insertPublishedCourseVersion(courseId, 3, adminId, UUID.randomUUID());
        UUID draftV4Id = insertDraftCourseVersion(courseId, 4, adminId);
        UUID otherPubV1Id = insertPublishedCourseVersion(otherCourseId, 1, adminId, UUID.randomUUID());

        // 1. Faculty-created offering via fn_create_faculty_offering -> Fac A upgrades v1 -> v2
        UUID facOfferingId;
        try (Connection facA = connect("assessment_faculty", FACULTY_PASS)) {
            facA.setAutoCommit(false);
            bindFaculty(facA, facAId, false);
            try (PreparedStatement ps = facA.prepareStatement(
                    "SELECT security_internal.fn_create_faculty_offering(?, 'V4 Fac Offering', 'Fall 2026')")) {
                ps.setObject(1, v1Id);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    facOfferingId = rs.getObject(1, UUID.class);
                }
            }
            // Direct INSERT into course_offering_versions blocked 42501
            assertSqlStateInTx(facA, "42501", () -> {
                try (Statement st = facA.createStatement()) {
                    st.executeUpdate("INSERT INTO public.course_offering_versions (id, offering_id, course_id, course_version_id, assignment_sequence, status, assigned_by_user_id) VALUES "
                            + "(gen_random_uuid(), '" + facOfferingId + "', '" + courseId + "', '" + v2Id + "', 99, 'ACTIVE', '" + facAId + "')");
                }
            });
            facA.commit();
        }

        // Unassigned Fac B cannot upgrade Fac A's offering (42501)
        try (Connection facB = connect("assessment_faculty", FACULTY_PASS)) {
            facB.setAutoCommit(false);
            bindFaculty(facB, facBId, false);
            assertSqlStateInTx(facB, "42501", () -> upgradeOffering(facB, facOfferingId, v2Id));
            facB.rollback();
        }

        // Unbound call fails (42501)
        try (Connection facA = connect("assessment_faculty", FACULTY_PASS)) {
            facA.setAutoCommit(false);
            assertSqlStateInTx(facA, "42501", () -> upgradeOffering(facA, facOfferingId, v2Id));
            facA.rollback();
        }

        // Valid Fac A upgrade: v1 -> v2
        UUID cov2Id;
        try (Connection facA = connect("assessment_faculty", FACULTY_PASS)) {
            facA.setAutoCommit(false);
            bindFaculty(facA, facAId, false);
            cov2Id = upgradeOffering(facA, facOfferingId, v2Id);
            facA.commit();
        }
        assertNotNull(cov2Id);

        // Verify cov history, single active version, creator immutability, and audit log
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT current_offering_version_id, created_by_user_id, created_by_role, course_id FROM public.course_offerings WHERE id = '" + facOfferingId + "'")) {
                assertTrue(rs.next());
                assertEquals(cov2Id, rs.getObject(1, UUID.class));
                assertEquals(facAId, rs.getObject(2, UUID.class));
                assertEquals("FACULTY", rs.getString(3));
                assertEquals(courseId, rs.getObject(4, UUID.class));
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT assignment_sequence, status, course_version_id FROM public.course_offering_versions WHERE offering_id = '" + facOfferingId + "' ORDER BY assignment_sequence")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
                assertEquals("SUPERSEDED", rs.getString(2));
                assertEquals(v1Id, rs.getObject(3, UUID.class));
                assertTrue(rs.next());
                assertEquals(2, rs.getInt(1));
                assertEquals("ACTIVE", rs.getString(2));
                assertEquals(v2Id, rs.getObject(3, UUID.class));
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM public.audit_logs WHERE action = 'FACULTY_OFFERING_VERSION_UPGRADED' AND entity_id = '" + facOfferingId + "'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
        }

        // Negative target checks: same version, DRAFT version, different course version -> P0409
        try (Connection facA = connect("assessment_faculty", FACULTY_PASS)) {
            facA.setAutoCommit(false);
            bindFaculty(facA, facAId, false);
            assertSqlStateInTx(facA, "P0409", () -> upgradeOffering(facA, facOfferingId, v2Id));
            assertSqlStateInTx(facA, "P0409", () -> upgradeOffering(facA, facOfferingId, draftV4Id));
            assertSqlStateInTx(facA, "P0409", () -> upgradeOffering(facA, facOfferingId, otherPubV1Id));
            facA.rollback();
        }

        // 2. Admin-created offering assigned to Fac B (while Fac Removed has status=REMOVED)
        UUID adminOfferingId = UUID.randomUUID();
        UUID adminCov1Id = UUID.randomUUID();
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            st.execute("INSERT INTO public.course_offerings (id, course_id, current_offering_version_id, title, academic_term, created_by_user_id, created_by_role, status) VALUES "
                    + "('" + adminOfferingId + "', '" + courseId + "', '" + adminCov1Id + "', 'Admin Managed', 'Spring', '" + adminId + "', 'ADMIN', 'ACTIVE')");
            st.execute("INSERT INTO public.course_offering_versions (id, offering_id, course_id, course_version_id, assignment_sequence, status, assigned_by_user_id) VALUES "
                    + "('" + adminCov1Id + "', '" + adminOfferingId + "', '" + courseId + "', '" + v1Id + "', 1, 'ACTIVE', '" + adminId + "')");
            st.execute("INSERT INTO public.course_offering_faculty (id, offering_id, faculty_user_id, assignment_role, assignment_source, status, assigned_by_user_id) VALUES "
                    + "(gen_random_uuid(), '" + adminOfferingId + "', '" + facBId + "', 'PRIMARY_INSTRUCTOR', 'ADMIN_ASSIGNED', 'ACTIVE', '" + adminId + "')");
            st.execute("INSERT INTO public.course_offering_faculty (id, offering_id, faculty_user_id, assignment_role, assignment_source, status, assigned_by_user_id, removed_at) VALUES "
                    + "(gen_random_uuid(), '" + adminOfferingId + "', '" + facRemovedId + "', 'CO_INSTRUCTOR', 'ADMIN_ASSIGNED', 'REMOVED', '" + adminId + "', NOW())");
            app.commit();
        }

        // Removed faculty rejected 42501
        try (Connection facRem = connect("assessment_faculty", FACULTY_PASS)) {
            facRem.setAutoCommit(false);
            bindFaculty(facRem, facRemovedId, false);
            assertSqlStateInTx(facRem, "42501", () -> upgradeOffering(facRem, adminOfferingId, v2Id));
            facRem.rollback();
        }

        // Concurrent upgrades from assigned Fac B on adminOfferingId:
        // Thread 1 upgrades to v2, Thread 2 upgrades to v3 (both serialize via FOR UPDATE, 0 deadlocks, 1 ACTIVE cov)
        ExecutorService exec = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        try {
            List<Callable<UUID>> calls = List.of(
                    () -> {
                        gate.await();
                        try (Connection c = connect("assessment_faculty", FACULTY_PASS)) {
                            c.setAutoCommit(false);
                            bindFaculty(c, facBId, false);
                            UUID id = upgradeOffering(c, adminOfferingId, v2Id);
                            c.commit();
                            return id;
                        }
                    },
                    () -> {
                        gate.await();
                        try (Connection c = connect("assessment_faculty", FACULTY_PASS)) {
                            c.setAutoCommit(false);
                            bindFaculty(c, facBId, false);
                            UUID id = upgradeOffering(c, adminOfferingId, v3Id);
                            c.commit();
                            return id;
                        }
                    }
            );
            gate.countDown();
            List<Future<UUID>> futures = new ArrayList<>();
            for (Callable<UUID> call : calls) {
                futures.add(exec.submit(call));
            }
            for (Future<UUID> f : futures) {
                assertNotNull(f.get());
            }
        } finally {
            exec.shutdownNow();
        }

        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FILTER (WHERE status = 'ACTIVE'), count(*), MAX(assignment_sequence) FROM public.course_offering_versions WHERE offering_id = '" + adminOfferingId + "'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
                assertEquals(3, rs.getInt(2));
                assertEquals(3, rs.getInt(3));
            }
        }
    }

    @Test
    void courseEditPermissionsEnforceActiveNonExpExpiredFutureAndRevokedAcrossAllTables() throws Exception {
        UUID adminId = insertUser("Admin Cep", "adm_cep_" + UUID.randomUUID() + "@u.edu", "ADMIN", "ACTIVE");
        UUID facId = insertUser("Fac Cep", "fac_cep_" + UUID.randomUUID() + "@u.edu", "FACULTY", "ACTIVE");

        UUID courseId = insertCourse(adminId, "V4CEP_" + UUID.randomUUID().toString().substring(0, 6));
        UUID draftCvId = insertDraftCourseVersion(courseId, 1, adminId);

        // Seed full DRAFT tree + AI job/proposal/review history using assessment_app
        UUID chId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        UUID matId = UUID.randomUUID();
        UUID quizId = UUID.randomUUID();
        UUID probId = UUID.randomUUID();
        UUID codeAsmId = UUID.randomUUID();
        UUID tcId = UUID.randomUUID();
        UUID qId = UUID.randomUUID();
        UUID optId = UUID.randomUUID();
        UUID aiJobId = UUID.randomUUID();
        UUID aiPropId = UUID.randomUUID();
        UUID aiRevId = UUID.randomUUID();

        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            st.execute("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES "
                    + "('" + chId + "', '" + draftCvId + "', gen_random_uuid(), 1, 'Draft Ch 1')");
            st.execute("INSERT INTO public.lessons (id, chapter_id, lesson_order, title, content_markdown) VALUES "
                    + "('" + lessonId + "', '" + chId + "', 1, 'Draft Lesson 1', 'body')");
            st.execute("INSERT INTO public.learning_materials (id, lesson_id, material_order, material_type, title, content_text) VALUES "
                    + "('" + matId + "', '" + lessonId + "', 1, 'DOCUMENT', 'Mat 1', 'text')");
            st.execute("INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, passing_score_percent) VALUES "
                    + "('" + quizId + "', '" + draftCvId + "', '" + chId + "', 'QUIZ', 'Quiz 1', 70)");
            st.execute("INSERT INTO public.assessment_questions (id, assessment_id, question_order, question_type, prompt_markdown, points) VALUES "
                    + "('" + qId + "', '" + quizId + "', 1, 'SINGLE_CHOICE', 'Q?', 10.00)");
            st.execute("INSERT INTO public.question_options (id, question_id, option_order, option_text, is_correct) VALUES "
                    + "('" + optId + "', '" + qId + "', 1, 'Yes', TRUE)");
            st.execute("INSERT INTO public.coding_problems (id, chapter_id, title, prompt_markdown, passing_score_percent, created_by_user_id, created_at, updated_at) VALUES "
                    + "('" + probId + "', '" + chId + "', 'Prob 1', 'Prompt', 70, '" + adminId + "', NOW(), NOW())");
            st.execute("INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, passing_score_percent, coding_problem_id) VALUES "
                    + "('" + codeAsmId + "', '" + draftCvId + "', '" + chId + "', 'CODING', 'Code 1', 70, '" + probId + "')");
            st.execute("INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at) VALUES "
                    + "('" + tcId + "', '" + probId + "', 1, TRUE, '1', '1', 10, NOW())");
            st.execute("INSERT INTO public.ai_generation_jobs (id, target_course_version_id, requested_by_user_id, source_type, source_text, status) VALUES "
                    + "('" + aiJobId + "', '" + draftCvId + "', '" + facId + "', 'SYLLABUS_TEXT', 'Syllabus', 'GENERATED_PENDING_REVIEW')");
            st.execute("INSERT INTO public.ai_generation_proposals (id, job_id, proposal_type, proposal_order, proposed_payload, review_status) VALUES "
                    + "('" + aiPropId + "', '" + aiJobId + "', 'CHAPTER_OUTLINE', 1, '{\"title\":\"P\"}'::jsonb, 'PENDING')");
            st.execute("INSERT INTO public.ai_proposal_review_history (id, proposal_id, previous_status, new_status, reviewer_user_id) VALUES "
                    + "('" + aiRevId + "', '" + aiPropId + "', 'PENDING', 'PENDING', '" + facId + "')");
            app.commit();
        }

        // 1. Grant non-expiring permission (expires_at IS NULL) -> all 13 tables readable & editable (publish still blocked)
        UUID permId = UUID.randomUUID();
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            st.execute("INSERT INTO public.course_edit_permissions (id, course_id, faculty_user_id, granted_by_admin_user_id, status, expires_at) VALUES "
                    + "('" + permId + "', '" + courseId + "', '" + facId + "', '" + adminId + "', 'ACTIVE', NULL)");
        }
        assertFacultyDraftAccessAllowed(facId, courseId, draftCvId, chId, lessonId, quizId, qId, probId, aiJobId, aiPropId, true);

        // 2. Update to future expiry (+1 hour) -> still allowed across all tables
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            st.execute("UPDATE public.course_edit_permissions SET expires_at = NOW() + INTERVAL '1 hour' WHERE id = '" + permId + "'");
        }
        assertFacultyDraftAccessAllowed(facId, courseId, draftCvId, chId, lessonId, quizId, qId, probId, aiJobId, aiPropId, false);

        // 3. Expire permission (expires_at < NOW(), while granted_at is earlier) -> ALL reads return 0 & ALL writes rejected!
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            st.execute("UPDATE public.course_edit_permissions SET granted_at = NOW() - INTERVAL '2 hours', expires_at = NOW() - INTERVAL '5 seconds' WHERE id = '" + permId + "'");
        }
        assertFacultyDraftAccessDenied(facId, courseId, draftCvId, chId, lessonId, matId, quizId, qId, optId, probId, tcId, aiJobId, aiPropId, aiRevId);

        // 4. Mark expired permId REVOKED, grant fresh unexpired perm2Id -> allowed, then REVOKE perm2Id -> ALL blocked!
        UUID perm2Id = UUID.randomUUID();
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            st.execute("UPDATE public.course_edit_permissions SET status = 'REVOKED', revoked_at = NOW(), revoked_by_admin_user_id = '" + adminId + "' WHERE id = '" + permId + "'");
            st.execute("INSERT INTO public.course_edit_permissions (id, course_id, faculty_user_id, granted_by_admin_user_id, status, expires_at) VALUES "
                    + "('" + perm2Id + "', '" + courseId + "', '" + facId + "', '" + adminId + "', 'ACTIVE', NOW() + INTERVAL '1 hour')");
        }
        assertFacultyDraftAccessAllowed(facId, courseId, draftCvId, chId, lessonId, quizId, qId, probId, aiJobId, aiPropId, false);
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            st.execute("UPDATE public.course_edit_permissions SET status = 'REVOKED', revoked_at = NOW(), revoked_by_admin_user_id = '" + adminId + "' WHERE id = '" + perm2Id + "'");
        }
        assertFacultyDraftAccessDenied(facId, courseId, draftCvId, chId, lessonId, matId, quizId, qId, optId, probId, tcId, aiJobId, aiPropId, aiRevId);
    }

    private void assertFacultyDraftAccessAllowed(
            UUID facId, UUID courseId, UUID draftCvId, UUID chId, UUID lessonId,
            UUID quizId, UUID qId, UUID probId, UUID aiJobId, UUID aiPropId, boolean mutateChildren) throws Exception {
        try (Connection fac = connect("assessment_faculty", FACULTY_PASS)) {
            fac.setAutoCommit(false);
            bindFaculty(fac, facId, false);
            try (Statement st = fac.createStatement()) {
                assertSingleCount(st, "SELECT count(*) FROM public.courses WHERE id = '" + courseId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.course_versions WHERE id = '" + draftCvId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.chapters WHERE course_version_id = '" + draftCvId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.lessons WHERE chapter_id = '" + chId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.learning_materials WHERE lesson_id = '" + lessonId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.assessments WHERE course_version_id = '" + draftCvId + "'", 2);
                assertSingleCount(st, "SELECT count(*) FROM public.assessment_questions WHERE assessment_id = '" + quizId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.question_options WHERE question_id = '" + qId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.coding_problems WHERE id = '" + probId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.coding_test_cases WHERE problem_id = '" + probId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_jobs WHERE id = '" + aiJobId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_proposals WHERE id = '" + aiPropId + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_proposal_review_history WHERE proposal_id = '" + aiPropId + "'", 1);

                assertEquals(1, st.executeUpdate(
                        "UPDATE public.course_versions SET description = 'Updated by fac' WHERE id = '" + draftCvId + "'"));
                assertEquals(1, st.executeUpdate(
                        "UPDATE public.chapters SET summary = 'Updated ch' WHERE id = '" + chId + "'"));
                if (mutateChildren) {
                    assertEquals(1, st.executeUpdate(
                            "UPDATE public.ai_generation_proposals SET review_status = 'FACULTY_ACCEPTED' WHERE id = '" + aiPropId + "'"));
                }
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "UPDATE public.course_versions SET status = 'PUBLISHED', published_by_admin_user_id = '" + facId + "', published_at = NOW() WHERE id = '" + draftCvId + "'"));
            }
            fac.commit();
        }
    }

    private void assertFacultyDraftAccessDenied(
            UUID facId, UUID courseId, UUID draftCvId, UUID chId, UUID lessonId, UUID matId,
            UUID quizId, UUID qId, UUID optId, UUID probId, UUID tcId,
            UUID aiJobId, UUID aiPropId, UUID aiRevId) throws Exception {
        try (Connection fac = connect("assessment_faculty", FACULTY_PASS)) {
            fac.setAutoCommit(false);
            bindFaculty(fac, facId, false);
            try (Statement st = fac.createStatement()) {
                // Zero SELECT visibility across all 13 tables for un-published DRAFT content
                assertSingleCount(st, "SELECT count(*) FROM public.courses WHERE id = '" + courseId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.course_versions WHERE id = '" + draftCvId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.chapters WHERE id = '" + chId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.lessons WHERE id = '" + lessonId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.learning_materials WHERE id = '" + matId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.assessments WHERE id = '" + quizId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.assessment_questions WHERE id = '" + qId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.question_options WHERE id = '" + optId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.coding_problems WHERE id = '" + probId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.coding_test_cases WHERE id = '" + tcId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_jobs WHERE id = '" + aiJobId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_proposals WHERE id = '" + aiPropId + "'", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_proposal_review_history WHERE id = '" + aiRevId + "'", 0);

                // All INSERTs rejected by RLS (42501)
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES (gen_random_uuid(), '" + draftCvId + "', gen_random_uuid(), 9, 'Blocked')"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.lessons (id, chapter_id, lesson_order, title, content_markdown) VALUES (gen_random_uuid(), '" + chId + "', 9, 'Blocked', '')"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.learning_materials (id, lesson_id, material_order, material_type, title) VALUES (gen_random_uuid(), '" + lessonId + "', 9, 'DOCUMENT', 'Blocked')"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, passing_score_percent) VALUES (gen_random_uuid(), '" + draftCvId + "', '" + chId + "', 'QUIZ', 'Blocked', 50)"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.assessment_questions (id, assessment_id, question_order, question_type, prompt_markdown, points) VALUES (gen_random_uuid(), '" + quizId + "', 9, 'SINGLE_CHOICE', 'Blocked?', 1)"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.question_options (id, question_id, option_order, option_text, is_correct) VALUES (gen_random_uuid(), '" + qId + "', 9, 'Blocked', FALSE)"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.coding_problems (id, chapter_id, title, prompt_markdown, passing_score_percent, created_by_user_id, created_at, updated_at) VALUES (gen_random_uuid(), '" + chId + "', 'Blocked', 'P', 50, '" + facId + "', NOW(), NOW())"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at) VALUES (gen_random_uuid(), '" + probId + "', 9, TRUE, 'a', 'b', 1, NOW())"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.ai_generation_jobs (id, target_course_version_id, requested_by_user_id, source_type, source_text, status) VALUES (gen_random_uuid(), '" + draftCvId + "', '" + facId + "', 'SYLLABUS_TEXT', 'S', 'PENDING')"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.ai_proposal_review_history (id, proposal_id, previous_status, new_status, reviewer_user_id) VALUES (gen_random_uuid(), '" + aiPropId + "', 'PENDING', 'REJECTED', '" + facId + "')"));

                // All UPDATE/DELETE affect 0 rows under RLS
                assertEquals(0, st.executeUpdate("UPDATE public.course_versions SET description = 'Blocked' WHERE id = '" + draftCvId + "'"));
                assertEquals(0, st.executeUpdate("UPDATE public.chapters SET summary = 'Blocked' WHERE id = '" + chId + "'"));
                assertEquals(0, st.executeUpdate("UPDATE public.lessons SET title = 'Blocked' WHERE id = '" + lessonId + "'"));
                assertEquals(0, st.executeUpdate("UPDATE public.learning_materials SET title = 'Blocked' WHERE id = '" + matId + "'"));
                assertEquals(0, st.executeUpdate("UPDATE public.assessments SET title = 'Blocked' WHERE id = '" + quizId + "'"));
                assertEquals(0, st.executeUpdate("UPDATE public.assessment_questions SET prompt_markdown = 'Blocked' WHERE id = '" + qId + "'"));
                assertEquals(0, st.executeUpdate("UPDATE public.question_options SET option_text = 'Blocked' WHERE id = '" + optId + "'"));
                assertEquals(0, st.executeUpdate("UPDATE public.coding_problems SET title = 'Blocked' WHERE id = '" + probId + "'"));
                assertEquals(0, st.executeUpdate("UPDATE public.coding_test_cases SET weight = 99 WHERE id = '" + tcId + "'"));
                assertEquals(0, st.executeUpdate("UPDATE public.ai_generation_proposals SET review_status = 'REJECTED' WHERE id = '" + aiPropId + "'"));
                assertEquals(0, st.executeUpdate("DELETE FROM public.chapters WHERE id = '" + chId + "'"));
            }
            fac.rollback();
        }
    }

    private static UUID upgradeOffering(Connection facConn, UUID offeringId, UUID targetCvId) throws SQLException {
        try (PreparedStatement ps = facConn.prepareStatement(
                "SELECT security_internal.fn_upgrade_faculty_offering(?, ?)")) {
            ps.setObject(1, offeringId);
            ps.setObject(2, targetCvId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static UUID insertUser(String name, String email, String role, String status) throws SQLException {
        UUID id = UUID.randomUUID();
        String normalizedEmail = email.toLowerCase(java.util.Locale.ROOT);
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            st.execute("INSERT INTO public.users (id, name, email, password_hash, role, status, must_change_password, created_at, updated_at) VALUES "
                    + "('" + id + "', '" + name + "', '" + normalizedEmail + "', '$argon2id$v=19$m=16384,t=2,p=1$dummy$dummy', '" + role + "', '" + status + "', FALSE, NOW(), NOW())");
        }
        return id;
    }

    private static UUID insertCourse(UUID adminId, String code) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            st.execute("INSERT INTO public.courses (id, code, title, owner_admin_user_id) VALUES "
                    + "('" + id + "', '" + code + "', 'Course " + code + "', '" + adminId + "')");
        }
        return id;
    }

    private static UUID insertDraftCourseVersion(UUID courseId, int versionNum, UUID adminId) throws SQLException {
        UUID cvId = UUID.randomUUID();
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            st.execute("INSERT INTO public.course_versions (id, course_id, version_number, title, creation_source, review_status, status, created_by_user_id) VALUES "
                    + "('" + cvId + "', '" + courseId + "', " + versionNum + ", 'v" + versionNum + "', 'MANUAL', 'APPROVED', 'DRAFT', '" + adminId + "')");
        }
        return cvId;
    }

    private static UUID insertPublishedCourseVersion(UUID courseId, int versionNum, UUID adminId, UUID lin1) throws SQLException {
        UUID cvId = insertDraftCourseVersion(courseId, versionNum, adminId);
        UUID ch1 = UUID.randomUUID();
        UUID prob1 = UUID.randomUUID();
        UUID quiz1 = UUID.randomUUID();
        UUID code1 = UUID.randomUUID();
        UUID q1 = UUID.randomUUID();
        try (Connection app = connect("assessment_app", APP_PASS); Statement st = app.createStatement()) {
            app.setAutoCommit(false);
            st.execute("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES "
                    + "('" + ch1 + "', '" + cvId + "', '" + lin1 + "', 1, 'Ch 1')");
            st.execute("INSERT INTO public.coding_problems (id, chapter_id, title, prompt_markdown, passing_score_percent, created_by_user_id, created_at, updated_at) VALUES "
                    + "('" + prob1 + "', '" + ch1 + "', 'Prob', 'Prompt', 70, '" + adminId + "', NOW(), NOW())");
            st.execute("INSERT INTO public.coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at) VALUES "
                    + "(gen_random_uuid(), '" + prob1 + "', 1, TRUE, '1', '1', 10, NOW())");
            st.execute("INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, passing_score_percent) VALUES "
                    + "('" + quiz1 + "', '" + cvId + "', '" + ch1 + "', 'QUIZ', 'Quiz', 70)");
            st.execute("INSERT INTO public.assessments (id, course_version_id, chapter_id, assessment_type, title, passing_score_percent, coding_problem_id) VALUES "
                    + "('" + code1 + "', '" + cvId + "', '" + ch1 + "', 'CODING', 'Code', 70, '" + prob1 + "')");
            st.execute("INSERT INTO public.assessment_questions (id, assessment_id, question_order, question_type, prompt_markdown, points) VALUES "
                    + "('" + q1 + "', '" + quiz1 + "', 1, 'SINGLE_CHOICE', 'Q?', 10.00)");
            st.execute("INSERT INTO public.question_options (id, question_id, option_order, option_text, is_correct) VALUES "
                    + "(gen_random_uuid(), '" + q1 + "', 1, 'Yes', TRUE)");
            st.execute("UPDATE public.course_versions SET status = 'PUBLISHED', published_by_admin_user_id = '" + adminId + "', published_at = NOW() WHERE id = '" + cvId + "'");
            app.commit();
        }
        return cvId;
    }

    private static Connection connect(String role, String pass) throws SQLException {
        return DriverManager.getConnection(PG.getJdbcUrl(), role, pass);
    }

    private static void bindFaculty(Connection conn, UUID facultyId, boolean readOnly) throws Exception {
        String token = signAssertion(facultyId);
        String sql = readOnly
                ? "SELECT security_internal.fn_bind_faculty_read_context(?)"
                : "SELECT security_internal.fn_bind_faculty_context(?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, token);
            ps.executeQuery();
        }
    }

    private static String signAssertion(UUID actorId) throws Exception {
        long iat = System.currentTimeMillis();
        long exp = iat + 10_000L;
        String sid = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(("sess-" + actorId).getBytes(StandardCharsets.UTF_8)));
        String payload = "v1|kid=1|sub=" + actorId + "|role=assessment_faculty|db=" + PG.getDatabaseName()
                + "|sid=" + sid + "|iat=" + iat + "|exp=" + exp + "|nonce=" + UUID.randomUUID();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SIGNING_KEY, "HmacSHA256"));
        return payload + "." + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private static void assertSingleCount(Statement st, String sql, int expected) throws SQLException {
        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());
            assertEquals(expected, rs.getInt(1), "Unexpected count for: " + sql);
        }
    }

    private static void assertSqlState(String expectedState, SqlOp op) {
        SQLException ex = assertThrows(SQLException.class, op::run);
        assertEquals(expectedState, ex.getSQLState(), ex.getMessage());
    }

    private static void assertSqlStateInTx(Connection conn, String expectedState, SqlOp op) throws SQLException {
        Savepoint sp = conn.setSavepoint();
        try {
            SQLException ex = assertThrows(SQLException.class, op::run);
            assertEquals(expectedState, ex.getSQLState(), ex.getMessage());
        } finally {
            conn.rollback(sp);
        }
    }

    private static String readResource(String path) throws Exception {
        try (var in = V4SchemaAmendmentsIT.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @FunctionalInterface
    interface SqlOp {
        void run() throws Exception;
    }
}
