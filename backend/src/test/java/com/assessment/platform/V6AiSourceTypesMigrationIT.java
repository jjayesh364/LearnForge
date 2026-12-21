package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class V6AiSourceTypesMigrationIT {

    private static final String MIGRATOR_PASS = "mig_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PASS = "wrk_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASS = "app_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PASS = "stu_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PASS = "fac_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer<?> PG_UPGRADE = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform_upgrade")
            .withUsername("postgres")
            .withPassword("dba_pg_upgrade_pass");

    @Container
    static final PostgreSQLContainer<?> PG_CLEAN = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform_clean")
            .withUsername("postgres")
            .withPassword("dba_pg_clean_pass");

    @Test
    void upgradesV5DatabasePreservingExistingRowsAndAppliesCleanlyFromScratch() throws Exception {
        // Part A: Provision and migrate PG_UPGRADE through V5 only, insert legacy SYLLABUS_TEXT & PDF_UPLOAD rows
        bootstrapRolesAndSchema(PG_UPGRADE);
        Flyway.configure()
                .dataSource(PG_UPGRADE.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .target("5")
                .baselineOnMigrate(false)
                .load()
                .migrate();
        applyPostMigrationDbaScripts(PG_UPGRADE);

        UUID adminId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID textJobId = UUID.randomUUID();
        UUID pdfJobId = UUID.randomUUID();

        try (Connection dba = DriverManager.getConnection(
                     PG_UPGRADE.getJdbcUrl(), PG_UPGRADE.getUsername(), PG_UPGRADE.getPassword());
             Statement st = dba.createStatement()) {
            st.execute("INSERT INTO public.users (id, name, email, password_hash, role, status, must_change_password, created_at, updated_at) VALUES ('"
                    + adminId + "', 'Admin', 'v6admin@test.edu', '$argon2id$v=19$m=16384,t=2,p=1$dummy$dummy', 'ADMIN', 'ACTIVE', FALSE, NOW(), NOW())");
            st.execute("INSERT INTO public.courses (id, code, title, owner_admin_user_id, creation_source, status) VALUES ('"
                    + courseId + "', 'CS-V6', 'V6 Migration Course', '" + adminId + "', 'AI_GENERATED', 'ACTIVE')");
            st.execute("INSERT INTO public.course_versions (id, course_id, version_number, title, creation_source, review_status, status, created_by_user_id) VALUES ('"
                    + versionId + "', '" + courseId + "', 1, 'v1', 'AI_GENERATED', 'PENDING_REVIEW', 'DRAFT', '" + adminId + "')");
            st.execute("INSERT INTO public.ai_generation_jobs (id, target_course_version_id, requested_by_user_id, source_type, source_title, source_text, status) VALUES "
                    + "('" + textJobId + "', '" + versionId + "', '" + adminId + "', 'SYLLABUS_TEXT', 'Existing Text', 'Unit 1', 'COMPLETED'),"
                    + "('" + pdfJobId + "', '" + versionId + "', '" + adminId + "', 'PDF_UPLOAD', 'Existing PDF', 'Page 1: Intro', 'COMPLETED')");

            // Before V6, PPTX_UPLOAD must fail V3 chk_aigj_source_type (SQLSTATE 23514)
            SQLException preV6Ex = assertThrows(SQLException.class, () ->
                    st.execute("INSERT INTO public.ai_generation_jobs (id, target_course_version_id, requested_by_user_id, source_type, source_text, status) VALUES "
                            + "(gen_random_uuid(), '" + versionId + "', '" + adminId + "', 'PPTX_UPLOAD', 'Slide 1', 'PENDING')"));
            assertThat(preV6Ex.getSQLState()).isEqualTo("23514");
        }

        // Migrate V5 -> V6 against existing database
        Flyway.configure()
                .dataSource(PG_UPGRADE.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .target("6")
                .baselineOnMigrate(false)
                .load()
                .migrate();

        verifyAllFourSourceTypesAndExistingRows(PG_UPGRADE, versionId, adminId, textJobId, pdfJobId);

        // Part B: Fresh PostgreSQL 16 database migrating directly from 0 -> V6
        bootstrapRolesAndSchema(PG_CLEAN);
        Flyway.configure()
                .dataSource(PG_CLEAN.getJdbcUrl(), "assessment_migrator", MIGRATOR_PASS)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .target("6")
                .baselineOnMigrate(false)
                .load()
                .migrate();
        applyPostMigrationDbaScripts(PG_CLEAN);

        try (Connection dba = DriverManager.getConnection(
                     PG_CLEAN.getJdbcUrl(), PG_CLEAN.getUsername(), PG_CLEAN.getPassword());
             Statement st = dba.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT version, checksum, installed_by, success FROM public.flyway_schema_history ORDER BY installed_rank")) {
                List<String> rows = new ArrayList<>();
                while (rs.next()) {
                    assertThat(rs.getBoolean("success")).isTrue();
                    assertThat(rs.getString("installed_by")).isEqualTo("assessment_migrator");
                    rows.add(rs.getString("version") + ":" + rs.getInt("checksum"));
                }
                assertThat(rows).hasSize(6);
                assertThat(rows.get(0)).isEqualTo("1:2061598006");
                assertThat(rows.get(1)).isEqualTo("2:434902988");
                assertThat(rows.get(2)).isEqualTo("3:446223095");
                assertThat(rows.get(3)).isEqualTo("4:-1774185130");
                assertThat(rows.get(4)).startsWith("5:");
                assertThat(rows.get(5)).startsWith("6:-1128090656");
                System.out.println("CLEAN_FLYWAY_HISTORY=" + rows);
            }
        }
    }

    private static void verifyAllFourSourceTypesAndExistingRows(
            PostgreSQLContainer<?> pg,
            UUID versionId,
            UUID adminId,
            UUID textJobId,
            UUID pdfJobId) throws Exception {
        try (Connection dba = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
             Statement st = dba.createStatement()) {
            // Pre-existing V5 records remain unchanged
            try (ResultSet rs = st.executeQuery(
                    "SELECT id::text, source_type, source_title FROM public.ai_generation_jobs WHERE id IN ('"
                            + textJobId + "', '" + pdfJobId + "') ORDER BY source_title")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("source_type")).isEqualTo("PDF_UPLOAD");
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("source_type")).isEqualTo("SYLLABUS_TEXT");
                assertThat(rs.next()).isFalse();
            }

            // PPTX_UPLOAD and PPT_UPLOAD now succeed
            st.execute("INSERT INTO public.ai_generation_jobs (id, target_course_version_id, requested_by_user_id, source_type, source_title, source_text, source_file_sha256, status) VALUES "
                    + "(gen_random_uuid(), '" + versionId + "', '" + adminId + "', 'PPTX_UPLOAD', '[PPTX] Deck', 'Slide 1', '" + "a".repeat(64) + "', 'COMPLETED'),"
                    + "(gen_random_uuid(), '" + versionId + "', '" + adminId + "', 'PPT_UPLOAD', '[PPT] Legacy', 'Slide 1', '" + "b".repeat(64) + "', 'COMPLETED')");

            // Unsupported source type rejected with CHECK violation (SQLSTATE 23514)
            SQLException invalidEx = assertThrows(SQLException.class, () ->
                    st.execute("INSERT INTO public.ai_generation_jobs (id, target_course_version_id, requested_by_user_id, source_type, source_text, status) VALUES "
                            + "(gen_random_uuid(), '" + versionId + "', '" + adminId + "', 'DOCX_UPLOAD', 'Doc', 'PENDING')"));
            assertThat(invalidEx.getSQLState()).isEqualTo("23514");
        }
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
                ps.setBytes(1, "v6_test_signing_key_32_bytes_ok!".getBytes(StandardCharsets.UTF_8));
                ps.executeUpdate();
            }
        }
    }

    private static String readResource(String path) throws Exception {
        try (var in = V6AiSourceTypesMigrationIT.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
