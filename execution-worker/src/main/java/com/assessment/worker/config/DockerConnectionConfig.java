package com.assessment.worker.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Validated Docker Engine connection, transport resolution, and bounded timeout configuration.
 * Enforces local-only Docker endpoints (npipe/unix) and rejects unapproved remote TCP/HTTP hosts.
 */
public record DockerConnectionConfig(
        URI dockerHost,
        ApiNegotiationMode apiNegotiationMode,
        String pinnedImage,
        String expectedOs,
        String expectedArchitecture,
        Duration connectionTimeout,
        Duration responseTimeout,
        Duration cleanupTimeout,
        int maxConnections,
        String workerInstanceId
) {
    public static final String DEFAULT_PINNED_IMAGE =
            "eclipse-temurin:21-jdk-noble@sha256:73e4d7a361df7eef4997dda5ee4cde2d1d1fbbb78d2b83d38a8902886666b585";
    public static final String DEFAULT_EXPECTED_OS = "linux";
    public static final String DEFAULT_EXPECTED_ARCH = "amd64";
    public static final Duration DEFAULT_CONNECTION_TIMEOUT = Duration.ofMillis(2_000);
    public static final Duration DEFAULT_RESPONSE_TIMEOUT = Duration.ofMillis(5_000);
    public static final Duration DEFAULT_CLEANUP_TIMEOUT = Duration.ofMillis(2_000);
    public static final Duration MAX_ALLOWED_TIMEOUT = Duration.ofSeconds(15);
    public static final int DEFAULT_MAX_CONNECTIONS = 16;

    private static final Pattern DIGEST_IMAGE_PATTERN =
            Pattern.compile("^[^\\s:@]+(?::[^\\s:@]+)?@sha256:[a-f0-9]{64}$");
    private static final ObjectMapper JSON = new ObjectMapper();

    public enum ApiNegotiationMode {
        UNVERSIONED,
        EXPLICIT_1_44
    }

    public DockerConnectionConfig {
        dockerHost = validateDockerHost(dockerHost);
        apiNegotiationMode = Objects.requireNonNull(apiNegotiationMode, "apiNegotiationMode must not be null");
        pinnedImage = validatePinnedImage(pinnedImage);
        expectedOs = requireNonBlank(expectedOs, "expectedOs").toLowerCase(Locale.ROOT);
        expectedArchitecture = requireNonBlank(expectedArchitecture, "expectedArchitecture").toLowerCase(Locale.ROOT);
        connectionTimeout = validateBoundedTimeout(connectionTimeout, "connectionTimeout");
        responseTimeout = validateBoundedTimeout(responseTimeout, "responseTimeout");
        cleanupTimeout = validateBoundedTimeout(cleanupTimeout, "cleanupTimeout");
        if (maxConnections < 1 || maxConnections > 128) {
            throw new IllegalArgumentException("maxConnections must be between 1 and 128");
        }
        workerInstanceId = requireNonBlank(workerInstanceId, "workerInstanceId");
    }

    public static DockerConnectionConfig fromEnvironment() {
        return fromEnvironment(
                System.getenv(),
                Path.of(System.getProperty("user.home")),
                System.getProperty("os.name", ""),
                Files::exists
        );
    }

    public static DockerConnectionConfig fromEnvironment(
            Map<String, String> env,
            Path userHome,
            String osName,
            Predicate<Path> pathExists
    ) {
        Objects.requireNonNull(env, "env must not be null");
        Objects.requireNonNull(userHome, "userHome must not be null");
        Objects.requireNonNull(pathExists, "pathExists must not be null");

        URI resolvedHost = resolveDockerHostUri(env, userHome, osName, pathExists);
        ApiNegotiationMode mode = parseNegotiationMode(env.get("WORKER_DOCKER_API_MODE"));
        String pinned = firstNonBlank(env.get("WORKER_SANDBOX_IMAGE_DIGEST"), DEFAULT_PINNED_IMAGE);
        String os = firstNonBlank(env.get("WORKER_EXPECTED_DOCKER_OS"), DEFAULT_EXPECTED_OS);
        String arch = firstNonBlank(env.get("WORKER_EXPECTED_DOCKER_ARCH"), DEFAULT_EXPECTED_ARCH);
        Duration connectTimeout = parseMillisDuration(env.get("WORKER_DOCKER_CONNECT_TIMEOUT_MS"), DEFAULT_CONNECTION_TIMEOUT);
        Duration respTimeout = parseMillisDuration(env.get("WORKER_DOCKER_RESPONSE_TIMEOUT_MS"), DEFAULT_RESPONSE_TIMEOUT);
        Duration cleanTimeout = parseMillisDuration(env.get("WORKER_DOCKER_CLEANUP_TIMEOUT_MS"), DEFAULT_CLEANUP_TIMEOUT);
        String instanceId = firstNonBlank(env.get("WORKER_INSTANCE_ID"), UUID.randomUUID().toString());

        return new DockerConnectionConfig(
                resolvedHost,
                mode,
                pinned,
                os,
                arch,
                connectTimeout,
                respTimeout,
                cleanTimeout,
                DEFAULT_MAX_CONNECTIONS,
                instanceId
        );
    }

    /**
     * Resolves the local Docker endpoint from explicit overrides, Docker CLI context metadata,
     * or OS-specific local sockets/named pipes. Never assumes a Unix socket path unconditionally.
     */
    public static URI resolveDockerHostUri(
            Map<String, String> env,
            Path userHome,
            String osName,
            Predicate<Path> pathExists
    ) {
        String explicit = firstNonBlank(env.get("WORKER_DOCKER_HOST"), env.get("DOCKER_HOST"));
        if (explicit != null) {
            return validateDockerHost(URI.create(explicit.trim()));
        }

        Path dockerConfigDir = resolveDockerConfigDir(env, userHome);
        String explicitContext = firstNonBlank(env.get("WORKER_DOCKER_CONTEXT"), env.get("DOCKER_CONTEXT"));
        String activeContext = explicitContext != null ? explicitContext : readCurrentContext(dockerConfigDir);
        if (activeContext != null && !"default".equals(activeContext)) {
            URI contextHost = readContextDockerHost(dockerConfigDir, activeContext);
            if (contextHost != null) {
                return validateDockerHost(contextHost);
            }
        }

        boolean isWindows = osName != null && osName.toLowerCase(Locale.ROOT).contains("win");
        if (isWindows) {
            Path desktopLinuxPipe = Path.of("\\\\.\\pipe\\dockerDesktopLinuxEngine");
            if (pathExists.test(desktopLinuxPipe)) {
                return validateDockerHost(URI.create("npipe:////./pipe/dockerDesktopLinuxEngine"));
            }
            Path defaultPipe = Path.of("\\\\.\\pipe\\docker_engine");
            if (pathExists.test(defaultPipe)) {
                return validateDockerHost(URI.create("npipe:////./pipe/docker_engine"));
            }
            return validateDockerHost(URI.create("npipe:////./pipe/dockerDesktopLinuxEngine"));
        }

        String xdgRuntimeDir = env.get("XDG_RUNTIME_DIR");
        if (xdgRuntimeDir != null && !xdgRuntimeDir.isBlank()) {
            Path rootlessSocket = Path.of(xdgRuntimeDir.trim(), "docker.sock");
            if (pathExists.test(rootlessSocket)) {
                String normalizedDir = xdgRuntimeDir.trim().replace('\\', '/').replaceAll("/+$", "");
                return validateDockerHost(URI.create("unix://" + normalizedDir + "/docker.sock"));
            }
        }
        return validateDockerHost(URI.create("unix:///var/run/docker.sock"));
    }

    public static URI validateDockerHost(URI uri) {
        if (uri == null || uri.getScheme() == null) {
            throw new IllegalArgumentException("Docker host URI and scheme must be specified");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        return switch (scheme) {
            case "unix", "npipe" -> {
                if ((uri.getHost() != null && !uri.getHost().isBlank())
                        || (uri.getAuthority() != null && !uri.getAuthority().isBlank())
                        || uri.getPort() != -1
                        || uri.getUserInfo() != null
                        || uri.getQuery() != null
                        || uri.getFragment() != null) {
                    throw new IllegalArgumentException(
                            "Local Docker endpoint must not contain host, port, userinfo, query, or fragment: " + uri
                    );
                }
                if (uri.getPath() == null || uri.getPath().isBlank()) {
                    throw new IllegalArgumentException("Local Docker host URI must specify a socket or pipe path");
                }
                yield uri;
            }
            default -> throw new IllegalArgumentException(
                    "Disallowed Docker endpoint scheme '" + scheme + "': remote TCP/HTTP Docker endpoints are prohibited"
            );
        };
    }

    public static String validatePinnedImage(String imageRef) {
        String value = requireNonBlank(imageRef, "pinnedImage");
        if (!DIGEST_IMAGE_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "Sandbox image must use an immutable SHA-256 digest (@sha256:<64-hex>): " + value
            );
        }
        return value;
    }

    private static Duration validateBoundedTimeout(Duration value, String fieldName) {
        Objects.requireNonNull(value, fieldName + " must not be null");
        if (value.isZero() || value.isNegative() || value.compareTo(MAX_ALLOWED_TIMEOUT) > 0) {
            throw new IllegalArgumentException(
                    fieldName + " must be > 0 and <= " + MAX_ALLOWED_TIMEOUT.toMillis() + " ms"
            );
        }
        return value;
    }

    private static Path resolveDockerConfigDir(Map<String, String> env, Path userHome) {
        String configured = env.get("DOCKER_CONFIG");
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured.trim());
        }
        return userHome.resolve(".docker");
    }

    private static String readCurrentContext(Path dockerConfigDir) {
        Path configJson = dockerConfigDir.resolve("config.json");
        if (!Files.isRegularFile(configJson)) {
            return null;
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(configJson, StandardCharsets.UTF_8));
            JsonNode ctxNode = root.get("currentContext");
            return ctxNode != null && ctxNode.isTextual() && !ctxNode.asText().isBlank()
                    ? ctxNode.asText().trim()
                    : null;
        } catch (IOException ex) {
            return null;
        }
    }

    private static URI readContextDockerHost(Path dockerConfigDir, String contextName) {
        String contextHash = sha256Hex(contextName);
        Path metaJson = dockerConfigDir.resolve("contexts").resolve("meta").resolve(contextHash).resolve("meta.json");
        if (!Files.isRegularFile(metaJson)) {
            return null;
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(metaJson, StandardCharsets.UTF_8));
            JsonNode hostNode = root.path("Endpoints").path("docker").path("Host");
            if (hostNode.isTextual() && !hostNode.asText().isBlank()) {
                return URI.create(hostNode.asText().trim());
            }
            return null;
        } catch (IOException | IllegalArgumentException ex) {
            return null;
        }
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable in JVM", ex);
        }
    }

    private static ApiNegotiationMode parseNegotiationMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return ApiNegotiationMode.UNVERSIONED;
        }
        return ApiNegotiationMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }

    private static Duration parseMillisDuration(String raw, Duration defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        return Duration.ofMillis(Long.parseLong(raw.trim()));
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        return fallback;
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
