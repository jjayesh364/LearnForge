package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.LockStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.repository.AccountLockRepository;
import com.assessment.platform.repository.UserRepository;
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
class AccountLockAndSessionRevocationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestSupport testSupport;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AccountLockRepository accountLockRepository;

    @BeforeEach
    void setUp() {
        testSupport.resetDatabase();
    }

    @Test
    void lockingRevokesExistingStudentSessionAndRequiresAdminUnlockWithResolutionReason() throws Exception {
        User admin = testSupport.createActiveUser("Admin", "admin@u.edu", "AdminPassSecret#2026", UserRole.ADMIN, false);
        User student = testSupport.createActiveUser("Student", "student@u.edu", "StudentPassSecret#2026", UserRole.STUDENT, false);

        Cookie adminSession = loginAs(admin.getEmail(), "AdminPassSecret#2026");
        Cookie studentSession = loginAs(student.getEmail(), "StudentPassSecret#2026");

        // Student can access student overview before lock
        mockMvc.perform(get("/api/v1/student/overview").cookie(studentSession))
                .andExpect(status().isOk());

        // Blank lock reason rejected
        mockMvc.perform(post("/api/v1/admin/users/" + student.getId() + "/lock")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockReason", ""))))
                .andExpect(status().isBadRequest());

        // Lock account
        MvcResult lockResult = mockMvc.perform(post("/api/v1/admin/users/" + student.getId() + "/lock")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockReason", "Manual administrative lock pending investigation."))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE_LOCK"))
                .andReturn();

        UUID lockId = UUID.fromString(
                objectMapper.readTree(lockResult.getResponse().getContentAsString()).get("id").asText());

        // Existing student session must immediately be rejected (revoked from Spring Session + live check)
        mockMvc.perform(get("/api/v1/student/overview").cookie(studentSession))
                .andExpect(status().isUnauthorized());

        // Non-admin cannot unlock
        User faculty = testSupport.createActiveUser("Faculty", "faculty@u.edu", "FacultyPassSecret#2026", UserRole.FACULTY, false);
        Cookie facultySession = loginAs(faculty.getEmail(), "FacultyPassSecret#2026");
        mockMvc.perform(post("/api/v1/admin/locks/" + lockId + "/unlock")
                        .with(csrf())
                        .cookie(facultySession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("resolutionReason", "Attempted bypass"))))
                .andExpect(status().isForbidden());

        // Admin unlocks with resolution reason
        mockMvc.perform(post("/api/v1/admin/locks/" + lockId + "/unlock")
                        .with(csrf())
                        .cookie(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "resolutionReason", "Verified with student; account restored."))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNLOCKED"))
                .andExpect(jsonPath("$.unlockedByUserId").value(admin.getId().toString()));

        assertThat(userRepository.findById(student.getId()).orElseThrow().getStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(accountLockRepository.findByUserIdOrderByLockedAtDesc(student.getId()))
                .singleElement()
                .satisfies(lock -> {
                    assertThat(lock.getStatus()).isEqualTo(LockStatus.UNLOCKED);
                    assertThat(lock.getResolutionReason()).isEqualTo("Verified with student; account restored.");
                });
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
