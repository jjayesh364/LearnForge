package com.assessment.platform.security;

import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.UserRole;
import jakarta.servlet.http.HttpSession;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnProperty(prefix = "app.datasource.triple-pool", name = "enabled", havingValue = "true")
public class ActorDbContextExecutor {

    private static final String SQL_BIND_STUDENT_WRITE =
            "SELECT security_internal.fn_bind_student_context(?)";
    private static final String SQL_BIND_STUDENT_READ =
            "SELECT security_internal.fn_bind_student_read_context(?)";
    private static final String SQL_BIND_FACULTY_WRITE =
            "SELECT security_internal.fn_bind_faculty_context(?)";
    private static final String SQL_BIND_FACULTY_READ =
            "SELECT security_internal.fn_bind_faculty_read_context(?)";
    private static final String SQL_CURRENT_DATABASE =
            "SELECT current_database()";

    private static final ThreadLocal<ActiveContext> ACTIVE_CONTEXT = new ThreadLocal<>();

    private final JdbcTemplate studentJdbcTemplate;
    private final JdbcTemplate facultyJdbcTemplate;
    private final TransactionTemplate studentReadTxTemplate;
    private final TransactionTemplate studentWriteTxTemplate;
    private final TransactionTemplate facultyReadTxTemplate;
    private final TransactionTemplate facultyWriteTxTemplate;
    private final DbAssertionSigner signer;

    private final AtomicReference<String> cachedStudentDbName = new AtomicReference<>();
    private final AtomicReference<String> cachedFacultyDbName = new AtomicReference<>();

    public ActorDbContextExecutor(
            @Qualifier("studentJdbcTemplate") JdbcTemplate studentJdbcTemplate,
            @Qualifier("facultyJdbcTemplate") JdbcTemplate facultyJdbcTemplate,
            @Qualifier("studentTransactionManager") PlatformTransactionManager studentTransactionManager,
            @Qualifier("facultyTransactionManager") PlatformTransactionManager facultyTransactionManager,
            DbAssertionSigner signer) {
        this.studentJdbcTemplate = studentJdbcTemplate;
        this.facultyJdbcTemplate = facultyJdbcTemplate;
        this.signer = signer;

        this.studentReadTxTemplate = buildTemplate(studentTransactionManager, true);
        this.studentWriteTxTemplate = buildTemplate(studentTransactionManager, false);
        this.facultyReadTxTemplate = buildTemplate(facultyTransactionManager, true);
        this.facultyWriteTxTemplate = buildTemplate(facultyTransactionManager, false);
    }

    public <T> T inStudentReadTx(
            PlatformUserDetails principal,
            HttpSession session,
            Function<JdbcTemplate, T> callback) {
        return executeInActorContext(
                principal,
                session,
                UserRole.STUDENT,
                DbAssertionSigner.ROLE_STUDENT,
                true,
                studentJdbcTemplate,
                studentReadTxTemplate,
                SQL_BIND_STUDENT_READ,
                cachedStudentDbName,
                callback);
    }

    public <T> T inStudentWriteTx(
            PlatformUserDetails principal,
            HttpSession session,
            Function<JdbcTemplate, T> callback) {
        return executeInActorContext(
                principal,
                session,
                UserRole.STUDENT,
                DbAssertionSigner.ROLE_STUDENT,
                false,
                studentJdbcTemplate,
                studentWriteTxTemplate,
                SQL_BIND_STUDENT_WRITE,
                cachedStudentDbName,
                callback);
    }

    public <T> T inFacultyReadTx(
            PlatformUserDetails principal,
            HttpSession session,
            Function<JdbcTemplate, T> callback) {
        return executeInActorContext(
                principal,
                session,
                UserRole.FACULTY,
                DbAssertionSigner.ROLE_FACULTY,
                true,
                facultyJdbcTemplate,
                facultyReadTxTemplate,
                SQL_BIND_FACULTY_READ,
                cachedFacultyDbName,
                callback);
    }

    public <T> T inFacultyWriteTx(
            PlatformUserDetails principal,
            HttpSession session,
            Function<JdbcTemplate, T> callback) {
        return executeInActorContext(
                principal,
                session,
                UserRole.FACULTY,
                DbAssertionSigner.ROLE_FACULTY,
                false,
                facultyJdbcTemplate,
                facultyWriteTxTemplate,
                SQL_BIND_FACULTY_WRITE,
                cachedFacultyDbName,
                callback);
    }

    private <T> T executeInActorContext(
            PlatformUserDetails principal,
            HttpSession session,
            UserRole requiredRole,
            String dbRole,
            boolean readOnly,
            JdbcTemplate jdbcTemplate,
            TransactionTemplate transactionTemplate,
            String bindSql,
            AtomicReference<String> dbNameCache,
            Function<JdbcTemplate, T> callback) {
        Objects.requireNonNull(callback, "callback must not be null");
        validateActorSession(principal, session, requiredRole);

        if (ACTIVE_CONTEXT.get() != null) {
            throw new IllegalStateException("Nested or cross-pool actor DB transactions are forbidden");
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Actor DB context cannot be started inside an existing active transaction");
        }

        UUID userId = principal.getUserId();
        String sessionId = session.getId();

        ACTIVE_CONTEXT.set(new ActiveContext(dbRole, readOnly));
        try {
            return transactionTemplate.execute(status -> {
                String dbName = resolveDatabaseName(jdbcTemplate, dbNameCache);
                String assertion = signer.sign(userId, dbRole, dbName, sessionId);
                jdbcTemplate.queryForObject(bindSql, UUID.class, assertion);
                return callback.apply(jdbcTemplate);
            });
        } finally {
            ACTIVE_CONTEXT.remove();
        }
    }

    private static void validateActorSession(
            PlatformUserDetails principal,
            HttpSession session,
            UserRole requiredRole) {
        if (principal == null || principal.getUserId() == null) {
            throw new AccessDeniedException("Authenticated actor identity is required");
        }
        if (principal.getStatus() != AccountStatus.ACTIVE) {
            throw new AccessDeniedException("Actor account is not active");
        }
        if (principal.getRole() != requiredRole) {
            throw new AccessDeniedException("Actor role is not authorized for this database pool");
        }
        if (session == null || session.getId() == null || session.getId().isBlank()) {
            throw new AccessDeniedException("Authenticated HTTP session is required");
        }
    }

    private static String resolveDatabaseName(JdbcTemplate jdbcTemplate, AtomicReference<String> cache) {
        String existing = cache.get();
        if (existing != null) {
            return existing;
        }
        String queried = jdbcTemplate.queryForObject(SQL_CURRENT_DATABASE, String.class);
        if (queried == null || queried.isBlank()) {
            throw new IllegalStateException("Unable to determine PostgreSQL current_database()");
        }
        cache.compareAndSet(null, queried);
        return queried;
    }

    private static TransactionTemplate buildTemplate(PlatformTransactionManager manager, boolean readOnly) {
        TransactionTemplate template = new TransactionTemplate(manager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setReadOnly(readOnly);
        return template;
    }

    private record ActiveContext(String dbRole, boolean readOnly) {
    }
}
