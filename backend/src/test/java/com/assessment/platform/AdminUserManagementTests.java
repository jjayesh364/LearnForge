package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.entity.AuthToken;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.repository.AuthTokenRepository;
import com.assessment.platform.repository.UserRepository;
import com.assessment.platform.service.TokenService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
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
class AdminUserManagementTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestSupport testSupport;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuthTokenRepository authTokenRepository;

    @BeforeEach
    void setUp() {
        testSupport.resetDatabase();
    }

    @Test
    void adminCreatesUserWithHashedSingleUseTokenRejectsDuplicateEmailAndValidatesRoles() throws Exception {
        testSupport.createActiveUser("Super Admin", "admin@u.edu", "AdminPassSecret#2026", UserRole.ADMIN, false);
        Cookie adminSession = loginAs("admin@u.edu", "AdminPassSecret#2026");

        // Create student with complete academic profile
        MvcResult createResult = mockMvc.perform(post("/api/v1/admin/users")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Student One",
                                "email", "  Student.One@U.EDU ",
                                "role", "STUDENT",
                                "registrationNumber", "REG2026001",
                                "department", "Computer Science",
                                "programme", "B.Tech CSE",
                                "semester", "Semester 3",
                                "sectionGroup", "Section A",
                                "academicYear", "2026-2027"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.email").value("student.one@u.edu"))
                .andExpect(jsonPath("$.user.status").value("INVITED"))
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.provisioningToken.oneTimeToken").isNotEmpty())
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String rawToken = createdJson.get("provisioningToken").get("oneTimeToken").asText();
        UUID userId = UUID.fromString(createdJson.get("user").get("id").asText());

        // DB stores only SHA-256 hash, never raw token
        AuthToken storedToken = authTokenRepository.findAll().get(0);
        assertThat(storedToken.getTokenHash()).isEqualTo(TokenService.sha256Hex(rawToken));
        assertThat(storedToken.getTokenHash()).isNotEqualTo(rawToken);

        // Duplicate normalized email rejected with 409
        mockMvc.perform(post("/api/v1/admin/users")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Duplicate",
                                "email", "student.one@u.edu",
                                "role", "FACULTY",
                                "facultyIdentifier", "FAC2026001",
                                "department", "Computer Science"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_RESOURCE"));

        // Missing required student fields rejected with 400
        mockMvc.perform(post("/api/v1/admin/users")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Incomplete Student",
                                "email", "incomplete@u.edu",
                                "role", "STUDENT"))))
                .andExpect(status().isBadRequest());

        // Invalid semester rejected with 400
        mockMvc.perform(post("/api/v1/admin/users")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Bad Sem Student",
                                "email", "badsem@u.edu",
                                "role", "STUDENT",
                                "registrationNumber", "REG-BAD-SEM",
                                "department", "CSE",
                                "programme", "B.Tech",
                                "semester", "Semester 99"))))
                .andExpect(status().isBadRequest());

        // Create faculty with complete profile
        mockMvc.perform(post("/api/v1/admin/users")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Dr. Grace Hopper",
                                "email", "grace.hopper@u.edu",
                                "role", "FACULTY",
                                "facultyIdentifier", "FAC2026009",
                                "department", "Computer Science",
                                "designation", "Professor"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.role").value("FACULTY"))
                .andExpect(jsonPath("$.user.status").value("INVITED"));

        // Invalid role rejected with 400
        mockMvc.perform(post("/api/v1/admin/users")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Bad Role",
                                "email", "badrole@u.edu",
                                "role", "SUPERUSER"))))
                .andExpect(status().isBadRequest());

        // Activate user with single-use token
        mockMvc.perform(post("/api/v1/auth/activate")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "token", rawToken,
                                "newPassword", "StudentChosenPass#2026"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.mustChangePassword").value(false));

        User activated = userRepository.findById(userId).orElseThrow();
        assertThat(activated.getPasswordHash()).startsWith("$argon2id$");

        // Token cannot be reused
        mockMvc.perform(post("/api/v1/auth/activate")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "token", rawToken,
                                "newPassword", "AnotherPassWord#2026"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_TOKEN"));

        // Deactivate and reactivate user
        mockMvc.perform(patch("/api/v1/admin/users/" + userId + "/status")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "INACTIVE"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));

        // Deactivated student cannot log in
        mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "student.one@u.edu",
                                "password", "StudentChosenPass#2026"))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(patch("/api/v1/admin/users/" + userId + "/status")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "ACTIVE"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // Password hash never returned in user list or detail
        mockMvc.perform(get("/api/v1/admin/users/" + userId).cookie(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());
    }

    private Cookie loginAs(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getCookie("ASSESSMENT_SESSION");
    }
}
