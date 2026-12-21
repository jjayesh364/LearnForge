package com.assessment.worker;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.SeccompProfileLoader;
import com.assessment.worker.config.SeccompProfileLoader.VerifiedSeccompProfile;
import com.assessment.worker.config.WorkerDatabaseConfig;
import com.assessment.worker.config.WorkerRuntimeConfig;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient;
import com.assessment.worker.docker.DockerClientFactory;
import com.assessment.worker.docker.DockerClientFactory.WorkerTransportBundle;
import com.assessment.worker.docker.DockerGateway;
import com.assessment.worker.docker.DockerJavaGateway;
import com.assessment.worker.docker.WorkerExecBulkhead;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.command.InspectExecResponse;
import com.github.dockerjava.api.command.InspectImageResponse;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.Info;
import com.github.dockerjava.api.model.Version;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TC-17 live Docker + PostgreSQL 16 concurrency burst integration test:
 * 1 worker runtime at {@code concurrency = 2} processing 10 queued submissions
 * (mixed PASS / FAIL / 500 ms TLE / 200 MB OOM), asserting peak concurrent containers &lt;= 2,
 * every job under 45 s, zero stale locks, and zero leftover sandbox containers.
 *
 * <p>Executed on Windows Docker Desktop ({@code npipe://}) with explicit
 * {@link AppArmorMode#WSL2_DEV_DISABLED}; Ubuntu 24.04 production validation remains separate.</p>
 */
class WorkerConcurrencyBurstIT {

    private static final String PASS_MAIN = """
            public class Main {
                public static void main(String[] args) {
                    System.out.println("burst-ok");
                }
            }
            """;

    private static final String FAIL_MAIN = """
            public class Main {
                public static void main(String[] args) {
                    System.out.println("wrong-output");
                }
            }
            """;

    private static final String TLE_MAIN = """
            public class Main {
                public static void main(String[] args) {
                    while (true) { }
                }
            }
            """;

    private static final String OOM_MAIN = """
            public class Main {
                public static void main(String[] args) {
                    byte[] big = new byte[200 * 1024 * 1024];
                    System.out.println(big.length);
                }
            }
            """;

    @Test
    void processes10QueuedSubmissionsUnderConcurrency2WithBoundedContainersNoStaleLocksAndZeroLeftovers() throws Exception {
        try (PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
                DockerImageName.parse("postgres:16-alpine").asCompatibleSubstituteFor("postgres"))
                .withDatabaseName("assessment_platform")
                .withUsername("postgres")
                .withPassword("pg_" + UUID.randomUUID().toString().replace("-", ""))) {
            pg.start();

            String migPass = "mig_" + UUID.randomUUID().toString().replace("-", "");
            String wrkPass = "wrk_" + UUID.randomUUID().toString().replace("-", "");
            try (Connection admin = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                 Statement st = admin.createStatement()) {
                st.execute("CREATE ROLE assessment_migrator LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + migPass + "'");
                st.execute("CREATE ROLE assessment_worker LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + wrkPass + "'");
                st.execute("GRANT USAGE, CREATE ON SCHEMA public TO assessment_migrator");
            }
            try (Connection mig = DriverManager.getConnection(pg.getJdbcUrl(), "assessment_migrator", migPass);
                 Statement st = mig.createStatement()) {
                st.execute(readMigration("V1__phase1_foundation.sql"));
                st.execute("GRANT USAGE ON SCHEMA public TO assessment_worker");
                st.execute("GRANT INSERT ON public.audit_logs TO assessment_worker");
                st.execute(readMigration("V2__phase2_m2_execution_schema.sql"));
            }

            UUID userId = UUID.randomUUID();
            UUID fastProblemId = UUID.randomUUID();
            UUID tleProblemId = UUID.randomUUID();
            try (Connection admin = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())) {
                try (PreparedStatement ps = admin.prepareStatement(
                        "INSERT INTO users (id, name, email, password_hash, role, status, must_change_password, created_at, updated_at) VALUES (?, 'Burst', 'burst@example.edu', 'hash', 'STUDENT', 'ACTIVE', FALSE, NOW(), NOW())")) {
                    ps.setObject(1, userId);
                    ps.executeUpdate();
                }
                insertProblem(admin, fastProblemId, userId, 100, 1500);
                insertTestCase(admin, fastProblemId, 1, true, "burst-ok\n", 10);
                insertTestCase(admin, fastProblemId, 2, false, "burst-ok\n", 10);

                insertProblem(admin, tleProblemId, userId, 100, 500);
                insertTestCase(admin, tleProblemId, 1, true, "burst-ok\n", 10);

                // Seed 10 jobs: 4 PASS, 3 FAIL, 2 TLE, 1 OOM
                for (int i = 0; i < 4; i++) insertJob(admin, fastProblemId, userId, PASS_MAIN, i);
                for (int i = 0; i < 3; i++) insertJob(admin, fastProblemId, userId, FAIL_MAIN, 10 + i);
                for (int i = 0; i < 2; i++) insertJob(admin, tleProblemId, userId, TLE_MAIN, 20 + i);
                insertJob(admin, fastProblemId, userId, OOM_MAIN, 30);
            }

            WorkerRuntimeConfig runtimeCfg = new WorkerRuntimeConfig(
                    "worker-burst-2",
                    2,
                    Duration.ofMillis(40),
                    Duration.ofMillis(200),
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(60),
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(5),
                    50,
                    10
            );
            WorkerDatabaseConfig dbCfg = new WorkerDatabaseConfig(
                    pg.getJdbcUrl(),
                    "assessment_worker",
                    wrkPass,
                    6,
                    WorkerDatabaseConfig.DEFAULT_CONNECT_TIMEOUT_MS,
                    WorkerDatabaseConfig.DEFAULT_SOCKET_TIMEOUT_MS,
                    WorkerDatabaseConfig.DEFAULT_QUERY_TIMEOUT_SECONDS,
                    true
            );
            DockerConnectionConfig dockerCfg = DockerConnectionConfig.fromEnvironment(
                    Map.of("WORKER_INSTANCE_ID", runtimeCfg.workerInstanceId()),
                    Path.of(System.getProperty("user.home")),
                    System.getProperty("os.name", ""),
                    Files::exists
            );
            VerifiedSeccompProfile seccomp = SeccompProfileLoader.loadFromEnvironment(Map.of());

            try (HikariDataSource workerDs = com.assessment.worker.db.WorkerDataSourceFactory.create(dbCfg);
                 WorkerTransportBundle bundle = DockerClientFactory.createTransportBundle(dockerCfg);
                 TrackingDockerGateway trackingGateway = new TrackingDockerGateway(new DockerJavaGateway(bundle));
                 WorkerRuntime runtime = WorkerRuntime.createWithDependencies(
                         runtimeCfg, dockerCfg, AppArmorMode.WSL2_DEV_DISABLED, seccomp, dbCfg,
                         workerDs, trackingGateway, null, false)) {

                runtime.start();

                long waitUntil = System.currentTimeMillis() + 120_000L;
                int terminal = 0;
                try (Connection admin = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())) {
                    while (System.currentTimeMillis() < waitUntil) {
                        try (Statement st = admin.createStatement();
                             ResultSet rs = st.executeQuery(
                                     "SELECT COUNT(*) FROM execution_jobs WHERE status IN ('COMPLETED','CANCELLED','DEAD_LETTER')")) {
                            assertTrue(rs.next());
                            terminal = rs.getInt(1);
                        }
                        if (terminal == 10) {
                            break;
                        }
                        Thread.sleep(150);
                    }
                }
                assertEquals(10, terminal, "All 10 jobs must reach terminal status within burst window");
                runtime.close();

                assertTrue(trackingGateway.maxConcurrentContainers() >= 1 && trackingGateway.maxConcurrentContainers() <= 2,
                        "Peak concurrent containers must be bounded in [1..2], actual=" + trackingGateway.maxConcurrentContainers());
                assertTrue(trackingGateway.listSandboxContainers().isEmpty(),
                        "Zero leftover sandbox containers allowed after burst");
            }

            try (Connection admin = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                 Statement st = admin.createStatement()) {
                try (ResultSet rs = st.executeQuery(
                        "SELECT COUNT(*) FROM execution_jobs WHERE status IN ('PENDING','LEASED') OR locked_until IS NOT NULL")) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1), "Zero stale locks or uncompleted jobs allowed");
                }
                try (ResultSet rs = st.executeQuery(
                        "SELECT MAX(EXTRACT(EPOCH FROM (updated_at - job_started_at))) FROM execution_jobs")) {
                    assertTrue(rs.next());
                    double maxJobSeconds = rs.getDouble(1);
                    assertTrue(maxJobSeconds <= 45.0, "Every job must complete within 45 s budget, max=" + maxJobSeconds);
                }
                try (ResultSet rs = st.executeQuery("SELECT status, COUNT(*) FROM coding_submissions GROUP BY status")) {
                    int passCount = 0;
                    int failCount = 0;
                    while (rs.next()) {
                        switch (rs.getString(1)) {
                            case "PASSED" -> passCount = rs.getInt(2);
                            case "FAILED" -> failCount = rs.getInt(2);
                            default -> { }
                        }
                    }
                    assertEquals(4, passCount);
                    assertEquals(6, failCount); // 3 WA + 2 per-test TLE + 1 OOM
                }
                try (ResultSet rs = st.executeQuery(
                        "SELECT COUNT(*) FROM coding_test_case_results WHERE outcome = 'TIME_LIMIT_EXCEEDED'")) {
                    assertTrue(rs.next());
                    assertEquals(2, rs.getInt(1), "Both TLE submissions must record TIME_LIMIT_EXCEEDED test case outcome");
                }
            }
        }
    }

    private static String readMigration(String filename) throws Exception {
        for (String sub : new String[]{"common", "postgresql", ""}) {
            Path direct = (sub.isEmpty()
                    ? Path.of("..", "backend", "src", "main", "resources", "db", "migration", filename)
                    : Path.of("..", "backend", "src", "main", "resources", "db", "migration", sub, filename)).normalize();
            if (Files.exists(direct)) {
                return Files.readString(direct);
            }
            Path rootRel = (sub.isEmpty()
                    ? Path.of("backend", "src", "main", "resources", "db", "migration", filename)
                    : Path.of("backend", "src", "main", "resources", "db", "migration", sub, filename)).normalize();
            if (Files.exists(rootRel)) {
                return Files.readString(rootRel);
            }
        }
        throw new java.io.IOException("Migration file not found: " + filename);
    }

    private static void insertProblem(Connection admin, UUID id, UUID authorId, int passPct, int timeLimitMs) throws Exception {
        try (PreparedStatement ps = admin.prepareStatement(
                "INSERT INTO coding_problems (id, chapter_id, title, prompt_markdown, starter_code, passing_score_percent, time_limit_ms, memory_limit_mb, created_by_user_id, created_at, updated_at) VALUES (?, NULL, 'Burst', 'Prompt', 'public class Main {}', ?, ?, 256, ?, NOW(), NOW())")) {
            ps.setObject(1, id);
            ps.setInt(2, passPct);
            ps.setInt(3, timeLimitMs);
            ps.setObject(4, authorId);
            ps.executeUpdate();
        }
    }

    private static void insertTestCase(Connection admin, UUID probId, int order, boolean pub, String expected, int weight) throws Exception {
        try (PreparedStatement ps = admin.prepareStatement(
                "INSERT INTO coding_test_cases (id, problem_id, case_order, is_public, input_data, expected_output, weight, created_at) VALUES (?, ?, ?, ?, '', ?, ?, NOW())")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, probId);
            ps.setInt(3, order);
            ps.setBoolean(4, pub);
            ps.setString(5, expected);
            ps.setInt(6, weight);
            ps.executeUpdate();
        }
    }

    private static void insertJob(Connection admin, UUID probId, UUID ignoredStudentId, String source, int offsetSec) throws Exception {
        UUID studentId = UUID.randomUUID();
        try (PreparedStatement psUser = admin.prepareStatement(
                "INSERT INTO users (id, name, email, password_hash, role, status, must_change_password, created_at, updated_at) VALUES (?, 'Student', ?, 'hash', 'STUDENT', 'ACTIVE', FALSE, NOW(), NOW())")) {
            psUser.setObject(1, studentId);
            psUser.setString(2, "burst-" + offsetSec + "-" + studentId + "@example.edu");
            psUser.executeUpdate();
        }
        UUID subId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Instant ts = Instant.now().minusSeconds(60 - offsetSec);
        try (PreparedStatement ps = admin.prepareStatement(
                "INSERT INTO coding_submissions (id, problem_id, student_user_id, file_name, source_code, status, submitted_at) VALUES (?, ?, ?, 'Main.java', ?, 'QUEUED', ?)")) {
            ps.setObject(1, subId);
            ps.setObject(2, probId);
            ps.setObject(3, studentId);
            ps.setString(4, source);
            ps.setObject(5, java.sql.Timestamp.from(ts));
            ps.executeUpdate();
        }
        try (PreparedStatement ps = admin.prepareStatement(
                "INSERT INTO execution_jobs (id, submission_id, status, attempt_count, max_attempts, fencing_token, cancel_requested, created_at, updated_at) VALUES (?, ?, 'PENDING', 0, 2, 0, FALSE, ?, ?)")) {
            ps.setObject(1, jobId);
            ps.setObject(2, subId);
            ps.setObject(3, java.sql.Timestamp.from(ts));
            ps.setObject(4, java.sql.Timestamp.from(ts));
            ps.executeUpdate();
        }
    }

    private static final class TrackingDockerGateway implements DockerGateway {
        private final DockerGateway delegate;
        private final Set<String> liveContainers = ConcurrentHashMap.newKeySet();
        private final AtomicInteger maxConcurrent = new AtomicInteger(0);

        private TrackingDockerGateway(DockerGateway delegate) {
            this.delegate = delegate;
        }

        int maxConcurrentContainers() {
            return maxConcurrent.get();
        }

        @Override public void ping() { delegate.ping(); }
        @Override public Version version() { return delegate.version(); }
        @Override public Info info() { return delegate.info(); }
        @Override public InspectImageResponse inspectImage(String imageRef) { return delegate.inspectImage(imageRef); }

        @Override
        public String createContainer(String imageRef, Consumer<CreateContainerCmd> customizer) {
            String cid = delegate.createContainer(imageRef, customizer);
            liveContainers.add(cid);
            maxConcurrent.accumulateAndGet(liveContainers.size(), Math::max);
            return cid;
        }

        @Override public void startContainer(String containerId) { delegate.startContainer(containerId); }
        @Override public InspectContainerResponse inspectContainer(String containerId) { return delegate.inspectContainer(containerId); }
        @Override public String createExec(String containerId, String user, List<String> cmd, boolean attachStdin) {
            return delegate.createExec(containerId, user, cmd, attachStdin);
        }
        @Override public String createExec(String containerId, String user, String workingDir, List<String> cmd, boolean attachStdin) {
            return delegate.createExec(containerId, user, workingDir, cmd, attachStdin);
        }
        @Override public <C extends ResultCallback<Frame>> C startExec(String execId, InputStream stdin, C callback) {
            return delegate.startExec(execId, stdin, callback);
        }
        @Override public InspectExecResponse inspectExec(String execId) { return delegate.inspectExec(execId); }
        @Override public void stopContainer(String containerId, int timeoutSeconds) { delegate.stopContainer(containerId, timeoutSeconds); }
        @Override public void killContainer(String containerId) { delegate.killContainer(containerId); }

        @Override
        public void removeContainer(String containerId, boolean force, boolean removeVolumes) {
            try {
                delegate.removeContainer(containerId, force, removeVolumes);
            } finally {
                liveContainers.remove(containerId);
            }
        }

        @Override public List<Container> listSandboxContainers() { return delegate.listSandboxContainers(); }
        @Override public WorkerExecBulkhead execBulkhead() { return delegate.execBulkhead(); }
        @Override public Duration executionConnectTimeout() { return delegate.executionConnectTimeout(); }
        @Override public Duration executionResponseTimeout() { return delegate.executionResponseTimeout(); }
        @Override public Duration cleanupConnectTimeout() { return delegate.cleanupConnectTimeout(); }
        @Override public Duration cleanupResponseTimeout() { return delegate.cleanupResponseTimeout(); }
        @Override public DeadlineAwareDockerHttpClient.CallScope enterExecutionCallScope(DeadlineAwareDockerHttpClient.CallSpec spec) {
            return delegate.enterExecutionCallScope(spec);
        }
        @Override public DeadlineAwareDockerHttpClient.CallScope enterCleanupCallScope(DeadlineAwareDockerHttpClient.CallSpec spec) {
            return delegate.enterCleanupCallScope(spec);
        }
        @Override public void close() { delegate.close(); }
    }
}
