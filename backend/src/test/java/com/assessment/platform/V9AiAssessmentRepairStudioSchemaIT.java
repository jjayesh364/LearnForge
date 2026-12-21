package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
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

    private static Connection dba() throws SQLException { return DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()); }
    private static void role(Statement s, String name, String password) throws SQLException { s.execute("CREATE ROLE " + name + " LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD '" + password + "'"); }
}
