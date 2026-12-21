package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class V7FacultyAiReviewSchemaIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");
    private static final byte[] SIGNING_KEY = "test_stage_v7_signing_key_32bytes!".getBytes(StandardCharsets.UTF_8);

    @Container
    static final PostgreSQLContainer<?> PG_CLEAN = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_v7_clean")
            .withUsername("postgres")
            .withPassword("dba_pg_clean_v7");

    @Container
    static final PostgreSQLContainer<?> PG_UPGRADE = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_v7_upgrade")
            .withUsername("postgres")
            .withPassword("dba_pg_upgrade_v7");

    @Test
    void cleanInstallAppliesV1ThroughV7PreservingExistingSecurityAndOwnership() throws Exception {
        bootstrapRolesAndSchema(PG_CLEAN);
        Flyway.configure()
                .dataSource(PG_CLEAN.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .target("7")
                .baselineOnMigrate(false)
                .load()
                .migrate();
        applyPostMigrationDbaScripts(PG_CLEAN);

        try (Connection dba = DriverManager.getConnection(
                     PG_CLEAN.getJdbcUrl(), PG_CLEAN.getUsername(), PG_CLEAN.getPassword());
             Statement st = dba.createStatement()) {
            List<String> history = new ArrayList<>();
            try (ResultSet rs = st.executeQuery(
                    "SELECT version || ':' || checksum || ':' || installed_by || ':' || success FROM public.flyway_schema_history ORDER BY installed_rank")) {
                while (rs.next()) {
                    history.add(rs.getString(1));
                }
            }
            assertThat(history).hasSize(7);
            assertThat(history.get(0)).isEqualTo("1:2061598006:assessment_migrator:true");
            assertThat(history.get(1)).isEqualTo("2:434902988:assessment_migrator:true");
            assertThat(history.get(2)).isEqualTo("3:446223095:assessment_migrator:true");
            assertThat(history.get(3)).isEqualTo("4:-1774185130:assessment_migrator:true");
            assertThat(history.get(4)).isEqualTo("5:1332660273:assessment_migrator:true");
            assertThat(history.get(5)).isEqualTo("6:-1128090656:assessment_migrator:true");
            assertThat(history.get(6)).startsWith("7:").endsWith(":assessment_migrator:true");
            System.out.println("V7_CLEAN_HISTORY=" + history);

            // SECURITY DEFINER ownership intact
            try (ResultSet rs = st.executeQuery("""
                    SELECT count(*) FILTER (WHERE pg_get_userbyid(p.proowner) = 'assessment_proc_owner'),
                           count(*)
                    FROM pg_proc p
                    JOIN pg_namespace n ON n.oid = p.pronamespace
                    WHERE n.nspname = 'security_internal'
                      AND p.prosecdef = TRUE
                    """)) {
                assertTrue(rs.next());
                assertEquals(rs.getInt(2), rs.getInt(1));
                assertThat(rs.getInt(1)).isGreaterThanOrEqualTo(15);
            }
        }
    }

    @Test
    void upgradeFromV6EnforcesVersionScopedPermissionsFacultyReviewStatusesAndHardening() throws Exception {
        bootstrapRolesAndSchema(PG_UPGRADE);
        Flyway.configure()
                .dataSource(PG_UPGRADE.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .target("6")
                .baselineOnMigrate(false)
                .load()
                .migrate();
        applyPostMigrationDbaScripts(PG_UPGRADE);

        UUID adminId = UUID.randomUUID();
        UUID facId = UUID.randomUUID();
        UUID courseA = UUID.randomUUID();
        UUID courseB = UUID.randomUUID();
        UUID draftA1 = UUID.randomUUID();
        UUID draftA2 = UUID.randomUUID();
        UUID draftB1 = UUID.randomUUID();
        UUID chA1 = UUID.randomUUID();
        UUID jobA1 = UUID.randomUUID();
        UUID jobA2 = UUID.randomUUID();
        UUID jobB1 = UUID.randomUUID();
        UUID propA1 = UUID.randomUUID();
        UUID propA1AdminOnly = UUID.randomUUID();
        UUID propA2 = UUID.randomUUID();
        UUID propB1 = UUID.randomUUID();
        UUID existingHistId = UUID.randomUUID();

        // Seed pre-V7 data under V6
        try (Connection dba = DriverManager.getConnection(
                     PG_UPGRADE.getJdbcUrl(), PG_UPGRADE.getUsername(), PG_UPGRADE.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("INSERT INTO public.users (id, name, email, password_hash, role, status, must_change_password, created_at, updated_at) VALUES "
                    + "('" + adminId + "', 'Admin', 'v7admin@test.edu', '$argon2id$h', 'ADMIN', 'ACTIVE', FALSE, NOW(), NOW()),"
                    + "('" + facId + "', 'Faculty', 'v7fac@test.edu', '$argon2id$h', 'FACULTY', 'ACTIVE', FALSE, NOW(), NOW())");
            st.execute("INSERT INTO public.courses (id, code, title, owner_admin_user_id, creation_source, status) VALUES "
                    + "('" + courseA + "', 'CS-A', 'Course A', '" + adminId + "', 'AI_GENERATED', 'ACTIVE'),"
                    + "('" + courseB + "', 'CS-B', 'Course B', '" + adminId + "', 'AI_GENERATED', 'ACTIVE')");
            st.execute("INSERT INTO public.course_versions (id, course_id, version_number, title, creation_source, review_status, status, created_by_user_id) VALUES "
                    + "('" + draftA1 + "', '" + courseA + "', 1, 'Course A v1', 'AI_GENERATED', 'PENDING_REVIEW', 'DRAFT', '" + adminId + "'),"
                    + "('" + draftA2 + "', '" + courseA + "', 2, 'Course A v2', 'AI_GENERATED', 'PENDING_REVIEW', 'DRAFT', '" + adminId + "'),"
                    + "('" + draftB1 + "', '" + courseB + "', 1, 'Course B v1', 'AI_GENERATED', 'PENDING_REVIEW', 'DRAFT', '" + adminId + "')");
            st.execute("INSERT INTO public.chapters (id, course_version_id, lineage_id, chapter_order, title) VALUES "
                    + "('" + chA1 + "', '" + draftA1 + "', gen_random_uuid(), 1, 'Chapter 1')");
            st.execute("INSERT INTO public.ai_generation_jobs (id, target_course_version_id, requested_by_user_id, source_type, source_title, source_text, status) VALUES "
                    + "('" + jobA1 + "', '" + draftA1 + "', '" + adminId + "', 'PPTX_UPLOAD', 'Deck A1', 'Slide 1', 'GENERATED_PENDING_REVIEW'),"
                    + "('" + jobA2 + "', '" + draftA2 + "', '" + adminId + "', 'PDF_UPLOAD', 'PDF A2', 'Page 1', 'GENERATED_PENDING_REVIEW'),"
                    + "('" + jobB1 + "', '" + draftB1 + "', '" + adminId + "', 'SYLLABUS_TEXT', 'Text B1', 'Topic', 'GENERATED_PENDING_REVIEW')");
            st.execute("INSERT INTO public.ai_generation_proposals (id, job_id, proposal_type, proposal_order, proposed_payload, review_status) VALUES "
                    + "('" + propA1 + "', '" + jobA1 + "', 'CHAPTER_OUTLINE', 1, '{\"title\":\"Ch1\"}', 'PENDING'),"
                    + "('" + propA1AdminOnly + "', '" + jobA1 + "', 'LESSON_OUTLINE', 2, '{\"title\":\"L1\"}', 'PENDING'),"
                    + "('" + propA2 + "', '" + jobA2 + "', 'CHAPTER_OUTLINE', 1, '{\"title\":\"A2 Ch\"}', 'PENDING'),"
                    + "('" + propB1 + "', '" + jobB1 + "', 'CHAPTER_OUTLINE', 1, '{\"title\":\"B1 Ch\"}', 'PENDING')");
            st.execute("INSERT INTO public.ai_proposal_review_history (id, proposal_id, previous_status, new_status, reviewer_user_id, review_notes) VALUES "
                    + "('" + existingHistId + "', '" + propA1 + "', 'PENDING', 'PENDING', '" + adminId + "', 'Pre-V7 entry')");
        }

        // Upgrade V6 -> V7
        var res = Flyway.configure()
                .dataSource(PG_UPGRADE.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .target("7")
                .baselineOnMigrate(false)
                .load()
                .migrate();
        assertEquals(1, res.migrationsExecuted);
        assertEquals("7", res.targetSchemaVersion);

        try (Connection dba = DriverManager.getConnection(
                     PG_UPGRADE.getJdbcUrl(), PG_UPGRADE.getUsername(), PG_UPGRADE.getPassword());
             Statement st = dba.createStatement()) {
            // Existing rows remain valid and historical review entry defaulted to ADMIN
            try (ResultSet rs = st.executeQuery(
                    "SELECT reviewer_role FROM public.ai_proposal_review_history WHERE id = '" + existingHistId + "'")) {
                assertTrue(rs.next());
                assertEquals("ADMIN", rs.getString(1));
            }

            // sanitized_filename persists and blank sanitized_filename is rejected
            assertEquals(1, st.executeUpdate(
                    "UPDATE public.ai_generation_jobs SET sanitized_filename = 'lectures-a1.pptx' WHERE id = '" + jobA1 + "'"));
            SQLException blankNameEx = assertThrows(SQLException.class, () -> st.execute(
                    "UPDATE public.ai_generation_jobs SET sanitized_filename = '   ' WHERE id = '" + jobA1 + "'"));
            assertThat(blankNameEx.getSQLState()).isEqualTo("23514");

            // Cross-course course_version_id constraint rejects mismatched (course_id, course_version_id)
            SQLException wrongCourseVerEx = assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO public.course_edit_permissions (id, course_id, course_version_id, faculty_user_id, granted_by_admin_user_id, status) VALUES "
                            + "(gen_random_uuid(), '" + courseA + "', '" + draftB1 + "', '" + facId + "', '" + adminId + "', 'ACTIVE')"));
            assertThat(wrongCourseVerEx.getSQLState()).isEqualTo("23503");
        }

        // Grant version-specific permission ONLY on draftA1
        UUID verPermId = UUID.randomUUID();
        try (Connection dba = DriverManager.getConnection(
                     PG_UPGRADE.getJdbcUrl(), PG_UPGRADE.getUsername(), PG_UPGRADE.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("INSERT INTO public.course_edit_permissions (id, course_id, course_version_id, faculty_user_id, granted_by_admin_user_id, status) VALUES "
                    + "('" + verPermId + "', '" + courseA + "', '" + draftA1 + "', '" + facId + "', '" + adminId + "', 'ACTIVE')");
        }

        // Exercise Faculty SQL guarantees under version-scoped permission (draftA1 only)
        try (Connection fac = DriverManager.getConnection(PG_UPGRADE.getJdbcUrl(), "assessment_faculty", FACULTY_PASS)) {
            fac.setAutoCommit(false);
            bindFaculty(fac, facId, false);
            try (Statement st = fac.createStatement()) {
                // Can see draftA1 & its AI job/proposals, CANNOT see draftA2 (cross-version) or draftB1 (cross-course)
                assertSingleCount(st, "SELECT count(*) FROM public.course_versions WHERE id = '" + draftA1 + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.course_versions WHERE id IN ('" + draftA2 + "', '" + draftB1 + "')", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_jobs WHERE id = '" + jobA1 + "'", 1);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_jobs WHERE id IN ('" + jobA2 + "', '" + jobB1 + "')", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_proposals WHERE job_id = '" + jobA1 + "'", 2);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_proposals WHERE id IN ('" + propA2 + "', '" + propB1 + "')", 0);

                // Faculty CAN update title/description on permitted DRAFT
                assertEquals(1, st.executeUpdate(
                        "UPDATE public.course_versions SET description = 'Reviewed by faculty', updated_at = NOW() WHERE id = '" + draftA1 + "'"));

                // Faculty CANNOT approve, publish, or archive a course_version (42501)
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "UPDATE public.course_versions SET review_status = 'APPROVED' WHERE id = '" + draftA1 + "'"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "UPDATE public.course_versions SET status = 'PUBLISHED' WHERE id = '" + draftA1 + "'"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "UPDATE public.course_versions SET status = 'ARCHIVED' WHERE id = '" + draftA1 + "'"));

                // Faculty CANNOT trigger direct AI generation or insert AI proposals (42501) even with active permission
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.ai_generation_jobs (id, target_course_version_id, requested_by_user_id, source_type, source_text, status) VALUES "
                                + "(gen_random_uuid(), '" + draftA1 + "', '" + facId + "', 'SYLLABUS_TEXT', 'Prompt', 'PENDING')"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.ai_generation_proposals (id, job_id, proposal_type, proposal_order, proposed_payload) VALUES "
                                + "(gen_random_uuid(), '" + jobA1 + "', 'CHAPTER_OUTLINE', 9, '{\"title\":\"X\"}')"));

                // Faculty CANNOT set Admin-final review statuses or overwrite proposed_payload / applied_entity_id
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "UPDATE public.ai_generation_proposals SET review_status = 'ACCEPTED' WHERE id = '" + propA1 + "'"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "UPDATE public.ai_generation_proposals SET proposed_payload = '{\"title\":\"Tamper\"}'::jsonb WHERE id = '" + propA1 + "'"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "UPDATE public.ai_generation_proposals SET applied_entity_id = gen_random_uuid() WHERE id = '" + propA1 + "'"));

                // Faculty CAN set FACULTY_ACCEPTED / FACULTY_EDITED / FACULTY_REJECTED + narrow job status update
                assertEquals(1, st.executeUpdate(
                        "UPDATE public.ai_generation_proposals SET review_status = 'FACULTY_EDITED', edited_payload = '{\"title\":\"Ch1 Revised\"}'::jsonb, updated_at = NOW() WHERE id = '" + propA1 + "'"));
                assertEquals(1, st.executeUpdate(
                        "UPDATE public.ai_generation_jobs SET status = 'PARTIALLY_REVIEWED', updated_at = NOW() WHERE id = '" + jobA1 + "'"));
                assertEquals(1, st.executeUpdate(
                        "UPDATE public.ai_generation_proposals SET review_status = 'FACULTY_REJECTED', updated_at = NOW() WHERE id = '" + propA1AdminOnly + "'"));
                assertEquals(1, st.executeUpdate(
                        "UPDATE public.ai_generation_proposals SET review_status = 'FACULTY_ACCEPTED', updated_at = NOW() WHERE id = '" + propA1AdminOnly + "'"));

                // Faculty CANNOT update cross-version or cross-course proposals/jobs (0 rows under RLS)
                assertEquals(0, st.executeUpdate(
                        "UPDATE public.ai_generation_proposals SET review_status = 'FACULTY_ACCEPTED' WHERE id = '" + propA2 + "'"));
                assertEquals(0, st.executeUpdate(
                        "UPDATE public.ai_generation_jobs SET status = 'COMPLETED' WHERE id = '" + jobB1 + "'"));

                // History requires reviewer_role = 'FACULTY', current faculty user, and Faculty new_status
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.ai_proposal_review_history (id, proposal_id, previous_status, new_status, reviewer_user_id, reviewer_role) VALUES "
                                + "(gen_random_uuid(), '" + propA1 + "', 'PENDING', 'FACULTY_EDITED', '" + facId + "', 'ADMIN')"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "INSERT INTO public.ai_proposal_review_history (id, proposal_id, previous_status, new_status, reviewer_user_id, reviewer_role) VALUES "
                                + "(gen_random_uuid(), '" + propA1 + "', 'PENDING', 'ACCEPTED', '" + facId + "', 'FACULTY')"));
                UUID facHistId = UUID.randomUUID();
                assertEquals(1, st.executeUpdate(
                        "INSERT INTO public.ai_proposal_review_history (id, proposal_id, previous_status, new_status, reviewer_user_id, reviewer_role, review_notes) VALUES "
                                + "('" + facHistId + "', '" + propA1 + "', 'PENDING', 'FACULTY_EDITED', '" + facId + "', 'FACULTY', 'Clarified title')"));

                // Review history remains append-only (UPDATE/DELETE blocked with 42501)
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "UPDATE public.ai_proposal_review_history SET review_notes = 'Tamper' WHERE id = '" + facHistId + "'"));
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "DELETE FROM public.ai_proposal_review_history WHERE id = '" + facHistId + "'"));

                // Faculty CANNOT set job status to FAILED or CANCELLED
                assertSqlStateInTx(fac, "42501", () -> st.executeUpdate(
                        "UPDATE public.ai_generation_jobs SET status = 'FAILED' WHERE id = '" + jobA1 + "'"));
            }
            fac.commit();
        }

        // Revoke version perm and grant course-level perm (course_version_id IS NULL) -> both draftA1 and draftA2 accessible, courseB still denied!
        UUID coursePermId = UUID.randomUUID();
        try (Connection dba = DriverManager.getConnection(
                     PG_UPGRADE.getJdbcUrl(), PG_UPGRADE.getUsername(), PG_UPGRADE.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("UPDATE public.course_edit_permissions SET status = 'REVOKED', revoked_at = NOW(), revoked_by_admin_user_id = '" + adminId + "' WHERE id = '" + verPermId + "'");
            st.execute("INSERT INTO public.course_edit_permissions (id, course_id, course_version_id, faculty_user_id, granted_by_admin_user_id, status) VALUES "
                    + "('" + coursePermId + "', '" + courseA + "', NULL, '" + facId + "', '" + adminId + "', 'ACTIVE')");
        }

        try (Connection fac = DriverManager.getConnection(PG_UPGRADE.getJdbcUrl(), "assessment_faculty", FACULTY_PASS)) {
            fac.setAutoCommit(false);
            bindFaculty(fac, facId, true);
            try (Statement st = fac.createStatement()) {
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_jobs WHERE id IN ('" + jobA1 + "', '" + jobA2 + "')", 2);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_jobs WHERE id = '" + jobB1 + "'", 0);
            }
            fac.rollback();
        }

        // Expire course-level perm -> access fails closed (0 rows)
        try (Connection dba = DriverManager.getConnection(
                     PG_UPGRADE.getJdbcUrl(), PG_UPGRADE.getUsername(), PG_UPGRADE.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("UPDATE public.course_edit_permissions SET granted_at = NOW() - INTERVAL '2 hours', expires_at = NOW() - INTERVAL '1 second' WHERE id = '" + coursePermId + "'");
        }
        try (Connection fac = DriverManager.getConnection(PG_UPGRADE.getJdbcUrl(), "assessment_faculty", FACULTY_PASS)) {
            fac.setAutoCommit(false);
            bindFaculty(fac, facId, true);
            try (Statement st = fac.createStatement()) {
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_jobs", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_generation_proposals", 0);
                assertSingleCount(st, "SELECT count(*) FROM public.ai_proposal_review_history", 0);
            }
            fac.rollback();
        }

        // Admin role (assessment_app) final review statuses & append-only enforcement remain intact
        try (Connection app = DriverManager.getConnection(PG_UPGRADE.getJdbcUrl(), "assessment_app", APP_PASS);
             Statement st = app.createStatement()) {
            assertEquals(1, st.executeUpdate(
                    "UPDATE public.ai_generation_proposals SET review_status = 'EDITED_ACCEPTED', updated_at = NOW() WHERE id = '" + propA1 + "'"));
            assertEquals(1, st.executeUpdate(
                    "INSERT INTO public.ai_proposal_review_history (id, proposal_id, previous_status, new_status, reviewer_user_id, reviewer_role, review_notes) VALUES "
                            + "(gen_random_uuid(), '" + propA1 + "', 'FACULTY_EDITED', 'EDITED_ACCEPTED', '" + adminId + "', 'ADMIN', 'Final Admin approval')"));
            SQLException appendOnlyDel = assertThrows(SQLException.class, () -> st.executeUpdate(
                    "DELETE FROM public.ai_proposal_review_history WHERE id = '" + existingHistId + "'"));
            assertThat(appendOnlyDel.getSQLState()).isEqualTo("42501");
        }
    }

    @FunctionalInterface
    private interface SqlWork {
        void run() throws Exception;
    }

    private static void assertSqlStateInTx(Connection conn, String expectedSqlState, SqlWork work) throws Exception {
        try (Statement sp = conn.createStatement()) {
            sp.execute("SAVEPOINT v7_sp");
        }
        SQLException thrown = assertThrows(SQLException.class, work::run);
        assertThat(thrown.getSQLState()).isEqualTo(expectedSqlState);
        try (Statement sp = conn.createStatement()) {
            sp.execute("ROLLBACK TO SAVEPOINT v7_sp");
        }
    }

    private static void assertSingleCount(Statement st, String sql, long expected) throws Exception {
        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next());
            assertEquals(expected, rs.getLong(1), "Unexpected count for: " + sql);
        }
    }

    private static void bindFaculty(Connection conn, UUID facultyId, boolean readOnly) throws Exception {
        String assertion = signAssertion(facultyId);
        String fn = readOnly ? "security_internal.fn_bind_faculty_read_context" : "security_internal.fn_bind_faculty_context";
        try (PreparedStatement ps = conn.prepareStatement("SELECT " + fn + "(?)")) {
            ps.setString(1, assertion);
            ps.execute();
        }
    }

    private static String signAssertion(UUID actorId) throws Exception {
        long iat = System.currentTimeMillis();
        long exp = iat + 10_000L;
        String sid = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(("sess-" + actorId).getBytes(StandardCharsets.UTF_8)));
        String payload = "v1|kid=1|sub=" + actorId + "|role=assessment_faculty|db=" + PG_UPGRADE.getDatabaseName()
                + "|sid=" + sid + "|iat=" + iat + "|exp=" + exp + "|nonce=" + UUID.randomUUID();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SIGNING_KEY, "HmacSHA256"));
        return payload + "." + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private static void bootstrapRolesAndSchema(PostgreSQLContainer<?> pg) throws Exception {
        try (Connection dba = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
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
    }

    private static void applyPostMigrationDbaScripts(PostgreSQLContainer<?> pg) throws Exception {
        String postV3 = readResource("/db/dba/post_v3_transfer_proc_ownership.sql");
        String postV4 = readResource("/db/dba/post_v4_transfer_proc_ownership.sql");
        String postV5 = readResource("/db/dba/post_v5_transfer_proc_ownership.sql");
        try (Connection dba = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
             Statement st = dba.createStatement()) {
            st.execute(postV3);
            st.execute(postV4);
            st.execute(postV5);
            try (PreparedStatement ps = dba.prepareStatement(
                    "INSERT INTO security_internal.signing_keys (key_version, key_secret, status) VALUES (1, ?, 'ACTIVE')")) {
                ps.setBytes(1, SIGNING_KEY);
                ps.executeUpdate();
            }
        }
    }

    private static String readResource(String path) throws Exception {
        try (var in = V7FacultyAiReviewSchemaIT.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
