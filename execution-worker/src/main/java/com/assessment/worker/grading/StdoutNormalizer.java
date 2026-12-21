package com.assessment.worker.grading;

import com.assessment.worker.execution.OutputDiagnosticsStatus;

/**
 * Approved M2 worker-memory stdout normalizer:
 * <ul>
 *   <li>Converts {@code CRLF} ({@code \r\n}) to {@code LF} ({@code \n}).</li>
 *   <li>Trims trailing spaces and tabs on every line while preserving leading whitespace.</li>
 *   <li>Ignores trailing newline differences at the end of output while preserving internal blank lines.</li>
 * </ul>
 */
public final class StdoutNormalizer {

    private StdoutNormalizer() {
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length());
        int len = raw.length();
        int lineStart = 0;

        for (int i = 0; i <= len; i++) {
            boolean atEnd = i == len;
            boolean isCrLf = !atEnd && raw.charAt(i) == '\r' && i + 1 < len && raw.charAt(i + 1) == '\n';
            boolean isLf = !atEnd && raw.charAt(i) == '\n';
            if (!atEnd && !isCrLf && !isLf) {
                continue;
            }

            int lineEnd = i;
            while (lineEnd > lineStart) {
                char c = raw.charAt(lineEnd - 1);
                if (c == ' ' || c == '\t') {
                    lineEnd--;
                } else {
                    break;
                }
            }
            out.append(raw, lineStart, lineEnd);
            if (!atEnd) {
                out.append('\n');
            }
            if (isCrLf) {
                i++;
            }
            lineStart = i + 1;
        }

        int trimmedLen = out.length();
        while (trimmedLen > 0 && out.charAt(trimmedLen - 1) == '\n') {
            trimmedLen--;
        }
        return out.substring(0, trimmedLen);
    }

    /**
     * Compares full worker-memory {@code actualRawStdout} against {@code expectedRawOutput}.
     * Fails closed whenever full comparison capture is incomplete or raw output overflow occurred.
     */
    public static boolean outputsMatch(
            String actualRawStdout,
            String expectedRawOutput,
            OutputDiagnosticsStatus diagnosticsStatus
    ) {
        if (actualRawStdout == null || expectedRawOutput == null || diagnosticsStatus == null) {
            return false;
        }
        if (diagnosticsStatus.comparisonDataIncomplete() || diagnosticsStatus.rawOutputLimitExceeded()) {
            return false;
        }
        return normalize(actualRawStdout).equals(normalize(expectedRawOutput));
    }
}
