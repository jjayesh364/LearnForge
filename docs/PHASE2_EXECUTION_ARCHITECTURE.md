# Phase 2 — Task 0/1: Java Execution Worker Architecture & Security Design

**Document Status:** Approved Architecture & Security Design — **Implementation Has Not Started**  
**Project:** `D:\CollegePlatform\learnforge-platform`  
**Phase 1 Baseline:** Commit `be06efe` (Tag `phase-1-complete`)  
**Target Pilot Scale:** 10 concurrent students (scalable path to larger cohorts)  
**Target Student Language:** Java 21 LTS only  

> **Strict Design & Status Notice:** **Phase 2 implementation has not started.** This document captures architecture, security design, and approved design decisions only. No application source code, database migrations, or Docker configurations have been modified.  
> **Strict Security Boundary:** No student-submitted Java code is executed inside the Spring Boot API JVM or via `ProcessBuilder` against the host OS. All compilation and execution occur exclusively inside ephemeral, non-networked, non-root, capability-dropped Linux containers orchestrated by an isolated `execution-worker` service.

---

## Approved Design Decisions

The following four architectural decisions have been formally approved for Phase 2 implementation:

### 1. Java Submission Format
- **Single-File Submission Only:** Students submit a single Java 21 source file.
- **Required Filename & Class:** The submitted file must be named `Main.java` and declare `public class Main` with `public static void main(String[] args)`.
- **I/O Contract:** Programs read test input from standard input (`System.in` / `stdin`) and write answers to standard output (`System.out` / `stdout`).
- **Deferred Scope:** Multi-file Java submissions are deferred to a future phase.

### 2. Code Editor
- **CodeMirror 6:** Use CodeMirror 6 with Java syntax highlighting.
- **Self-Hosted Assets & CSP Compliance:** Bundle all CodeMirror 6 editor assets locally within the Vite frontend build (zero external CDNs, zero `'unsafe-inline'` or `'unsafe-eval'`), preserving the application's strict Content Security Policy (`script-src 'self'`, `style-src 'self'`).
- **Deferred Integration:** Integrate CodeMirror 6 into the existing React 18 frontend in Phase 2 Milestone 3 (M3).

### 3. Production Infrastructure
- **Production Runtime:** Dedicated **Ubuntu 24.04 LTS Linux VPS** running **Docker Engine** for isolated sandbox container execution.
- **Local Development:** **Windows Docker Desktop** for local development parity (`$0` cloud cost).
- **Process Isolation:** Keep `execution-worker` strictly isolated from the Spring Boot REST API (no Docker socket mounted in the API process).
- **Hosting Constraint:** Do not assume free-tier PaaS providers support secure Docker container orchestration.

### 4. Coding Assessment Scoring
- **Weighted Partial Scoring:** Each test case in `coding_test_cases` carries a configurable positive integer `weight` (`weight >= 1`). Problems require at least one active test case (`totalWeight = SUM(weight) > 0`).
- **Normalization & Rounding Rules:**
  - `earnedWeight = SUM(test_case.weight)` across all test cases with `outcome = 'PASSED'`.
  - Percentage score is normalized to an integer `[0, 100]` using `HALF_UP` integer arithmetic to avoid floating-point drift:
    `scorePercent = (int) ((earnedWeight * 200L + totalWeight) / (2L * totalWeight))`
  - Passing threshold check: `passed = (scorePercent >= passingScorePercent)` (where `passingScorePercent` is configurable per problem from `1` to `100`).
- **Visibility & Confidentiality:**
  - Hidden test inputs and expected answers must **never** reach the student browser.
  - Detailed per-test-case records (including internal outputs/errors for diagnostics) are preserved internally in PostgreSQL for authorized `FACULTY` and `ADMIN` access only.

---

## 1. Architecture Diagram

