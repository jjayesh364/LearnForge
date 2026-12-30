package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.assessment.platform.audit.AuditService;
import com.assessment.platform.dto.StudentLearningDtos;
import com.assessment.platform.entity.AccountStatus;
import com.assessment.platform.entity.User;
import com.assessment.platform.entity.UserRole;
import com.assessment.platform.execution.CodeExecutionException;
import com.assessment.platform.execution.CodeExecutionModels;
import com.assessment.platform.execution.OnlineCompilerExecutionProvider;
import com.assessment.platform.execution.OnlineCompilerProperties;
import com.assessment.platform.repository.StudentLearningJdbcRepository;
import com.assessment.platform.security.ActorDbContextExecutor;
import com.assessment.platform.security.PlatformUserDetails;
import com.assessment.platform.service.StudentLearningService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.client.RestClient;

/**
 * Controlled live verification suite for OnlineCompiler.io Java 25 ({@code openjdk-25}).
 * Runs only when {@code ONLINECOMPILER_API_KEY} is present in the environment.
 * Never prints, logs, or exposes the API key, and never modifies Neon or production configuration.
 */
@Tag("live-onlinecompiler")
@EnabledIfEnvironmentVariable(named = "ONLINECOMPILER_API_KEY", matches = ".+")
class OnlineCompilerLiveVerificationTests {

    private static final AtomicInteger LIVE_CALLS = new AtomicInteger(0);
    private static OnlineCompilerExecutionProvider provider;
    private static String rawApiKey;

    @BeforeAll
    static void initProvider() {
        rawApiKey = System.getenv("ONLINECOMPILER_API_KEY");
        assertThat(rawApiKey).isNotBlank();

        OnlineCompilerProperties props = new OnlineCompilerProperties();
        props.setEnabled(true);
        props.setApiKey(rawApiKey);
        props.setBaseUrl("https://api.onlinecompiler.io");
        props.setCompiler("openjdk-25");
        props.setConnectTimeoutSeconds(10);
        props.setTimeoutSeconds(30);
        props.setExecutionTimeLimitSeconds(10);
        props.setMemoryLimitMb(512);
        props.setMaxTransientRetries(1);
        props.setMaxOutputBytes(65_536);

        provider = new OnlineCompilerExecutionProvider(props, RestClient.builder());
    }

    @AfterAll
    static void reportTotalCalls() {
        System.out.println("[LIVE-SUMMARY] Total live OnlineCompiler.io API calls executed: " + LIVE_CALLS.get());
    }

    private static CodeExecutionModels.CodeRunResult runLive(String name, String code, String stdin, int timeLimitSec) {
        pauseQuietly();
        int callNum = LIVE_CALLS.incrementAndGet();
        CodeExecutionModels.CodeRunResult res = provider.runSync(
                new CodeExecutionModels.CodeRunRequest(code, stdin, timeLimitSec));
        assertNoSecretLeak(res.stdout());
        assertNoSecretLeak(res.stderr());
        System.out.printf(
                "[LIVE-TEST #%d] %s | status=%s | exit=%s | time=%.3fs | mem=%.1fKB | trunc=%s | timeout=%s | memExceeded=%s%n",
                callNum, name, res.status(), res.exitCode(),
                res.executionTimeSeconds() != null ? res.executionTimeSeconds() : -1.0,
                res.memoryKb() != null ? res.memoryKb() : -1.0,
                res.outputTruncated(), res.timedOut(), res.memoryExceeded());
        return res;
    }

    private static CodeExecutionModels.TestSuiteRunResult runTestsLive(
            String name, String code, List<CodeExecutionModels.TestCaseInput> cases, int timeLimitSec) {
        pauseQuietly();
        int callNum = LIVE_CALLS.incrementAndGet();
        CodeExecutionModels.TestSuiteRunResult res = provider.runTests(
                new CodeExecutionModels.TestSuiteRunRequest(code, cases, timeLimitSec));
        assertNoSecretLeak(res.compilerOutput());
        System.out.printf(
                "[LIVE-TEST #%d] %s | suiteStatus=%s | verdicts=%d | trunc=%s%n",
                callNum, name, res.status(),
                res.verdicts() != null ? res.verdicts().size() : 0,
                res.outputTruncated());
        return res;
    }

