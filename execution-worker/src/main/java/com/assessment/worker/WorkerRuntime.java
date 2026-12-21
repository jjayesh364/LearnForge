package com.assessment.worker;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.config.SeccompProfileLoader;
import com.assessment.worker.config.SeccompProfileLoader.VerifiedSeccompProfile;
import com.assessment.worker.config.WorkerDatabaseConfig;
import com.assessment.worker.config.WorkerRuntimeConfig;
import com.assessment.worker.db.ExecutionJobRepository;
import com.assessment.worker.db.JdbcExecutionJobRepository;
import com.assessment.worker.db.JdbcLeaseLookupPort;
import com.assessment.worker.db.WorkerDataSourceFactory;
import com.assessment.worker.docker.DockerClientFactory;
import com.assessment.worker.docker.DockerClientFactory.WorkerTransportBundle;
import com.assessment.worker.docker.DockerGateway;
import com.assessment.worker.docker.DockerHealthChecker;
import com.assessment.worker.docker.DockerHealthReport;
import com.assessment.worker.docker.DockerJavaGateway;
import com.assessment.worker.docker.HardenedSandboxConfigFactory;
import com.assessment.worker.docker.OrphanContainerReaper;
import com.assessment.worker.docker.SandboxContainerLifecycle;
import com.assessment.worker.docker.WorkerExecBulkhead;
import com.assessment.worker.execution.DockerExecExecutor;
import com.assessment.worker.execution.ExecutionJobProcessor;
import com.assessment.worker.execution.ExecutionJobProcessor.ProcessOutcome;
import com.assessment.worker.execution.SandboxCompilationService;
import com.assessment.worker.execution.SandboxExecutionService;
import com.assessment.worker.execution.SandboxJobOrchestrator;
import com.assessment.worker.execution.SandboxWorkspaceService;
import com.assessment.worker.grading.SandboxGradingService;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Managed runtime for the Phase 2 Stage 5.5 execution worker:
 * <ul>
 *   <li>Validates Docker health (fail-closed seccomp/AppArmor/digest) and {@code assessment_worker} PG role at startup.</li>
 *   <li>Reaps orphan containers at startup, periodically, and on shutdown.</li>
 *   <li>Runs exactly {@code concurrency} (1..3, default 2) bounded poll loops with exponential backoff and bulkhead gating.</li>
 *   <li>Runs periodic stale-lease sweeping ({@code LIMIT <= 50}).</li>
 * </ul>
 */
