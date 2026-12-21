package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.entity.AuditLog;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.repository.AuditLogRepository;
import com.assessment.platform.security.DbAssertionProperties;
import com.assessment.platform.security.DbAssertionSigner;
import com.assessment.platform.exception.ApiError;
import com.assessment.platform.exception.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DbAssertionSignerAndExceptionTests {

    private static final byte[] KEY_1_BYTES = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final String KEY_1_B64 = Base64.getEncoder().encodeToString(KEY_1_BYTES);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private GlobalExceptionHandler exceptionHandler;

    @Autowired
    private AuditService auditService;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private TestSupport testSupport;

    @BeforeEach
    void setUp() {
        testSupport.resetDatabase();
    }

    @Test
    void signerProducesCanonicalAssertionAndEnforcesVerificationBounds() {
        DbAssertionProperties props = new DbAssertionProperties();
        props.setEnabled(true);
        props.setActiveKeyVersion(1);
        props.setTtlMs(10_000L);
        props.setDatabaseName("assessment_platform");
        props.setHmacKeys(Map.of("1", KEY_1_B64));
        props.validate();

        Instant fixedNow = Instant.parse("2026-12-12T12:00:00Z");
        DbAssertionSigner signer = DbAssertionSigner.withClock(props, Clock.fixed(fixedNow, ZoneOffset.UTC));

        UUID userId = UUID.randomUUID();
        String rawSessionId = "super-secret-http-session-id-value";
        String token = signer.signForStudent(userId, "assessment_platform", rawSessionId);

        assertThat(token).doesNotContain(rawSessionId);
        assertThat(token).doesNotContain(KEY_1_B64);
        assertThat(token).matches(
                "^v1\\|kid=1\\|sub=[0-9a-f\\-]{36}\\|role=assessment_student\\|db=assessment_platform\\|sid=[0-9a-f]{64}\\|iat=\\d+\\|exp=\\d+\\|nonce=[0-9a-f\\-]{36}\\.[0-9a-f]{64}$");

        assertThat(signer.verify(token, DbAssertionSigner.ROLE_STUDENT, "assessment_platform")).isTrue();
        assertThat(signer.verify(token, DbAssertionSigner.ROLE_FACULTY, "assessment_platform")).isFalse();
        assertThat(signer.verify(token, DbAssertionSigner.ROLE_STUDENT, "other_db")).isFalse();

        // Tampered signature rejected
        char flipped = token.endsWith("a") ? 'b' : 'a';
        String tamperedSig = token.substring(0, token.length() - 1) + flipped;
        assertThat(signer.verify(tamperedSig, DbAssertionSigner.ROLE_STUDENT, "assessment_platform")).isFalse();

        // Tampered claim rejected
        String tamperedSub = token.replace(userId.toString(), UUID.randomUUID().toString());
        assertThat(signer.verify(tamperedSub, DbAssertionSigner.ROLE_STUDENT, "assessment_platform")).isFalse();

        // Unique nonces per assertion
        String second = signer.signForStudent(userId, "assessment_platform", rawSessionId);
        assertThat(second).isNotEqualTo(token);

        // Clock skew: +14s (within exp + 5s tolerance for 10s TTL) passes; +16s fails
        DbAssertionSigner withinSkew = DbAssertionSigner.withClock(
                props, Clock.fixed(fixedNow.plusSeconds(14), ZoneOffset.UTC));
        DbAssertionSigner pastExpirySkew = DbAssertionSigner.withClock(
                props, Clock.fixed(fixedNow.plusSeconds(16), ZoneOffset.UTC));
        assertThat(withinSkew.verify(token, DbAssertionSigner.ROLE_STUDENT, "assessment_platform")).isTrue();
        assertThat(pastExpirySkew.verify(token, DbAssertionSigner.ROLE_STUDENT, "assessment_platform")).isFalse();

        // Faculty signing
        String facultyToken = signer.signForFaculty(userId, "assessment_platform", rawSessionId);
        assertThat(signer.verify(facultyToken, DbAssertionSigner.ROLE_FACULTY, "assessment_platform")).isTrue();
        assertThat(signer.verify(facultyToken, DbAssertionSigner.ROLE_STUDENT, "assessment_platform")).isFalse();
    }

    @Test
    void propertiesValidationRejectsMissingShortInvalidOrOutOfRangeConfigWithoutLeakingSecrets() {
        DbAssertionProperties missingKey = new DbAssertionProperties();
        missingKey.setEnabled(true);
        missingKey.setActiveKeyVersion(1);
        assertThatThrownBy(missingKey::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("activeKeyVersion=1");

        String shortKey = Base64.getEncoder().encodeToString("too-short-secret".getBytes(StandardCharsets.UTF_8));
        DbAssertionProperties shortProps = new DbAssertionProperties();
        shortProps.setEnabled(true);
        shortProps.setActiveKeyVersion(1);
        shortProps.setHmacKeys(Map.of("1", shortKey));
        assertThatThrownBy(shortProps::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(shortKey);

        DbAssertionProperties badBase64 = new DbAssertionProperties();
        badBase64.setEnabled(true);
        badBase64.setActiveKeyVersion(1);
        badBase64.setHmacKeys(Map.of("1", "%%%not-base64%%%"));
        assertThatThrownBy(badBase64::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("%%%");

        DbAssertionProperties invalidTtl = new DbAssertionProperties();
        invalidTtl.setEnabled(true);
        invalidTtl.setTtlMs(20_000L);
        invalidTtl.setHmacKeys(Map.of("1", KEY_1_B64));
        assertThatThrownBy(invalidTtl::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ttl-ms");

        DbAssertionProperties disabled = new DbAssertionProperties();
        disabled.setEnabled(false);
        disabled.setTtlMs(10_000L);
        disabled.validate();

        DbAssertionProperties valid = new DbAssertionProperties();
        valid.setEnabled(true);
        valid.setHmacKeys(Map.of("1", KEY_1_B64));
        assertThat(valid.toString()).doesNotContain(KEY_1_B64);
    }

    @Test
    void exceptionHandlerMapsPostgreSqlStatesWithoutLeakingSqlOrSecrets() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/test");
        String sensitiveDetail = "DETAIL: secret-assertion-v1-leak SELECT * FROM security_internal.signing_keys";

        assertSqlStateMapping("42501", sensitiveDetail, HttpStatus.FORBIDDEN, "DB_ACCESS_DENIED", request, true);
        assertSqlStateMapping("P0409", sensitiveDetail, HttpStatus.CONFLICT, "STATE_CONFLICT", request, false);
        assertSqlStateMapping("23505", sensitiveDetail, HttpStatus.CONFLICT, "DUPLICATE_RESOURCE", request, true);
        assertSqlStateMapping("22023", sensitiveDetail, HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", request, false);
        assertSqlStateMapping("P0001", sensitiveDetail, HttpStatus.BAD_REQUEST, "BUSINESS_RULE_VIOLATION", request, false);
        assertSqlStateMapping("23503", sensitiveDetail, HttpStatus.CONFLICT, "REFERENCE_CONFLICT", request, true);
        assertSqlStateMapping("23514", sensitiveDetail, HttpStatus.BAD_REQUEST, "CONSTRAINT_VIOLATION", request, true);
        assertSqlStateMapping("25006", sensitiveDetail, HttpStatus.FORBIDDEN, "READ_ONLY_TRANSACTION", request, false);

        // NextException chain extraction
        SQLException outer = new SQLException("outer wrapper", (String) null);
        outer.setNextException(new SQLException("inner detail", "42501"));
        UncategorizedSQLException chained = new UncategorizedSQLException("stmt", "SELECT 1", outer);
        ResponseEntity<ApiError> chainedResp = exceptionHandler.handleDataAccess(chained, request);
        assertThat(chainedResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(chainedResp.getBody().errorCode()).isEqualTo("DB_ACCESS_DENIED");
    }

    @Test
    void auditServiceRecursivelyRedactsHmacAssertionAndSecretKeys() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("assertion", "v1|kid=1|sub=abc.secret");
        nested.put("actorAssertion", "v1|kid=1|actor");
        nested.put("app.actor_assertion", "v1|kid=1|guc");
        nested.put("hmac", "deadbeef");
        nested.put("signingKey", "raw-base64-key");
        nested.put("key_secret", "raw-bytes");
        nested.put("safeField", "visible-value");

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("password", "PlainSecret#1");
        details.put("sessionId", "raw-session-123");
        details.put("nested", nested);
        details.put("items", List.of(Map.of("hmac", "hexmac", "ok", "yes")));

        auditService.recordEvent(null, AuditAction.DB_IDENTITY_BIND_FAILURE, "AUTH", "k1", details, "127.0.0.1");

        List<AuditLog> logs = auditLogRepository.findAll();
        assertThat(logs).hasSize(1);
        String json = logs.get(0).getDetails();
        assertThat(json)
                .doesNotContain("PlainSecret#1")
                .doesNotContain("raw-session-123")
                .doesNotContain("v1|kid=1")
                .doesNotContain("deadbeef")
                .doesNotContain("raw-base64-key")
                .doesNotContain("raw-bytes")
                .doesNotContain("hexmac")
                .contains("[REDACTED]")
                .contains("visible-value")
                .contains("\"ok\":\"yes\"");
    }

    @Test
    void noResourceFoundReturnsSanitized404AndUnexpectedExceptionRemainsSanitized500() throws Exception {
        // Direct handler check for NoResourceFoundException
        MockHttpServletRequest notFoundReq = new MockHttpServletRequest("GET", "/api/v1/student/missing-path");
        NoResourceFoundException notFoundEx = new NoResourceFoundException(
                HttpMethod.GET, "internal/fs/root/secret-static-dir/missing.json");
        ResponseEntity<ApiError> notFoundResp = exceptionHandler.handleNoResourceFound(notFoundEx, notFoundReq);

        assertThat(notFoundResp.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFoundResp.getBody()).isNotNull();
        assertThat(notFoundResp.getBody().status()).isEqualTo(404);
        assertThat(notFoundResp.getBody().errorCode()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(notFoundResp.getBody().message())
                .isEqualTo("Requested endpoint or resource was not found.")
                .doesNotContain("internal/fs/root")
                .doesNotContain("secret-static-dir")
                .doesNotContain("NoResourceFoundException");

        // Full MockMvc HTTP dispatch check for an unmapped student API route (previously caused HTTP 500)
        testSupport.createActiveUser("Student Probe", "probe-student@university.edu", "ProbeStudent1234!", UserRole.STUDENT, false);
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "probe-student@university.edu",
                                "password", "ProbeStudent1234!"))))
                .andExpect(status().isOk())
                .andReturn();
        Cookie sessionCookie = loginResult.getResponse().getCookie("ASSESSMENT_SESSION");

        mockMvc.perform(get("/api/v1/student/offerings/" + UUID.randomUUID())
                        .cookie(sessionCookie))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Requested endpoint or resource was not found."));

        // Genuine unexpected exception must continue returning sanitized HTTP 500 without stack/SQL/path leaks
        MockHttpServletRequest errReq = new MockHttpServletRequest("GET", "/api/v1/student/boom");
        RuntimeException unexpected = new IllegalStateException(
                "C:\\app\\secrets\\db.yml SELECT * FROM users WHERE password_hash='abc'");
        ResponseEntity<ApiError> unexpectedResp = exceptionHandler.handleUnexpected(unexpected, errReq);

        assertThat(unexpectedResp.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(unexpectedResp.getBody()).isNotNull();
        assertThat(unexpectedResp.getBody().status()).isEqualTo(500);
        assertThat(unexpectedResp.getBody().errorCode()).isEqualTo("INTERNAL_ERROR");
        assertThat(unexpectedResp.getBody().message())
                .isEqualTo("An unexpected error occurred.")
                .doesNotContain("C:\\app")
                .doesNotContain("secrets")
                .doesNotContain("SELECT")
                .doesNotContain("password_hash");
    }

    private void assertSqlStateMapping(
            String sqlState,
            String unsafeDetail,
            HttpStatus expectedStatus,
            String expectedCode,
            MockHttpServletRequest request,
            boolean wrapAsIntegrity) {
        SQLException sqlEx = new SQLException(unsafeDetail, sqlState);
        ResponseEntity<ApiError> response = wrapAsIntegrity
                ? exceptionHandler.handleDataIntegrity(new DataIntegrityViolationException("constraint", sqlEx), request)
                : exceptionHandler.handleDataAccess(new UncategorizedSQLException("op", "SELECT secret", sqlEx), request);

        assertThat(response.getStatusCode()).isEqualTo(expectedStatus);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo(expectedCode);
        assertThat(response.getBody().message())
                .doesNotContain("DETAIL:")
                .doesNotContain("signing_keys")
                .doesNotContain("secret-assertion")
                .doesNotContain("SELECT");
    }
}
