package com.assessment.worker.docker;

import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.db.ContainerLeaseQuery;
import com.assessment.worker.db.LeaseLookupPort;
import com.assessment.worker.db.LeaseStatus;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallScope;
import com.assessment.worker.docker.DeadlineAwareDockerHttpClient.CallSpec;
import com.github.dockerjava.api.model.Container;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Label-scoped, fail-closed container reaper.
 * <ul>
 *   <li>Never invokes global Docker prune APIs.</li>
 *   <li>Always requires exact {@code assessment.sandbox=true} secondary verification.</li>
 *   <li>Shutdown cleanup targets only containers owned by {@code currentWorkerInstanceId}.</li>
 *   <li>Cross-worker stale cleanup requires age &gt; threshold AND conclusive {@link LeaseStatus#EXPIRED}.</li>
 * </ul>
 */
public class OrphanContainerReaper implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(OrphanContainerReaper.class);
    public static final Duration DEFAULT_STALE_AGE_THRESHOLD = Duration.ofSeconds(75);
    public static final Duration DEFAULT_LEASE_LOOKUP_TIMEOUT = Duration.ofSeconds(2);

    private final DockerGateway dockerGateway;
    private final SandboxContainerLifecycle lifecycle;
    private final DockerConnectionConfig connectionConfig;
    private final LeaseLookupPort leaseLookupPort;
    private final Duration staleAgeThreshold;
    private final Duration leaseLookupTimeout;
    private final ExecutorService leaseExecutor;
    private final boolean ownsExecutor;

    public OrphanContainerReaper(
            DockerGateway dockerGateway,
            SandboxContainerLifecycle lifecycle,
            DockerConnectionConfig connectionConfig,
            LeaseLookupPort leaseLookupPort
    ) {
        this(
                dockerGateway,
                lifecycle,
                connectionConfig,
                leaseLookupPort,
                DEFAULT_STALE_AGE_THRESHOLD,
                DEFAULT_LEASE_LOOKUP_TIMEOUT,
                Executors.newVirtualThreadPerTaskExecutor(),
                true
        );
    }

    OrphanContainerReaper(
            DockerGateway dockerGateway,
            SandboxContainerLifecycle lifecycle,
            DockerConnectionConfig connectionConfig,
            LeaseLookupPort leaseLookupPort,
            Duration staleAgeThreshold,
            Duration leaseLookupTimeout,
            ExecutorService leaseExecutor,
            boolean ownsExecutor
    ) {
        this.dockerGateway = Objects.requireNonNull(dockerGateway, "dockerGateway must not be null");
        this.lifecycle = Objects.requireNonNull(lifecycle, "lifecycle must not be null");
        this.connectionConfig = Objects.requireNonNull(connectionConfig, "connectionConfig must not be null");
        this.leaseLookupPort = Objects.requireNonNull(leaseLookupPort, "leaseLookupPort must not be null");
        this.staleAgeThreshold = Objects.requireNonNull(staleAgeThreshold, "staleAgeThreshold must not be null");
        this.leaseLookupTimeout = Objects.requireNonNull(leaseLookupTimeout, "leaseLookupTimeout must not be null");
        this.leaseExecutor = Objects.requireNonNull(leaseExecutor, "leaseExecutor must not be null");
        this.ownsExecutor = ownsExecutor;
    }

    /**
     * Startup cleanup: never blindly deletes all {@code assessment.sandbox=true} containers.
     * Leaves containers owned by other worker instances untouched unless age &gt; 75s AND
     * {@link LeaseLookupPort} conclusively returns {@link LeaseStatus#EXPIRED}.
     */
    public int reapAtStartup(Instant now) {
        return reapCrossWorkerStale(now);
    }

    /**
     * Periodic stale-container scan enforcing label, ownership, age (&gt; 75s), and conclusive EXPIRED lease checks.
     */
    public int reapPeriodic(Instant now) {
        return reapCrossWorkerStale(now);
    }

    /**
     * Clean shutdown: ONLY removes containers owned by the current worker instance and tagged {@code assessment.sandbox=true}.
     */
    public int reapOnShutdown() {
        String currentWorkerId = connectionConfig.workerInstanceId();
        List<Container> candidates = listSandboxContainersBounded();
        int removed = 0;

        for (Container container : candidates) {
            if (!hasExactSandboxLabel(container)) {
                continue;
            }
            Map<String, String> labels = container.getLabels();
            String owner = labels.get(DockerGateway.WORKER_INSTANCE_LABEL_KEY);
            if (!currentWorkerId.equals(owner)) {
                continue;
            }
            if (tryDestroyContainer(container.getId(), "shutdown-owned")) {
                removed++;
            }
        }
        return removed;
    }

    private int reapCrossWorkerStale(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        List<Container> candidates = listSandboxContainersBounded();
        int removed = 0;

        for (Container container : candidates) {
            if (!hasExactSandboxLabel(container)) {
                continue;
            }
            Map<String, String> labels = container.getLabels();
            ContainerLeaseQuery query = parseOwnershipLabels(container.getId(), labels);
            if (query == null) {
                log.warn("Leaving sandbox container {} untouched due to missing or inconsistent ownership labels",
                        shortId(container.getId()));
                continue;
            }

            if (!isOlderThanThreshold(container, now)) {
                continue;
            }

            LeaseStatus leaseStatus = lookupLeaseFailClosed(query, container.getId());
            if (leaseStatus != LeaseStatus.EXPIRED) {
                log.debug("Leaving stale-aged sandbox container {} untouched because lease status is {}",
                        shortId(container.getId()), leaseStatus);
                continue;
            }

            if (tryDestroyContainer(container.getId(), "expired-orphan")) {
                removed++;
            }
        }
        return removed;
    }

    private LeaseStatus lookupLeaseFailClosed(ContainerLeaseQuery query, String containerId) {
        CompletableFuture<LeaseStatus> future = CompletableFuture.supplyAsync(
                () -> leaseLookupPort.lookupLease(query),
                leaseExecutor
        );
        try {
            LeaseStatus status = future.get(leaseLookupTimeout.toMillis(), TimeUnit.MILLISECONDS);
            return status != null ? status : LeaseStatus.UNKNOWN;
        } catch (Exception ex) {
            future.cancel(true);
            log.warn("Fail-closed lease lookup prevented deletion of container {}: {}",
                    shortId(containerId), ex.getMessage());
            return LeaseStatus.UNKNOWN;
        }
    }

    private ContainerLeaseQuery parseOwnershipLabels(String containerId, Map<String, String> labels) {
        String owner = labels.get(DockerGateway.WORKER_INSTANCE_LABEL_KEY);
        String jobRaw = labels.get(DockerGateway.JOB_ID_LABEL_KEY);
        String tokenRaw = labels.get(DockerGateway.FENCING_TOKEN_LABEL_KEY);

        if (owner == null || owner.isBlank() || jobRaw == null || jobRaw.isBlank() || tokenRaw == null || tokenRaw.isBlank()) {
            return null;
        }
        try {
            UUID jobId = UUID.fromString(jobRaw.trim());
            long fencingToken = Long.parseLong(tokenRaw.trim());
            return new ContainerLeaseQuery(jobId, owner.trim(), fencingToken);
        } catch (IllegalArgumentException ex) {
            log.warn("Malformed job/fencing label on container {}: {}", shortId(containerId), ex.getMessage());
            return null;
        }
    }

    private boolean isOlderThanThreshold(Container container, Instant now) {
        Long createdEpochSeconds = container.getCreated();
        if (createdEpochSeconds == null || createdEpochSeconds <= 0) {
            return false;
        }
        Instant createdAt = Instant.ofEpochSecond(createdEpochSeconds);
        return Duration.between(createdAt, now).compareTo(staleAgeThreshold) > 0;
    }

    private static boolean hasExactSandboxLabel(Container container) {
        if (container == null || container.getLabels() == null || container.getId() == null) {
            return false;
        }
        return DockerGateway.SANDBOX_LABEL_VALUE.equals(
                container.getLabels().get(DockerGateway.SANDBOX_LABEL_KEY)
        );
    }

    private List<Container> listSandboxContainersBounded() {
        Duration rawResponse = dockerGateway.cleanupResponseTimeout();
        Duration responseTimeout = (rawResponse != null && !rawResponse.isZero() && !rawResponse.isNegative())
                ? rawResponse
                : connectionConfig.cleanupTimeout();
        Duration rawConnect = dockerGateway.cleanupConnectTimeout();
        Duration connectTimeout = (rawConnect != null && !rawConnect.isZero() && !rawConnect.isNegative())
                ? rawConnect
                : connectionConfig.connectionTimeout();
        InFlightHttpCallHandle handle = new InFlightHttpCallHandle();
        try (CallScope ignored = dockerGateway.enterCleanupCallScope(new CallSpec(
                responseTimeout,
                connectTimeout,
                false,
                handle
        ))) {
            return dockerGateway.listSandboxContainers();
        } catch (RuntimeException ex) {
            handle.abort();
            throw ex;
        }
    }

    private boolean tryDestroyContainer(String containerId, String reason) {
        try {
            log.warn("Removing {} sandbox container {}", reason, shortId(containerId));
            lifecycle.destroySafely(containerId);
            return true;
        } catch (RuntimeException ex) {
            log.error("Failed to remove sandbox container {}: {}", shortId(containerId), ex.getMessage());
            return false;
        }
    }

    private static String shortId(String containerId) {
        if (containerId == null) {
            return "null";
        }
        return containerId.length() <= 12 ? containerId : containerId.substring(0, 12);
    }

    @Override
    public void close() {
        if (ownsExecutor) {
            leaseExecutor.shutdownNow();
        }
    }
}
