package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.assessment.platform.dto.BulkImportDtos;
import com.assessment.platform.dto.UserDtos;
import com.assessment.platform.email.EmailOutboxJdbcRepository;
import com.assessment.platform.email.EmailOutboxService;
import com.assessment.platform.email.EmailSender;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.exception.DuplicateResourceException;
import com.assessment.platform.repository.BulkImportJdbcRepository;
import com.assessment.platform.repository.UserRepository;
import com.assessment.platform.service.ExcelImportService;
import com.assessment.platform.service.UserService;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("dev")
class V11BulkImportAndEmailOutboxIT {

    private static final String MIGRATOR_PW = "migv11_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PW = "appv11_" + UUID.randomUUID().toString().replace("-", "");
    private static final String STUDENT_PW = "stuv11_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FACULTY_PW = "facv11_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WORKER_PW = "wrkv11_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_platform_v11_it")
            .withUsername("postgres")
            .withPassword("postgres_v11_it");

    @BeforeAll
    static void migrateDisposableDatabase() throws Exception {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            createRole(s, "assessment_migrator", MIGRATOR_PW);
            createRole(s, "assessment_app", APP_PW);
            createRole(s, "assessment_student", STUDENT_PW);
            createRole(s, "assessment_faculty", FACULTY_PW);
            createRole(s, "assessment_worker", WORKER_PW);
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
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), "assessment_migrator", MIGRATOR_PW)
                .locations("classpath:db/migration/common", "classpath:db/migration/postgresql")
                .load()
                .migrate();
        // Grant V1 core tables to assessment_app (mirrors out-of-band role grant; V11 tables are granted by V11 itself)
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), "assessment_migrator", MIGRATOR_PW);
             Statement s = c.createStatement()) {
            s.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON users, auth_tokens, account_locks, audit_logs TO assessment_app");
        }
    }

    private static void createRole(Statement s, String role, String password) throws Exception {
        s.execute("CREATE ROLE " + role + " LOGIN PASSWORD '" + password + "' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT");
    }

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "assessment_app");
        registry.add("spring.datasource.password", () -> APP_PW);
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("app.datasource.triple-pool.enabled", () -> "false");
        registry.add("app.db-assertion.enabled", () -> "false");
        registry.add("app.nonce-purge.enabled", () -> "false");
        registry.add("app.mail.outbox.enabled", () -> "false");
        registry.add("app.ai.provider", () -> "mock");
    }

    @Autowired
    private ExcelImportService excelImportService;

    @Autowired
    private UserService userService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private BulkImportJdbcRepository bulkImportRepository;

    @Autowired
    private EmailOutboxJdbcRepository emailOutboxRepository;

    @Autowired
    private EmailOutboxService emailOutboxService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockBean
    private EmailSender emailSender;

    @Test
    void v11PersistsBulkImportUsersOutboxEmailsAndSupportsSafeRetry() {
        User admin = userRepository.save(new User(
                UUID.randomUUID(),
                "V11 Admin",
                "v11admin@university.edu",
                "$argon2id$v=19$m=16384,t=2,p=1$abcdefghijklmnop$12345678901234567890123456789012",
                UserRole.ADMIN,
                AccountStatus.ACTIVE,
                false));

        BulkImportDtos.BulkImportDetailResponse detail = excelImportService.executeImport(
                new BulkImportDtos.BulkImportExecuteRequest(
                        UserRole.STUDENT,
                        "students_fall_2026.xlsx",
                        List.of(
                                new BulkImportDtos.ImportRowInput(
                                        2, "Ada Lovelace", "ada.v11@university.edu", "REG-V11-01",
                                        "CSE", "B.Tech", "Sem 3", "A", "2026-27", null),
                                new BulkImportDtos.ImportRowInput(
                                        3, "Invalid Email", "bad-email", "REG-V11-02",
                                        "CSE", "B.Tech", "Sem 3", "A", "2026-27", null))),
                admin.getId(),
                "127.0.0.1");

        assertThat(detail.job().status()).isEqualTo("PARTIAL_FAILURE");
        assertThat(detail.job().createdCount()).isEqualTo(1);
        assertThat(detail.job().failedCount()).isEqualTo(1);

        User createdStudent = userRepository.findByEmail("ada.v11@university.edu").orElseThrow();
        assertThat(createdStudent.getStatus()).isEqualTo(AccountStatus.INVITED);
        assertThat(createdStudent.getRole()).isEqualTo(UserRole.STUDENT);
        assertThat(bulkImportRepository.existsByRegistrationNumber("REG-V11-01")).isTrue();

        // Outbox row queued for Ada
        List<EmailOutboxJdbcRepository.OutboxSummaryRow> outbox = emailOutboxRepository.listRecent(10);
        assertThat(outbox).hasSize(1);
        assertThat(outbox.get(0).recipientEmail()).isEqualTo("ada.v11@university.edu");
        assertThat(outbox.get(0).status()).isEqualTo("QUEUED");

        // Simulate transient SMTP failure -> retry backoff -> then success
        when(emailSender.send(any()))
                .thenReturn(EmailSender.EmailSendResult.failure("TRANSIENT_SMTP_ERROR", "Timeout"))
                .thenReturn(EmailSender.EmailSendResult.success("msg-123"));

        assertThat(emailOutboxService.processDueBatch()).isZero();
        EmailOutboxJdbcRepository.OutboxSummaryRow afterFail =
                emailOutboxRepository.findSummaryById(outbox.get(0).id()).orElseThrow();
        assertThat(afterFail.status()).isEqualTo("QUEUED");
        assertThat(afterFail.attemptCount()).isEqualTo(1);

        // Reset next_attempt_at to NOW for deterministic test of second attempt
        jdbcTemplate.update("UPDATE email_outbox SET next_attempt_at = NOW() WHERE id = ?", afterFail.id());
        assertThat(emailOutboxService.processDueBatch()).isEqualTo(1);
        EmailOutboxJdbcRepository.OutboxSummaryRow afterSuccess =
                emailOutboxRepository.findSummaryById(outbox.get(0).id()).orElseThrow();
        assertThat(afterSuccess.status()).isEqualTo("SENT_TO_SMTP");

        // Safe retry of failed bulk import rows does not duplicate Ada
        BulkImportDtos.BulkImportDetailResponse retried =
                excelImportService.retryFailedRows(detail.job().id(), admin.getId(), "127.0.0.1");
        assertThat(retried.job().createdCount()).isEqualTo(1);
        assertThat(retried.job().failedCount()).isEqualTo(1);
        assertThat(userRepository.findByEmail("ada.v11@university.edu")).isPresent();

        // Manual creation persists complete student & faculty profiles and rejects duplicate identifiers
        UserDtos.CreateUserResponse manualStudent = userService.createUser(
                new UserDtos.CreateUserRequest(
                        "Manual Student",
                        "manual.student@university.edu",
                        UserRole.STUDENT,
                        "REG-MANUAL-01",
                        null,
                        "Computer Science",
                        "B.Tech CSE",
                        "4",
                        "Section B",
                        "2026-2027",
                        null),
                admin.getId(),
                "127.0.0.1");
        assertThat(manualStudent.user().role()).isEqualTo(UserRole.STUDENT);
        assertThat(bulkImportRepository.existsByRegistrationNumber("REG-MANUAL-01")).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT semester FROM users WHERE id = ?", String.class, manualStudent.user().id()))
                .isEqualTo("Semester 4");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> userService.createUser(
                new UserDtos.CreateUserRequest(
                        "Dup Reg Student",
                        "dup.reg@university.edu",
                        UserRole.STUDENT,
                        "REG-MANUAL-01",
                        null,
                        "CSE",
                        "B.Tech",
                        "Semester 4",
                        null,
                        null,
                        null),
                admin.getId(),
                "127.0.0.1"))
                .isInstanceOf(DuplicateResourceException.class);

        UserDtos.CreateUserResponse manualFaculty = userService.createUser(
                new UserDtos.CreateUserRequest(
                        "Manual Faculty",
                        "manual.faculty@university.edu",
                        UserRole.FACULTY,
                        null,
                        "FAC-MANUAL-01",
                        "Computer Science",
                        null,
                        null,
                        null,
                        null,
                        "Associate Professor"),
                admin.getId(),
                "127.0.0.1");
        assertThat(manualFaculty.user().role()).isEqualTo(UserRole.FACULTY);
        assertThat(bulkImportRepository.existsByFacultyIdentifier("FAC-MANUAL-01")).isTrue();
    }
}