    private static void pauseQuietly() {
        try {
            Thread.sleep(300L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void assertNoSecretLeak(String text) {
        if (text != null && rawApiKey != null && !rawApiKey.isBlank()) {
            assertThat(text).doesNotContain(rawApiKey);
        }
    }

    @Test
    void basicJavaExecutionAndJava25VersionConfirmation() {
        var hello = runLive("BASIC: Hello World + Java 25 version", """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println("Hello, LearnForge!");
                        System.out.println("JAVA_VERSION=" + System.getProperty("java.version"));
                        System.out.println("RUNTIME=" + Runtime.version());
                    }
                }
                """, "", 5);
        assertThat(hello.status()).isEqualTo("SUCCESS");
        assertThat(hello.exitCode()).isEqualTo(0);
        assertThat(hello.stdout()).contains("Hello, LearnForge!");
        assertThat(hello.stdout()).contains("JAVA_VERSION=25");
        System.out.println("[LIVE-JAVA-VERSION] " + hello.stdout().trim().replace("\n", " | "));

        var scanner = runLive("BASIC: Scanner input", """
                import java.util.Scanner;
                public class Main {
                    public static void main(String[] args) {
                        try (Scanner sc = new Scanner(System.in)) {
                            String name = sc.next();
                            int ver = sc.nextInt();
                            System.out.println("Scanner:" + name + ":" + ver);
                        }
                    }
                }
                """, "LearnForge 25\n", 5);
        assertThat(scanner.status()).isEqualTo("SUCCESS");
        assertThat(scanner.stdout().trim()).isEqualTo("Scanner:LearnForge:25");

        var br = runLive("BASIC: BufferedReader input", """
                import java.io.*;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
                        System.out.println("BR:" + br.readLine());
                    }
                }
                """, "LineOne\n", 5);
        assertThat(br.status()).isEqualTo("SUCCESS");
        assertThat(br.stdout().trim()).isEqualTo("BR:LineOne");

        var multi = runLive("BASIC: Multiple input values", """
                import java.util.Scanner;
                public class Main {
                    public static void main(String[] args) {
                        Scanner sc = new Scanner(System.in);
                        int n = sc.nextInt();
                        int sum = 0;
                        for (int i = 0; i < n; i++) sum += sc.nextInt();
                        System.out.println("SUM=" + sum);
                    }
                }
                """, "4\n10 20 30 40\n", 5);
        assertThat(multi.status()).isEqualTo("SUCCESS");
        assertThat(multi.stdout().trim()).isEqualTo("SUM=100");
    }

    @Test
    void javaLanguageFeatures() {
        var loopsArrays = runLive("LANG: Loops and Arrays", """
                public class Main {
                    public static void main(String[] args) {
                        int[] arr = {1, 2, 3, 4, 5};
                        int sum = 0;
                        for (int x : arr) sum += x;
                        int i = 0;
                        while (i < arr.length) { sum += arr[i++]; }
                        System.out.println("LOOPS_ARRAYS=" + sum);
                    }
                }
                """, "", 5);
        assertThat(loopsArrays.status()).isEqualTo("SUCCESS");
        assertThat(loopsArrays.stdout().trim()).isEqualTo("LOOPS_ARRAYS=30");

        var stringsMethods = runLive("LANG: Strings and Methods", """
                public class Main {
                    static String format(String s) {
                        return s.trim().toUpperCase().replace(" ", "_");
                    }
                    public static void main(String[] args) {
                        System.out.println(format("  java twenty five  "));
                    }
                }
                """, "", 5);
        assertThat(stringsMethods.status()).isEqualTo("SUCCESS");
        assertThat(stringsMethods.stdout().trim()).isEqualTo("JAVA_TWENTY_FIVE");

        var oop = runLive("LANG: Classes, Inheritance, Interfaces", """
                interface Describable { String describe(); }
                abstract class Shape { abstract int area(); }
                class Rect extends Shape implements Describable {
                    private final int w, h;
                    Rect(int w, int h) { this.w = w; this.h = h; }
                    @Override int area() { return w * h; }
                    @Override public String describe() { return "Rect(" + area() + ")"; }
                }
                public class Main {
                    public static void main(String[] args) {
                        Describable d = new Rect(3, 4);
                        System.out.println(d.describe());
                    }
                }
                """, "", 5);
        assertThat(oop.status()).isEqualTo("SUCCESS");
        assertThat(oop.stdout().trim()).isEqualTo("Rect(12)");

        var collections = runLive("LANG: ArrayList, HashMap, HashSet", """
                import java.util.*;
                public class Main {
                    public static void main(String[] args) {
                        List<String> list = new ArrayList<>(List.of("a", "b", "a"));
                        Set<String> set = new HashSet<>(list);
                        Map<String, Integer> map = new HashMap<>();
                        map.put("list", list.size());
                        map.put("set", set.size());
                        System.out.println(map.get("list") + "-" + map.get("set"));
                    }
                }
                """, "", 5);
        assertThat(collections.status()).isEqualTo("SUCCESS");
        assertThat(collections.stdout().trim()).isEqualTo("3-2");

        var exceptions = runLive("LANG: Exception handling", """
                class CustomAppException extends Exception {
                    CustomAppException(String m) { super(m); }
                }
                public class Main {
                    static void fail() throws CustomAppException { throw new CustomAppException("boom"); }
                    public static void main(String[] args) {
                        StringBuilder sb = new StringBuilder();
                        try {
                            fail();
                        } catch (CustomAppException e) {
                            sb.append("caught:").append(e.getMessage());
                        } finally {
                            sb.append(":finally");
                        }
                        System.out.println(sb);
                    }
                }
                """, "", 5);
        assertThat(exceptions.status()).isEqualTo("SUCCESS");
        assertThat(exceptions.stdout().trim()).isEqualTo("caught:boom:finally");
    }

    @Test
    void errorHandlingAndLargeOutputTruncation() {
        var syntaxErr = runLive("ERROR: Syntax error", """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println("missing semicolon")
                    }
                }
                """, "", 5);
        assertThat(syntaxErr.status()).isNotEqualTo("SUCCESS");

        var compileErr = runLive("ERROR: Compilation type mismatch", """
                public class Main {
                    public static void main(String[] args) {
                        int x = "not_an_int";
                        System.out.println(x);
                    }
                }
                """, "", 5);
        assertThat(compileErr.status()).isNotEqualTo("SUCCESS");

        var runtimeErr = runLive("ERROR: Runtime exception", """
                public class Main {
                    public static void main(String[] args) {
                        int x = 1 / 0;
                        System.out.println(x);
                    }
                }
                """, "", 5);
        assertThat(runtimeErr.status()).isNotEqualTo("SUCCESS");
        assertThat(runtimeErr.stderr()).contains("ArithmeticException");

        var nonZeroExit = runLive("ERROR: Non-zero exit code", """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println("exiting");
                        System.exit(42);
                    }
                }
                """, "", 5);
        assertThat(nonZeroExit.exitCode()).isEqualTo(42);
        assertThat(nonZeroExit.status()).isNotEqualTo("SUCCESS");

        var emptyInputErr = runLive("ERROR: Empty/invalid input", """
                import java.util.Scanner;
                public class Main {
                    public static void main(String[] args) {
                        Scanner sc = new Scanner(System.in);
                        System.out.println(Integer.parseInt(sc.nextLine()));
                    }
                }
                """, "", 5);
        assertThat(emptyInputErr.status()).isNotEqualTo("SUCCESS");

        var largeOut = runLive("ERROR: Large output truncation", """
                public class Main {
                    public static void main(String[] args) {
                        String line = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
                        for (int i = 0; i < 2000; i++) {
                            System.out.println(i + ":" + line);
                        }
                    }
                }
                """, "", 5);
        assertThat(largeOut.status()).isEqualTo("SUCCESS");
        assertThat(largeOut.outputTruncated()).isTrue();
    }

    @Test
    void executionLimitsAndProviderTimeout() {
        var infiniteLoop = runLive("LIMIT: Infinite loop timeout", """
                public class Main {
                    public static void main(String[] args) {
                        while (true) { }
                    }
                }
                """, "", 2);
        assertThat(infiniteLoop.status()).isNotEqualTo("SUCCESS");

        var withinLimit = runLive("LIMIT: Controlled execution within time limit", """
                public class Main {
                    public static void main(String[] args) throws Exception {
                        Thread.sleep(200);
                        System.out.println("DONE");
                    }
                }
                """, "", 5);
        assertThat(withinLimit.status()).isEqualTo("SUCCESS");
        assertThat(withinLimit.timedOut()).isFalse();

        var memoryTest = runLive("LIMIT: Controlled memory allocation (700MB vs 512MB limit)", """
                public class Main {
                    public static void main(String[] args) {
                        byte[] buf = new byte[700 * 1024 * 1024];
                        System.out.println("ALLOCATED=" + buf.length);
                    }
                }
                """, "", 5);
        assertThat(memoryTest.status()).isNotEqualTo("SUCCESS");

        // Provider HTTP read timeout test (minimum 5s HTTP timeout on 7s sleep)
        pauseQuietly();
        int callNum = LIVE_CALLS.incrementAndGet();
        OnlineCompilerProperties shortProps = new OnlineCompilerProperties();
        shortProps.setEnabled(true);
        shortProps.setApiKey(rawApiKey);
        shortProps.setBaseUrl("https://api.onlinecompiler.io");
        shortProps.setCompiler("openjdk-25");
        shortProps.setConnectTimeoutSeconds(5);
        shortProps.setTimeoutSeconds(5);
        shortProps.setExecutionTimeLimitSeconds(10);
        shortProps.setMaxTransientRetries(0);
        OnlineCompilerExecutionProvider shortProvider = new OnlineCompilerExecutionProvider(
                shortProps, RestClient.builder());

        assertThatThrownBy(() -> shortProvider.runSync(new CodeExecutionModels.CodeRunRequest("""
                public class Main {
                    public static void main(String[] args) throws Exception {
                        Thread.sleep(7000);
                        System.out.println("LATE");
                    }
                }
                """, "", 10)))
                .isInstanceOf(CodeExecutionException.class)
                .satisfies(ex -> {
                    CodeExecutionException ce = (CodeExecutionException) ex;
                    assertNoSecretLeak(ce.getMessage());
                    System.out.printf("[LIVE-TEST #%d] LIMIT: Provider HTTP timeout | category=%s%n",
                            callNum, ce.getCategory());
                    assertThat(ce.getCategory()).isIn(
                            CodeExecutionException.ErrorCategory.NETWORK_TIMEOUT,
                            CodeExecutionException.ErrorCategory.TRANSIENT_PROVIDER_ERROR);
                });
    }

    @Test
    void assessmentTestingAndSecurityChecks() {
        String addProgram = """
                import java.util.Scanner;
                public class Main {
                    public static void main(String[] args) {
                        Scanner sc = new Scanner(System.in);
                        System.out.println(sc.nextInt() + sc.nextInt());
                    }
                }
                """;
        String partialProgram = """
                import java.util.Scanner;
                public class Main {
                    public static void main(String[] args) {
                        Scanner sc = new Scanner(System.in);
                        int a = sc.nextInt();
                        int b = sc.nextInt();
                        System.out.println(a == 2 ? (a + b) : 999);
                    }
                }
                """;
        String wrongProgram = """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println("WRONG");
                    }
                }
                """;

        // Direct runTests for whitespace/newline behavior
        var wsSuite = runTestsLive("ASSESSMENT: Whitespace/newline difference", """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println("Hello ");
                    }
                }
                """, List.of(new CodeExecutionModels.TestCaseInput("Trailing space", "", "Hello", false)), 5);
        System.out.println("[LIVE-WHITESPACE] verdict=" + wsSuite.verdicts().get(0).verdict()
                + ", passed=" + wsSuite.verdicts().get(0).passed());

        // Service-level assessment tests (using live provider + mocked repo; no Neon DB touched)
        StudentLearningJdbcRepository repo = mock(StudentLearningJdbcRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        StudentLearningService service = new StudentLearningService(
                executorReturning(jdbc), repo, mock(AuditService.class), new ObjectMapper());
        service.setCodeExecutionProvider(provider);
        service.setAppJdbcTemplate(jdbc);

        UUID studentA = UUID.randomUUID();
        UUID studentB = UUID.randomUUID();
        UUID offeringId = UUID.randomUUID();
        UUID assessmentId = UUID.randomUUID();
        UUID chapterId = UUID.randomUUID();
        UUID problemId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID enrollmentId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID hidId = UUID.randomUUID();
        Instant now = Instant.now();

        when(repo.findVisibleAssessment(jdbc, assessmentId, "CODING")).thenReturn(Optional.of(
                new StudentLearningJdbcRepository.AssessmentRow(
                        assessmentId, versionId, chapterId, "CODING", "Add", "Add two numbers", 70, true, true, problemId)));
        when(repo.findStudentOffering(jdbc, offeringId)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentOfferingSummaryResponse(
                        offeringId, UUID.randomUUID(), "CSC2104", "OOP", "Sec A", "Fall 2026",
                        "ACTIVE", UUID.randomUUID(), versionId, 1, "PUBLISHED", enrollmentId,
                        "ACTIVE", now, null, null, 1, 1, null, true)));
        when(repo.findVisibleChapter(jdbc, versionId, chapterId, enrollmentId)).thenReturn(Optional.of(
                new StudentLearningJdbcRepository.ChapterRow(
                        chapterId, versionId, chapterId, 1, "Ch 1", "Summary", now, "INITIAL")));
        when(repo.isChapterUnlockedForStudent(any(), any())).thenReturn(true);
        when(repo.findCodingProblemWithPublicTestCases(jdbc, problemId)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentCodingProblemResponse(
                        problemId, chapterId, "Add", "Add two numbers", "class Main {}", 70, 5000, 256,
                        List.of(new StudentLearningDtos.StudentPublicTestCaseResponse(pubId, problemId, 1, "2 3", "5", 40)))));
        when(repo.listAllCodingTestCasesForProblem(jdbc, problemId)).thenReturn(List.of(
                new StudentLearningJdbcRepository.CodingTestCaseSpec(pubId, 1, true, "2 3", "5", 40),
                new StudentLearningJdbcRepository.CodingTestCaseSpec(hidId, 2, false, "7 8", "15", 60)));
        when(repo.mapPublicTestCaseResultsBySubmission(eq(jdbc), any())).thenReturn(java.util.Map.of());

        // 1) All tests passing (40 + 60 = 100%)
        UUID sub1 = UUID.randomUUID();
        UUID key1 = UUID.randomUUID();
        when(repo.enqueueCodingSubmission(eq(jdbc), eq(offeringId), eq(assessmentId), eq("Main.java"), any(), eq(key1)))
                .thenReturn(sub1);
        when(repo.findCodingSubmissionSummary(jdbc, sub1)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentCodingSubmissionSummaryResponse(
                        sub1, assessmentId, problemId, offeringId, UUID.randomUUID(), enrollmentId,
                        "Main.java", "QUEUED", 0, false, null, now, null, null, addProgram)));

        pauseQuietly();
        LIVE_CALLS.incrementAndGet();
        var allPass = service.submitCodingSolution(
                studentPrincipal(studentA), mock(HttpSession.class), offeringId, assessmentId,
                new StudentLearningDtos.SubmitCodingRequest("Main.java", addProgram, key1));
        assertThat(allPass.status()).isEqualTo("PASSED");
        assertThat(allPass.scorePercent()).isEqualTo(100);
        assertThat(allPass.passed()).isTrue();
        assertThat(allPass.publicTestCaseResults()).hasSize(1);
        assertNoSecretLeak(allPass.compilerOutput());
        System.out.println("[LIVE-ASSESSMENT] All pass -> status=" + allPass.status() + ", score=" + allPass.scorePercent());

        // 2) Some tests failing (Public 40 passes, Hidden 60 fails -> 40%, hidden masked)
        // Note: hidden expected is "15", input is "7 8"
        when(repo.listAllCodingTestCasesForProblem(jdbc, problemId)).thenReturn(List.of(
                new StudentLearningJdbcRepository.CodingTestCaseSpec(pubId, 1, true, "2 3", "5", 40),
                new StudentLearningJdbcRepository.CodingTestCaseSpec(hidId, 2, false, "7 8", "15", 60)));
        UUID sub2 = UUID.randomUUID();
        UUID key2 = UUID.randomUUID();
        when(repo.enqueueCodingSubmission(eq(jdbc), eq(offeringId), eq(assessmentId), eq("Main.java"), any(), eq(key2)))
                .thenReturn(sub2);
        when(repo.findCodingSubmissionSummary(jdbc, sub2)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentCodingSubmissionSummaryResponse(
                        sub2, assessmentId, problemId, offeringId, UUID.randomUUID(), enrollmentId,
                        "Main.java", "QUEUED", 0, false, null, now, null, null, partialProgram)));

        pauseQuietly();
        LIVE_CALLS.incrementAndGet();
        var partialPass = service.submitCodingSolution(
                studentPrincipal(studentA), mock(HttpSession.class), offeringId, assessmentId,
                new StudentLearningDtos.SubmitCodingRequest("Main.java", partialProgram, key2));
        assertThat(partialPass.status()).isEqualTo("FAILED");
        assertThat(partialPass.scorePercent()).isEqualTo(40);
        assertThat(partialPass.passed()).isFalse();
        assertThat(partialPass.publicTestCaseResults()).hasSize(1);
        assertThat(partialPass.publicTestCaseResults().get(0).passed()).isTrue();
        assertThat(partialPass.publicTestCaseResults().get(0).actualOutputExcerpt()).doesNotContain("999").doesNotContain("15");
        assertThat(partialPass.publicTestCaseResults().get(0).errorExcerpt()).isEmpty();
        assertThat(partialPass.compilerOutput() == null ? "" : partialPass.compilerOutput()).doesNotContain("999");
        assertThat(partialPass.compilerOutput() == null ? "" : partialPass.compilerOutput()).doesNotContain("7 8");
        assertNoSecretLeak(partialPass.toString());
        System.out.println("[LIVE-ASSESSMENT] Partial pass -> status=" + partialPass.status() + ", score=" + partialPass.scorePercent());

        // 3) Zero passing tests -> 0%
        UUID sub3 = UUID.randomUUID();
        UUID key3 = UUID.randomUUID();
        when(repo.enqueueCodingSubmission(eq(jdbc), eq(offeringId), eq(assessmentId), eq("Main.java"), any(), eq(key3)))
                .thenReturn(sub3);
        when(repo.findCodingSubmissionSummary(jdbc, sub3)).thenReturn(Optional.of(
                new StudentLearningDtos.StudentCodingSubmissionSummaryResponse(
                        sub3, assessmentId, problemId, offeringId, UUID.randomUUID(), enrollmentId,
                        "Main.java", "QUEUED", 0, false, null, now, null, null, wrongProgram)));

        pauseQuietly();
        LIVE_CALLS.incrementAndGet();
        var zeroPass = service.submitCodingSolution(
                studentPrincipal(studentA), mock(HttpSession.class), offeringId, assessmentId,
                new StudentLearningDtos.SubmitCodingRequest("Main.java", wrongProgram, key3));
        assertThat(zeroPass.status()).isEqualTo("FAILED");
        assertThat(zeroPass.scorePercent()).isEqualTo(0);
        assertThat(zeroPass.passed()).isFalse();
        System.out.println("[LIVE-ASSESSMENT] Zero pass -> status=" + zeroPass.status() + ", score=" + zeroPass.scorePercent());

        // 4) Security: Student B cannot access Student A's submission
        when(repo.findCodingSubmissionSummary(jdbc, sub1)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getCodingSubmissionDetail(
                studentPrincipal(studentB), mock(HttpSession.class), sub1))
                .isInstanceOf(AccessDeniedException.class);
        System.out.println("[LIVE-SECURITY] Cross-student submission access denied as expected.");
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ActorDbContextExecutor> executorReturning(JdbcTemplate jdbc) {
        ActorDbContextExecutor executor = mock(ActorDbContextExecutor.class);
        when(executor.inStudentReadTx(any(), any(), any())).thenAnswer(inv -> {
            Function<JdbcTemplate, ?> cb = inv.getArgument(2);
            return cb.apply(jdbc);
        });
        when(executor.inStudentWriteTx(any(), any(), any())).thenAnswer(inv -> {
            Function<JdbcTemplate, ?> cb = inv.getArgument(2);
            return cb.apply(jdbc);
        });
        ObjectProvider<ActorDbContextExecutor> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(executor);
        return provider;
    }

    private static PlatformUserDetails studentPrincipal(UUID userId) {
        return new PlatformUserDetails(new User(
                userId, "Demo Student", "demo.student@learnforge.edu", "hash",
                UserRole.STUDENT, AccountStatus.ACTIVE, false));
    }
}
