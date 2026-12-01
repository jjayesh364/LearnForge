package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.entity.UserRole;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthorizationAndCsrfTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestSupport testSupport;

    @BeforeEach
    void setUp() {
        testSupport.resetDatabase();
    }

    @Test
    void csrfTokenIsEnforcedOnMutatingEndpoints() throws Exception {
        testSupport.createActiveUser("Admin User", "admin@university.edu", "AdminPassSecret#2026", UserRole.ADMIN, false);

        // Missing CSRF token -> 403
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "admin@university.edu",
                                "password", "AdminPassSecret#2026"))))
                .andExpect(status().isForbidden());

        // With valid CSRF token -> 200 and HttpOnly + SameSite=Lax session cookie
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "admin@university.edu",
                                "password", "AdminPassSecret#2026"))))
                .andExpect(status().isOk())
                .andReturn();

        String sessionSetCookie = loginResult.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(header -> header.startsWith("ASSESSMENT_SESSION="))
                .findFirst()
                .orElseThrow();
        assertThat(sessionSetCookie).contains("HttpOnly");
        assertThat(sessionSetCookie).contains("SameSite=Lax");
    }

    @Test
    void unauthenticatedAndCrossRoleAccessAreBlockedByServer() throws Exception {
        testSupport.createActiveUser("Admin", "admin@u.edu", "AdminPassSecret#2026", UserRole.ADMIN, false);
        testSupport.createActiveUser("Faculty", "faculty@u.edu", "FacultyPassSecret#2026", UserRole.FACULTY, false);
        testSupport.createActiveUser("Student", "student@u.edu", "StudentPassSecret#2026", UserRole.STUDENT, false);

        // Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/admin/dashboard")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/faculty/overview")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/student/overview")).andExpect(status().isUnauthorized());

        Cookie adminSession = loginAs("admin@u.edu", "AdminPassSecret#2026");
        Cookie facultySession = loginAs("faculty@u.edu", "FacultyPassSecret#2026");
        Cookie studentSession = loginAs("student@u.edu", "StudentPassSecret#2026");

        // ADMIN can access admin, not faculty/student placeholders
        mockMvc.perform(get("/api/v1/admin/dashboard").cookie(adminSession)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/faculty/overview").cookie(adminSession)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/student/overview").cookie(adminSession)).andExpect(status().isForbidden());

        // FACULTY can access faculty, not admin/student
        mockMvc.perform(get("/api/v1/faculty/overview").cookie(facultySession)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/users").cookie(facultySession)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/student/overview").cookie(facultySession)).andExpect(status().isForbidden());

        // STUDENT can access student, not admin/faculty
        mockMvc.perform(get("/api/v1/student/overview").cookie(studentSession)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/users").cookie(studentSession)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/faculty/overview").cookie(studentSession)).andExpect(status().isForbidden());

        // Non-admin user cannot call POST /api/v1/admin/users
        mockMvc.perform(post("/api/v1/admin/users")
                        .with(csrf())
                        .cookie(studentSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Hacker",
                                "email", "hacker@u.edu",
                                "role", "ADMIN"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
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
