package com.assessment.worker;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecutionWorkerApplicationTest {

    @Test
    void initializeReportsSkeletonStatusWithoutExternalConnections() {
        String status = ExecutionWorkerApplication.initialize();
        assertEquals(ExecutionWorkerApplication.INITIALIZED_MESSAGE, status);
        assertTrue(status.contains("Execution worker skeleton initialized"));
    }

    @Test
    void mainSkeletonCheckStartsSafelyWithoutDbOrDocker() {
        assertDoesNotThrow(() -> ExecutionWorkerApplication.main(new String[]{ExecutionWorkerApplication.SKELETON_CHECK_ARG}));
    }

    @Test
    void liveRunFailsClosedWhenRequiredDatabasePasswordMissing() {
        assertThrows(IllegalArgumentException.class, () -> ExecutionWorkerApplication.run(Map.of()));
    }
}
