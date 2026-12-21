package com.assessment.worker.execution;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Concurrently drains {@code stdout} and {@code stderr} streams under a strict combined raw byte kill limit
 * ({@code 262,144} bytes = 256 KB) and a combined persisted excerpt budget ({@code 16,384} bytes = 16 KB).
 *
 * <p>Stream drainer workers run on dedicated virtual threads with bounded completion waits so a blocked
 * stream reader can never prevent container teardown.</p>
 */
public final class BoundedOutputCollector implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(BoundedOutputCollector.class);

    public static final int MAX_COMBINED_RAW_BYTES = 262_144;
    public static final int MAX_COMBINED_PERSISTED_BYTES = 16_384;
    public static final int STREAM_GUARANTEED_BYTES = 8_192;
    public static final String TRUNCATION_MARKER = "...[truncated]";
    private static final byte[] EOF_SENTINEL = new byte[0];
    private static final int QUEUE_CAPACITY = 256;

    private final long maxCombinedRawBytes;
    private final int maxCombinedPersistedBytes;
    private final int maxComparisonStdoutBytes;
    private final Runnable onOutputLimitExceeded;
    private final AtomicLong rawStdoutBytes = new AtomicLong();
    private final AtomicLong rawStderrBytes = new AtomicLong();
    private final AtomicLong combinedRawBytes = new AtomicLong();
    private final AtomicBoolean limitExceeded = new AtomicBoolean(false);
    private final AtomicBoolean queueDropped = new AtomicBoolean(false);
    private final AtomicBoolean comparisonOverflowed = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private final BlockingQueue<byte[]> stdoutQueue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    private final BlockingQueue<byte[]> stderrQueue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);

    // Captures up to maxCombinedPersistedBytes + 64 bytes per stream (max ~32 KB total persisted excerpt heap).
    private final ByteArrayOutputStream stdoutCapture = new ByteArrayOutputStream(1024);
    private final ByteArrayOutputStream stderrCapture = new ByteArrayOutputStream(1024);
    // Optional transient comparison capture (max 256 KB while active test runs; cleared on snapshot).
    private final ByteArrayOutputStream stdoutComparisonCapture;

    private final ExecutorService drainerPool = Executors.newVirtualThreadPerTaskExecutor();
    private final CountDownLatch drainersDone = new CountDownLatch(2);

    public record Snapshot(
            long rawStdoutBytes,
            long rawStderrBytes,
            boolean outputLimitExceeded,
            boolean outputCompletedCleanly,
            String stdoutExcerpt,
            String stderrExcerpt,
            OutputDiagnosticsStatus diagnosticsStatus,
            String transientComparisonStdout
    ) {
        public Snapshot(
                long rawStdoutBytes,
                long rawStderrBytes,
                boolean outputLimitExceeded,
                boolean outputCompletedCleanly,
                String stdoutExcerpt,
                String stderrExcerpt
        ) {
            this(
                    rawStdoutBytes,
                    rawStderrBytes,
                    outputLimitExceeded,
                    outputCompletedCleanly,
                    stdoutExcerpt,
                    stderrExcerpt,
                    new OutputDiagnosticsStatus(
                            isMarkerPresent(stdoutExcerpt) || isMarkerPresent(stderrExcerpt),
                            outputLimitExceeded,
                            outputLimitExceeded || !outputCompletedCleanly
                    ),
                    null
            );
        }

        private static boolean isMarkerPresent(String excerpt) {
            return excerpt != null && excerpt.contains(TRUNCATION_MARKER);
        }
    }

    public BoundedOutputCollector(Runnable onOutputLimitExceeded) {
        this(MAX_COMBINED_RAW_BYTES, MAX_COMBINED_PERSISTED_BYTES, 0, onOutputLimitExceeded);
    }

    public BoundedOutputCollector(
            long maxCombinedRawBytes,
            int maxCombinedPersistedBytes,
            Runnable onOutputLimitExceeded
    ) {
        this(maxCombinedRawBytes, maxCombinedPersistedBytes, 0, onOutputLimitExceeded);
    }

    public BoundedOutputCollector(
            long maxCombinedRawBytes,
            int maxCombinedPersistedBytes,
            int maxComparisonStdoutBytes,
            Runnable onOutputLimitExceeded
    ) {
        if (maxCombinedRawBytes <= 0) {
            throw new IllegalArgumentException("maxCombinedRawBytes must be > 0");
        }
        if (maxCombinedPersistedBytes < TRUNCATION_MARKER.getBytes(StandardCharsets.UTF_8).length * 2) {
            throw new IllegalArgumentException("maxCombinedPersistedBytes too small");
        }
        if (maxComparisonStdoutBytes < 0 || maxComparisonStdoutBytes > MAX_COMBINED_RAW_BYTES) {
            throw new IllegalArgumentException(
                    "maxComparisonStdoutBytes must be between 0 and " + MAX_COMBINED_RAW_BYTES);
        }
        this.maxCombinedRawBytes = maxCombinedRawBytes;
        this.maxCombinedPersistedBytes = maxCombinedPersistedBytes;
        this.maxComparisonStdoutBytes = maxComparisonStdoutBytes;
        this.stdoutComparisonCapture = maxComparisonStdoutBytes > 0 ? new ByteArrayOutputStream(4096) : null;
        this.onOutputLimitExceeded = Objects.requireNonNull(onOutputLimitExceeded, "onOutputLimitExceeded must not be null");

        drainerPool.submit(() -> drainQueue(stdoutQueue, stdoutCapture, stdoutComparisonCapture));
        drainerPool.submit(() -> drainQueue(stderrQueue, stderrCapture, null));
    }

    public void acceptStdout(byte[] chunk) {
        acceptChunk(chunk, true);
    }

    public void acceptStderr(byte[] chunk) {
        acceptChunk(chunk, false);
    }

    private void acceptChunk(byte[] chunk, boolean isStdout) {
        if (chunk == null || chunk.length == 0 || closed.get() || limitExceeded.get()) {
            return;
        }
        if (isStdout) {
            rawStdoutBytes.addAndGet(chunk.length);
        } else {
            rawStderrBytes.addAndGet(chunk.length);
        }

        long total = combinedRawBytes.addAndGet(chunk.length);
        if (total > maxCombinedRawBytes) {
            if (limitExceeded.compareAndSet(false, true)) {
                log.warn("Combined raw output exceeded {} bytes (actual={}); triggering immediate kill",
                        maxCombinedRawBytes, total);
                try {
                    onOutputLimitExceeded.run();
                } catch (RuntimeException ex) {
                    log.error("Output-limit kill callback threw exception: {}", ex.getMessage());
                }
                signalEndOfStreams();
            }
            return;
        }

        BlockingQueue<byte[]> targetQueue = isStdout ? stdoutQueue : stderrQueue;
        byte[] copy = chunk.clone();
        if (!targetQueue.offer(copy)) {
            // Bounded backpressure safeguard: record dropped frame so callers do not treat truncated capture as complete
            queueDropped.set(true);
            log.debug("Output capture queue full; dropping frame from {} excerpt buffer", isStdout ? "stdout" : "stderr");
        }
    }

    public boolean isOutputLimitExceeded() {
        return limitExceeded.get();
    }

    public void signalEndOfStreams() {
        if (closed.compareAndSet(false, true)) {
            stdoutQueue.offer(EOF_SENTINEL);
            stderrQueue.offer(EOF_SENTINEL);
        }
    }

    public Snapshot awaitAndSnapshot(long waitMillis) {
        return awaitAndSnapshot(waitMillis, null);
    }

    public Snapshot awaitAndSnapshot(long waitMillis, JobDeadline jobDeadline) {
        signalEndOfStreams();
        long effectiveWaitMs;
        if (jobDeadline != null) {
            long remainingAbsMs = Math.max(0L, jobDeadline.remainingAbsoluteBudget().toMillis());
            effectiveWaitMs = Math.min(Math.max(0L, waitMillis), remainingAbsMs);
        } else {
            effectiveWaitMs = Math.max(50L, waitMillis);
        }
        boolean drainedCleanly = false;
        try {
            drainedCleanly = effectiveWaitMs <= 0L
                    ? drainersDone.getCount() == 0
                    : drainersDone.await(effectiveWaitMs, TimeUnit.MILLISECONDS);
            if (!drainedCleanly) {
                log.warn("Bounded output drainers did not finish within {} ms; cancelling readers cleanly", effectiveWaitMs);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            drainerPool.shutdownNow();
        }

        byte[] outBytes;
        byte[] errBytes;
        synchronized (stdoutCapture) {
            outBytes = stdoutCapture.toByteArray();
        }
        synchronized (stderrCapture) {
            errBytes = stderrCapture.toByteArray();
        }

        long totalOut = rawStdoutBytes.get();
        long totalErr = rawStderrBytes.get();

        int halfBudget = maxCombinedPersistedBytes / 2;
        int outAllowance;
        int errAllowance;

        if (outBytes.length <= halfBudget && errBytes.length <= halfBudget) {
            outAllowance = halfBudget;
            errAllowance = halfBudget;
        } else if (errBytes.length <= halfBudget) {
            errAllowance = errBytes.length;
            outAllowance = maxCombinedPersistedBytes - errAllowance;
        } else if (outBytes.length <= halfBudget) {
            outAllowance = outBytes.length;
            errAllowance = maxCombinedPersistedBytes - outAllowance;
        } else {
            outAllowance = halfBudget;
            errAllowance = maxCombinedPersistedBytes - halfBudget;
        }

        boolean outTruncated = totalOut > outAllowance || outBytes.length > outAllowance;
        boolean errTruncated = totalErr > errAllowance || errBytes.length > errAllowance;
        String outExcerpt = formatExcerpt(outBytes, outTruncated, outAllowance);
        String errExcerpt = formatExcerpt(errBytes, errTruncated, errAllowance);

        boolean rawLimitExceeded = limitExceeded.get();
        boolean outputCompletedCleanly = drainedCleanly && !queueDropped.get() && !rawLimitExceeded;
        boolean diagnosticTruncated = (outAllowance > 0 && outBytes.length > 0 && outTruncated)
                || (errAllowance > 0 && errBytes.length > 0 && errTruncated)
                || rawLimitExceeded;
        boolean comparisonIncomplete = maxComparisonStdoutBytes <= 0
                || rawLimitExceeded
                || !drainedCleanly
                || queueDropped.get()
                || comparisonOverflowed.get();

        String comparisonStdout = null;
        if (stdoutComparisonCapture != null) {
            synchronized (stdoutComparisonCapture) {
                if (!comparisonIncomplete) {
                    comparisonStdout = stdoutComparisonCapture.toString(StandardCharsets.UTF_8);
                }
                stdoutComparisonCapture.reset();
            }
        }

        return new Snapshot(
                totalOut,
                totalErr,
                rawLimitExceeded,
                outputCompletedCleanly,
                outExcerpt,
                errExcerpt,
                new OutputDiagnosticsStatus(diagnosticTruncated, rawLimitExceeded, comparisonIncomplete),
                comparisonStdout
        );
    }

    private void drainQueue(
            BlockingQueue<byte[]> queue,
            ByteArrayOutputStream capture,
            ByteArrayOutputStream comparisonCapture
    ) {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                byte[] chunk = queue.take();
                if (chunk == EOF_SENTINEL) {
                    break;
                }
                synchronized (capture) {
                    int maxRetained = maxCombinedPersistedBytes + 64;
                    int remaining = maxRetained - capture.size();
                    if (remaining > 0) {
                        capture.write(chunk, 0, Math.min(chunk.length, remaining));
                    }
                }
                if (comparisonCapture != null) {
                    synchronized (comparisonCapture) {
                        int remainingComp = maxComparisonStdoutBytes - comparisonCapture.size();
                        if (remainingComp >= chunk.length) {
                            comparisonCapture.write(chunk, 0, chunk.length);
                        } else {
                            if (remainingComp > 0) {
                                comparisonCapture.write(chunk, 0, remainingComp);
                            }
                            comparisonOverflowed.set(true);
                        }
                    }
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            drainersDone.countDown();
        }
    }

    static String formatExcerpt(byte[] captured, boolean truncated, int maxBytes) {
        if (maxBytes <= 0 || captured.length == 0) {
            return "";
        }
        if (!truncated && captured.length <= maxBytes) {
            return decodeValidUtf8Prefix(captured, captured.length);
        }
        byte[] markerBytes = TRUNCATION_MARKER.getBytes(StandardCharsets.UTF_8);
        if (maxBytes <= markerBytes.length) {
            return decodeValidUtf8Prefix(markerBytes, maxBytes);
        }
        int contentBudget = maxBytes - markerBytes.length;
        String prefix = decodeValidUtf8Prefix(captured, Math.min(captured.length, contentBudget));
        return prefix + TRUNCATION_MARKER;
    }

    static String decodeValidUtf8Prefix(byte[] bytes, int maxLen) {
        int len = Math.min(bytes.length, Math.max(0, maxLen));
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);

        // Trim trailing partial UTF-8 sequence if sliced mid-codepoint (up to 3 bytes max)
        for (int candidate = len; candidate >= Math.max(0, len - 4); candidate--) {
            try {
                CharBuffer decoded = decoder.reset().decode(ByteBuffer.wrap(bytes, 0, candidate));
                return decoded.toString();
            } catch (CharacterCodingException ignored) {
                // Retry one byte shorter
            }
        }
        return new String(bytes, 0, len, StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        signalEndOfStreams();
        drainerPool.shutdownNow();
    }
}
