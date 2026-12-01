package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.entity.AuditLog;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.repository.AuditLogRepository;
import com.assessment.platform.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestSupport testSupport;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @BeforeEach
    void setUp() {
        testSupport.resetDatabase();
    }

    @Test
    void loginRotatesSessionIdExcludesPasswordHashAndAllowsMeAndLogout() throws Exception {
        testSupport.createActiveUser("Alice Admin", "alice@university.edu", "StrongAdminPass#2026", UserRole.ADMIN, false);

        // Create a pre-login session (e.g., attacker-fixed session ID) and fetch CSRF cookie
        MvcResult firstLogin = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "  ALICE@university.edu ",
                                "password", "StrongAdminPass#2026"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("alice@university.edu"))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andReturn();

        Cookie preSessionCookie = firstLogin.getResponse().getCookie("ASSESSMENT_SESSION");
        assertThat(preSessionCookie).isNotNull();

        // Re-authenticating with an existing session cookie must rotate the session ID
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .cookie(preSessionCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "alice@university.edu",
                                "password", "StrongAdminPass#2026"))))
                .andExpect(status().isOk())
                .andReturn();

        Cookie sessionCookie = loginResult.getResponse().getCookie("ASSESSMENT_SESSION");
        assertThat(sessionCookie).isNotNull();
        assertThat(sessionCookie.getValue()).isNotEqualTo(preSessionCookie.getValue());
        assertThat(sessionCookie.isHttpOnly()).isTrue();

        mockMvc.perform(get("/api/v1/auth/me").cookie(sessionCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("alice@university.edu"));

        // Logout invalidates the Spring Session in DB
        mockMvc.perform(post("/api/v1/auth/logout").with(csrf()).cookie(sessionCookie))
                .andExpect(status().isOk());

        // Subsequent request with old session cookie must be rejected
        mockMvc.perform(get("/api/v1/auth/me").cookie(sessionCookie))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidCredentialsReturnGenericMessageAndTriggerRateLimitAfterFiveFailures() throws Exception {
        testSupport.createActiveUser("Bob Student", "bob@university.edu", "StudentSecret#2026", UserRole.STUDENT, false);

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .with(csrf())
                            .header("X-Forwarded-For", "198.51.100." + i)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "email", "bob@university.edu",
                                    "password", "WrongPassword123!"))))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.message").value("Invalid email or password."));
        }

        // 6th attempt must still be blocked despite forged X-Forwarded-For header
        mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .header("X-Forwarded-For", "203.0.113.250")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "bob@university.edu",
                                "password", "StudentSecret#2026"))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));
    }

    @Test
    void firstLoginMustChangePasswordBlocksProtectedRoutesUntilChanged() throws Exception {
        User faculty = testSupport.createActiveUser(
                "Prof. Jane", "jane@university.edu", "InitialTempPass#2026", UserRole.FACULTY, true);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", faculty.getEmail(),
                                "password", "InitialTempPass#2026"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(true))
                .andReturn();

        Cookie sessionCookie = loginResult.getResponse().getCookie("ASSESSMENT_SESSION");
        assertThat(sessionCookie).isNotNull();

        // Faculty endpoint must be blocked until password is changed
        mockMvc.perform(get("/api/v1/faculty/overview").cookie(sessionCookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PASSWORD_CHANGE_REQUIRED"));

        // Change password succeeds and rotates session ID cookie
        MvcResult changeResult = mockMvc.perform(post("/api/v1/auth/change-password")
                        .with(csrf())
                        .cookie(sessionCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", "InitialTempPass#2026",
                                "newPassword", "RotatedFacultyPass#2026"))))
                .andExpect(status().isOk())
                .andReturn();

        Cookie rotatedCookie = changeResult.getResponse().getCookie("ASSESSMENT_SESSION");
        assertThat(rotatedCookie).isNotNull();
        assertThat(rotatedCookie.getValue()).isNotEqualTo(sessionCookie.getValue());
        assertThat(userRepository.findById(faculty.getId()).orElseThrow().isMustChangePassword()).isFalse();

        // Now faculty endpoint works with rotated cookie
        mockMvc.perform(get("/api/v1/faculty/overview").cookie(rotatedCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("FACULTY"));
    }

    @Test
    void activationEndpointRateLimitsRepeatedInvalidTokensAndIgnoresSpoofedForwardedHeaders() throws Exception {
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/auth/activate")
                            .with(csrf())
                            .header("X-Forwarded-For", "198.51.100." + (10 + i))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "token", "invalid-or-expired-token-" + i,
                                    "newPassword", "ValidStrongPass#2026"))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_TOKEN"))
                    .andExpect(jsonPath("$.message").value("Token is invalid or has expired."));
        }

        MvcResult blockedResult = mockMvc.perform(post("/api/v1/auth/activate")
                        .with(csrf())
                        .header("X-Forwarded-For", "203.0.113.200")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "token", "another-guess-token",
                                "newPassword", "ValidStrongPass#2026"))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"))
                .andReturn();

        assertThat(blockedResult.getResponse().getHeader("Retry-After")).isNotBlank();

        var logs = auditLogRepository.findAll();
        assertThat(logs).extracting(AuditLog::getAction)
                .contains("AUTH_ACTIVATION_FAILURE", "AUTH_ACTIVATION_RATE_LIMITED");
        assertThat(logs).extracting(AuditLog::getIpAddress)
                .doesNotContain("203.0.113.200", "198.51.100.10")
                .containsOnly("127.0.0.1");
    }
}
