package com.assessment.platform.execution;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * OnlineCompiler.io Java 25 ({@code openjdk-25}) execution provider.
 * Uses {@code POST /api/run-code-sync/} for interactive execution and {@code POST /api/run-tests/}
 * for test-suite judging while enforcing Free-plan limits and safe credential handling.
 */
@Component
public class OnlineCompilerExecutionProvider implements CodeExecutionProvider {

    private static final Logger log = LoggerFactory.getLogger(OnlineCompilerExecutionProvider.class);
    private static final String RUN_CODE_SYNC_PATH = "/api/run-code-sync/";
    private static final String RUN_TESTS_PATH = "/api/run-tests/";
    private static final long MAX_RETRY_AFTER_SECONDS = 10L;
    private static final long SEMAPHORE_ACQUIRE_TIMEOUT_MS = 5_000L;

    private final OnlineCompilerProperties properties;
    private final RestClient restClient;
    private final Semaphore concurrencyLimiter;
    private final Sleeper sleeper;

    @FunctionalInterface
    public interface Sleeper {
        void sleepMillis(long millis) throws InterruptedException;
    }

    @Autowired
    public OnlineCompilerExecutionProvider(
            OnlineCompilerProperties properties,
            RestClient.Builder restClientBuilder) {
        this(properties, configureBuilder(properties, restClientBuilder).build(), Thread::sleep);
    }

    public OnlineCompilerExecutionProvider(
            OnlineCompilerProperties properties,
            RestClient restClient) {
        this(properties, restClient, Thread::sleep);
    }

    public OnlineCompilerExecutionProvider(
            OnlineCompilerProperties properties,
            RestClient restClient,
            Sleeper sleeper) {
        this.properties = properties;
        this.restClient = restClient;
        this.concurrencyLimiter = new Semaphore(Math.max(1, properties.getMaxConcurrentExecutions()));
        this.sleeper = sleeper;
    }

