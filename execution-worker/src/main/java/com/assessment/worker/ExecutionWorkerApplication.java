package com.assessment.worker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * Entry point for the standalone Phase 2 execution worker runtime.
 * Connects fail-closed to Docker Engine and PostgreSQL as {@code assessment_worker},
 * runs bounded concurrent job processing, and registers a graceful JVM shutdown hook.
 */
public final class ExecutionWorkerApplication {

    private static final Logger log = LoggerFactory.getLogger(ExecutionWorkerApplication.class);
    static final String INITIALIZED_MESSAGE =
            "Execution worker skeleton initialized (prototype skeleton only; no Docker or PostgreSQL connections opened).";
    static final String SKELETON_CHECK_ARG = "--skeleton-check";

    private ExecutionWorkerApplication() {
    }

    /**
     * Application main entry point. Pass {@code --skeleton-check} for side-effect-free wiring check;
     * normal startup launches {@link WorkerRuntime} fail-closed.
     */
    public static void main(String[] args) {
        if (args != null && args.length == 1 && SKELETON_CHECK_ARG.equals(args[0])) {
            initialize();
            return;
        }
        run(System.getenv());
    }

    /**
     * Builds and runs the live {@link WorkerRuntime} from {@code env}, blocking until JVM shutdown.
     */
    public static void run(Map<String, String> env) {
        try (WorkerRuntime runtime = WorkerRuntime.createFromEnvironment(env)) {
            Thread shutdownHook = new Thread(runtime::close, "worker-shutdown-hook");
            Runtime.getRuntime().addShutdownHook(shutdownHook);
            try {
                runtime.start();
                runtime.awaitTermination();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.info("Execution worker interrupted; shutting down.");
            } finally {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (IllegalStateException ignored) {
                    // JVM is already shutting down
                }
            }
        }
    }

    /**
     * Performs side-effect-free initialization verification and logs status.
     *
     * @return the initialization status message
     */
    public static String initialize() {
        log.info(INITIALIZED_MESSAGE);
        return INITIALIZED_MESSAGE;
    }
}