```
+-----------------------------------------------------------------------------------+
| Student / Faculty Browser (HTTPS + SameSite=Lax HttpOnly Session + X-XSRF-TOKEN)  |
+-----------------------------------------+-----------------------------------------+
                                          | /api/v1/*
                                          v
+-----------------------------------------------------------------------------------+
| Spring Boot REST API ("assessment-platform-backend", No Docker Socket Access)     |
|  - SecurityFilterChain + ActiveUserValidationFilter + RateLimitFilter             |
|  - CodingSubmissionController -> CodingSubmissionService (ownership + idempotency)|
|  - TestCaseAuthorizationFilter: never serializes is_public=false rows to students |
+--------------------+--------------------------------------------------------------+
                     | ACID Transaction (submission + execution_jobs)
                     v
+-----------------------------------------------------------------------------------+
| PostgreSQL 16 (Flyway-Managed)                                                    |
|  - coding_problems, coding_test_cases (public & hidden)                           |
|  - coding_submissions, coding_test_case_results                                   |
|  - execution_jobs (SKIP LOCKED queue + lease/heartbeat + attempt_count)           |
|  - audit_logs, users, spring_session                                              |
+--------------------+--------------------------------------------------------------+
                     | Least-privilege DB role (worker_runner: no access to sessions/users creds)
                     v
+-----------------------------------------------------------------------------------+
| Isolated Execution Worker Process / Container ("execution-worker")                |
|  - Polls execution_jobs via FOR UPDATE SKIP LOCKED + Lease Monitor                |
|  - Streams source in & stdin per test case; reads bounded stdout/stderr in memory |
|  - Rewrites/sanitizes internal paths; compares outputs in worker memory (not container)|
|  - Updates coding_test_case_results & coding_submissions + audit_logs             |
+--------------------+--------------------------------------------------------------+
                     | Local Docker Engine Unix Socket / Rootless Runtime API
                     v
+-----------------------------------------------------------------------------------+
| Ephemeral Sandbox Container (1 container per execution, deleted immediately)      |
|  Image: eclipse-temurin:21-jdk-noble@sha256:<pinned-immutable-digest>             |
|  --network=none | --read-only | --user 65534:65534 | --cap-drop=ALL             |
|  --security-opt no-new-privileges:true | seccomp + AppArmor                       |
|  --cpus=0.5 | --memory=256m --memory-swap=256m | --pids-limit=64                  |
|  --tmpfs /workspace:rw,noexec,nosuid,nodev,size=32m (destroyed on container rm)   |
+-----------------------------------------------------------------------------------+
```

### Queue Technology Evaluation: PostgreSQL-Backed Queue vs. Redis (10-Student Pilot)

| Criterion | PostgreSQL `execution_jobs` (`SKIP LOCKED`) — **Selected for Pilot** | Redis (Streams / BullMQ / Redisson) |
| :--- | :--- | :--- |
| **Operational Complexity** | **Minimal:** Reuses existing PostgreSQL 16 service; zero new brokers, backups, or auth configs. | Requires deploying, securing, persisting (`AOF`/`RDB`), and monitoring an additional stateful service. |
| **Transactional Atomicity** | **Native ACID:** Inserting `coding_submissions` and `execution_jobs` commits atomically. Zero lost jobs or orphan records. | Requires Outbox + CDC or polling fallback to avoid dual-write race conditions. |
| **Concurrency & Crash Recovery** | `FOR UPDATE SKIP LOCKED` + `locked_until` lease handles multi-worker claiming and stale-worker crash recovery cleanly. | Supports consumer groups (`XACK`/`XCLAIM`), adding complexity unnecessary at 10-student load. |
| **Hosting Cost & Dev Parity** | **$0 incremental cost** on local Windows Docker Compose and single-VM Linux production. | Adds memory overhead and paid add-on cost on managed hosts. |
| **Scale Path** | Supports ~10–100+ concurrent students cleanly behind a `JobQueuePort` interface; swappable to Redis Streams in Phase 3+ if throughput demands it. | Preferred when submission throughput exceeds ~50–100 jobs/sec across many worker nodes. |

---

## 2. Component Responsibilities

| Component | Trust Level | Responsibilities | Explicit Restrictions |
| :--- | :--- | :--- | :--- |
| **React SPA (`frontend`)** | Untrusted Client | Self-hosted CodeMirror 6 Java editor (`Main.java`), submission trigger, status polling (exponential backoff / React Query), public sample test diff viewer, aggregate hidden test pass counts and weighted score display. | Never receives hidden test `input`, hidden `expected_output`, or hidden `actual_output`. |
| **Spring Boot REST API** | Trusted Control Plane | Auth/RBAC/CSRF, rate limiting submission bursts, input validation (`Main.java` filename, byte size, `public class Main` check), persisting `coding_submissions` + `execution_jobs`, serving sanitized results. | **No Docker socket mount**, **no `ProcessBuilder`**, **no container management** inside API process. |
| **PostgreSQL 16** | Trusted Persistence & Queue | Durable storage for problems, public/hidden tests, submissions, per-case results, `audit_logs`, and `execution_jobs` queue state (`SKIP LOCKED`). | Worker DB credentials restricted via PostgreSQL role grants (cannot `UPDATE users` passwords or read `spring_session`). |
| **`execution-worker` Service** | Privileged Orchestrator (Isolated from HTTP) | Claims jobs, creates ephemeral sandbox container via Docker Engine API (never shell commands), enforces hard wall-clock deadlines, streams source + per-case stdin, captures bounded stdout/stderr, grades outputs in worker memory, destroys containers in `finally`. | Does **not** execute student code inside its own JVM; never exposes host env vars or DB credentials to container. |
| **Ephemeral Java 21 Sandbox** | Completely Untrusted Zone | Compiles `.java` sources (`javac -proc:none`) and runs `Main` against stdin per test case inside locked-down Linux namespaces/cgroups. | No network, no host mounts, no Docker socket, no root privileges, no persistent storage, no expected test outputs on disk. |

---

## 3. Submission Sequence Diagram

