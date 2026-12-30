package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.assessment.platform.execution.CodeExecutionException;
import com.assessment.platform.execution.CodeExecutionModels;
import com.assessment.platform.execution.OnlineCompilerExecutionProvider;
import com.assessment.platform.execution.OnlineCompilerProperties;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

class OnlineCompilerExecutionProviderTests {

    private static OnlineCompilerProperties defaultEnabledProps() {
        OnlineCompilerProperties props = new OnlineCompilerProperties();
        props.setEnabled(true);
        props.setApiKey("test-mock-api-key-never-logged");
        props.setBaseUrl("https://api.onlinecompiler.io");
        props.setCompiler("openjdk-25");
        props.setExecutionTimeLimitSeconds(10);
        props.setMemoryLimitMb(512);
        props.setMaxTransientRetries(1);
        return props;
    }

    private static OnlineCompilerExecutionProvider createProvider(
            OnlineCompilerProperties props,
            MockRestServiceServer[] outServer) {
        RestClient.Builder builder = RestClient.builder().baseUrl(props.getBaseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        outServer[0] = server;
        return new OnlineCompilerExecutionProvider(props, builder.build());
    }

    @Test
    void propertiesDisabledByDefaultAndToStringNeverExposesApiKey() {
        OnlineCompilerProperties props = new OnlineCompilerProperties();
        assertThat(props.isEnabled()).isFalse();
        assertThat(props.getCompiler()).isEqualTo("openjdk-25");
        assertThat(props.getTimeoutSeconds()).isEqualTo(40);
        assertThat(props.resolveClampedExecutionTimeLimit(99)).isEqualTo(30);
        assertThat(props.resolveClampedExecutionTimeLimit(0)).isEqualTo(1);

        props.setApiKey("super-secret-key-value");
        assertThat(props.toString()).doesNotContain("super-secret-key-value");
    }

    @ParameterizedTest
    @CsvSource({
            "Hello World, 'Hello World\\n', ''",
            "Scanner Input, '25\\n', '5\\n'",
            "Multiple Inputs, '30\\n', '10 20\\n'",
            "Arrays and Loops, '15\\n', '5\\n1 2 3 4 5\\n'",
            "OOP Class, 'Account[100]\\n', ''",
            "Inheritance, 'Dog barks\\n', ''",
            "Polymorphism, 'Area=12\\n', ''",
            "Collections, '[A, B, C]\\n', ''",
            "Generics, 'Box(42)\\n', ''",
            "Exception Handling, 'Handled ArithmeticException\\n', ''"
    })
    void runSyncSupportsJava25ProgramsWithExpectedRequestSchema(String scenario, String expectedOut, String stdin) {
        MockRestServiceServer[] holder = new MockRestServiceServer[1];
        OnlineCompilerExecutionProvider provider = createProvider(defaultEnabledProps(), holder);

        holder[0].expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "test-mock-api-key-never-logged"))
                .andExpect(jsonPath("$.compiler").value("openjdk-25"))
                .andExpect(jsonPath("$.time_limit").value(10))
                .andExpect(jsonPath("$.memory_limit").value(512))
                .andRespond(withSuccess(
                        "{\"output\":\"" + expectedOut + "\",\"error\":\"\",\"status\":\"success\",\"exit_code\":0,\"time\":\"0.12\",\"total\":\"0.45\",\"memory\":\"32768\"}",
                        MediaType.APPLICATION_JSON));

        CodeExecutionModels.CodeRunResult res = provider.runSync(
                new CodeExecutionModels.CodeRunRequest(
                        "public class Main { public static void main(String[] args) { /* " + scenario + " */ } }",
                        stdin,
                        null));

