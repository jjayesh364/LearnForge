package com.assessment.worker.execution;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Redacts host filesystem paths, Docker socket/pipe URIs, and secret/connection strings
 * from container stdout/stderr excerpts and enforces the 16,384-byte persisted excerpt bound.
 */
public final class OutputSanitizer {

    private static final Pattern WINDOWS_DRIVE_PATH = Pattern.compile("[A-Za-z]:\\\\[^\\s\\r\\n]*");
    private static final Pattern NAMED_PIPE_OR_UNC_PATH = Pattern.compile("\\\\\\\\[^\\s\\r\\n]+");
    private static final Pattern DOCKER_ENDPOINT_OR_SOCKET = Pattern.compile(
            "(?i)(?:npipe|unix|tcp)://[^\\s\\r\\n]+|/var/run/docker\\.sock[^\\s\\r\\n]*"
    );
    private static final Pattern SENSITIVE_URI_OR_SECRET = Pattern.compile(
            "(?i)(jdbc:[^\\s\\r\\n]+|postgresql://[^\\s\\r\\n]+|(?:password|secret|token|api[_-]?key)\\s*=\\s*\\S+)"
    );

    private OutputSanitizer() {
    }

    public static String sanitizeAndCap(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String sanitized = WINDOWS_DRIVE_PATH.matcher(text).replaceAll("[redacted-path]");
        sanitized = NAMED_PIPE_OR_UNC_PATH.matcher(sanitized).replaceAll("[redacted-path]");
        sanitized = DOCKER_ENDPOINT_OR_SOCKET.matcher(sanitized).replaceAll("[redacted-path]");
        sanitized = SENSITIVE_URI_OR_SECRET.matcher(sanitized).replaceAll("[redacted]");

        byte[] utf8 = sanitized.getBytes(StandardCharsets.UTF_8);
        if (utf8.length <= BoundedOutputCollector.MAX_COMBINED_PERSISTED_BYTES) {
            return sanitized;
        }
        return BoundedOutputCollector.formatExcerpt(
                utf8, true, BoundedOutputCollector.MAX_COMBINED_PERSISTED_BYTES
        );
    }
}