```mermaid
sequenceDiagram
    autonumber
    actor Student
    participant SPA as React SPA
    participant API as Spring Boot API
    participant DB as PostgreSQL 16
    participant Worker as execution-worker
    participant Sandbox as Ephemeral Java 21 Container

    Student->>SPA: Click Submit (Main.java + Idempotency-Key)
    SPA->>API: POST /api/v1/student/coding-tests/{testId}/submissions (Cookie + X-XSRF-TOKEN)
    API->>API: Verify STUDENT role, active session, enrollment, size/filename rules
    API->>DB: BEGIN TX: Check active submission limit + Idempotency-Key
    API->>DB: INSERT coding_submissions (QUEUED) + INSERT execution_jobs (PENDING) + audit_logs
    API-->>SPA: 202 Accepted { submissionId, status: QUEUED }

    loop Worker Poll / Claim (every 250ms or NOTIFY wakeup)
        Worker->>DB: SELECT ... FROM execution_jobs WHERE status='PENDING' FOR UPDATE SKIP LOCKED
        DB-->>Worker: Claim job (lease locked_until = NOW + 45s)
    end

    Worker->>DB: UPDATE coding_submissions SET status='COMPILING'
    Worker->>DB: Fetch Main.java & ordered coding_test_cases (public + hidden)
    Worker->>Sandbox: docker create (digest-pinned Java 21, net=none, ro root, cap-drop=ALL)
    Worker->>Sandbox: Stream Main.java to /workspace/src & start javac (-proc:none)
    alt Compilation Fails
        Sandbox-->>Worker: Exit != 0 + bounded stderr (<= 16 KB)
        Worker->>Sandbox: docker rm -f (cleanup)
        Worker->>DB: UPDATE coding_submissions (COMPILATION_ERROR, sanitized compilerOutput)
    else Compilation Succeeds
        Worker->>DB: UPDATE coding_submissions SET status='RUNNING'
        loop For Each Test Case (Public First, then Hidden)
            Worker->>DB: Check cancel_requested flag
            Worker->>Sandbox: Exec/run java Main with test input piped to stdin (2s wall-clock cap)
            Sandbox-->>Worker: Bounded stdout (<= 64 KB) + stderr (<= 16 KB) + exit code / time
            Worker->>Worker: Compare trimmed/normalized stdout vs expected_output in Worker memory
            Worker->>DB: INSERT coding_test_case_results (passed, outcome, elapsedMs; withhold hidden outputs from students)
        end
        Worker->>Sandbox: docker rm -f (always in finally)
        Worker->>DB: Compute weighted score_percent & passed -> UPDATE coding_submissions (PASSED/FAILED/TLE/MLE/RE) + audit_logs
    end

    loop SPA Polling (while QUEUED / COMPILING / RUNNING)
        SPA->>API: GET /api/v1/student/submissions/{submissionId}
        API->>DB: Verify student_user_id == principal.id; omit hidden test inputs/outputs
        API-->>SPA: 200 OK { status, scorePercent, publicResults, hiddenSummary }
    end
```

### Submission Lifecycle & Operational Policies

- **Allowed Status Transitions:**
  - `QUEUED -> COMPILING | CANCELLED | SYSTEM_ERROR`
  - `COMPILING -> RUNNING | COMPILATION_ERROR | TIME_LIMIT_EXCEEDED | MEMORY_LIMIT_EXCEEDED | CANCELLED | SYSTEM_ERROR`
  - `RUNNING -> PASSED | FAILED | TIME_LIMIT_EXCEEDED | MEMORY_LIMIT_EXCEEDED | RUNTIME_ERROR | CANCELLED | SYSTEM_ERROR`
- **Duplicate-Submission & Burst Controls:**
  - Optional `Idempotency-Key` header prevents double-clicks/network retries from creating duplicate submissions.
  - Partial unique index enforces **at most 1 non-terminal (`QUEUED`/`COMPILING`/`RUNNING`) submission per `(student_user_id, coding_test_id)`** -> returns `409 SUBMISSION_IN_PROGRESS`.
  - Per-student sliding-window submission limit (e.g., max `6` submissions per minute).
- **Retries, Timeouts & Cancellation:**
  - Only infrastructure/lease-expiry failures (`SYSTEM_ERROR` or `locked_until < NOW()`) retry automatically up to `max_attempts = 2`. Compilation, TLE, MLE, and wrong answers never retry.
  - Compile timeout: `10 s`; per-test-case timeout: `2 s` (configurable per problem up to `5 s`); total job hard ceiling: `30 s`.
  - Cancellation (`POST /api/v1/student/submissions/{id}/cancel`): if `QUEUED`, marks job/submission `CANCELLED` atomically; if `COMPILING`/`RUNNING`, sets `cancel_requested = true`, causing the worker to abort at the next checkpoint, kill the container (`docker rm -f`), and mark `CANCELLED`.

---

## 4. Sandbox Security Configuration

Every student execution runs in a **newly created, single-use container** invoked via the Docker Engine API with explicit typed parameters (**zero shell interpolation**).

