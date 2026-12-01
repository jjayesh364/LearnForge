package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.audit.AuditAction;
import com.assessment.platform.audit.AuditService;
import com.assessment.platform.entity.AuditLog;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.repository.AuditLogRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.List;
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
class AuditLogTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestSupport testSupport;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AuditService auditService;

    @BeforeEach
    void setUp() {
        testSupport.resetDatabase();
    }

    @Test
    void auditLogsRecordSecurityEventsAndRedactSecrets() throws Exception {
        User admin = testSupport.createActiveUser("Admin", "admin@u.edu", "AdminPassSecret#2026", UserRole.ADMIN, false);

        // Failed login
        mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", admin.getEmail(),
                                "password", "WrongSecret123!"))))
                .andExpect(status().isUnauthorized());

        // Successful login
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", admin.getEmail(),
                                "password", "AdminPassSecret#2026"))))
                .andExpect(status().isOk())
                .andReturn();

        Cookie adminSession = loginResult.getResponse().getCookie("ASSESSMENT_SESSION");

        // Direct call to AuditService with sensitive keys must redact values
        auditService.recordEvent(
                admin.getId(),
                AuditAction.USER_CREATED,
                "USER",
                admin.getId().toString(),
                Map.of("password", "ShouldNeverAppear", "rawToken", "SecretTokenVal", "role", "STUDENT"),
                "127.0.0.1");

        List<AuditLog> logs = auditLogRepository.findAll();
        assertThat(logs).extracting(AuditLog::getAction)
                .contains("AUTH_LOGIN_FAILURE", "AUTH_LOGIN_SUCCESS", "USER_CREATED");

        assertThat(logs).noneSatisfy(log -> {
            assertThat(log.getDetails()).contains("AdminPassSecret#2026");
            assertThat(log.getDetails()).contains("WrongSecret123!");
            assertThat(log.getDetails()).contains("ShouldNeverAppear");
            assertThat(log.getDetails()).contains("SecretTokenVal");
        });

        // Admin can query audit logs API
        mockMvc.perform(get("/api/v1/admin/audit-logs").cookie(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.totalElements").value(3));
    }
}
