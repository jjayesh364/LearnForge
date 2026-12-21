package com.assessment.worker.docker;

import com.assessment.worker.config.DockerConnectionConfig;
import com.assessment.worker.db.LeaseLookupPort;
import com.assessment.worker.db.LeaseStatus;
import com.assessment.worker.db.UnavailableLeaseLookupPort;
import com.github.dockerjava.api.model.Container;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrphanContainerReaperTest {

    @Mock
    private DockerGateway dockerGateway;

    @Mock
    private SandboxContainerLifecycle lifecycle;

    private DockerConnectionConfig workerBConfig;

    @BeforeEach
    void setUp() {
        workerBConfig = new DockerConnectionConfig(
                URI.create("unix:///var/run/docker.sock"),
                DockerConnectionConfig.ApiNegotiationMode.UNVERSIONED,
                DockerConnectionConfig.DEFAULT_PINNED_IMAGE,
                "linux",
                "amd64",
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                Duration.ofSeconds(2),
                8,
                "worker-B"
        );
    }

    @AfterEach
    void tearDown() {
        // Nothing shared
    }

    @Test
    void preDbStartupCleanupLeavesOtherWorkersContainersUntouchedEvenPast75Seconds() {
        Container workerAContainer = mockSandboxContainer(
                "cid-worker-a",
                Instant.now().minusSeconds(180),
                Map.of(
                        DockerGateway.SANDBOX_LABEL_KEY, "true",
                        DockerGateway.WORKER_INSTANCE_LABEL_KEY, "worker-A",
                        DockerGateway.JOB_ID_LABEL_KEY, UUID.randomUUID().toString(),
                        DockerGateway.FENCING_TOKEN_LABEL_KEY, "1"
                )
        );
        when(dockerGateway.listSandboxContainers()).thenReturn(List.of(workerAContainer));

        try (OrphanContainerReaper reaper = new OrphanContainerReaper(
                dockerGateway, lifecycle, workerBConfig, new UnavailableLeaseLookupPort())) {
            int removed = reaper.reapAtStartup(Instant.now());
            assertEquals(0, removed);
        }
        verifyNoInteractions(lifecycle);
    }

    @Test
    void leavesContainerUntouchedWhenLeaseStatusIsUnknownActiveDbFailureOrTimeout() {
        Container agedOtherContainer = mockSandboxContainer(
                "cid-worker-a-stale-age",
                Instant.now().minusSeconds(300),
                Map.of(
                        DockerGateway.SANDBOX_LABEL_KEY, "true",
                        DockerGateway.WORKER_INSTANCE_LABEL_KEY, "worker-A",
                        DockerGateway.JOB_ID_LABEL_KEY, UUID.randomUUID().toString(),
                        DockerGateway.FENCING_TOKEN_LABEL_KEY, "2"
                )
        );
        when(dockerGateway.listSandboxContainers()).thenReturn(List.of(agedOtherContainer));

        for (LeaseLookupPort port : List.<LeaseLookupPort>of(
                q -> LeaseStatus.UNKNOWN,
                q -> LeaseStatus.ACTIVE,
                q -> { throw new RuntimeException("PostgreSQL connection refused"); },
                q -> {
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    return LeaseStatus.EXPIRED;
                }
        )) {
            try (OrphanContainerReaper reaper = new OrphanContainerReaper(
                    dockerGateway,
                    lifecycle,
                    workerBConfig,
                    port,
                    Duration.ofSeconds(75),
                    Duration.ofMillis(50),
                    java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor(),
                    true
            )) {
                assertEquals(0, reaper.reapPeriodic(Instant.now()));
            }
        }
        verify(lifecycle, never()).destroySafely(anyString());
    }

    @Test
    void leavesContainerUntouchedWhenOwnershipOrFencingMetadataIsInconsistentOrSecondaryLabelMissing() {
        Container missingToken = mockSandboxContainer(
                "cid-missing-token",
                Instant.now().minusSeconds(300),
                Map.of(
                        DockerGateway.SANDBOX_LABEL_KEY, "true",
                        DockerGateway.WORKER_INSTANCE_LABEL_KEY, "worker-A",
                        DockerGateway.JOB_ID_LABEL_KEY, UUID.randomUUID().toString()
                )
        );
        Container nonSandboxLeak = mockSandboxContainer(
                "cid-unrelated",
                Instant.now().minusSeconds(300),
                Map.of(
                        DockerGateway.SANDBOX_LABEL_KEY, "false",
                        DockerGateway.WORKER_INSTANCE_LABEL_KEY, "worker-A",
                        DockerGateway.JOB_ID_LABEL_KEY, UUID.randomUUID().toString(),
                        DockerGateway.FENCING_TOKEN_LABEL_KEY, "1"
                )
        );
        when(dockerGateway.listSandboxContainers()).thenReturn(List.of(missingToken, nonSandboxLeak));

        LeaseLookupPort expiredPort = mock(LeaseLookupPort.class);
        try (OrphanContainerReaper reaper = new OrphanContainerReaper(
                dockerGateway, lifecycle, workerBConfig, expiredPort)) {
            assertEquals(0, reaper.reapPeriodic(Instant.now()));
        }
        verifyNoInteractions(expiredPort);
        verifyNoInteractions(lifecycle);
    }

    @Test
    void removesStaleContainerOnlyWhenLabelOwnershipAgeAndExpiredLeaseAllHold() {
        UUID jobId = UUID.randomUUID();
        Container abandoned = mockSandboxContainer(
                "cid-abandoned",
                Instant.now().minusSeconds(120),
                Map.of(
                        DockerGateway.SANDBOX_LABEL_KEY, "true",
                        DockerGateway.WORKER_INSTANCE_LABEL_KEY, "worker-A",
                        DockerGateway.JOB_ID_LABEL_KEY, jobId.toString(),
                        DockerGateway.FENCING_TOKEN_LABEL_KEY, "1"
                )
        );
        when(dockerGateway.listSandboxContainers()).thenReturn(List.of(abandoned));

        LeaseLookupPort expiredIfFenced = q ->
                q.jobId().equals(jobId) && q.fencingToken() == 1L ? LeaseStatus.EXPIRED : LeaseStatus.ACTIVE;

        try (OrphanContainerReaper reaper = new OrphanContainerReaper(
                dockerGateway, lifecycle, workerBConfig, expiredIfFenced)) {
            assertEquals(1, reaper.reapPeriodic(Instant.now()));
        }
        verify(lifecycle).destroySafely("cid-abandoned");
    }

    @Test
    void doesNotRemoveContainerWhenFencingTokenCheckStillReportsActiveOrUnknown() {
        UUID jobId = UUID.randomUUID();
        Container container = mockSandboxContainer(
                "cid-token-mismatch",
                Instant.now().minusSeconds(120),
                Map.of(
                        DockerGateway.SANDBOX_LABEL_KEY, "true",
                        DockerGateway.WORKER_INSTANCE_LABEL_KEY, "worker-A",
                        DockerGateway.JOB_ID_LABEL_KEY, jobId.toString(),
                        DockerGateway.FENCING_TOKEN_LABEL_KEY, "99"
                )
        );
        when(dockerGateway.listSandboxContainers()).thenReturn(List.of(container));

        LeaseLookupPort activeToken99 = q -> q.fencingToken() == 99L ? LeaseStatus.ACTIVE : LeaseStatus.UNKNOWN;

        try (OrphanContainerReaper reaper = new OrphanContainerReaper(
                dockerGateway, lifecycle, workerBConfig, activeToken99)) {
            assertEquals(0, reaper.reapPeriodic(Instant.now()));
        }
        verifyNoInteractions(lifecycle);
    }

    @Test
    void shutdownCleanupRemovesOnlyCurrentWorkerInstanceContainersNeverOtherWorkersOrUnrelated() {
        Container ownedByB = mockSandboxContainer(
                "cid-worker-b",
                Instant.now().minusSeconds(10),
                Map.of(
                        DockerGateway.SANDBOX_LABEL_KEY, "true",
                        DockerGateway.WORKER_INSTANCE_LABEL_KEY, "worker-B",
                        DockerGateway.JOB_ID_LABEL_KEY, UUID.randomUUID().toString(),
                        DockerGateway.FENCING_TOKEN_LABEL_KEY, "1"
                )
        );
        Container ownedByA = mockSandboxContainer(
                "cid-worker-a",
                Instant.now().minusSeconds(10),
                Map.of(
                        DockerGateway.SANDBOX_LABEL_KEY, "true",
                        DockerGateway.WORKER_INSTANCE_LABEL_KEY, "worker-A",
                        DockerGateway.JOB_ID_LABEL_KEY, UUID.randomUUID().toString(),
                        DockerGateway.FENCING_TOKEN_LABEL_KEY, "1"
                )
        );
        Container unlabeled = mockSandboxContainer("cid-postgres", Instant.now().minusSeconds(500), Map.of());

        when(dockerGateway.listSandboxContainers()).thenReturn(List.of(ownedByB, ownedByA, unlabeled));

        try (OrphanContainerReaper reaper = new OrphanContainerReaper(
                dockerGateway, lifecycle, workerBConfig, new UnavailableLeaseLookupPort())) {
            int removed = reaper.reapOnShutdown();
            assertEquals(1, removed);
        }

        verify(lifecycle).destroySafely("cid-worker-b");
        verify(lifecycle, never()).destroySafely("cid-worker-a");
        verify(lifecycle, never()).destroySafely("cid-postgres");
    }

    @Test
    void listSandboxContainersEntersAndClearsCleanupCallScope() {
        var capturedSpec = new java.util.concurrent.atomic.AtomicReference<DeadlineAwareDockerHttpClient.CallSpec>();
        when(dockerGateway.cleanupResponseTimeout()).thenReturn(Duration.ofSeconds(2));
        when(dockerGateway.cleanupConnectTimeout()).thenReturn(Duration.ofSeconds(1));
        when(dockerGateway.enterCleanupCallScope(any())).thenCallRealMethod();
        when(dockerGateway.listSandboxContainers()).thenAnswer(inv -> {
            capturedSpec.set(DeadlineAwareDockerHttpClient.currentCallSpec());
            return List.of();
        });

        try (OrphanContainerReaper reaper = new OrphanContainerReaper(
                dockerGateway, lifecycle, workerBConfig, new UnavailableLeaseLookupPort())) {
            assertEquals(0, reaper.reapPeriodic(Instant.now()));
        }

        assertNotNull(capturedSpec.get(), "listSandboxContainers must execute inside an active cleanup CallScope");
        assertEquals(Duration.ofSeconds(2), capturedSpec.get().handshakeOrResponseTimeout());
        assertNull(DeadlineAwareDockerHttpClient.currentCallSpec(), "Cleanup CallScope must be cleared after scan");
    }

    private static Container mockSandboxContainer(String id, Instant created, Map<String, String> labels) {
        Container c = mock(Container.class);
        when(c.getId()).thenReturn(id);
        when(c.getLabels()).thenReturn(labels);
        org.mockito.Mockito.lenient().when(c.getCreated()).thenReturn(created.getEpochSecond());
        return c;
    }
}