| Control | Exact Container Configuration | Security Rationale |
| :--- | :--- | :--- |
| **Base Image Pinning** | `eclipse-temurin:21-jdk-noble@sha256:<immutable-digest>` | Prevents mutable tag substitution (`:latest`, `:21`) and supply-chain drift. |
| **Non-Root Execution** | `--user 65534:65534` (`nobody:nogroup`) | Student process holds zero root UID/GID privileges inside container. |
| **Privilege Escalation** | `--privileged=false`, `--security-opt no-new-privileges:true` | Blocks setuid binaries and capability elevation even if binaries exist in image. |
| **Linux Capabilities** | `--cap-drop=ALL` | Removes `NET_RAW`, `SYS_ADMIN`, `SYS_PTRACE`, `CHOWN`, etc. |
| **Network Isolation** | `--network=none` | Disables all TCP/UDP/ICMP sockets, DNS exfiltration, and localhost/metadata (`169.254.169.254`) access. |
| **Root Filesystem** | `--read-only` | Immutable container image layers; student code cannot overwrite system libraries or `/etc`. |
| **Restricted Workspace** | `--tmpfs /workspace:rw,noexec,nosuid,nodev,size=32m,uid=65534,gid=65534`<br>`--tmpfs /tmp:rw,noexec,nosuid,nodev,size=16m,uid=65534,gid=65534` | `noexec` prevents dropping and executing native ELF binaries while still letting `/opt/java/.../java` load `.class` bytecode. Tight memory-backed quota prevents disk-fill DoS. |
| **Host & Socket Isolation** | **Zero host bind mounts** (`-v` prohibited for host paths and `/var/run/docker.sock`) | Student code cannot read host files, worker config, or access Docker Engine. |
| **Syscall & MAC Hardening** | `--security-opt seccomp=/etc/learnforge/seccomp-java-sandbox.json`<br>`--security-opt apparmor=docker-default` (Linux prod) | Seccomp allowlist blocks `ptrace`, `bpf`, `mount`, `kexec_load`, `unshare`, `clone(CLONE_NEW*)`; AppArmor adds mandatory access control on Linux hosts. |
| **CPU, RAM, PID & File Limits** | `--cpus=0.5`, `--memory=256m`, `--memory-swap=256m`, `--pids-limit=64`, `--ulimit nofile=64:64`, `--ulimit fsize=4194304` | Equal `--memory` and `--memory-swap` disables swap thrashing (OOM -> exit `137`); `pids-limit=64` halts fork/thread bombs while allowing single-core JVM SerialGC. |
| **Environment & JVM Flags** | Clear all host env vars (`--env LANG=C.UTF-8`); JVM flags: `-Xmx128m -Xms32m -XX:+UseSerialGC -XX:ActiveProcessorCount=1 -XX:-UsePerfData` | Prevents leaking host env vars; bounds JVM heap cleanly below container 256m OOM ceiling; disables `/tmp/hsperfdata` overhead. |
| **Compiler Hardening** | `javac -proc:none -encoding UTF-8 -d /workspace/out ...` | Disables annotation processors (`-proc:none`) so malicious code cannot execute during compilation. |
| **Cleanup Guarantee** | Container stopped & removed (`docker rm -f <id>`) in `finally` + startup orphan reaper (`label=assessment.sandbox=true`) | Prevents zombie containers, leaked tmpfs RAM, and stale artifacts across executions. |