public final class WorkerRuntime implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(WorkerRuntime.class);
    private static final Duration SHUTDOWN_IN_FLIGHT_WAIT = Duration.ofSeconds(50);

    private final WorkerRuntimeConfig runtimeConfig;
    private final ExecutionJobRepository repository;
    private final ExecutionJobProcessor processor;
    private final OrphanContainerReaper orphanReaper;
    private final WorkerExecBulkhead execBulkhead;
    private final ScheduledExecutorService maintenanceScheduler;
    private final ScheduledExecutorService heartbeatScheduler;
    private final List<AutoCloseable> managedCloseables;

    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final List<Thread> workerThreads = new ArrayList<>();

    WorkerRuntime(
            WorkerRuntimeConfig runtimeConfig,
            ExecutionJobRepository repository,
            SandboxGradingService gradingService,
            OrphanContainerReaper orphanReaper,
            WorkerExecBulkhead execBulkhead,
            List<AutoCloseable> managedCloseables
    ) {
        this.runtimeConfig = Objects.requireNonNull(runtimeConfig, "runtimeConfig must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        Objects.requireNonNull(gradingService, "gradingService must not be null");
        this.orphanReaper = orphanReaper;
        this.execBulkhead = execBulkhead;
        this.managedCloseables = managedCloseables == null ? List.of() : List.copyOf(managedCloseables);
        this.maintenanceScheduler = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "worker-maintenance");
            t.setDaemon(true);
            return t;
        });
        this.heartbeatScheduler = Executors.newScheduledThreadPool(Math.max(2, runtimeConfig.concurrency()), r -> {
            Thread t = new Thread(r, "worker-heartbeat");
            t.setDaemon(true);
            return t;
        });
        this.processor = new ExecutionJobProcessor(repository, gradingService, runtimeConfig, heartbeatScheduler);
    }

    /**
     * Builds and fail-closed verifies a live {@link WorkerRuntime} from environment variables.
     */
    public static WorkerRuntime createFromEnvironment(Map<String, String> env) {
        Objects.requireNonNull(env, "env must not be null");
        WorkerRuntimeConfig runtimeConfig = WorkerRuntimeConfig.fromEnvironment(env);
        Map<String, String> dockerEnv = new HashMap<>(env);
        dockerEnv.put("WORKER_INSTANCE_ID", runtimeConfig.workerInstanceId());

        DockerConnectionConfig dockerConfig = DockerConnectionConfig.fromEnvironment(
                dockerEnv,
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
        AppArmorMode appArmorMode = AppArmorMode.fromEnvironment(env);
        VerifiedSeccompProfile seccompProfile = SeccompProfileLoader.loadFromEnvironment(env);
        WorkerDatabaseConfig dbConfig = WorkerDatabaseConfig.fromEnvironment(env, runtimeConfig.concurrency());

        WorkerTransportBundle transportBundle = DockerClientFactory.createTransportBundle(dockerConfig);
        HikariDataSource dataSource = null;
        try {
            DockerGateway dockerGateway = new DockerJavaGateway(transportBundle);
            DockerHealthChecker healthChecker = new DockerHealthChecker(dockerGateway, dockerConfig, appArmorMode);
            DockerHealthReport healthReport = healthChecker.verifyStartupHealth();
            log.info("Docker startup health verified: api={}, os={}, arch={}, appArmorMode={}",
                    healthReport.apiVersion(), healthReport.osType(), healthReport.architecture(), appArmorMode);

            dataSource = WorkerDataSourceFactory.create(dbConfig);
            return createWithDependencies(runtimeConfig, dockerConfig, appArmorMode, seccompProfile, dbConfig,
                    dataSource, dockerGateway, transportBundle, true);
        } catch (RuntimeException ex) {
            if (dataSource != null) {
                try {
                    dataSource.close();
                } catch (RuntimeException ignored) {
                    // Preserve original startup exception
                }
            }
            try {
                transportBundle.close();
            } catch (RuntimeException ignored) {
                // Preserve original startup exception
            }
            throw ex;
        }
    }

    /**
     * Builds a live {@link WorkerRuntime} from pre-constructed Docker/DB dependencies (e.g., integration tests).
     */
    public static WorkerRuntime createWithDependencies(
            WorkerRuntimeConfig runtimeConfig,
            DockerConnectionConfig dockerConfig,
            AppArmorMode appArmorMode,
            VerifiedSeccompProfile seccompProfile,
            WorkerDatabaseConfig dbConfig,
            DataSource dataSource,
            DockerGateway dockerGateway,
            AutoCloseable transportCloseable,
            boolean ownsDataSource
    ) {
        SandboxLimitsConfig limitsConfig = SandboxLimitsConfig.standardM2Defaults();
        HardenedSandboxConfigFactory configFactory = new HardenedSandboxConfigFactory(
                dockerConfig, limitsConfig, appArmorMode, seccompProfile);
        SandboxContainerLifecycle containerLifecycle = new SandboxContainerLifecycle(
                dockerGateway, dockerConfig, limitsConfig, appArmorMode, configFactory);
        DockerExecExecutor execExecutor = new DockerExecExecutor(dockerGateway);
        SandboxWorkspaceService workspaceService = new SandboxWorkspaceService(execExecutor);
        SandboxCompilationService compilationService = new SandboxCompilationService(execExecutor);
        SandboxExecutionService executionService = new SandboxExecutionService(execExecutor, dockerGateway, containerLifecycle);
        SandboxJobOrchestrator orchestrator = new SandboxJobOrchestrator(
                containerLifecycle, workspaceService, compilationService, executionService);
        SandboxGradingService gradingService = new SandboxGradingService(orchestrator);

        JdbcLeaseLookupPort leaseLookupPort = new JdbcLeaseLookupPort(dataSource, dbConfig.queryTimeoutSeconds());
        JdbcExecutionJobRepository repository = new JdbcExecutionJobRepository(dataSource, dbConfig);
        OrphanContainerReaper reaper = new OrphanContainerReaper(
                dockerGateway, containerLifecycle, dockerConfig, leaseLookupPort);

        List<AutoCloseable> closeables = new ArrayList<>();
        closeables.add(reaper);
        closeables.add(containerLifecycle);
        if (transportCloseable != null) {
            closeables.add(transportCloseable);
        }
        if (ownsDataSource && dataSource instanceof AutoCloseable dsCloseable) {
            closeables.add(dsCloseable);
        }

        return new WorkerRuntime(
                runtimeConfig,
                repository,
                gradingService,
                reaper,
                dockerGateway.execBulkhead(),
                closeables
        );
    }

    /**
     * Runs startup orphan cleanup synchronously, starts periodic stale-lease sweeping and orphan reaping,
     * and launches exactly {@code concurrency} bounded worker poll threads.
     */
    public void start() {
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("WorkerRuntime already started");
        }
        if (closed.get()) {
            throw new IllegalStateException("WorkerRuntime is closed");
        }

        if (orphanReaper != null) {
            orphanReaper.reapAtStartup(Instant.now());
        }

        running.set(true);
        long sweepMs = Math.max(50L, runtimeConfig.sweeperInterval().toMillis());
        maintenanceScheduler.scheduleWithFixedDelay(this::runSweeperTickSafely, sweepMs, sweepMs, TimeUnit.MILLISECONDS);

        if (orphanReaper != null) {
            long reapMs = Math.max(50L, runtimeConfig.orphanReapInterval().toMillis());
            maintenanceScheduler.scheduleWithFixedDelay(this::runOrphanReapTickSafely, reapMs, reapMs, TimeUnit.MILLISECONDS);
        }

        synchronized (workerThreads) {
            for (int i = 0; i < runtimeConfig.concurrency(); i++) {
                final int slot = i + 1;
                Thread workerThread = new Thread(
                        () -> runWorkerLoop(slot),
                        "exec-worker-" + slot
                );
                workerThreads.add(workerThread);
                workerThread.start();
            }
        }
        log.info("WorkerRuntime started (workerInstanceId={}, concurrency={})",
                runtimeConfig.workerInstanceId(), runtimeConfig.concurrency());
    }

    /**
     * Blocks until all worker threads terminate (typically triggered via {@link #close()}).
     */
    public void awaitTermination() throws InterruptedException {
        List<Thread> snapshot;
        synchronized (workerThreads) {
            snapshot = new ArrayList<>(workerThreads);
        }
        for (Thread t : snapshot) {
            t.join();
        }
    }

    public WorkerRuntimeConfig runtimeConfig() {
        return runtimeConfig;
    }

    public boolean isRunning() {
        return running.get();
    }

    private void runWorkerLoop(int slot) {
        long minBackoffMs = runtimeConfig.pollInterval().toMillis();
        long maxBackoffMs = runtimeConfig.maxPollBackoff().toMillis();
        long currentBackoffMs = minBackoffMs;

        while (running.get() && !Thread.currentThread().isInterrupted()) {
            if (execBulkhead != null && !execBulkhead.isAcceptingNewJobs()) {
                log.warn("Worker slot {} pausing claims because exec bulkhead is unhealthy ({})",
                        slot, execBulkhead.healthSnapshot().status());
                if (!sleepWhileRunning(maxBackoffMs)) {
                    break;
                }
                continue;
            }

            ProcessOutcome outcome;
            try {
                outcome = processor.processOneJob();
            } catch (RuntimeException ex) {
                log.error("Worker slot {} encountered unexpected error during poll/execution: {}", slot, ex.getMessage(), ex);
                currentBackoffMs = nextBackoff(currentBackoffMs, maxBackoffMs);
                if (!sleepWhileRunning(currentBackoffMs)) {
                    break;
                }
                continue;
            }

            if (outcome == ProcessOutcome.IDLE) {
                if (!sleepWhileRunning(currentBackoffMs)) {
                    break;
                }
                currentBackoffMs = nextBackoff(currentBackoffMs, maxBackoffMs);
            } else if (outcome == ProcessOutcome.CLAIM_OUTCOME_UNKNOWN
                    || outcome == ProcessOutcome.PUBLISH_OUTCOME_UNKNOWN
                    || outcome == ProcessOutcome.CANCEL_OUTCOME_UNKNOWN) {
                currentBackoffMs = minBackoffMs;
                if (!sleepWhileRunning(minBackoffMs)) {
                    break;
                }
            } else {
                currentBackoffMs = minBackoffMs;
            }
        }
    }

    private void runSweeperTickSafely() {
        if (!running.get()) {
            return;
        }
        try {
            repository.sweepStaleLeases(runtimeConfig.sweepBatchSize(), runtimeConfig.maxSweepBatchesPerTick());
        } catch (RuntimeException ex) {
            log.warn("Stale-lease sweeper tick failed: {}", ex.getMessage());
        }
    }

    private void runOrphanReapTickSafely() {
        if (!running.get() || orphanReaper == null) {
            return;
        }
        try {
            orphanReaper.reapPeriodic(Instant.now());
        } catch (RuntimeException ex) {
            log.warn("Periodic orphan container reap tick failed: {}", ex.getMessage());
        }
    }

    static long nextBackoff(long currentMs, long maxMs) {
        if (currentMs >= maxMs) {
            return maxMs;
        }
        long doubled = currentMs > Long.MAX_VALUE / 2 ? maxMs : currentMs * 2L;
        return Math.min(maxMs, doubled);
    }

    private boolean sleepWhileRunning(long millis) {
        if (!running.get() || millis <= 0L) {
            return running.get();
        }
        try {
            Thread.sleep(millis);
            return running.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        running.set(false);

        long deadlineNanos = System.nanoTime() + SHUTDOWN_IN_FLIGHT_WAIT.toNanos();
        List<Thread> snapshot;
        synchronized (workerThreads) {
            snapshot = new ArrayList<>(workerThreads);
        }
        for (Thread t : snapshot) {
            long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
            if (remainingMs > 0L) {
                try {
                    t.join(remainingMs);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
            if (t.isAlive()) {
                log.warn("Worker thread {} did not terminate cleanly within shutdown window; interrupting.", t.getName());
                t.interrupt();
            }
        }

        maintenanceScheduler.shutdownNow();
        heartbeatScheduler.shutdownNow();

        if (orphanReaper != null) {
            try {
                orphanReaper.reapOnShutdown();
            } catch (RuntimeException ex) {
                log.warn("Shutdown orphan container reap failed: {}", ex.getMessage());
            }
        }

        for (AutoCloseable closeable : managedCloseables) {
            try {
                closeable.close();
            } catch (Exception ex) {
                log.warn("Error closing managed worker resource {}: {}",
                        closeable.getClass().getSimpleName(), ex.getMessage());
            }
        }
        log.info("WorkerRuntime stopped cleanly (workerInstanceId={})", runtimeConfig.workerInstanceId());
    }
}