        assertThat(res.status()).isEqualTo("SUCCESS");
        assertThat(res.exitCode()).isZero();
        assertThat(res.stdout()).isEqualTo(expectedOut.replace("\\n", "\n"));
        assertThat(res.memoryKb()).isEqualTo(32768.0);
        holder[0].verify();
    }

    @Test
    void runSyncHandlesCompilationErrorRuntimeErrorTimeoutMemoryLimitNonZeroAndTruncation() {
        MockRestServiceServer[] holder = new MockRestServiceServer[1];
        OnlineCompilerProperties props = defaultEnabledProps();
        props.setMaxOutputBytes(1024);
        OnlineCompilerExecutionProvider provider = createProvider(props, holder);

        // 1. Compilation error
        holder[0].expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withSuccess(
                        "{\"output\":\"\",\"error\":\"Main.java:3: error: ';' expected\",\"status\":\"compilation_error\",\"exit_code\":1}",
                        MediaType.APPLICATION_JSON));
        var compileErr = provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10));
        assertThat(compileErr.status()).isEqualTo("COMPILATION_ERROR");
        assertThat(compileErr.stderr()).contains("error: ';' expected");

        // 2. Runtime exception / non-zero exit
        holder[0].reset();
        holder[0].expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withSuccess(
                        "{\"output\":\"\",\"error\":\"Exception in thread main java.lang.NullPointerException\",\"status\":\"success\",\"exit_code\":1}",
                        MediaType.APPLICATION_JSON));
        var runtimeErr = provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10));
        assertThat(runtimeErr.status()).isEqualTo("RUNTIME_ERROR");
        assertThat(runtimeErr.exitCode()).isEqualTo(1);

        // 3. Infinite loop timeout (exit_code 124)
        holder[0].reset();
        holder[0].expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withSuccess(
                        "{\"output\":\"\",\"error\":\"Time limit exceeded\",\"status\":\"time_limit_exceeded\",\"exit_code\":124}",
                        MediaType.APPLICATION_JSON));
        var tle = provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10));
        assertThat(tle.status()).isEqualTo("TIME_LIMIT_EXCEEDED");
        assertThat(tle.timedOut()).isTrue();

        // 4. Memory limit exceeded (exit_code 137, signal 9)
        holder[0].reset();
        holder[0].expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withSuccess(
                        "{\"output\":\"\",\"error\":\"Killed: memory limit exceeded\",\"status\":\"memory_limit_exceeded\",\"exit_code\":137,\"signal\":9}",
                        MediaType.APPLICATION_JSON));
        var mle = provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10));
        assertThat(mle.status()).isEqualTo("MEMORY_LIMIT_EXCEEDED");
        assertThat(mle.memoryExceeded()).isTrue();

        // 5. Large output truncated at 1024 bytes
        holder[0].reset();
        String bigOut = "A".repeat(2048);
        holder[0].expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withSuccess(
                        "{\"output\":\"" + bigOut + "\",\"error\":\"\",\"status\":\"success\",\"exit_code\":0}",
                        MediaType.APPLICATION_JSON));
        var large = provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10));
        assertThat(large.outputTruncated()).isTrue();
        assertThat(large.stdout().length()).isEqualTo(1024);
    }

    @Test
    void runSyncMapsProviderHttpErrorsRetriesTransientAndNeverLeaksKey() {
        MockRestServiceServer[] holder = new MockRestServiceServer[1];
        OnlineCompilerProperties props = defaultEnabledProps();
        RestClient.Builder builder = RestClient.builder().baseUrl(props.getBaseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        holder[0] = server;
        AtomicInteger sleepCalls = new AtomicInteger(0);
        OnlineCompilerExecutionProvider provider = new OnlineCompilerExecutionProvider(
                props, builder.build(), ms -> sleepCalls.incrementAndGet());

        // HTTP 400
        server.expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10)))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> assertThat(((CodeExecutionException) ex).getCategory())
                        .isEqualTo(CodeExecutionException.ErrorCategory.INVALID_REQUEST))
                .hasMessageNotContaining("test-mock-api-key-never-logged");

        // HTTP 401
        server.reset();
        server.expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertThatThrownBy(() -> provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10)))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> assertThat(((CodeExecutionException) ex).getCategory())
                        .isEqualTo(CodeExecutionException.ErrorCategory.AUTH_FAILURE))
                .hasMessageNotContaining("test-mock-api-key-never-logged");

        // HTTP 403
        server.reset();
        server.expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10)))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> assertThat(((CodeExecutionException) ex).getCategory())
                        .isEqualTo(CodeExecutionException.ErrorCategory.AUTH_FAILURE));

        // HTTP 429 with Retry-After -> retries once then succeeds
        server.reset();
        HttpHeaders retryHeaders = new HttpHeaders();
        retryHeaders.add(HttpHeaders.RETRY_AFTER, "2");
        server.expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).headers(retryHeaders));
        server.expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withSuccess("{\"output\":\"ok\",\"error\":\"\",\"status\":\"success\",\"exit_code\":0}", MediaType.APPLICATION_JSON));
        var retried429 = provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10));
        assertThat(retried429.stdout()).isEqualTo("ok");
        assertThat(sleepCalls.get()).isEqualTo(1);

        // HTTP 503 with Retry-After exhausted after bounded retries
        server.reset();
        server.expect(times(2), requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).headers(retryHeaders));
        assertThatThrownBy(() -> provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10)))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> assertThat(((CodeExecutionException) ex).getCategory())
                        .isEqualTo(CodeExecutionException.ErrorCategory.TRANSIENT_PROVIDER_ERROR));

        // Malformed empty JSON response
        server.reset();
        server.expect(requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10)))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> assertThat(((CodeExecutionException) ex).getCategory())
                        .isEqualTo(CodeExecutionException.ErrorCategory.MALFORMED_RESPONSE));

        // Missing API key
        OnlineCompilerProperties missingKey = defaultEnabledProps();
        missingKey.setApiKey("");
        OnlineCompilerExecutionProvider noKeyProvider = new OnlineCompilerExecutionProvider(missingKey, builder.build());
        assertThatThrownBy(() -> noKeyProvider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10)))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> assertThat(((CodeExecutionException) ex).getCategory())
                        .isEqualTo(CodeExecutionException.ErrorCategory.NOT_CONFIGURED));
    }

    @Test
    void runSyncMapsNetworkTimeout() {
        OnlineCompilerProperties props = defaultEnabledProps();
        RestClient timeoutClient = RestClient.builder()
                .baseUrl(props.getBaseUrl())
                .requestFactory((uri, method) -> {
                    throw new ResourceAccessException("timed out", new SocketTimeoutException("Read timed out"));
                })
                .build();
        OnlineCompilerExecutionProvider provider = new OnlineCompilerExecutionProvider(props, timeoutClient);

        assertThatThrownBy(() -> provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10)))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> assertThat(((CodeExecutionException) ex).getCategory())
                        .isEqualTo(CodeExecutionException.ErrorCategory.NETWORK_TIMEOUT));
    }

    @Test
    void runTestsRejectsMoreThan32TestsAndPreservesHiddenFlag() {
        MockRestServiceServer[] holder = new MockRestServiceServer[1];
        OnlineCompilerExecutionProvider provider = createProvider(defaultEnabledProps(), holder);

        List<CodeExecutionModels.TestCaseInput> tooMany = new ArrayList<>();
        for (int i = 0; i < 33; i++) {
            tooMany.add(new CodeExecutionModels.TestCaseInput("T" + i, "1", "1", false));
        }
        assertThatThrownBy(() -> provider.runTests(new CodeExecutionModels.TestSuiteRunRequest("class Main {}", tooMany, 10)))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> assertThat(((CodeExecutionException) ex).getCategory())
                        .isEqualTo(CodeExecutionException.ErrorCategory.INVALID_REQUEST));

        holder[0].expect(requestTo("https://api.onlinecompiler.io/api/run-tests/"))
                .andExpect(jsonPath("$.compiler").value("openjdk-25"))
                .andExpect(jsonPath("$.tests[0].name").value("Public 1"))
                .andExpect(jsonPath("$.tests[1].hidden").value(true))
                .andRespond(withSuccess(
                        """
                        {
                          "status": "completed",
                          "error": "",
                          "verdicts": [
                            {"name": "Public 1", "hidden": false, "verdict": "accepted", "passed": true, "output": "5", "error": "", "exit_code": 0, "time": "0.05"},
                            {"name": "Hidden 2", "hidden": true, "verdict": "wrong_answer", "passed": false, "output": "secret_actual", "error": "", "exit_code": 0, "time": "0.06"}
                          ]
                        }
                        """,
                        MediaType.APPLICATION_JSON));

        var result = provider.runTests(new CodeExecutionModels.TestSuiteRunRequest(
                "class Main {}",
                List.of(
                        new CodeExecutionModels.TestCaseInput("Public 1", "2 3", "5", false),
                        new CodeExecutionModels.TestCaseInput("Hidden 2", "secret_in", "secret_exp", true)),
                10));

        assertThat(result.verdicts()).hasSize(2);
        assertThat(result.verdicts().get(0).passed()).isTrue();
        assertThat(result.verdicts().get(1).hidden()).isTrue();
        assertThat(result.verdicts().get(1).passed()).isFalse();
        holder[0].verify();
    }

    @Test
    void concurrencyLimiterAllowsUpToFourConcurrentExecutions() throws Exception {
        OnlineCompilerProperties props = defaultEnabledProps();
        props.setMaxConcurrentExecutions(4);
        AtomicInteger active = new AtomicInteger(0);
        AtomicInteger maxObserved = new AtomicInteger(0);
        CountDownLatch allStarted = new CountDownLatch(4);

        RestClient.Builder builder = RestClient.builder().baseUrl(props.getBaseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
        server.expect(times(4), requestTo("https://api.onlinecompiler.io/api/run-code-sync/"))
                .andRespond(req -> {
                    int cur = active.incrementAndGet();
                    maxObserved.accumulateAndGet(cur, Math::max);
                    allStarted.countDown();
                    try {
                        allStarted.await();
                    } catch (InterruptedException ignored) {
                    }
                    active.decrementAndGet();
                    return withSuccess("{\"output\":\"ok\",\"status\":\"success\",\"exit_code\":0}", MediaType.APPLICATION_JSON)
                            .createResponse(req);
                });

        OnlineCompilerExecutionProvider provider = new OnlineCompilerExecutionProvider(props, builder.build());
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<CodeExecutionModels.CodeRunResult>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> provider.runSync(new CodeExecutionModels.CodeRunRequest("class Main {}", "", 10))));
            }
            for (Future<CodeExecutionModels.CodeRunResult> f : futures) {
                assertThat(f.get().stdout()).isEqualTo("ok");
            }
            assertThat(maxObserved.get()).isLessThanOrEqualTo(4);
        } finally {
            pool.shutdownNow();
        }
    }
}