### Java 21 Execution & Submission Format Rules
- **Accepted Entry Point:** Single-file submission (`Main.java`) declaring `public class Main` with `public static void main(String[] args)`. Multi-file submissions are deferred.
- **File Rules:** Accepts exactly one source file named `Main.java` (max `64 KB`). Any extra files, subdirectories, or path separators (`/`, `\`, `..`) are rejected at API validation.
- **Package Rule:** Disallow `package` declarations so `java -cp /workspace/out Main` executes uniformly via standard input (`stdin`) and standard output (`stdout`).
- **Bounded Output & Path Sanitization:** Worker reads stdout (`64 KB` max) and stderr (`16 KB` max) via bounded byte buffers, immediately terminating the run if output spam exceeds `256 KB` raw stream limit. Compiler/runtime messages strip `/workspace/src/` prefixes and never include host paths.

### Hidden Test Protection Strategy
- **Zero Expected Outputs in Container:** Expected outputs **never enter the sandbox container**; the worker evaluates `actualStdout` against `expectedOutput` inside worker memory after execution.
- **Stdin-Only Injection:** Each test case executes as an independent sub-invocation (`docker exec` with `--user 65534:65534` / piped stdin) rather than placing `test_cases/*.txt` files inside `/workspace`. Student code calling `Files.list(...)` or `new File(".").list()` sees only its own compiled `.class` files.

---

## 5. API Proposal (`/api/v1`)

All endpoints require HTTPS (in `prod`), `HttpOnly` session authentication, CSRF `X-XSRF-TOKEN` validation on mutating verbs, and strict server-side RBAC.

### Student Endpoints (`ROLE_STUDENT`)

| Method | Path | Request / Query | Response & Authorization Rules |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/student/coding-tests/{testId}` | — | Verifies chapter unlock + student enrollment. Returns problem statement, limits, allowed template, and **only `is_public = true` sample test cases** (`expectedOutput` omitted for hidden tests). |
| `POST` | `/api/v1/student/coding-tests/{testId}/submissions` | Header: optional `Idempotency-Key`<br>Body: `{ fileName: "Main.java", sourceCode }` | Validates unlocked chapter, active non-locked user, `<= 1` active submission, `Main.java` & `64 KB` cap. Enqueues job (`202 Accepted` `{ submissionId, status: "QUEUED" }`). |
| `GET` | `/api/v1/student/submissions/{submissionId}` | — | Verifies `submission.studentUserId == principal.userId` (returns `404`/`403` otherwise). Returns status, score, compiler error (sanitized, `<= 16 KB`), full `publicTestResults`, and **redacted `hiddenTestResults`** (`testCaseIndex`, `outcome`, `passed`, `executionTimeMs` only — no hidden inputs/outputs). |
| `GET` | `/api/v1/student/coding-tests/{testId}/submissions` | `page`, `size` | Lists only the authenticated student's own historical submissions for that coding test. |
| `POST` | `/api/v1/student/submissions/{submissionId}/cancel` | — | Verifies ownership; cancels `QUEUED` or signals abort for `COMPILING`/`RUNNING`. |

### Faculty & Admin Endpoints (`ROLE_FACULTY` / `ROLE_ADMIN`)

| Method | Path | Required Role | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/faculty/coding-tests/{testId}/test-cases` | `FACULTY` (course owner) / `ADMIN` | Creates public or hidden test case (`input`, `expectedOutput`, `isPublic`, `weight`, `orderIndex`); validated sizes (`<= 64 KB`). |
| `GET` | `/api/v1/faculty/coding-tests/{testId}/submissions` | `FACULTY` (course owner) / `ADMIN` | Views student submission history, `Main.java` code, weighted scores, and detailed per-test-case outcomes (including hidden tests) for authored courses. |
| `GET` | `/api/v1/admin/execution-jobs` | `ADMIN` | Operational view of queue depth, job leases, `SYSTEM_ERROR` counts, and worker health (no student code leaked to unauthorized users). |

### Output & Result Size Limits

| Artifact | Hard Cap | Enforcement Point |
| :--- | :--- | :--- |
| Submitted source payload | `64 KB` max (single `Main.java` file) | Bean Validation + API request guard |
| Test case `input` / `expected_output` | `64 KB` per case (max `25` cases per coding test) | Faculty authoring validation + DB `CHECK` |
| Compiler diagnostics (`compiler_output`) | `16 KB` stored/returned | Worker bounded stream reader |
| Public test `actual_stdout` / `stderr` | `16 KB` stored per case (`64 KB` raw read limit) | Worker bounded stream reader |
| Hidden test `actual_stdout` / `stderr` | Stored internally up to `16 KB` for authorized `FACULTY`/`ADMIN` diagnostics only; **never serialized to student DTOs** | `CodingSubmissionMapper` + API DTO projection |

### Proposed Audit Events (Added to Phase 2 `AuditAction`)
- `CODING_SUBMISSION_CREATED` (records `submissionId`, `codingTestId`, `fileCount`, IP)
- `CODING_SUBMISSION_CANCELLED` (records `submissionId`, actor IP)
- `CODING_EXECUTION_COMPLETED` (records `submissionId`, `status`, `scorePercent`, `passedCount`, `totalCount`)
- `CODING_EXECUTION_SYSTEM_ERROR` (records `submissionId`, `jobId`, sanitized failure class — triggers admin operational alert)
- `CODING_TEST_CASE_MODIFIED` (records `codingTestId`, `testCaseId`, `isPublic`)

*(Sensitive fields such as raw source code, hidden inputs, and hidden expected outputs are excluded from `audit_logs.details`.)*

---

## 6. Database Entity Proposal (Design Only — Do Not Create Migrations Yet)

All tables follow Phase 1 PostgreSQL conventions (`UUID` primary keys, `TIMESTAMP WITH TIME ZONE`, explicit foreign keys, `CHECK` constraints, and targeted indexes).

| Proposed Table | Core Columns | Key Constraints & Indexes |
| :--- | :--- | :--- |
| `coding_problems` | `id (UUID PK)`, `chapter_id (UUID FK, future Phase 2)`, `title (VARCHAR 200)`, `prompt_markdown (TEXT)`, `starter_code (TEXT)`, `passing_score_percent (INT)`, `time_limit_ms (INT DEFAULT 2000)`, `memory_limit_mb (INT DEFAULT 256)`, `created_by_user_id (UUID FK -> users.id)`, `created_at`, `updated_at` | `CHECK (time_limit_ms BETWEEN 500 AND 10000)`, `CHECK (memory_limit_mb BETWEEN 128 AND 512)`, `CHECK (passing_score_percent BETWEEN 1 AND 100)` |
| `coding_test_cases` | `id (UUID PK)`, `problem_id (UUID FK -> coding_problems.id ON DELETE CASCADE)`, `case_order (INT)`, `is_public (BOOLEAN NOT NULL)`, `input_data (TEXT NOT NULL)`, `expected_output (TEXT NOT NULL)`, `weight (INT NOT NULL DEFAULT 1)`, `created_at` | `UNIQUE (problem_id, case_order)`, `CHECK (weight > 0)`, `CHECK (OCTET_LENGTH(input_data) <= 65536 AND OCTET_LENGTH(expected_output) <= 65536)`, `INDEX (problem_id, is_public, case_order)` |
| `coding_submissions` | `id (UUID PK)`, `problem_id (UUID FK -> coding_problems.id)`, `student_user_id (UUID FK -> users.id)`, `idempotency_key (VARCHAR 100)`, `file_name (VARCHAR 64 NOT NULL DEFAULT 'Main.java')`, `source_code (TEXT NOT NULL)`, `status (VARCHAR 30 NOT NULL)`, `compiler_output (TEXT)`, `passed_count (INT DEFAULT 0)`, `total_count (INT DEFAULT 0)`, `earned_weight (INT DEFAULT 0)`, `total_weight (INT DEFAULT 0)`, `score_percent (INT DEFAULT 0)`, `passed (BOOLEAN NOT NULL DEFAULT FALSE)`, `submitted_at`, `started_at`, `completed_at` | `CHECK (file_name = 'Main.java')`, `CHECK (OCTET_LENGTH(source_code) <= 65536)`, `CHECK (status IN ('QUEUED','COMPILING','RUNNING','PASSED','FAILED','COMPILATION_ERROR','TIME_LIMIT_EXCEEDED','MEMORY_LIMIT_EXCEEDED','RUNTIME_ERROR','CANCELLED','SYSTEM_ERROR'))`, partial `UNIQUE (student_user_id, problem_id) WHERE status IN ('QUEUED','COMPILING','RUNNING')`, partial `UNIQUE (student_user_id, problem_id, idempotency_key) WHERE idempotency_key IS NOT NULL`, `INDEX (student_user_id, problem_id, submitted_at DESC)` |
| `execution_jobs` | `id (UUID PK)`, `submission_id (UUID FK -> coding_submissions.id ON DELETE CASCADE)`, `status (VARCHAR 20 NOT NULL)`, `attempt_count (INT NOT NULL DEFAULT 0)`, `max_attempts (INT NOT NULL DEFAULT 2)`, `cancel_requested (BOOLEAN NOT NULL DEFAULT FALSE)`, `worker_id (VARCHAR 100)`, `locked_until (TIMESTAMPTZ)`, `last_error_code (VARCHAR 60)`, `created_at`, `updated_at` | `UNIQUE (submission_id)`, `CHECK (status IN ('PENDING','LEASED','COMPLETED','DEAD_LETTER','CANCELLED'))`, `INDEX (status, created_at) WHERE status IN ('PENDING','LEASED')` |
| `coding_test_case_results` | `id (UUID PK)`, `submission_id (UUID FK -> coding_submissions.id ON DELETE CASCADE)`, `test_case_id (UUID FK -> coding_test_cases.id)`, `case_order (INT NOT NULL)`, `is_public (BOOLEAN NOT NULL)`, `weight (INT NOT NULL)`, `outcome (VARCHAR 30 NOT NULL)`, `passed (BOOLEAN NOT NULL)`, `execution_time_ms (INT)`, `actual_output_excerpt (VARCHAR 16384)`, `error_excerpt (VARCHAR 16384)` | `UNIQUE (submission_id, test_case_id)`, `CHECK (weight > 0)`, `CHECK (outcome IN ('PASSED','WRONG_ANSWER','TIME_LIMIT_EXCEEDED','MEMORY_LIMIT_EXCEEDED','RUNTIME_ERROR','SKIPPED'))`, `INDEX (submission_id, case_order)` *(Note: `actual_output_excerpt` & `error_excerpt` are persisted internally for authorized `FACULTY`/`ADMIN` inspection only and **must never be serialized in student DTOs when `is_public = false`**)* |

---

## 7. Threat Model & Risk Matrix

| ID | Threat / Attack Scenario | Severity | Implemented Design Mitigation | Residual Risk |
| :--- | :--- | :--- | :--- | :--- |
| **T1** | **Container Escape:** Student exploits kernel syscall (`bpf`, `ptrace`, `unshare`, dirty pipe) or setuid binary to compromise host/worker. | **Critical** | `--cap-drop=ALL`, `--security-opt no-new-privileges:true`, custom seccomp allowlist, AppArmor (`docker-default`), non-root `65534:65534`, `--read-only` rootfs, zero host mounts, pinned base image digest. | Kernel 0-day in shared host kernel (mitigated further in future phases via gVisor `runsc` or Firecracker microVMs). |
| **T2** | **Docker Socket Compromise:** Student attempts to talk to `/var/run/docker.sock` or host API to launch privileged containers. | **Critical** | Docker socket is mounted **only** into `execution-worker` (never mounted into sandbox containers and never mounted into Spring Boot API). | If `execution-worker` itself has an RCE bug before/after container invocation, attacker could reach Docker socket. Mitigated by running zero student code in worker JVM and avoiding shell interpolation. |
| **T3** | **Resource Exhaustion / Fork Bomb / Disk & Memory DoS:** `while(true) new Thread(...).start()`, `byte[500MB]`, infinite stdout loop, `/tmp` file fill. | **High** | `--pids-limit=64`, `--memory=256m --memory-swap=256m`, `--cpus=0.5`, bounded `tmpfs` (`32m`/`16m`, `noexec`), `--ulimit fsize=4m`, hard wall-clock timer + `docker rm -f`, bounded stdout/stderr reader (`64 KB`/`16 KB`), max worker concurrency cap. | Brief CPU spike during concurrent burst; capped at host core budget. |
| **T4** | **Hidden Test Case Leakage:** Student code reads `/tests` on disk, or prints hidden `stdin` and inspects `actualOutput` in API response, or enumerates faculty endpoints. | **High** | Expected outputs never enter the container; inputs streamed over `stdin` only (no test files on disk); student `GET /submissions/{id}` **omits `input`, `expectedOutput`, `actualOutput`, and `stderr` for all hidden test cases**; role checks block faculty endpoints. | Side-channel timing/exit-code inference reveals pass/fail per hidden case (expected for grading feedback). |
| **T5** | **Network Exfiltration & SSRF:** Student code opens outbound connection to leak problem/code or probes `169.254.169.254` / `postgres:5432` / API `:8081`. | **High** | `--network=none` removes all network interfaces except container loopback. | None for network transport when `--network=none` is active. |
| **T6** | **Malicious Compile-Time Execution (`javac`):** Student crafts annotation processor or compiler plugin flags to execute code during compilation. | **Medium** | `javac` executes **inside the same isolated sandbox container** with `-proc:none` and hardcoded `List<String>` CLI flags (no user-supplied compiler flags). | Bounded identically to runtime execution inside the ephemeral sandbox. |
| **T7** | **API-to-Worker / Cross-Student IDOR:** Student queries or cancels another student's submission, or submits multiple concurrent floods. | **Medium** | Mandatory ownership check (`submission.studentUserId == principal.userId`), partial unique index on active submissions, per-student rate limit. | None once ownership tests cover cross-student access (`403`/`404`). |

---

## 8. Resource Budget for 10 Concurrent Students

### Per-Execution & Concurrent Pilot Limits
- **Host Target (Pilot Production Minimum):** `2 vCPU / 4 GB RAM / 30 GB SSD` Linux VM (recommended comfortable headroom: **`4 vCPU / 8 GB RAM`**).
- **Worker Max Concurrency:** **`2` parallel sandbox containers** on `2 vCPU / 4 GB RAM` (or **`3`** on `4 vCPU / 8 GB RAM`).
- **Memory Budget Breakdown (at `concurrency = 2`):**
  - Ubuntu OS + Docker Engine: ~`500 MB`
  - PostgreSQL 16 (`shared_buffers=256MB`, connections): ~`400 MB`
  - Spring Boot API JVM (`-Xmx512m`): ~`650 MB`
  - `execution-worker` JVM (`-Xmx256m`): ~`350 MB`
  - `2` Concurrent Sandboxes (`2 x (256 MB cgroup + 48 MB tmpfs)`): ~`608 MB`
  - **Total Peak Footprint:** ~**`2.51 GB`** — leaves `~1.5 GB` headroom on a `4 GB` VM against OOM kills!
- **CPU & Latency Estimate for 10 Simultaneous Submissions:**
  - Typical simple Java submission: `~1.2 s` compile + `~1.5 s` for `5`–`8` short tests = `~2.7 s` total.
  - Worst-case (all 10 students hit Submit in the exact same second at `concurrency = 2`): `5` waves × `~3 s` = **`~15 s` worst-case queue drain** (at `concurrency = 3` on `4 vCPU`, **`~10 s`**).

---

## 9. Development & Production Deployment Plan

### Local Development (Windows + Docker Desktop — $0 Cost)
- Developer runs Docker Desktop (WSL2 backend) with PostgreSQL 16 (`127.0.0.1:5433`) and builds/pulls the digest-pinned `eclipse-temurin:21-jdk-noble` image locally.
- Spring Boot API (`:8081`), Vite SPA (`:5173`), and `execution-worker` (communicating with Windows Docker Desktop named pipe / localhost TCP or WSL2 Unix socket) run locally with **zero paid cloud services**.
- **Windows Limitation Note:** Docker Desktop on Windows enforces Linux cgroups/namespaces inside the WSL2 Linux utility VM, while AppArmor profiles are typically Linux-host-only—security integration tests for seccomp/AppArmor enforcement should be verified on a Linux VM or CI Linux runner (Ubuntu).

### Production Deployment & Hosting Constraints
- **Critical Hosting Constraint:** Standard free-tier PaaS hosts (Render Free, Vercel, Heroku Eco, Fly/Railway constrained shared runtimes without Docker daemon permissions) **do not allow spawning sibling Docker containers** or mounting `/var/run/docker.sock`. Do not assume container orchestration works on serverless or restricted PaaS tiers.
- **Recommended Production Topology (Pilot — Approved):**
  - Dedicated **Ubuntu 24.04 LTS Linux VPS** (`4 vCPU / 8 GB RAM`, rootless Docker or hardened Docker Engine CE with `apparmor` + custom `seccomp`).
  - Reverse proxy (Nginx/Caddy with TLS) -> React static bundle + `/api/v1/*` -> Spring Boot API (`SPRING_PROFILES_ACTIVE=prod`, `TRUSTED_PROXIES=127.0.0.1,::1`, no Docker socket).
  - Separate `execution-worker` systemd unit / container holding least-privilege PostgreSQL credentials + Docker socket access.
  - Automated cron/timer checks container reaper & PostgreSQL backups (`pg_dump`).
- **Scale Path (10 -> 100+ students):** Move `execution-worker` onto dedicated autoscaling Linux runner VM(s), optionally upgrade runtime isolation to gVisor (`--runtime=runsc`), and swap `JobQueuePort` from PostgreSQL `SKIP LOCKED` to Redis Streams if queue throughput exceeds PostgreSQL capacity.

---

## 10. Implementation Milestones & Acceptance Tests

| Milestone | Scope | Required Automated & Security Acceptance Tests |
| :--- | :--- | :--- |
| **M1 — Schema & API Skeleton** | Flyway `V2__phase2_coding_core.sql` (`coding_problems`, `coding_test_cases`, `coding_submissions`, `execution_jobs`, `coding_test_case_results`), Faculty test-case CRUD, Student submission/status endpoints, `AuditAction` extensions. | PostgreSQL Testcontainers migration test; RBAC tests verifying `STUDENT` cannot view hidden tests or another student's submission (`403`/`404`); partial unique index rejecting concurrent duplicate submissions (`409`). |
| **M2 — Worker Queue & Hardened Sandbox Runner** | Isolated `execution-worker` module, `JobQueuePort` (`SKIP LOCKED` + lease recovery), Docker Engine API client (`docker create` / `exec` / `rm -f`), digest-pinned Java 21 image, bounded stream readers. | Compilation error (`javac -proc:none`), passed & wrong-answer tests, `TIME_LIMIT_EXCEEDED` (`while(true){}`), `MEMORY_LIMIT_EXCEEDED` (`new byte[512_000_000]`), fork bomb (`--pids-limit`), network blocked (`Socket`/`URL` throws), host filesystem read blocked, zero zombie containers left after completion/cancellation. |
| **M3 — Frontend Student & Faculty Coding UI** | Faculty coding problem/public-vs-hidden test-case & weight editor; Student coding workspace with self-hosted **CodeMirror 6** (`Main.java`), live polling status badge, public sample diff, hidden case aggregate indicator & weighted score. | Vitest UI tests verifying hidden test outputs never render or get requested; CSP integrity preserved (`script-src 'self'`); polling stops cleanly on terminal states; CSRF + session revocation redirects cleanly on lock. |
| **M4 — Pilot Load & Security Sign-off** | 10-student concurrent load verification + Linux host seccomp/AppArmor verification. | Sustained 10-student concurrent burst test (`>= 10` parallel jobs queued/drained without OOM or stale locks); penetration verification against test-case exfiltration & container escapes. |

---

## 11. Remaining Unresolved Technical Decisions

With the four core architectural decisions approved, only low-level implementation details remain open prior to Milestone 1/2 coding:

1. **Docker Engine Client Transport:** Select `docker-java` (Apache HTTPClient5 / Unix socket + Windows `npipe://` support) vs. a lightweight direct Unix-socket / named-pipe HTTP client inside `execution-worker`.
2. **Exact Pinned Java 21 Image Digest:** Record the exact immutable `eclipse-temurin:21-jdk-noble@sha256:...` digest verified across both Windows Docker Desktop and Ubuntu 24.04 LTS at Milestone 2 start (and document digest rotation policy for security patches).
3. **Stdout Comparison Normalization Policy:** Confirm whether default grading normalizes CRLF (`\r\n` -> `\n`) and trims trailing whitespace per line / trailing newline, or supports a per-problem strict exact-byte mode.
4. **Job Dispatch Optimization:** Start with simple `250 ms` `FOR UPDATE SKIP LOCKED` polling for the 10-student pilot vs. adding PostgreSQL `LISTEN/NOTIFY` wakeup in Milestone 2.

---

## Design Review & Implementation Status

**Recommendation: PASS — Approved Architecture Baseline (Implementation Has Not Started).**

All four core Phase 2 architectural decisions (single-file `Main.java` Java 21 submission format, self-hosted CodeMirror 6 editor preserving strict CSP, Ubuntu 24.04 LTS + Docker Engine production / Windows Docker Desktop local dev with isolated worker, and weighted partial scoring with confidential hidden tests) are recorded and locked in. **Phase 2 implementation has not started**; Milestone 1 begins only upon explicit instruction.
