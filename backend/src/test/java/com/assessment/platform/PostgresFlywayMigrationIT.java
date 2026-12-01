package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class PostgresFlywayMigrationIT {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("assessment_it")
            .withUsername("assessment_it")
            .withPassword("it_ephemeral_test_pass");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private DataSource dataSource;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TestSupport testSupport;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        testSupport.resetDatabase();
    }

    @Test
    void flywayMigratesAllPhase1TablesAgainstCleanPostgreSQL() throws Exception {
        Set<String> tables = new HashSet<>();
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            try (ResultSet rs = meta.getTables(null, "public", "%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    tables.add(rs.getString("TABLE_NAME").toLowerCase());
                }
            }
        }
        assertThat(tables).contains(
                "users",
                "auth_tokens",
                "account_locks",
                "audit_logs",
                "spring_session",
                "spring_session_attributes",
                "flyway_schema_history");
    }

    @Test
    void searchUsersAndAdminUsersEndpointHandleNullAndFilteredSearchOnPostgreSQL() throws Exception {
        User admin = testSupport.createActiveUser(
                "Platform Admin", "admin@localhost", "AdminPassSecret#2026", UserRole.ADMIN, false);
        testSupport.createActiveUser(
                "Alice Student", "alice@university.edu", "StudentPass#2026", UserRole.STUDENT, false);
        userRepository.save(new User(
                UUID.randomUUID(),
                "Prof. 100% Faculty",
                "bob@university.edu",
                null,
                UserRole.FACULTY,
                AccountStatus.INVITED,
                true));

        PageRequest pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt"));

        // Exact failure case from production PostgreSQL: null role, null status, null search
        Page<User> allUsers = userRepository.searchUsers(null, null, null, pageable);
        assertThat(allUsers.getTotalElements()).isEqualTo(3);

        // Role + status filter without search
        Page<User> activeStudents = userRepository.searchUsers(
                UserRole.STUDENT, AccountStatus.ACTIVE, null, pageable);
        assertThat(activeStudents.getContent())
                .extracting(User::getEmail)
                .containsExactly("alice@university.edu");

        // Case-insensitive search by name and email + escaped LIKE literal
        assertThat(userRepository.searchUsers(null, null, "ALICE", pageable).getContent())
                .extracting(User::getEmail)
                .containsExactly("alice@university.edu");
        assertThat(userRepository.searchUsers(null, null, "BOB@UNIVERSITY.EDU", pageable).getContent())
                .extracting(User::getEmail)
                .containsExactly("bob@university.edu");
        assertThat(userRepository.searchUsers(UserRole.FACULTY, AccountStatus.INVITED, "100%", pageable).getContent())
                .extracting(User::getEmail)
                .containsExactly("bob@university.edu");

        // End-to-end HTTP call to /api/v1/admin/users backed by PostgreSQL 16
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", admin.getEmail(),
                                "password", "AdminPassSecret#2026"))))
                .andExpect(status().isOk())
                .andReturn();

        Cookie adminSession = loginResult.getResponse().getCookie("ASSESSMENT_SESSION");
        assertThat(adminSession).isNotNull();

        mockMvc.perform(get("/api/v1/admin/users").cookie(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.items[0].passwordHash").doesNotExist());

        mockMvc.perform(get("/api/v1/admin/users")
                        .cookie(adminSession)
                        .param("role", "STUDENT")
                        .param("status", "ACTIVE")
                        .param("search", "alice"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].email").value("alice@university.edu"));
    }
}
