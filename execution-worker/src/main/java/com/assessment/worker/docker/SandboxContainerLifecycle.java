package com.assessment.worker.docker;

import com.assessment.worker.config.AppArmorMode;
import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.config.SandboxLimitsConfig;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallScope;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallSpec;
import com.assessment.worker.docker.DockerLifecycleException.CreateRecoveryStatus;
import com.assessment.worker.docker.DockerLifecycleException.Reason;
import com.assessment.worker.docker.WorkerExecBulkhead.PermitLease;
import com.assessment.worker.execution.JobDeadline;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.exception.ConflictException;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.exception.NotModifiedException;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.ContainerConfig;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Mount;
import com.github.dockerjava.api.model.MountType;
import com.github.dockerjava.api.model.Ulimit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Manages bounded create -> start -> inspect -> stop/kill -> remove lifecycle for isolated sandbox containers,
 * verifying all security-critical Docker settings via {@code docker inspect}, recovering timed-out creates safely,
 * and propagating cleanup errors without swallowing failures.
 */
public class SandboxContainerLifecycle implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SandboxContainerLifecycle.class);
    private static final Set<String> BASE_IMAGE_ALLOWED_ENV_KEYS =
            Set.of("LANG", "LC_ALL", "PATH", "JAVA_HOME", "LANGUAGE", "JAVA_VERSION");

    private final DockerGateway dockerGateway;
    private final DockerConnectionConfig connectionConfig;
    private final SandboxLimitsConfig limitsConfig;
    private final AppArmorMode appArmorMode;
    private final HardenedSandboxConfigFactory configFactory;
    private final Set<String> ownedActiveContainerIds = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, CompletableFuture<Void>> inFlightDestroys = new ConcurrentHashMap<>();
    private final ExecutorService callExecutor;
    private final boolean ownsExecutor;

    public SandboxContainerLifecycle(
            DockerGateway dockerGateway,
            DockerConnectionConfig connectionConfig,
            SandboxLimitsConfig limitsConfig,
            AppArmorMode appArmorMode,
            HardenedSandboxConfigFactory configFactory
    ) {
        this(
                dockerGateway,
                connectionConfig,
                limitsConfig,
                appArmorMode,
                configFactory,
                Executors.newVirtualThreadPerTaskExecutor(),
                true
        );
    }

    SandboxContainerLifecycle(
            DockerGateway dockerGateway,
            DockerConnectionConfig connectionConfig,
            SandboxLimitsConfig limitsConfig,
            AppArmorMode appArmorMode,
            HardenedSandboxConfigFactory configFactory,
            ExecutorService callExecutor,
            boolean ownsExecutor
    ) {
        this.dockerGateway = Objects.requireNonNull(dockerGateway, "dockerGateway must not be null");
        this.connectionConfig = Objects.requireNonNull(connectionConfig, "connectionConfig must not be null");
        this.limitsConfig = Objects.requireNonNull(limitsConfig, "limitsConfig must not be null");
        this.appArmorMode = Objects.requireNonNull(appArmorMode, "appArmorMode must not be null");
        this.configFactory = Objects.requireNonNull(configFactory, "configFactory must not be null");
        this.callExecutor = Objects.requireNonNull(callExecutor, "callExecutor must not be null");
        this.ownsExecutor = ownsExecutor;
    }

    public String create(UUID jobId, Long fencingToken) {
        return create(jobId, fencingToken, null);
    }

    public String create(UUID jobId, Long fencingToken, JobDeadline deadline) {
        Objects.requireNonNull(jobId, "jobId must not be null");
        Duration timeout = requireExecutionStepBudget(
                deadline,
                connectionConfig.responseTimeout(),
                "creating sandbox container for job " + jobId
        );

        InFlightHttpCallHandle createHandle = new InFlightHttpCallHandle();
        PermitAdmission admission = acquireExecutionPermit("createContainer", createHandle);
        if (!admission.admitted()) {
            throw new DockerLifecycleException(
                    Reason.CREATE_FAILED,
                    "Rejected create sandbox container for job " + jobId + ": execution bulkhead saturated or worker unhealthy",
                    CreateRecoveryStatus.NONE_NEEDED,
                    null
            );
        }

        AtomicBoolean timedOut = new AtomicBoolean(false);
        AtomicReference<String> asyncCreatedId = new AtomicReference<>();
        AtomicReference<Throwable> asyncCreateFailure = new AtomicReference<>();
        CountDownLatch createCallFinished = new CountDownLatch(1);
        CompletableFuture<String> createFuture = new CompletableFuture<>();
        ConcurrentHashMap<String, CompletableFuture<Void>> createReclaimFutures = new ConcurrentHashMap<>();

        Future<?> createTask = callExecutor.submit(() -> {
            String createdId = null;
            Throwable createFailure = null;
            String lateCreatedIdToReclaim = null;
            try (PermitLease lease = admission.lease();
                 CallScope ignored = enterExecutionCallScope(timeout, createHandle)) {
                String id = dockerGateway.createContainer(
                        connectionConfig.pinnedImage(),
                        cmd -> configFactory.configure(cmd, jobId, fencingToken)
                );
                createdId = id;
                if (id != null && !id.isBlank()) {
                    asyncCreatedId.set(id);
                    if (timedOut.get()) {
                        lateCreatedIdToReclaim = id;
                    }
                }
            } catch (Throwable ex) {
                createFailure = ex;
                asyncCreateFailure.set(ex);
            }

            // Complete future and count down AFTER PermitLease and execution CallScope have been released.
            if (createFailure != null) {
                createFuture.completeExceptionally(createFailure);
            } else {
                createFuture.complete(createdId);
            }
            createCallFinished.countDown();

            if (lateCreatedIdToReclaim != null) {
                try {
                    reclaimTimedOutContainer(lateCreatedIdToReclaim, deadline, createReclaimFutures);
                } catch (RuntimeException cleanupEx) {
                    log.error("Failed late create-timeout cleanup for container {}: {}",
                            shortId(lateCreatedIdToReclaim), cleanupEx.getMessage());
                }
            }
        });

        String containerId;
        try {
            containerId = createFuture.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            timedOut.set(true);
            createHandle.abort();
            createTask.cancel(true);
            throw recoverTimedOutCreate(
                    jobId, fencingToken, deadline, timeout, ex,
                    createCallFinished, asyncCreatedId, createReclaimFutures
            );
        } catch (InterruptedException ex) {
            timedOut.set(true);
            createHandle.abort();
            createTask.cancel(true);
            Thread.currentThread().interrupt();
            CreateRecoveryStatus recovery = (createCallFinished.getCount() == 0
                    && asyncCreatedId.get() == null
                    && asyncCreateFailure.get() != null)
                    ? CreateRecoveryStatus.NONE_NEEDED
                    : CreateRecoveryStatus.PENDING_OR_UNKNOWN;
            throw new DockerLifecycleException(
                    Reason.CREATE_FAILED,
                    "Interrupted during create sandbox container for job " + jobId,
                    recovery,
                    ex
            );
        } catch (ExecutionException ex) {
            createHandle.abort();
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            if (cause instanceof DockerLifecycleException dle) {
                throw dle;
            }
            throw new DockerLifecycleException(
                    Reason.CREATE_FAILED,
                    "Failed to create sandbox container for job " + jobId + ": " + cause.getMessage(),
                    CreateRecoveryStatus.NONE_NEEDED,
                    cause
            );
        }

        if (containerId == null || containerId.isBlank()) {
            throw new DockerLifecycleException(Reason.CREATE_FAILED, "Docker returned empty container ID");
        }
        ownedActiveContainerIds.add(containerId);
        return containerId;
    }

    private DockerLifecycleException recoverTimedOutCreate(
            UUID jobId,
            Long fencingToken,
            JobDeadline deadline,
            Duration timeout,
            TimeoutException timeoutCause,
            CountDownLatch createCallFinished,
            AtomicReference<String> asyncCreatedId,
            ConcurrentHashMap<String, CompletableFuture<Void>> createReclaimFutures
    ) {
        List<Throwable> suppressed = new java.util.ArrayList<>();
        Set<String> cleanedIds = new java.util.HashSet<>();
        boolean cleanupFailure = false;
        boolean uncertainOwnership = false;

        // Briefly allow an interrupted or just-completed create call to publish its state inside remaining budget.
        long settleMs = deadline == null
                ? 25L
                : Math.min(25L, Math.max(0L, deadline.remainingAbsoluteBudget().toMillis()));
        if (settleMs > 0L) {
            try {
                createCallFinished.await(settleMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                uncertainOwnership = true;
            }
        }

        String preScanLateId = asyncCreatedId.get();
        if (preScanLateId != null && !preScanLateId.isBlank() && cleanedIds.add(preScanLateId)) {
            try {
                reclaimTimedOutContainer(preScanLateId, deadline, createReclaimFutures);
            } catch (RuntimeException destroyEx) {
                suppressed.add(destroyEx);
                cleanupFailure = true;
            }
        }

        Duration scanTimeout = deadline != null
                ? deadline.capToAbsoluteBudget(connectionConfig.cleanupTimeout())
                : connectionConfig.cleanupTimeout();
        if (scanTimeout.isZero()) {
            uncertainOwnership = true;
        } else {
            try {
                List<Container> candidates = executeCleanupBounded(
                        Reason.CLEANUP_FAILED,
                        scanTimeout,
                        "scan owned containers after create timeout for job " + jobId,
                        dockerGateway::listSandboxContainers
                );
                if (candidates != null) {
                    for (Container c : candidates) {
                        if (matchesCurrentWorkerOwnedJob(c, jobId, fencingToken)) {
                            String cid = c.getId();
                            if (cleanedIds.add(cid)) {
                                log.warn("Recovering sandbox container {} created before create() timeout for job {}",
                                        shortId(cid), jobId);
                                try {
                                    reclaimTimedOutContainer(cid, deadline, createReclaimFutures);
                                } catch (RuntimeException destroyEx) {
                                    suppressed.add(destroyEx);
                                    cleanupFailure = true;
                                }
                            }
                        } else if (hasUncertainOwnershipForJob(c, jobId, fencingToken)) {
                            log.warn("Detected sandbox container {} with uncertain ownership during create() timeout for job {}",
                                    c != null && c.getId() != null ? shortId(c.getId()) : "<unknown>", jobId);
                            uncertainOwnership = true;
                        }
                    }
                }
            } catch (RuntimeException recoveryEx) {
                suppressed.add(recoveryEx);
                cleanupFailure = true;
                log.error("Create-timeout orphan recovery failed for job {}: {}", jobId, recoveryEx.getMessage());
            }
        }

        String postScanLateId = asyncCreatedId.get();
        if (postScanLateId != null && !postScanLateId.isBlank() && cleanedIds.add(postScanLateId)) {
            try {
                reclaimTimedOutContainer(postScanLateId, deadline, createReclaimFutures);
            } catch (RuntimeException destroyEx) {
                suppressed.add(destroyEx);
                cleanupFailure = true;
            }
        }

        CreateRecoveryStatus recoveryStatus;
        if (cleanupFailure) {
            recoveryStatus = CreateRecoveryStatus.FAILED;
        } else if (uncertainOwnership) {
            recoveryStatus = CreateRecoveryStatus.PENDING_OR_UNKNOWN;
        } else if (!cleanedIds.isEmpty()
                && (createCallFinished.getCount() == 0 || asyncCreatedId.get() != null)) {
            recoveryStatus = CreateRecoveryStatus.CONFIRMED_CLEANED;
        } else {
            // create() timed out in flight with no confirmed container to clean up -> never claim NOT_NEEDED.
            recoveryStatus = CreateRecoveryStatus.PENDING_OR_UNKNOWN;
        }

        DockerLifecycleException timeoutException = new DockerLifecycleException(
                Reason.LIFECYCLE_TIMEOUT,
                "Timed out after " + timeout.toMillis()
                        + " ms during create sandbox container for job " + jobId
                        + " (recovery=" + recoveryStatus + ")",
                recoveryStatus,
                timeoutCause
        );
        for (Throwable s : suppressed) {
            timeoutException.addSuppressed(s);
        }
        return timeoutException;
    }

    private void reclaimTimedOutContainer(
            String containerId,
            JobDeadline deadline,
            ConcurrentHashMap<String, CompletableFuture<Void>> createReclaimFutures
    ) {
        CompletableFuture<Void> created = new CompletableFuture<>();
        CompletableFuture<Void> existing = createReclaimFutures.putIfAbsent(containerId, created);
        if (existing != null) {
            awaitInFlightDestroy(containerId, existing, deadline);
            return;
        }
        try {
            ownedActiveContainerIds.add(containerId);
            destroyImmediately(containerId, deadline);
            created.complete(null);
        } catch (RuntimeException ex) {
            created.completeExceptionally(ex);
            throw ex;
        } catch (Error err) {
            created.completeExceptionally(err);
            throw err;
        }
    }

    private boolean matchesCurrentWorkerOwnedJob(Container container, UUID jobId, Long fencingToken) {
        if (container == null || container.getId() == null || container.getId().isBlank() || container.getLabels() == null) {
            return false;
        }
        Map<String, String> labels = container.getLabels();
        boolean sandbox = DockerGateway.SANDBOX_LABEL_VALUE.equals(labels.get(DockerGateway.SANDBOX_LABEL_KEY));
        boolean sameWorker = connectionConfig.workerInstanceId().equals(labels.get(DockerGateway.WORKER_INSTANCE_LABEL_KEY));
        boolean sameJob = jobId.toString().equals(labels.get(DockerGateway.JOB_ID_LABEL_KEY));
        boolean sameToken = fencingToken == null
                || String.valueOf(fencingToken).equals(labels.get(DockerGateway.FENCING_TOKEN_LABEL_KEY));
        return sandbox && sameWorker && sameJob && sameToken;
    }

    private boolean hasUncertainOwnershipForJob(Container container, UUID jobId, Long fencingToken) {
        if (container == null || container.getId() == null || container.getId().isBlank()) {
            return false;
        }
        Map<String, String> labels = container.getLabels();
        if (labels == null || labels.isEmpty()) {
            return true;
        }
        String sandboxLabel = labels.get(DockerGateway.SANDBOX_LABEL_KEY);
        if (sandboxLabel == null || sandboxLabel.isBlank()) {
            return true;
        }
        if (!DockerGateway.SANDBOX_LABEL_VALUE.equals(sandboxLabel)) {
            return false;
        }
        String labelWorker = labels.get(DockerGateway.WORKER_INSTANCE_LABEL_KEY);
        if (labelWorker != null && !labelWorker.isBlank()
                && !connectionConfig.workerInstanceId().equals(labelWorker)) {
            return false;
        }
        String labelJob = labels.get(DockerGateway.JOB_ID_LABEL_KEY);
        if (labelJob != null && !labelJob.isBlank() && !jobId.toString().equals(labelJob)) {
            return false;
        }
        String labelToken = labels.get(DockerGateway.FENCING_TOKEN_LABEL_KEY);
        if (fencingToken != null && labelToken != null && !labelToken.isBlank()
                && !String.valueOf(fencingToken).equals(labelToken)) {
            return false;
        }
        return !matchesCurrentWorkerOwnedJob(container, jobId, fencingToken);
    }

    public void start(String containerId) {
        start(containerId, null);
    }

    public void start(String containerId, JobDeadline deadline) {
        requireContainerId(containerId);
        Duration timeout = requireExecutionStepBudget(
                deadline,
                connectionConfig.responseTimeout(),
                "starting sandbox container " + shortId(containerId)
        );
        executeExecutionBounded(
                Reason.START_FAILED,
                timeout,
                "startContainer",
                "start sandbox container " + shortId(containerId),
                () -> {
                    dockerGateway.startContainer(containerId);
                    return null;
                }
        );
    }

    public InspectContainerResponse inspect(String containerId) {
        return inspect(containerId, null);
    }

    public InspectContainerResponse inspect(String containerId, JobDeadline deadline) {
        requireContainerId(containerId);
        Duration timeout = requireExecutionStepBudget(
                deadline,
                connectionConfig.responseTimeout(),
                "inspecting sandbox container " + shortId(containerId)
        );
        return executeExecutionBounded(
                Reason.INSPECT_MISMATCH,
                timeout,
                "inspectContainer",
                "inspect sandbox container " + shortId(containerId),
                () -> dockerGateway.inspectContainer(containerId)
        );
    }

    /**
     * Inspects all security-critical settings of the container and fails closed
     * (immediately triggering cleanup) on any mismatch.
     */
    public InspectContainerResponse inspectAndVerify(
            String containerId,
            UUID expectedJobId,
            Long expectedFencingToken
    ) {
        return inspectAndVerify(containerId, expectedJobId, expectedFencingToken, null);
    }

    public InspectContainerResponse inspectAndVerify(
            String containerId,
            UUID expectedJobId,
            Long expectedFencingToken,
            JobDeadline deadline
    ) {
        try {
            InspectContainerResponse response = inspect(containerId, deadline);
            verifyInspectedSettings(response, expectedJobId, expectedFencingToken);
            return response;
        } catch (RuntimeException ex) {
            try {
                destroyImmediately(containerId, deadline);
            } catch (RuntimeException cleanupEx) {
                ex.addSuppressed(cleanupEx);
            }
            throw ex;
        }
    }

    public void stop(String containerId, int graceSeconds) {
        stop(containerId, graceSeconds, null);
    }

    public void stop(String containerId, int graceSeconds, JobDeadline deadline) {
        stopWithinDeadline(containerId, graceSeconds, deadline, null);
    }

    private void stopWithinDeadline(
            String containerId,
            int graceSeconds,
            JobDeadline deadline,
            Long sharedDeadlineNanos
    ) {
        requireContainerId(containerId);
        int boundedGrace = Math.max(0, Math.min(graceSeconds, 2));
        Duration timeout = resolveCleanupStepTimeout(
                connectionConfig.cleanupTimeout().plusSeconds(boundedGrace),
                deadline,
                sharedDeadlineNanos
        );
        if (timeout.isZero()) {
            throw new DockerLifecycleException(
                    Reason.LIFECYCLE_TIMEOUT,
                    "Absolute deadline expired before stop of sandbox container " + shortId(containerId)
            );
        }
        executeCleanupBounded(
                Reason.CLEANUP_FAILED,
                timeout,
                "stop sandbox container " + shortId(containerId),
                () -> {
                    try {
                        dockerGateway.stopContainer(containerId, boundedGrace);
                    } catch (NotFoundException | NotModifiedException ignored) {
                        // Already stopped or removed.
                    }
                    return null;
                }
        );
    }

    public void kill(String containerId) {
        kill(containerId, null);
    }

    public void kill(String containerId, JobDeadline deadline) {
        killWithinDeadline(containerId, deadline, null);
    }

    private void killWithinDeadline(
            String containerId,
            JobDeadline deadline,
            Long sharedDeadlineNanos
    ) {
        requireContainerId(containerId);
        Duration timeout = resolveCleanupStepTimeout(
                connectionConfig.cleanupTimeout(),
                deadline,
                sharedDeadlineNanos
        );
        if (timeout.isZero()) {
            scheduleNonBlockingKill(containerId);
            throw new DockerLifecycleException(
                    Reason.LIFECYCLE_TIMEOUT,
                    "Absolute deadline expired before kill of sandbox container " + shortId(containerId)
            );
        }
        executeCleanupBounded(
                Reason.CLEANUP_FAILED,
                timeout,
                "kill sandbox container " + shortId(containerId),
                () -> {
                    try {
                        dockerGateway.killContainer(containerId);
                    } catch (NotFoundException | ConflictException ignored) {
                        // Already stopped or removed.
                    }
                    return null;
                }
        );
    }

    public void remove(String containerId) {
        remove(containerId, null);
    }

    public void remove(String containerId, JobDeadline deadline) {
        removeWithinDeadline(containerId, deadline, null);
    }

    private void removeWithinDeadline(
            String containerId,
            JobDeadline deadline,
            Long sharedDeadlineNanos
    ) {
        requireContainerId(containerId);
        Duration timeout = resolveCleanupStepTimeout(
                connectionConfig.cleanupTimeout(),
                deadline,
                sharedDeadlineNanos
        );
        if (timeout.isZero()) {
            scheduleNonBlockingRemove(containerId);
            throw new DockerLifecycleException(
                    Reason.LIFECYCLE_TIMEOUT,
                    "Absolute deadline expired before remove of sandbox container " + shortId(containerId)
            );
        }
        executeCleanupBounded(
                Reason.CLEANUP_FAILED,
                timeout,
                "remove sandbox container " + shortId(containerId),
                () -> {
                    try {
                        dockerGateway.removeContainer(containerId, true, true);
                    } catch (NotFoundException ignored) {
                        // Already removed.
                    }
                    return null;
                }
        );
        ownedActiveContainerIds.remove(containerId);
    }

    /**
     * Stops (escalating to kill if stop fails) and ALWAYS attempts forceful removal of an ephemeral container
     * inside bounded cleanup timeouts. Never swallows cleanup errors.
     */
    public void destroySafely(String containerId) {
        destroySafely(containerId, false, null);
    }

    public void destroySafely(String containerId, JobDeadline deadline) {
        boolean tightReserve = deadline != null && deadline.remainingAbsoluteBudget().toMillis() <= 2_500L;
        destroySafely(containerId, tightReserve, deadline);
    }

    /**
     * Fast cleanup path for already-timed-out or output-overflowed containers: skips the 1-second SIGTERM
     * stop grace wait and directly kills and force-removes the container within the remaining deadline.
     */
    public void destroyImmediately(String containerId) {
        destroySafely(containerId, true, null);
    }

    public void destroyImmediately(String containerId, JobDeadline deadline) {
        destroySafely(containerId, true, deadline);
    }

    private void destroySafely(String containerId, boolean skipGracefulStop, JobDeadline deadline) {
        if (containerId == null || containerId.isBlank()) {
            return;
        }
        CompletableFuture<Void> created = new CompletableFuture<>();
        CompletableFuture<Void> existing = inFlightDestroys.putIfAbsent(containerId, created);
        if (existing != null) {
            awaitInFlightDestroy(containerId, existing, deadline);
            return;
        }

        try {
            runDestroySequence(containerId, skipGracefulStop, deadline);
            created.complete(null);
        } catch (RuntimeException ex) {
            created.completeExceptionally(ex);
            throw ex;
        } catch (Error err) {
            created.completeExceptionally(err);
            throw err;
        } finally {
            if (!created.isDone()) {
                created.completeExceptionally(
                        new IllegalStateException("Container destroy terminated unexpectedly"));
            }
            inFlightDestroys.remove(containerId, created);
        }
    }

    private void awaitInFlightDestroy(
            String containerId,
            CompletableFuture<Void> inFlight,
            JobDeadline deadline
    ) {
        Duration waitBudget = deadline != null
                ? deadline.capToAbsoluteBudget(connectionConfig.cleanupTimeout().plusSeconds(3))
                : connectionConfig.cleanupTimeout().plusSeconds(3);
        if (waitBudget.isZero()) {
            throw new DockerLifecycleException(
                    Reason.LIFECYCLE_TIMEOUT,
                    "Absolute deadline expired waiting for cleanup of sandbox container " + shortId(containerId)
            );
        }
        try {
            inFlight.get(waitBudget.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            throw new DockerLifecycleException(
                    Reason.LIFECYCLE_TIMEOUT,
                    "Timed out waiting for concurrent cleanup of sandbox container " + shortId(containerId),
                    ex
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new DockerLifecycleException(
                    Reason.CLEANUP_FAILED,
                    "Interrupted waiting for concurrent cleanup of sandbox container " + shortId(containerId),
                    ex
            );
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            if (cause instanceof DockerLifecycleException dle) {
                throw dle;
            }
            throw new DockerLifecycleException(
                    Reason.CLEANUP_FAILED,
                    "Concurrent cleanup failed for sandbox container " + shortId(containerId) + ": " + cause.getMessage(),
                    cause
            );
        }
    }

    private void runDestroySequence(String containerId, boolean skipGracefulStop, JobDeadline deadline) {
        // One monotonic cleanup deadline covers the entire stop -> kill -> remove escalation sequence.
        Duration sequenceCap = connectionConfig.cleanupTimeout().multipliedBy(2).plusSeconds(1);
        if (deadline != null) {
            sequenceCap = deadline.capToAbsoluteBudget(sequenceCap);
        }
        long sharedCleanupDeadlineNanos = System.nanoTime() + sequenceCap.toNanos();

        RuntimeException killFailure = null;
        if (skipGracefulStop) {
            try {
                killWithinDeadline(containerId, deadline, sharedCleanupDeadlineNanos);
            } catch (RuntimeException killEx) {
                killFailure = killEx;
                log.error("Immediate kill failed for sandbox container {}; still attempting remove: {}",
                        shortId(containerId), killEx.getMessage());
            }
        } else {
            try {
                stopWithinDeadline(containerId, 1, deadline, sharedCleanupDeadlineNanos);
            } catch (RuntimeException stopEx) {
                log.warn("Bounded stop failed for sandbox container {}; escalating to kill: {}",
                        shortId(containerId), stopEx.getMessage());
                try {
                    killWithinDeadline(containerId, deadline, sharedCleanupDeadlineNanos);
                } catch (RuntimeException killEx) {
                    killEx.addSuppressed(stopEx);
                    killFailure = killEx;
                    log.error("Bounded kill failed for sandbox container {}; still attempting remove: {}",
                            shortId(containerId), killEx.getMessage());
                }
            }
        }

        RuntimeException removeFailure = null;
        try {
            removeWithinDeadline(containerId, deadline, sharedCleanupDeadlineNanos);
        } catch (RuntimeException ex) {
            removeFailure = ex;
        }

        if (removeFailure != null) {
            if (killFailure != null) {
                removeFailure.addSuppressed(killFailure);
            }
            throw removeFailure;
        }
        if (killFailure != null) {
            throw killFailure;
        }
    }

    private static Duration resolveCleanupStepTimeout(
            Duration requestedTimeout,
            JobDeadline deadline,
            Long sharedDeadlineNanos
    ) {
        Duration bounded = deadline == null
                ? requestedTimeout
                : deadline.capToAbsoluteBudget(requestedTimeout);
        if (bounded.isZero()) {
            return Duration.ZERO;
        }
        if (sharedDeadlineNanos != null) {
            long remainingNanos = sharedDeadlineNanos - System.nanoTime();
            if (remainingNanos <= 0L) {
                return Duration.ZERO;
            }
            Duration remainingShared = Duration.ofNanos(remainingNanos);
            if (remainingShared.compareTo(bounded) < 0) {
                bounded = remainingShared;
            }
        }
        return bounded.toMillis() <= 0L ? Duration.ZERO : bounded;
    }

    private static Duration requireExecutionStepBudget(JobDeadline deadline, Duration defaultTimeout, String opDesc) {
        if (deadline == null) {
            return defaultTimeout;
        }
        Duration stepBudget = deadline.capToExecutionBudget(defaultTimeout);
        if (stepBudget.isZero()) {
            throw new DockerLifecycleException(
                    Reason.LIFECYCLE_TIMEOUT,
                    "Execution cutoff expired before " + opDesc,
                    CreateRecoveryStatus.NONE_NEEDED,
                    null
            );
        }
        return stepBudget;
    }

    private void scheduleNonBlockingKill(String containerId) {
        try {
            callExecutor.execute(() -> {
                try (CallScope ignored = enterCleanupCallScope(connectionConfig.cleanupTimeout(), new InFlightHttpCallHandle())) {
                    dockerGateway.killContainer(containerId);
                } catch (RuntimeException ignored) {
                    // Best-effort non-blocking emergency kill
                }
            });
        } catch (RuntimeException ignored) {
            // Executor closed
        }
    }

    private void scheduleNonBlockingRemove(String containerId) {
        try {
            callExecutor.execute(() -> {
                try (CallScope ignored = enterCleanupCallScope(connectionConfig.cleanupTimeout(), new InFlightHttpCallHandle())) {
                    dockerGateway.removeContainer(containerId, true, true);
                } catch (RuntimeException ignored) {
                    // Best-effort non-blocking emergency remove
                } finally {
                    ownedActiveContainerIds.remove(containerId);
                }
            });
        } catch (RuntimeException ignored) {
            // Executor closed
        }
    }

    public Set<String> ownedActiveContainerIds() {
        return Set.copyOf(ownedActiveContainerIds);
    }

    public void verifyInspectedSettings(
            InspectContainerResponse inspect,
            UUID expectedJobId,
            Long expectedFencingToken
    ) {
        if (inspect == null) {
            throw mismatch("docker inspect returned null");
        }
        ContainerConfig cfg = inspect.getConfig();
        HostConfig hc = inspect.getHostConfig();
        if (cfg == null || hc == null) {
            throw mismatch("docker inspect missing Config or HostConfig");
        }

        if (!connectionConfig.pinnedImage().equals(cfg.getImage())) {
            throw mismatch("Container image mismatch: expected " + connectionConfig.pinnedImage() + " but was " + cfg.getImage());
        }
        if (!limitsConfig.uidGid().equals(cfg.getUser())) {
            throw mismatch("User must be " + limitsConfig.uidGid() + " but was " + cfg.getUser());
        }
        verifyCmd(cfg.getCmd());
        verifyEnvironment(cfg.getEnv());

        Map<String, String> labels = cfg.getLabels() != null ? cfg.getLabels() : Map.of();
        if (!DockerGateway.SANDBOX_LABEL_VALUE.equals(labels.get(DockerGateway.SANDBOX_LABEL_KEY))) {
            throw mismatch("Missing required assessment.sandbox=true label");
        }
        if (!connectionConfig.workerInstanceId().equals(labels.get(DockerGateway.WORKER_INSTANCE_LABEL_KEY))) {
            throw mismatch("worker_instance_id label mismatch");
        }
        if (!expectedJobId.toString().equals(labels.get(DockerGateway.JOB_ID_LABEL_KEY))) {
            throw mismatch("job_id label mismatch");
        }
        if (expectedFencingToken != null
                && !String.valueOf(expectedFencingToken).equals(labels.get(DockerGateway.FENCING_TOKEN_LABEL_KEY))) {
            throw mismatch("fencing_token label mismatch");
        }

        if (Boolean.TRUE.equals(hc.getPrivileged())) {
            throw mismatch("Container must not be privileged");
        }
        Capability[] capDrop = hc.getCapDrop();
        if (capDrop == null || !List.of(capDrop).contains(Capability.ALL)) {
            throw mismatch("Container must drop Capability.ALL");
        }
        if (hc.getCapAdd() != null && hc.getCapAdd().length > 0) {
            throw mismatch("Container must not add any capabilities");
        }
        if (!Boolean.TRUE.equals(cfg.getNetworkDisabled())) {
            throw mismatch("Container NetworkDisabled must be true");
        }
        if (!"none".equals(hc.getNetworkMode())) {
            throw mismatch("Container NetworkMode must be 'none' but was " + hc.getNetworkMode());
        }
        if (!"private".equals(hc.getIpcMode())) {
            throw mismatch("Container IpcMode must be 'private' but was " + hc.getIpcMode());
        }
        if (!Boolean.TRUE.equals(hc.getReadonlyRootfs())) {
            throw mismatch("Container ReadonlyRootfs must be true");
        }

        verifyNoBindOrSocketMounts(hc, inspect.getMounts());
        verifyTmpfs(hc.getTmpFs());

        if (!Long.valueOf(limitsConfig.pidsLimit()).equals(hc.getPidsLimit())) {
            throw mismatch("PidsLimit mismatch: " + hc.getPidsLimit());
        }
        if (!Long.valueOf(limitsConfig.memoryBytes()).equals(hc.getMemory())
                || !Long.valueOf(limitsConfig.memorySwapBytes()).equals(hc.getMemorySwap())) {
            throw mismatch("Memory or MemorySwap limit mismatch");
        }
        if (!Long.valueOf(limitsConfig.cpuPeriod()).equals(hc.getCpuPeriod())
                || !Long.valueOf(limitsConfig.cpuQuota()).equals(hc.getCpuQuota())) {
            throw mismatch("CpuPeriod or CpuQuota mismatch");
        }

        verifyUlimits(hc.getUlimits());
        Object rawAppArmor = inspect.getRawValues() != null
                ? inspect.getRawValues().get("AppArmorProfile")
                : null;
        String appArmorProfile = rawAppArmor instanceof String s ? s : null;
        verifySecurityOpts(hc.getSecurityOpts(), appArmorProfile);
    }

    private void verifyCmd(String[] actualCmd) {
        String[] expectedCmd = limitsConfig.waitingCommand().toArray(String[]::new);
        if (actualCmd == null || !Arrays.equals(expectedCmd, actualCmd)) {
            throw mismatch("Container Cmd mismatch: expected " + Arrays.toString(expectedCmd)
                    + " but was " + Arrays.toString(actualCmd));
        }
    }

    private void verifyEnvironment(String[] actualEnv) {
        if (actualEnv == null) {
            throw mismatch("Container Env missing");
        }
        Map<String, String> envMap = new HashMap<>();
        for (String entry : actualEnv) {
            if (entry == null) {
                continue;
            }
            int eqIdx = entry.indexOf('=');
            if (eqIdx <= 0) {
                throw mismatch("Malformed environment variable entry in container inspect");
            }
            String key = entry.substring(0, eqIdx);
            String val = entry.substring(eqIdx + 1);
            if (!BASE_IMAGE_ALLOWED_ENV_KEYS.contains(key)) {
                throw mismatch("Unexpected environment variable key in sandbox container: " + key);
            }
            envMap.put(key, val);
        }

        for (String expectedEntry : limitsConfig.environment()) {
            int eqIdx = expectedEntry.indexOf('=');
            String expectedKey = expectedEntry.substring(0, eqIdx);
            String expectedVal = expectedEntry.substring(eqIdx + 1);
            if (!expectedVal.equals(envMap.get(expectedKey))) {
                throw mismatch("Expected environment variable " + expectedKey + "=" + expectedVal
                        + " but found " + envMap.get(expectedKey));
            }
        }
    }

    private void verifyNoBindOrSocketMounts(HostConfig hc, List<InspectContainerResponse.Mount> inspectMounts) {
        if (hc.getBinds() != null && hc.getBinds().length > 0) {
            throw mismatch("Container must not define host bind mounts");
        }
        if (hc.getVolumesFrom() != null && hc.getVolumesFrom().length > 0) {
            throw mismatch("Container must not inherit external volumes");
        }
        if (hc.getMounts() != null) {
            for (Mount m : hc.getMounts()) {
                if (m == null) {
                    continue;
                }
                if (MountType.BIND.equals(m.getType()) || (m.getType() != null && m.getType() != MountType.TMPFS)) {
                    throw mismatch("Disallowed HostConfig mount type detected: " + m.getType());
                }
                if (m.getSource() != null && m.getSource().contains("docker.sock")) {
                    throw mismatch("Docker socket mount detected in HostConfig.Mounts");
                }
            }
        }
        if (inspectMounts != null) {
            for (InspectContainerResponse.Mount m : inspectMounts) {
                if (m == null) {
                    continue;
                }
                Object rawType = m.getRawValues() != null ? m.getRawValues().get("Type") : null;
                if (rawType instanceof String typeStr && "bind".equalsIgnoreCase(typeStr)) {
                    throw mismatch("Host bind mount detected in inspect Mounts");
                }
                if (m.getSource() != null && !m.getSource().isBlank()) {
                    if (m.getSource().contains("docker.sock")) {
                        throw mismatch("Docker socket mount detected inside container");
                    }
                    if (!(rawType instanceof String typeStr && "tmpfs".equalsIgnoreCase(typeStr))) {
                        throw mismatch("Unexpected host/volume mount source inside container: " + m.getSource());
                    }
                }
            }
        }
    }

    private void verifyTmpfs(Map<String, String> tmpfs) {
        if (tmpfs == null || tmpfs.size() != 3) {
            throw mismatch("TmpFs must define exactly /workspace, /tmp, and /sandbox-io mounts");
        }
        verifyTmpfsEntry("/workspace", tmpfs.get("/workspace"), limitsConfig.workspaceTmpfsOptions());
        verifyTmpfsEntry("/tmp", tmpfs.get("/tmp"), limitsConfig.tmpTmpfsOptions());
        verifyTmpfsEntry("/sandbox-io", tmpfs.get("/sandbox-io"), limitsConfig.sandboxIoTmpfsOptions());
    }

    private void verifyTmpfsEntry(String path, String actualOptions, String expectedOptions) {
        if (actualOptions == null || actualOptions.isBlank()) {
            throw mismatch("Missing tmpfs mount for " + path);
        }
        Set<String> actualTokens = Arrays.stream(actualOptions.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(java.util.stream.Collectors.toSet());
        List<String> requiredTokens = Arrays.stream(expectedOptions.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        for (String required : requiredTokens) {
            if (!actualTokens.contains(required)) {
                throw mismatch("Tmpfs mount " + path + " missing required option '" + required
                        + "' in '" + actualOptions + "'");
            }
        }
    }

    private void verifyUlimits(Ulimit[] ulimits) {
        if (ulimits == null) {
            throw mismatch("Ulimits must be configured");
        }
        boolean hasNofile = false;
        boolean hasFsize = false;
        for (Ulimit ulimit : ulimits) {
            if ("nofile".equals(ulimit.getName())
                    && limitsConfig.nofileLimit() == ulimit.getHardLong()
                    && limitsConfig.nofileLimit() == ulimit.getSoftLong()) {
                hasNofile = true;
            }
            if ("fsize".equals(ulimit.getName())
                    && limitsConfig.fsizeLimitBytes() == ulimit.getHardLong()
                    && limitsConfig.fsizeLimitBytes() == ulimit.getSoftLong()) {
                hasFsize = true;
            }
        }
        if (!hasNofile || !hasFsize) {
            throw mismatch("Expected nofile=" + limitsConfig.nofileLimit() + " and fsize=" + limitsConfig.fsizeLimitBytes());
        }
    }

    private void verifySecurityOpts(List<String> securityOpts, String appArmorProfile) {
        if (securityOpts == null || securityOpts.isEmpty()) {
            throw mismatch("HostConfig SecurityOpts missing");
        }
        boolean hasNoNewPriv = securityOpts.stream()
                .anyMatch(s -> "no-new-privileges:true".equals(s) || "no-new-privileges".equals(s));
        boolean hasSeccomp = securityOpts.stream()
                .anyMatch(s -> s != null && s.startsWith("seccomp=") && !s.equals("seccomp=unconfined"));
        if (!hasNoNewPriv || !hasSeccomp) {
            throw mismatch("Missing required no-new-privileges:true or custom seccomp profile");
        }
        if (appArmorMode == AppArmorMode.ENFORCED) {
            boolean hasAppArmorOpt = securityOpts.stream().anyMatch(AppArmorMode.DOCKER_DEFAULT_PROFILE::equals);
            boolean profileAttached = "docker-default".equals(appArmorProfile);
            if (!hasAppArmorOpt || !profileAttached) {
                throw mismatch("AppArmorMode=ENFORCED requires AppArmorProfile='docker-default', found: "
                        + appArmorProfile);
            }
        }
    }

    private <T> T executeExecutionBounded(
            Reason failureReason,
            Duration timeout,
            String operationName,
            String opDesc,
            Supplier<T> action
    ) {
        InFlightHttpCallHandle handle = new InFlightHttpCallHandle();
        PermitAdmission admission = acquireExecutionPermit(operationName, handle);
        if (!admission.admitted()) {
            throw new DockerLifecycleException(
                    failureReason,
                    "Rejected " + opDesc + ": execution bulkhead saturated or worker unhealthy"
            );
        }
        CompletableFuture<T> future = CompletableFuture.supplyAsync(() -> {
            try (PermitLease lease = admission.lease();
                 CallScope ignored = enterExecutionCallScope(timeout, handle)) {
                return action.get();
            }
        }, callExecutor);
        return awaitBoundedFuture(failureReason, timeout, opDesc, future, handle);
    }

    private <T> T executeCleanupBounded(
            Reason failureReason,
            Duration timeout,
            String opDesc,
            Supplier<T> action
    ) {
        InFlightHttpCallHandle handle = new InFlightHttpCallHandle();
        CompletableFuture<T> future = CompletableFuture.supplyAsync(() -> {
            try (CallScope ignored = enterCleanupCallScope(timeout, handle)) {
                return action.get();
            }
        }, callExecutor);
        return awaitBoundedFuture(failureReason, timeout, opDesc, future, handle);
    }

    private <T> T awaitBoundedFuture(
            Reason failureReason,
            Duration timeout,
            String opDesc,
            CompletableFuture<T> future,
            InFlightHttpCallHandle handle
    ) {
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            handle.abort();
            future.cancel(true);
            throw new DockerLifecycleException(
                    Reason.LIFECYCLE_TIMEOUT,
                    "Timed out after " + timeout.toMillis() + " ms during " + opDesc,
                    ex
            );
        } catch (InterruptedException ex) {
            handle.abort();
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new DockerLifecycleException(failureReason, "Interrupted during " + opDesc, ex);
        } catch (ExecutionException ex) {
            handle.abort();
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            if (cause instanceof DockerLifecycleException dle) {
                throw dle;
            }
            if (cause instanceof RuntimeException re) {
                throw new DockerLifecycleException(failureReason, "Failed to " + opDesc + ": " + re.getMessage(), re);
            }
            throw new DockerLifecycleException(failureReason, "Failed to " + opDesc, cause);
        }
    }

    private PermitAdmission acquireExecutionPermit(String operation, InFlightHttpCallHandle handle) {
        WorkerExecBulkhead bulkhead = dockerGateway.execBulkhead();
        if (bulkhead == null) {
            return new PermitAdmission(true, null);
        }
        Optional<PermitLease> lease = bulkhead.tryAcquire(operation, handle);
        if (lease.isEmpty()) {
            log.warn("Rejected Docker {} operation: bulkhead saturated or worker unhealthy ({})",
                    operation, bulkhead.healthSnapshot());
            return new PermitAdmission(false, null);
        }
        return new PermitAdmission(true, lease.get());
    }

    private CallScope enterExecutionCallScope(Duration timeout, InFlightHttpCallHandle handle) {
        Duration responseCap = dockerGateway.executionResponseTimeout();
        Duration connectCap = dockerGateway.executionConnectTimeout();
        Duration responseTimeout = timeout.compareTo(responseCap) <= 0 ? timeout : responseCap;
        Duration poolAcquireTimeout = timeout.compareTo(connectCap) <= 0 ? timeout : connectCap;
        return dockerGateway.enterExecutionCallScope(new CallSpec(
                responseTimeout,
                poolAcquireTimeout,
                false,
                handle
        ));
    }

    private CallScope enterCleanupCallScope(Duration timeout, InFlightHttpCallHandle handle) {
        Duration responseCap = dockerGateway.cleanupResponseTimeout();
        Duration connectCap = dockerGateway.cleanupConnectTimeout();
        Duration responseTimeout = timeout.compareTo(responseCap) <= 0 ? timeout : responseCap;
        Duration poolAcquireTimeout = timeout.compareTo(connectCap) <= 0 ? timeout : connectCap;
        return dockerGateway.enterCleanupCallScope(new CallSpec(
                responseTimeout,
                poolAcquireTimeout,
                false,
                handle
        ));
    }

    private record PermitAdmission(boolean admitted, PermitLease lease) {
    }

    private static DockerLifecycleException mismatch(String detail) {
        return new DockerLifecycleException(Reason.INSPECT_MISMATCH, detail);
    }

    private static void requireContainerId(String containerId) {
        if (containerId == null || containerId.isBlank()) {
            throw new IllegalArgumentException("containerId must not be blank");
        }
    }

    private static String shortId(String containerId) {
        return containerId.length() <= 12 ? containerId : containerId.substring(0, 12);
    }

    @Override
    public void close() {
        if (ownsExecutor) {
            callExecutor.shutdownNow();
        }
    }
}