    static RestClient.Builder configureBuilder(
            OnlineCompilerProperties properties,
            RestClient.Builder builder) {
        String baseUrl = StringUtils.hasText(properties.getBaseUrl())
                ? properties.getBaseUrl().trim().replaceAll("/+$", "")
                : "https://api.onlinecompiler.io";
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(Math.max(1, properties.getConnectTimeoutSeconds())));
        requestFactory.setReadTimeout(Duration.ofSeconds(Math.max(5, properties.getTimeoutSeconds())));
        return builder.baseUrl(baseUrl).requestFactory(requestFactory);
    }

    @Override
    public boolean isEnabled() {
        return properties.isEnabled();
    }

    @Override
    public CodeExecutionModels.CodeRunResult runSync(CodeExecutionModels.CodeRunRequest request) {
        ensureEnabledAndConfigured();
        if (request == null || !StringUtils.hasText(request.sourceCode())) {
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.INVALID_REQUEST,
                    "Source code must not be blank.");
        }

        int timeLimit = properties.resolveClampedExecutionTimeLimit(request.timeLimitSeconds());
        RunCodeSyncApiRequest payload = new RunCodeSyncApiRequest(
                resolveCompiler(),
                request.sourceCode(),
                request.stdin() != null ? request.stdin() : "",
                timeLimit,
                Math.max(64, properties.getMemoryLimitMb()));

        RunCodeSyncApiResponse body = executeWithConcurrencyAndRetry(
                RUN_CODE_SYNC_PATH,
                () -> postJson(RUN_CODE_SYNC_PATH, payload, RunCodeSyncApiResponse.class));

        if (body == null || (body.output() == null && body.error() == null && body.status() == null && body.exit_code() == null)) {
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.MALFORMED_RESPONSE,
                    "Execution provider returned an empty or malformed response.");
        }

        int maxBytes = Math.max(1024, properties.getMaxOutputBytes());
        TruncatedText stdout = truncateUtf8(body.output(), maxBytes);
        TruncatedText stderr = truncateUtf8(body.error(), maxBytes);
        boolean truncated = Boolean.TRUE.equals(body.truncated()) || stdout.truncated() || stderr.truncated();
        Integer exitCode = body.exit_code();
        Integer signal = body.signal();
        boolean timedOut = (exitCode != null && exitCode == 124)
                || containsIgnoreCase(body.status(), "time_limit")
                || containsIgnoreCase(body.status(), "timeout");
        boolean memoryExceeded = (exitCode != null && exitCode == 137)
                || (signal != null && signal == 9 && containsIgnoreCase(body.error(), "memory"))
                || containsIgnoreCase(body.status(), "memory_limit");

        return new CodeExecutionModels.CodeRunResult(
                normalizeStatus(body.status(), exitCode, stderr.text(), timedOut, memoryExceeded),
                stdout.text(),
                stderr.text(),
                exitCode,
                signal,
                parseDouble(body.time()),
                parseDouble(body.total()),
                parseDouble(body.memory()),
                truncated,
                timedOut,
                memoryExceeded);
    }

    @Override
    public CodeExecutionModels.TestSuiteRunResult runTests(CodeExecutionModels.TestSuiteRunRequest request) {
        ensureEnabledAndConfigured();
        if (request == null || !StringUtils.hasText(request.sourceCode())) {
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.INVALID_REQUEST,
                    "Source code must not be blank.");
        }
        List<CodeExecutionModels.TestCaseInput> tests = request.tests();
        if (tests == null || tests.isEmpty()) {
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.INVALID_REQUEST,
                    "At least one test case is required for test execution.");
        }
        int maxTests = Math.max(1, properties.getMaxTestsPerRequest());
        if (tests.size() > maxTests) {
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.INVALID_REQUEST,
                    "Test count (" + tests.size() + ") exceeds provider limit of " + maxTests + " tests per request.");
        }

        int timeLimit = properties.resolveClampedExecutionTimeLimit(request.timeLimitSeconds());
        List<RunTestsApiTestItem> apiTests = new ArrayList<>(tests.size());
        for (int i = 0; i < tests.size(); i++) {
            CodeExecutionModels.TestCaseInput t = tests.get(i);
            String name = StringUtils.hasText(t.name()) ? t.name() : "Test " + (i + 1);
            apiTests.add(new RunTestsApiTestItem(
                    name,
                    t.input() != null ? t.input() : "",
                    t.expectedOutput() != null ? t.expectedOutput() : "",
                    t.hidden() ? Boolean.TRUE : null));
        }

        RunTestsApiRequest payload = new RunTestsApiRequest(
                resolveCompiler(),
                request.sourceCode(),
                apiTests,
                timeLimit,
                Math.max(64, properties.getMemoryLimitMb()),
                Boolean.FALSE);

        RunTestsApiResponse body = executeWithConcurrencyAndRetry(
                RUN_TESTS_PATH,
                () -> postJson(RUN_TESTS_PATH, payload, RunTestsApiResponse.class));

        if (body == null) {
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.MALFORMED_RESPONSE,
                    "Execution provider returned an empty test-suite response.");
        }

        List<RunTestsApiVerdict> rawVerdicts = body.tests() != null
                ? body.tests()
                : (body.verdicts() != null ? body.verdicts() : body.results());
        String rawStatus = StringUtils.hasText(body.verdict()) ? body.verdict() : body.status();
        String rawError = StringUtils.hasText(body.compile_error()) ? body.compile_error() : body.error();
        int maxBytes = Math.max(1024, properties.getMaxOutputBytes());
        TruncatedText compilerErr = truncateUtf8(rawError, maxBytes);
        boolean anyTruncated = compilerErr.truncated();

        if (rawVerdicts == null) {
            if (!StringUtils.hasText(rawStatus) && !StringUtils.hasText(rawError)) {
                throw new CodeExecutionException(
                        CodeExecutionException.ErrorCategory.MALFORMED_RESPONSE,
                        "Execution provider response is missing test verdicts.");
            }
            return new CodeExecutionModels.TestSuiteRunResult(
                    normalizeSuiteStatus(rawStatus, compilerErr.text()),
                    compilerErr.text(),
                    List.of(),
                    anyTruncated);
        }

        List<CodeExecutionModels.TestCaseVerdict> mapped = new ArrayList<>(rawVerdicts.size());
        for (int i = 0; i < rawVerdicts.size(); i++) {
            RunTestsApiVerdict rv = rawVerdicts.get(i);
            CodeExecutionModels.TestCaseInput orig = i < tests.size() ? tests.get(i) : null;
            boolean hidden = rv.hidden() != null ? rv.hidden() : (orig != null && orig.hidden());
            String name = StringUtils.hasText(rv.name())
                    ? rv.name()
                    : (orig != null && StringUtils.hasText(orig.name()) ? orig.name() : "Test " + (i + 1));
            TruncatedText out = truncateUtf8(rv.output(), maxBytes);
            TruncatedText err = truncateUtf8(rv.error(), maxBytes);
            anyTruncated = anyTruncated || out.truncated() || err.truncated();
            String verdict = normalizeVerdict(rv.verdict(), rv.status(), rv.passed());
            boolean passed = Boolean.TRUE.equals(rv.passed()) || "ACCEPTED".equals(verdict) || "PASSED".equals(verdict);

            mapped.add(new CodeExecutionModels.TestCaseVerdict(
                    i,
                    name,
                    hidden,
                    verdict,
                    passed,
                    out.text(),
                    err.text(),
                    rv.exit_code(),
                    parseDouble(rv.time()),
                    parseDouble(rv.memory()),
                    out.truncated() || err.truncated()));
        }

        return new CodeExecutionModels.TestSuiteRunResult(
                normalizeSuiteStatus(rawStatus, compilerErr.text()),
                compilerErr.text(),
                mapped,
                anyTruncated);
    }

    private <T> T executeWithConcurrencyAndRetry(String path, Supplier<T> call) {
        boolean acquired = false;
        try {
            acquired = concurrencyLimiter.tryAcquire(SEMAPHORE_ACQUIRE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.CONCURRENCY_LIMIT_EXCEEDED,
                    "Execution interrupted while waiting for a concurrency slot.",
                    null,
                    null,
                    ex);
        }
        if (!acquired) {
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.CONCURRENCY_LIMIT_EXCEEDED,
                    "Code execution service is busy. Please retry shortly.");
        }

        try {
            int maxRetries = Math.max(0, Math.min(2, properties.getMaxTransientRetries()));
            int attempt = 0;
            while (true) {
                try {
                    return call.get();
                } catch (CodeExecutionException ex) {
                    boolean retryable = ex.getCategory() == CodeExecutionException.ErrorCategory.RATE_LIMITED
                            || ex.getCategory() == CodeExecutionException.ErrorCategory.TRANSIENT_PROVIDER_ERROR;
                    if (!retryable || attempt >= maxRetries) {
                        throw ex;
                    }
                    long delaySeconds = ex.getRetryAfterSeconds() != null
                            ? Math.min(MAX_RETRY_AFTER_SECONDS, Math.max(1L, ex.getRetryAfterSeconds()))
                            : 1L;
                    attempt++;
                    log.warn("Transient OnlineCompiler error on {} (category={}, status={}); retrying attempt {}/{} after {}s",
                            path, ex.getCategory(), ex.getHttpStatus(), attempt, maxRetries, delaySeconds);
                    try {
                        sleeper.sleepMillis(delaySeconds * 1000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw ex;
                    }
                }
            }
        } finally {
            concurrencyLimiter.release();
        }
    }

    private <REQ, RES> RES postJson(String path, REQ payload, Class<RES> responseType) {
        String apiKey = resolveApiKey();
        try {
            ResponseEntity<RES> response = restClient.post()
                    .uri(path)
                    .header(HttpHeaders.AUTHORIZATION, apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toEntity(responseType);
            return response.getBody();
        } catch (HttpClientErrorException ex) {
            int status = ex.getStatusCode().value();
            Long retryAfter = parseRetryAfterSeconds(ex.getResponseHeaders());
            if (status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.FORBIDDEN.value()) {
                log.warn("OnlineCompiler API authentication failed on {} (status={})", path, status);
                throw new CodeExecutionException(
                        CodeExecutionException.ErrorCategory.AUTH_FAILURE,
                        "Code execution provider authentication failed.",
                        status,
                        null,
                        ex);
            }
            if (status == HttpStatus.TOO_MANY_REQUESTS.value()) {
                log.warn("OnlineCompiler API rate limit reached on {} (status=429)", path);
                throw new CodeExecutionException(
                        CodeExecutionException.ErrorCategory.RATE_LIMITED,
                        "Code execution rate limit reached. Please wait a moment and try again.",
                        status,
                        retryAfter,
                        ex);
            }
            log.warn("OnlineCompiler API rejected request on {} (status={})", path, status);
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.INVALID_REQUEST,
                    "Code execution request was rejected by the provider (HTTP " + status + ").",
                    status,
                    null,
                    ex);
        } catch (HttpServerErrorException ex) {
            int status = ex.getStatusCode().value();
            Long retryAfter = parseRetryAfterSeconds(ex.getResponseHeaders());
            log.warn("OnlineCompiler API server error on {} (status={})", path, status);
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.TRANSIENT_PROVIDER_ERROR,
                    "Code execution provider is temporarily unavailable (HTTP " + status + ").",
                    status,
                    retryAfter,
                    ex);
        } catch (ResourceAccessException ex) {
            if (isTimeout(ex)) {
                log.warn("OnlineCompiler API request timed out on {}", path);
                throw new CodeExecutionException(
                        CodeExecutionException.ErrorCategory.NETWORK_TIMEOUT,
                        "Code execution provider request timed out.",
                        null,
                        null,
                        ex);
            }
            log.warn("OnlineCompiler API network error on {}: {}", path, ex.getClass().getSimpleName());
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.NETWORK_ERROR,
                    "Unable to reach the code execution provider.",
                    null,
                    null,
                    ex);
        } catch (RestClientException ex) {
            if (isTimeout(ex)) {
                log.warn("OnlineCompiler API request timed out on {}", path);
                throw new CodeExecutionException(
                        CodeExecutionException.ErrorCategory.NETWORK_TIMEOUT,
                        "Code execution provider request timed out.",
                        null,
                        null,
                        ex);
            }
            log.warn("OnlineCompiler API response parsing error on {}: {}", path, ex.getClass().getSimpleName());
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.MALFORMED_RESPONSE,
                    "Code execution provider returned an unreadable response.",
                    null,
                    null,
                    ex);
        }
    }

    private void ensureEnabledAndConfigured() {
        if (!properties.isEnabled()) {
            throw new CodeExecutionException(
                    CodeExecutionException.ErrorCategory.NOT_CONFIGURED,
                    "OnlineCompiler execution provider is disabled.");
        }
        resolveApiKey();
    }

    private String resolveApiKey() {
        String configured = properties.getApiKey();
        if (StringUtils.hasText(configured)) {
            return configured.trim();
        }
        String envKey = System.getenv("ONLINECOMPILER_API_KEY");
        if (StringUtils.hasText(envKey)) {
            return envKey.trim();
        }
        throw new CodeExecutionException(
                CodeExecutionException.ErrorCategory.NOT_CONFIGURED,
                "OnlineCompiler API key is not configured.");
    }

    private String resolveCompiler() {
        return StringUtils.hasText(properties.getCompiler()) ? properties.getCompiler().trim() : "openjdk-25";
    }

    private static Long parseRetryAfterSeconds(HttpHeaders headers) {
        if (headers == null) {
            return null;
        }
        String raw = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static boolean isTimeout(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof SocketTimeoutException || cur instanceof HttpTimeoutException) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static boolean containsIgnoreCase(String raw, String needle) {
        return raw != null && raw.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    private static Double parseDouble(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String normalizeStatus(
            String rawStatus,
            Integer exitCode,
            String stderr,
            boolean timedOut,
            boolean memoryExceeded) {
        if (timedOut) {
            return "TIME_LIMIT_EXCEEDED";
        }
        if (memoryExceeded) {
            return "MEMORY_LIMIT_EXCEEDED";
        }
        if (StringUtils.hasText(rawStatus)) {
            String upper = rawStatus.trim().toUpperCase(Locale.ROOT);
            if (upper.contains("COMPIL")) {
                return "COMPILATION_ERROR";
            }
            if (upper.equals("SUCCESS") || upper.equals("OK") || upper.equals("COMPLETED")) {
                return (exitCode != null && exitCode != 0) ? "RUNTIME_ERROR" : "SUCCESS";
            }
            return upper;
        }
        if (exitCode != null && exitCode != 0) {
            if (containsIgnoreCase(stderr, "error:") && containsIgnoreCase(stderr, ".java")) {
                return "COMPILATION_ERROR";
            }
            return "RUNTIME_ERROR";
        }
        return "SUCCESS";
    }

    private static String normalizeSuiteStatus(String rawStatus, String compilerErr) {
        if (StringUtils.hasText(rawStatus)) {
            String upper = rawStatus.trim().toUpperCase(Locale.ROOT);
            if (upper.contains("COMPIL")) {
                return "COMPILATION_ERROR";
            }
            return upper;
        }
        return StringUtils.hasText(compilerErr) ? "ERROR" : "COMPLETED";
    }

    private static String normalizeVerdict(String verdict, String status, Boolean passed) {
        if (StringUtils.hasText(verdict)) {
            return verdict.trim().toUpperCase(Locale.ROOT);
        }
        if (StringUtils.hasText(status)) {
            return status.trim().toUpperCase(Locale.ROOT);
        }
        return Boolean.TRUE.equals(passed) ? "ACCEPTED" : "FAILED";
    }

    private record TruncatedText(String text, boolean truncated) {
    }

    private static TruncatedText truncateUtf8(String raw, int maxBytes) {
        if (raw == null) {
            return new TruncatedText("", false);
        }
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return new TruncatedText(raw, false);
        }
        int end = maxBytes;
        while (end > 0 && (bytes[end] & 0xC0) == 0x80) {
            end--;
        }
        return new TruncatedText(new String(bytes, 0, end, StandardCharsets.UTF_8), true);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RunCodeSyncApiRequest(
            String compiler,
            String code,
            String input,
            Integer time_limit,
            Integer memory_limit) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RunCodeSyncApiResponse(
            String output,
            String error,
            String status,
            Integer exit_code,
            Integer signal,
            String time,
            String total,
            String memory,
            Boolean truncated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RunTestsApiTestItem(
            String name,
            String input,
            String expected_output,
            Boolean hidden) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RunTestsApiRequest(
            String compiler,
            String code,
            List<RunTestsApiTestItem> tests,
            Integer time_limit,
            Integer memory_limit,
            Boolean stop_on_failure) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RunTestsApiVerdict(
            String name,
            Boolean hidden,
            String verdict,
            String status,
            Boolean passed,
            String output,
            String error,
            Integer exit_code,
            String time,
            String memory) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RunTestsApiResponse(
            String status,
            String verdict,
            String error,
            String compile_error,
            List<RunTestsApiVerdict> tests,
            List<RunTestsApiVerdict> verdicts,
            List<RunTestsApiVerdict> results) {
    }
}
