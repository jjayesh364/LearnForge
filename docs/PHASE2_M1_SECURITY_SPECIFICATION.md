# Phase 2 — Milestone 1: Execution Worker Security Specification

**Document Status:** Security Specification Only — **Implementation Has Not Started**  
**Project:** `D:\CollegePlatform\learnforge-platform`  
**Phase 1 Baseline:** Commit `be06efe` (Tag `phase-1-complete`)  
**Architecture Baseline:** [PHASE2_EXECUTION_ARCHITECTURE.md](PHASE2_EXECUTION_ARCHITECTURE.md) (`521fd93`)  
**Target Pilot Scale:** 10 concurrent students (with documented scaling path)  
**Approved Submission Format:** Single-file `Main.java` (`public class Main`), Java 21 LTS, `stdin`/`stdout`  
**Approved Scoring Model:** Weighted partial scoring (`HALF_UP` integer normalization)  
**Approved Editor & Production Host:** Self-hosted CodeMirror 6 (preserving strict CSP); Ubuntu 24.04 LTS VPS + Docker Engine (Windows Docker Desktop for local dev)

> **Non-Implementation Notice:** This is an implementation-independent security specification for Phase 2 Milestone 1 and downstream execution worker milestones. **No application code, Flyway migrations, dependencies, configuration, Docker files, or Git history have been modified, and no student code has been executed.**

---

## Mandatory Baseline Controls vs. Optional Future Hardening

Every requirement in this specification is classified into:
- **Mandatory (Pilot Baseline):** Required before enabling student code execution in Phase 2.
- **Optional (Future Hardening):** Recommended defense-in-depth upgrades for multi-tenant, public-facing, or >100-student scale.

---

## 1. Docker Sandbox Isolation & Configuration

All student-submitted Java code MUST be treated as hostile and untrusted. Execution inside the Spring Boot API JVM or via direct host `ProcessBuilder` is **strictly prohibited**.

### 1.1 Mandatory Container Security Profile

Each submission execution MUST launch a **fresh, single-use ephemeral container** created directly via the container runtime API (no shell interpolation):

| Parameter | Mandatory Setting | Purpose |
| :--- | :--- | :--- |
| **Execution Unit** | 1 fresh container per submission execution | Prevents cross-student state, filesystem, or classloader contamination. |
| **Image Reference** | Immutable digest (`eclipse-temurin:21-jdk-noble@sha256:<verified-digest>`) | Eliminates mutable tag substitution (`:21`, `:latest`) and registry drift. |
| **User / Group** | `--user 65534:65534` (`nobody:nogroup`) | Guarantees zero root UID/GID privileges inside container. |
| **Privilege Escalation** | `--privileged=false`, `--security-opt no-new-privileges:true` | Prevents SUID/SGID binaries and capability acquisition. |
| **Linux Capabilities** | `--cap-drop=ALL` | Drops all 40+ Linux capabilities (`NET_RAW`, `SYS_ADMIN`, `SYS_PTRACE`, `MKNOD`, etc.). |
| **Network** | `--network=none` | Eliminates all TCP/UDP/ICMP/DNS sockets and cloud metadata/SSRF paths. |
| **Root Filesystem** | `--read-only` | Prevents modification of OS binaries, JDK runtime, and `/etc`. |
| **Temporary Workspace** | `--tmpfs /workspace:rw,noexec,nosuid,nodev,size=32m,uid=65534,gid=65534,mode=0755`<br>`--tmpfs /tmp:rw,noexec,nosuid,nodev,size=16m,uid=65534,gid=65534,mode=0700` | Explicit `uid=65534,gid=65534` and writable directory modes allow `javac` to write `.class` files in `/workspace/out` and `java` to read them via POSIX file I/O while `noexec` blocks native ELF execution and `size` prevents memory/disk exhaustion. |
| **Host Mounts** | **NONE** (prohibit all host path bind mounts and `/var/run/docker.sock`) | Prevents host filesystem reads/writes and container runtime access. |
| **Seccomp Profile** | `--security-opt seccomp=/etc/learnforge/seccomp-java-sandbox.json` (versioned & tested on Ubuntu 24.04 LTS) | Custom allowlist denies high-risk syscalls (`ptrace`, `bpf`, `mount`, `umount2`, `kexec_load`, `unshare`, `setns`, `clone` namespace flags, `init_module`, `perf_event_open`, `io_uring_*`). |
| **AppArmor (Linux Prod)** | Mandatory baseline: `--security-opt apparmor=docker-default`<br>Optional hardening: custom reviewed `learnforge-java-sandbox` profile | Enforces kernel Mandatory Access Control on Ubuntu 24.04 LTS; guarantees apply only when verified on Linux host (not emulated on Windows Docker Desktop). |
| **IPC & UTS Isolation** | Default private PID/IPC/Mount/UTS/Net namespaces (`--ipc=private`) | Prevents shared-memory signaling or host IPC inspection. |
| **Environment Scrubbing** | Clear all inherited env vars; pass only `LANG=C.UTF-8`, `LC_ALL=C.UTF-8` | Prevents accidental leakage of worker DB passwords or host tokens. |
| **Tracking Labels** | `--label assessment.sandbox=true --label assessment.job_id=<uuid>` | Enables deterministic startup/periodic orphan reaping. |

### 1.2 Immutable Java 21 Image Digest Selection Procedure (Do Not Invent Digests)

Runtime configuration MUST reject mutable image tags (`:21`, `:latest`) at worker startup. During Milestone 2 environment provisioning, operators MUST derive and pin the exact SHA-256 digest using this reproducible verification workflow:

1. Identify target host architecture (`linux/amd64` or `linux/arm64`) on the Ubuntu 24.04 LTS production host and development machines.
2. Inspect the multi-arch OCI manifest index from the trusted registry before pulling:
   ```text
   docker buildx imagetools inspect eclipse-temurin:21-jdk-noble
   ```
3. Pull the official image on the target platform and inspect its immutable repository digest:
   ```text
   docker pull --platform linux/amd64 eclipse-temurin:21-jdk-noble
   docker inspect --format='{{index .RepoDigests 0}}' eclipse-temurin:21-jdk-noble
   ```
4. Verify optional Cosign/provenance attestation (if enforced by institutional policy).
5. Record the exact `eclipse-temurin:21-jdk-noble@sha256:<64-hex-chars>` string in worker configuration (`SANDBOX_JAVA21_IMAGE_DIGEST`) and enforce regex validation `^.+@sha256:[a-f0-9]{64}$` in worker startup configuration.

### 1.3 Optional Future Hardening (Section 1)
- **User Namespace Remapping (`userns-remap`)** in Docker Engine daemon so container UID `65534` maps to an unprivileged high subordinate host UID range (`100000+`).
- **Rootless Docker / Podman** daemon on Ubuntu 24.04 LTS so the runtime daemon itself runs without root privileges.
- **Custom AppArmor Profile** explicitly denying `/proc/*/mem` and non-`/opt/java` read paths beyond `docker-default`.

---

## 2. Java 21 Compiler & Runtime Execution Lifecycle

### 2.1 Approved Source Format & Pre-Container Validation
Before persisting a submission or scheduling a job, the Spring Boot API MUST validate:
1. Exactly one file named `Main.java` (multi-file submissions are deferred).
2. UTF-8 valid text, maximum `65,536` bytes (`64 KB`), non-blank.
3. Rejection of explicit `package ` declarations (regex check + normalized error if missing `public class Main` / `main` signature is handled cleanly via compilation or pre-check).

### 2.2 Stage-by-Stage Execution Flow (Zero Shell Interpolation)

Every command inside the container MUST be invoked using an **explicit argument array** (`exec` API / `Cmd: [...]`), NEVER via `/bin/sh -c` or string concatenation.

**Stage 1 — Container Creation & Workspace Preparation:**
1. Worker creates ephemeral container in stopped state (`NetworkDisabled=true`, `ReadonlyRootfs=true`, `--user 65534:65534`, tmpfs `/workspace` with `rw,noexec,nosuid,nodev,size=32m,uid=65534,gid=65534,mode=0755` and `/tmp` with `rw,noexec,nosuid,nodev,size=16m,uid=65534,gid=65534,mode=0700`).
2. Worker streams `Main.java` directly via Docker archive/tar API (`putArchive` into `/workspace/src/Main.java`) with directory `/workspace/src` (`0555`, owned `0:0` or `65534:65534`), file `Main.java` (`0444`, owned `65534:65534`), and writable output directory `/workspace/out` (`0755`, owned `65534:65534`). No host directory is ever mounted.
3. Because `/opt/java/openjdk/bin/javac` and `java` reside inside the executable `--read-only` image rootfs and `.class` compilation/loading uses standard POSIX `read()`/`write()` rather than `mmap(PROT_EXEC)`, `javac` writes `/workspace/out/Main.class` and `java` loads it cleanly under `noexec` on `/workspace`.

**Stage 2 — Compilation (`COMPILING`):**
1. Worker executes fixed argument array inside container:
   ```text
   ["/opt/java/openjdk/bin/javac", "-proc:none", "-encoding", "UTF-8", "-d", "/workspace/out", "/workspace/src/Main.java"]
   ```
   - `-proc:none` is **mandatory** to prevent malicious `@SupportedAnnotationTypes` annotation processors from executing arbitrary Java code during compilation.
   - No student-supplied `javac` flags are permitted.
2. Hard wall-clock deadline: `10 s`.
3. If `exitCode != 0`: capture bounded stderr (`<= 16 KB`), strip `/workspace/src/` path prefixes so internal container layout is hidden, mark submission `COMPILATION_ERROR` (`scorePercent = 0`, `passed = false`), destroy container, and stop.

**Stage 3 — Per-Test-Case Execution (`RUNNING`):**
1. For each test case ordered by `case_order` (public sample cases first, then hidden cases):
   - Re-check `cancel_requested`; if `true`, terminate loop, destroy container, set `CANCELLED`.
   - Execute fixed argument array with test case `input_data` streamed strictly over **stdin** pipe:
     ```text
     ["/opt/java/openjdk/bin/java", "-Xmx128m", "-Xms32m", "-XX:+UseSerialGC", "-XX:ActiveProcessorCount=1", "-XX:-UsePerfData", "-cp", "/workspace/out", "Main"]
     ```
     *(Note: JVM `SecurityManager` is deprecated for removal in Java 21 and MUST NOT be relied upon as a security boundary; Linux container/namespace/seccomp controls are the authoritative sandbox.)*
   - Apply per-test-case hard wall-clock timer (`problem.time_limit_ms`, default `2000 ms`, bounded `500 ms–10000 ms`).
   - Read stdout/stderr via bounded byte stream readers.
   - Classify outcome:
     - Wall-clock exceeded -> kill exec/container immediately -> `TIME_LIMIT_EXCEEDED`
     - Exit code `137` (or container `OOMKilled = true`) -> `MEMORY_LIMIT_EXCEEDED`
     - Non-zero exit code -> `RUNTIME_ERROR`
     - Exit code `0` -> compare `actualStdout` against `expected_output` inside **worker memory only** -> `PASSED` or `WRONG_ANSWER`.

**Stage 4 — Weighted Partial Scoring & Finalization:**
1. Sum `earnedWeight` over cases where `outcome = 'PASSED'` and `totalWeight` over all cases (`totalWeight > 0` guaranteed by authoring constraint).
2. Normalize using `HALF_UP` integer arithmetic:
   `scorePercent = (int) ((earnedWeight * 200L + totalWeight) / (2L * totalWeight))`
3. Set `passed = (scorePercent >= problem.passing_score_percent)`.
4. Terminal submission status:
   - If all cases `PASSED`: `PASSED`
   - Else if any case `TIME_LIMIT_EXCEEDED` and `scorePercent < passingScorePercent` (or aggregate outcome rule): set terminal status deterministically (`FAILED` for wrong answers / partial score, or dominant failure status `TIME_LIMIT_EXCEEDED` / `MEMORY_LIMIT_EXCEEDED` / `RUNTIME_ERROR` when zero cases pass or problem stops on fatal resource violation — exact tie-breaker documented in Section 15).
5. Destroy container in `finally` regardless of success or failure.

---

## 3. CPU, Memory, Process, Time & Output Limits

| Resource Dimension | Mandatory Limit | Enforcement Mechanism |
| :--- | :--- | :--- |
| **CPU Allocation** | `--cpus=0.5` (`CpuQuota = 50000`, `CpuPeriod = 100000`) | Linux cgroup v2 CPU bandwidth throttling; prevents starvation of API/DB/other sandboxes. |
| **Memory & Swap** | `--memory=256m --memory-swap=256m` (JVM `-Xmx128m`) | Equal `memory` and `memory-swap` disables swap; container OOM killer triggers `OOMKilled=true` / exit `137` cleanly before affecting host RAM. |
| **PIDs / Threads** | `--pids-limit=64` | Halts `fork()` bombs and `new Thread()` exhaustion while accommodating single-core JVM (`SerialGC` + compiler threads ~15–25 PIDs). |
| **Open File Descriptors** | `--ulimit nofile=64:64` | Prevents file descriptor exhaustion inside the sandbox. |
| **Max File Write Size** | `--ulimit fsize=4194304` (`4 MB`) + `32 MB` `/workspace` tmpfs + `16 MB` `/tmp` tmpfs | Caps filesystem write bombs even if code opens streams inside `/workspace`. |
| **Compile Wall-Clock** | `10,000 ms` hard deadline | Worker watchdog kills container on timeout. |
| **Test Case Wall-Clock** | `2,000 ms` default (`500 ms` min, `10,000 ms` max) | Per-case watchdog cancels/kills container on infinite loops (`while(true){}`). |
| **Total Job Ceiling** | `30,000 ms`–`45,000 ms` hard job deadline | Bounds total container lifetime even across 25 test cases. |
| **Stdout / Stderr Capture** | Stored cap: `16 KB` (`compiler_output`, `actual_output_excerpt`, `error_excerpt`)<br>Raw stream kill threshold: `256 KB` | Worker drains container streams using fixed-size ring/bounded byte buffers; exceeding `256 KB` aborts execution immediately so `while(true) System.out.println(...)` cannot OOM the worker JVM. |

---

## 4. Worker-to-PostgreSQL Permissions & Network Boundaries

### 4.1 Process & Credential Separation
- `execution-worker` MUST run as a **distinct OS process / systemd service / container** separate from `assessment-platform-backend` (Spring Boot API).
- `execution-worker` exposes **zero public HTTP endpoints**.
- `assessment-platform-backend` and `execution-worker` communicate strictly via PostgreSQL (ACID job rows) and never share writable scratch directories.

### 4.2 Least-Privilege PostgreSQL Role (`assessment_worker`)

Flyway migrations MUST execute strictly under a dedicated migration/owner role (`assessment_migrator` or schema owner), NOT `assessment_worker`. Default schema privileges MUST be locked down (`REVOKE ALL ON SCHEMA public FROM PUBLIC; REVOKE ALL ON ALL TABLES IN SCHEMA public FROM PUBLIC;` and no `ALTER DEFAULT PRIVILEGES` automatic grants to `assessment_worker`).

The worker connects using `assessment_worker` with explicit, narrow table/column privileges:

| Database Object | Explicit `assessment_worker` Grants | Explicitly Denied |
| :--- | :--- | :--- |
| Schema `public` | `USAGE` only | `CREATE` (cannot alter schema or create tables/functions) |
| `coding_problems` | `SELECT (id, chapter_id, passing_score_percent, time_limit_ms, memory_limit_mb)` | `INSERT`, `UPDATE`, `DELETE` |
| `coding_test_cases` | `SELECT (id, problem_id, case_order, is_public, input_data, expected_output, weight)` | `INSERT`, `UPDATE`, `DELETE` |
| `coding_submissions` | `SELECT (id, problem_id, student_user_id, file_name, source_code, status)`<br>`UPDATE (status, compiler_output, passed_count, total_count, earned_weight, total_weight, score_percent, passed, started_at, completed_at)` | `INSERT`, `DELETE`, `UPDATE` on `student_user_id` or `problem_id` |
| `execution_jobs` | `SELECT`<br>`UPDATE (status, attempt_count, fencing_token, worker_id, locked_until, last_error_code, updated_at)` | `INSERT`, `DELETE` |
| `coding_test_case_results` | `SELECT`, `INSERT`, `DELETE` (only for superseded/retry reset prior to re-execution) | `TRUNCATE`, `ALTER` |
| `audit_logs` | `INSERT` only | `SELECT`, `UPDATE`, `DELETE` |
| `users`, `auth_tokens`, `account_locks`, `spring_session`, `spring_session_attributes`, `flyway_schema_history`, and future quiz/enrollment PII tables | **NONE** | **ALL (`SELECT`/`INSERT`/`UPDATE`/`DELETE`) DENIED** |

Student-facing API queries (`assessment_app` role) MUST project hidden test rows (`is_public = false`) through dedicated DTOs/projections that never select or serialize `input_data`, `expected_output`, `actual_output_excerpt`, or `error_excerpt`.

### 4.3 Network Boundaries
- PostgreSQL listens on `127.0.0.1:5433` (or private internal bridge subnet on single VPS), **never `0.0.0.0` publicly**.
- Sandbox containers run with `--network=none`, having **zero reachability** to PostgreSQL, Spring Boot API (`:8081`), metadata endpoints, or the internet.

---

## 5. Docker Socket Access Restrictions & Host Separation

Access to `/var/run/docker.sock` (or Windows named pipe `//./pipe/docker_engine` in dev) is equivalent to root-level control over the Docker host when running rootful Docker and MUST be strictly contained:

1. **Spring Boot API & Sandbox Containers:** MUST **never** mount `/var/run/docker.sock`, access Docker TCP endpoints, or run inside the `docker` OS group.
2. **Local Pilot vs. Production Controls:**
   - **Local Development (Windows Docker Desktop):** Worker communicates over the local Docker Desktop WSL2 engine pipe at `$0` cost with zero exposed network sockets.
   - **Production (Ubuntu 24.04 LTS):** Worker MUST NOT connect to raw rootful `/var/run/docker.sock` directly if avoidable; production MUST enforce either **Rootless Docker** (daemon owned by unprivileged `assessment-worker`) OR a **restricted Docker socket proxy** that permits only container lifecycle calls (`create`, `start`, `putArchive`, `exec`, `kill`, `rm`, `inspect`/`list` filtered to `assessment.sandbox=true`) and denies `Privileged=true`, non-empty `Binds`, non-`none` `NetworkMode`, `CapAdd`, and image builds/pulls.
3. **Dedicated Worker Host Preference:** For production, prefer deploying `execution-worker` + sandbox Docker Engine on a **dedicated runner VPS separated from the public API/PostgreSQL/TLS host** where practical (worker connects outbound only to PostgreSQL over private VPC/WireGuard/TLS as `assessment_worker`). When co-located on a single pilot VPS, enforce distinct Linux UIDs (`assessment-api` vs `assessment-worker`), Rootless Docker or socket proxy, and strict systemd sandboxing.
4. **Input Hygiene:** Worker MUST reject remote unauthenticated `tcp://` `DOCKER_HOST` URLs and MUST **never** pass user-controlled strings into container names, labels, mount paths, env vars, or image names.

---

## 6. Hidden Test Case Confidentiality

Protecting hidden test cases from student extraction is a mandatory grading integrity invariant:

1. **Expected Outputs Stay Out of Sandbox:** `expected_output` is **never** passed to `docker create`, env vars, or `/workspace`. All output comparison happens inside `execution-worker` memory.
2. **Stdin-Only Input Delivery:** Test inputs (`input_data`) are streamed sequentially via the `stdin` pipe of each test execution—never stored as files inside `/workspace` or mounted volumes. Student code inspecting `.` or `/workspace` sees only `Main.java` and its compiled `.class` files.
3. **Student DTO Projection Firewall:**
   - `GET /api/v1/student/coding-tests/{testId}` returns **only** `is_public = true` test cases. Hidden test cases may be represented only by aggregate metadata (`hiddenTestCount` or `totalWeight` if desired; never inputs or expected answers).
   - `GET /api/v1/student/submissions/{submissionId}` returns:
     - Full diagnostics (`input`, `expectedOutput`, `actualOutputExcerpt`, `errorExcerpt`, `executionTimeMs`, `outcome`, `passed`, `weight`) **only where `is_public = true`**.
     - For `is_public = false`: returns **only** `caseOrder`, `weight`, `passed`, `outcome`, and `executionTimeMs`. **`input_data`, `expected_output`, `actual_output_excerpt`, and `error_excerpt` MUST be physically absent (`null` / omitted DTO type)** because returning `actualOutputExcerpt` allows a student to print `System.out.println(input)` and exfiltrate hidden inputs!
4. **Faculty & Admin Diagnostic Access:** Internal `actual_output_excerpt` and `error_excerpt` are retained in `coding_test_case_results` solely for authorized course-owning `FACULTY` and `ADMIN` inspection endpoints.

---

## 7. Submission Ownership & Authorization

All coding assessment endpoints enforce Phase 1 defense-in-depth authorization:

1. **Role Guard:**
   - `/api/v1/student/**` requires `ROLE_STUDENT`, active session, `AccountStatus.ACTIVE`, and `!mustChangePassword`.
   - `/api/v1/faculty/**` requires `ROLE_FACULTY` (plus course-ownership check in Phase 2 curriculum authorization).
   - `/api/v1/admin/**` requires `ROLE_ADMIN`.
2. **Object Ownership & Integrity Gating (Anti-IDOR):**
   - Student submission creation (`POST /api/v1/student/coding-tests/{testId}/submissions`) MUST verify:
     1. Student is enrolled in the parent course.
     2. Parent chapter is unlocked (`chapter` progression state).
     3. Account is not `LOCKED_INTEGRITY` or `INACTIVE` (enforced by `ActiveUserValidationFilter` + DB check).
   - Submission retrieval (`GET /api/v1/student/submissions/{submissionId}`) and cancellation (`POST .../cancel`) MUST verify `submission.studentUserId.equals(principal.getUserId())`. Unauthorized cross-student IDs MUST return `403 ACCESS_DENIED` or `404 RESOURCE_NOT_FOUND` (without leaking whether the UUID exists).
3. **Assessment Integrity Interaction:** If a student's account transitions to `LOCKED_INTEGRITY` (manual lock or future Phase 2/3 integrity lock), `SessionRevocationService` immediately invalidates their session and any `QUEUED` jobs for that student are cancelled.

---

## 8. Job Leasing, Stale-Job Recovery, Idempotency & Retry Rules

### 8.1 Atomic Enqueue & Duplicate Suppression
- Creating a submission executes inside a single PostgreSQL ACID transaction (`coding_submissions` + `execution_jobs` + `audit_logs`).
- **Idempotency Key:** Optional `Idempotency-Key` request header deduplicated via partial unique index `(student_user_id, problem_id, idempotency_key) WHERE idempotency_key IS NOT NULL`. Matching retries return the existing `submissionId` (`200`/`202`) without creating a second job.
- **Single Active Submission Rule:** Partial unique index `(student_user_id, problem_id) WHERE status IN ('QUEUED','COMPILING','RUNNING')` limits each student to **1 in-flight execution per problem** (`409 SUBMISSION_IN_PROGRESS` on concurrent submit attempts), plus a sliding-window per-student submission rate limit (`<= 6` submissions/minute).

### 8.2 Reconciled Timeouts, Leasing, Heartbeats & Fencing Tokens (`FOR UPDATE SKIP LOCKED`)

- **Timeout-to-Lease Reconciliation:** Hard execution envelope is `compile_timeout (10 s) + max_execution_ceiling (30 s) + cleanup_grace (5 s) = 45 s`. Therefore, initial claim lease duration MUST be **`60 seconds`** (`> 45 s`), preventing normal slow jobs from prematurely timing out their lease.
- **Monotonic Fencing Token (`fencing_token BIGINT NOT NULL DEFAULT 0`):** Every claim (`PENDING -> LEASED`) atomically increments `fencing_token = fencing_token + 1` and returns it to the claiming worker:
  ```sql
  WITH next_job AS (
      SELECT id FROM execution_jobs
      WHERE status = 'PENDING'
      ORDER BY created_at ASC
      FOR UPDATE SKIP LOCKED
      LIMIT 1
  )
  UPDATE execution_jobs ej
  SET status = 'LEASED',
      worker_id = :workerId,
      fencing_token = ej.fencing_token + 1,
      attempt_count = ej.attempt_count + 1,
      locked_until = NOW() + INTERVAL '60 seconds',
      updated_at = NOW()
  FROM next_job
  WHERE ej.id = next_job.id
  RETURNING ej.id, ej.submission_id, ej.fencing_token, ej.attempt_count;
  ```
- **Periodic Lease Heartbeat (`15 s` interval):** Active workers renew their lease every `15 s`:
  ```sql
  UPDATE execution_jobs
  SET locked_until = NOW() + INTERVAL '45 seconds', updated_at = NOW()
  WHERE id = :jobId AND status = 'LEASED' AND fencing_token = :fencingToken;
  ```
  If `0` rows match (superseded or cancelled), the worker **MUST abort execution immediately** and destroy its container without writing results.
- **Fenced Result Publishing (Prevents Duplicate/Stale Grading):** Every write (`COMPILING`, `RUNNING`, clearing/inserting `coding_test_case_results`, updating `coding_submissions` score/status, and marking job `COMPLETED`) MUST execute atomically inside one transaction guarded by:
  `WHERE id = :jobId AND status = 'LEASED' AND fencing_token = :fencingToken`.
  If the guard fails (`0` rows updated), the transaction rolls back immediately so a stale worker can never overwrite newer results or create duplicate test-result rows.
- **Stale Lease Sweeper (`15 s` interval):** Scans `status = 'LEASED' AND locked_until < NOW()`:
  - If `attempt_count < max_attempts` (`max_attempts = 2`): transitions job back to `PENDING` (`locked_until = NULL`, `worker_id = NULL`, retaining `fencing_token` so any old worker's token is permanently invalidated), clears partial `coding_test_case_results` on next claim, resets submission to `QUEUED`, and logs a warning.
  - If `attempt_count >= max_attempts`: marks job `DEAD_LETTER`, marks submission `SYSTEM_ERROR`, and records `CODING_EXECUTION_SYSTEM_ERROR` in `audit_logs`.

### 8.3 Strict Retry Rules
- **Eligible for retry:** Only infrastructure failures (worker crash / expired lease / transient Docker socket error before execution completion), max `2` total attempts.
- **NEVER retried:** `COMPILATION_ERROR`, `FAILED` (`WRONG_ANSWER`), `TIME_LIMIT_EXCEEDED`, `MEMORY_LIMIT_EXCEEDED`, `RUNTIME_ERROR`, `CANCELLED`.

---

## 9. Container Cleanup & Failure Recovery

To guarantee zero orphaned containers or leaked memory/tmpfs across normal runs, timeouts, cancellations, and crashes:

1. **Deterministic `try / finally` Teardown:** Every container handle created by `docker create` MUST be registered immediately before starting and forcibly removed in a `finally` block:
   - Step 1: Attempt `killContainer` if still running (ignore `404`/`409 not running`).
   - Step 2: Execute `removeContainer(force = true, removeVolumes = true)`.
   - Step 3: Verify removal or log high-priority `CONTAINER_CLEANUP_FAILED` alert for reaper pickup.
2. **Startup & Periodic Orphan Reaper:**
   - On `execution-worker` startup and every `60 seconds`, list containers matching label `assessment.sandbox=true`.
   - Any sandbox container whose creation timestamp exceeds `75 seconds` (strictly exceeding the `60 s` initial lease / `45 s` hard execution+cleanup ceiling) MUST be force-killed and removed (`docker rm -f -v`), emitting an operational warning.
3. **Docker Daemon Unavailability Handling:** If Docker Engine becomes unreachable, worker circuit-breaks job claiming briefly (`5 s` backoff), avoids draining `max_attempts` across queued jobs unnecessarily, and reports `DOWN` on internal worker health telemetry.

---

## 10. Logging, Auditing & Sensitive-Data Redaction

1. **Application & Worker Log Policy:**
   - Log only correlation metadata: `submissionId`, `jobId`, `problemId`, `workerId`, `status`, `elapsedMs`, `exitCode`, `containerId` (short).
   - **NEVER log:** student `Main.java` source code, `input_data`, `expected_output`, raw `stdout`/`stderr`, database passwords, or session cookies.
2. **Immutable Security & Assessment Audit Trail (`audit_logs`):**
   - `CODING_SUBMISSION_CREATED` (actor = student, `submissionId`, `problemId`, resolved IP)
   - `CODING_SUBMISSION_CANCELLED` (actor = student or admin, `submissionId`, resolved IP)
   - `CODING_EXECUTION_COMPLETED` (actor = system/null or worker audit context, `submissionId`, `status`, `scorePercent`, `passedCount`, `totalCount`)
   - `CODING_EXECUTION_SYSTEM_ERROR` (`submissionId`, `jobId`, sanitized `errorCode`)
   - `CODING_TEST_CASE_MODIFIED` (actor = faculty/admin, `problemId`, `testCaseId`, `isPublic`)
3. **Response Sanitization:**
   - Compiler/runtime excerpts replace `/workspace/src/` with `""` and never reveal host paths, image digests, container IDs, or Docker daemon errors.
   - `SYSTEM_ERROR` exposes only `"Assessment execution encountered a temporary system error. Please try again."` to students.

---

## 11. Comprehensive Threat Model (Hostile Student Code Assumed)

| Threat ID | Vector & Attack Scenario | Severity | Mandatory Mitigation | Residual Risk |
| :--- | :--- | :--- | :--- | :--- |
| **TM-01** | **Malicious Java Reflection / `Unsafe` / Native JNI / `ProcessBuilder`:** Student calls `ProcessBuilder("/bin/sh", "-c", "...")`, `System.load(...)`, or `sun.misc.Unsafe`. | **Critical** | All execution happens inside `--read-only`, `--cap-drop=ALL`, `--user 65534:65534`, `--network=none`, `--tmpfs noexec`, custom `seccomp` sandbox. `ProcessBuilder` inside sandbox cannot reach host, network, or privileged binaries; `noexec` blocks dropped ELF `.so`/binaries. | Any bug discovered is confined inside an unprivileged ephemeral container; host kernel syscall exposure mitigated via seccomp/AppArmor. |
| **TM-02** | **Container Escape:** Kernel exploit via `bpf()`, `ptrace()`, `unshare()`, `clone(CLONE_NEW*)`, `mount()`, or SUID root escalation. | **Critical** | `--privileged=false`, `--cap-drop=ALL`, `no-new-privileges:true`, custom seccomp allowlist blocking namespace/tracing/BPF syscalls, AppArmor, non-root `65534:65534`, immutable pinned image digest. | Zero-day Linux kernel vulnerability in shared host kernel (mitigated further by Optional Future Hardening: gVisor/Firecracker). |
| **TM-03** | **Docker Socket Hijacking:** Student code or compromised API attempts to read/connect to `/var/run/docker.sock`. | **Critical** | Zero socket mount and zero host mounts in sandbox containers; Spring Boot API process runs without Docker socket or `docker` group access. | Compromise of `execution-worker` itself could reach Docker socket; mitigated by strict worker isolation, no student code run in worker JVM, and zero shell commands. |
| **TM-04** | **Fork Bomb / Thread Bomb / Resource Exhaustion:** Recursive `ProcessBuilder` loop, `while(true) new Thread().start()`, `new byte[Integer.MAX_VALUE]`, or `/tmp` write flood. | **High** | `--pids-limit=64`, `--memory=256m --memory-swap=256m`, `--cpus=0.5`, `--ulimit nofile=64:64`, `--ulimit fsize=4194304`, bounded `tmpfs` (`32m` + `16m`), hard wall-clock deadlines + `docker rm -f`. | Short localized CPU contention up to capped `--cpus` budget until killed. |
| **TM-05** | **Stdout / Stderr Flood DoS:** `while(true) System.out.println(hugeString);` attempting to exhaust `execution-worker` heap or PostgreSQL disk. | **High** | Worker reads streams with a hard `256 KB` kill threshold and stores max `16 KB` excerpt; exceeding stream limit kills container immediately. | Negligible (`<= 256 KB` transient byte allocation per active container). |
| **TM-06** | **Filesystem Traversal & Symlink Attack:** `Files.readString(Path.of("/etc/shadow"))`, `../../`, `Files.createSymbolicLink`, reading `/proc`. | **High** | Zero host mounts; `--read-only` rootfs; `/etc/shadow` has no readable secrets in non-root Alpine/Ubuntu base (`65534:65534`); test cases are not on disk; AppArmor + seccomp restrict sensitive `/proc` and mount ops. | Standard base-image world-readable system libs remain visible (expected and non-sensitive). |
| **TM-07** | **Network & SSRF Exfiltration:** Outbound `Socket`, `HttpClient`, DNS lookup, or probing `127.0.0.1:5433` / `169.254.169.254`. | **High** | `--network=none` removes all non-loopback interfaces and isolates network namespace completely. | None over IP/DNS transport. |
| **TM-08** | **Compile-Time Code Execution (`javac`):** Malicious annotation processor executing during `javac` compilation. | **Medium** | `javac` runs **inside the same isolated sandbox container** with `-proc:none` and hardcoded CLI arguments. | Treated identically to runtime execution and bounded by the `10 s` compile timeout. |
| **TM-09** | **Hidden Test Exfiltration:** Reading test files from `/workspace`, or echoing hidden `stdin` into `System.out` to read `actualOutput`. | **High** | Zero expected outputs inside container; `stdin`-only per-case piping; student API DTO physically excludes `input_data`, `expected_output`, `actual_output_excerpt`, and `error_excerpt` for `is_public = false`. | Binary/timing pass-fail side-channel per hidden case is an inherent property of automated grading. |

---

## 12. Security Acceptance Tests (Including Adversarial Test Cases)

Milestone 2 & 4 MUST NOT pass review until every automated adversarial & security test below runs and passes against real Docker + PostgreSQL:

| Test Category | Concrete Test Scenario | Expected Verified Result |
| :--- | :--- | :--- |
| **Baseline Functionality** | Valid `Main.java` reading `stdin` and passing all weighted tests; partial-pass weighted calculation (`HALF_UP` rounding check e.g. weights `1, 2, 3`, pass `1+2` -> `50%`). | `PASSED` / `FAILED` with exact integer `scorePercent = 50` and accurate `passed` threshold evaluation. |
| **Compilation Failure** | Invalid Java syntax & non-`Main` missing entry point; oversized `> 64 KB` payload; filename `Helper.java` or `package foo;`. | Compilation failure -> `COMPILATION_ERROR` with sanitized diagnostics (no `/workspace/src/` leak); `Helper.java` / `package` / `> 64 KB` rejected with `400` at API before enqueueing. |
| **Adversarial: Infinite Loop (TLE)** | `while (true) {}` in `main()`. | Terminated at `time_limit_ms`; outcome `TIME_LIMIT_EXCEEDED`; zero zombie container left (`docker ps -a` clean). |
| **Adversarial: Memory Bomb (MLE)** | `byte[][] a = new byte[100][10_000_000];` | Container OOM-killed (`137` / `OOMKilled`); outcome `MEMORY_LIMIT_EXCEEDED`; host & worker JVM unaffected. |
| **Adversarial: Fork / Thread Bomb** | Loop spawning 500 `Thread`s or `ProcessBuilder("java", ...)`. | Hits `--pids-limit=64` cleanly inside sandbox (`OutOfMemoryError: unable to create native thread` / `Resource temporarily unavailable`); `RUNTIME_ERROR` / `FAILED`; host PID table unaffected. |
| **Adversarial: Host & Network Probe** | Student code runs `new Socket("1.1.1.1", 80)`, `HttpClient` to `127.0.0.1:8081`, and `Files.list(Path.of("/"))` / `Files.readString(Path.of("/var/run/docker.sock"))`. | Network calls throw `ConnectException` / `UnknownHostException` (`--network=none`); `/var/run/docker.sock` does not exist inside container; host files unreachable. |
| **Adversarial: Native Drop (`noexec`)** | Student writes compiled ELF bytes to `/workspace/evil` and invokes `ProcessBuilder("/workspace/evil")`. | Fails with `Permission denied` (`noexec` tmpfs mount); valid `Main.java` compile & `java Main` execution still succeed under `65534:65534` and `--read-only`. |
| **Adversarial: Disk & Output Spam** | Write loop creating `> 50 MB` file in `/tmp` or infinite `System.out.println("AAAA...")`. | File write stops at `ulimit fsize` / `tmpfs` quota; stdout spam aborts at `256 KB` stream threshold and stores `<= 16 KB` excerpt without worker OOM. |
| **Adversarial: Compile-Time Attack** | Code attempts annotation processor or invalid compiler flag injection. | `-proc:none` disables annotation processing inside sandbox; API ignores/rejects non-code parameters. |
| **Confidentiality & IDOR** | Student `A` reads `GET /api/v1/student/submissions/{id}` on own failed hidden test (`System.out.println(input)`), and tries accessing Student `B`'s submission & Faculty test-case endpoints. | Student `A` sees NO hidden `input`, `expectedOutput`, `actualOutput`, or `stderr` in JSON; cross-student ID returns `403`/`404`; faculty endpoint returns `403`. |
| **Lease Recovery & Fencing** | Simulate Worker A pausing past `60 s` lease so Worker B re-claims (`fencing_token = 2`), then Worker A attempts heartbeat/result commit with `fencing_token = 1`; plus 10 concurrent submissions. | Worker A receives `0` rows updated, rolls back without duplicating `coding_test_case_results` or corrupting `coding_submissions`, and destroys its container; Worker B finishes cleanly; all 10 submissions drain with `0` orphan containers. |
| **PostgreSQL Least Privilege** | Connect as `assessment_worker` and probe `users`, `auth_tokens`, `spring_session`, `flyway_schema_history`, `DELETE FROM audit_logs`, `CREATE TABLE`. | All denied with SQLSTATE `42501` (`insufficient_privilege`); authorized `execution_jobs` / `coding_test_cases` reads succeed. |
| **Docker Socket & API Isolation** | Check `/var/run/docker.sock` reachability from API & sandbox; request `--privileged` or host `-v /:/host` through production socket proxy / Rootless Docker. | API and sandbox lack `/var/run/docker.sock`; proxy / rootless constraints reject privileged or host-bind container creation (`403` / permission denied). |
| **Ubuntu AppArmor & Seccomp** | On Ubuntu 24.04 LTS, execute normal Java 21 compile/run AND syscall probes (`ptrace`/`unshare`/`mount`) under `apparmor=docker-default` + versioned `seccomp-java-sandbox.json`. | Normal `Main.java` passes; blocked syscalls fail with `EPERM`/`ENOSYS`; container inspect confirms active AppArmor & seccomp profiles. |

---

## 13. Production Deployment Requirements (Ubuntu 24.04 LTS)

### 13.1 Host & Runtime Hardening Checklist
- **OS:** Ubuntu 24.04 LTS Server (`2–4 vCPU`, `4–8 GB RAM`, `30 GB+ SSD`), cgroup v2 enabled (default on Ubuntu 24.04 LTS; verify `memory` and `pids` controllers are active).
- **Container Engine:** Docker Engine CE (with AppArmor `docker-default` enabled + versioned custom `/etc/learnforge/seccomp-java-sandbox.json` profile deployed root-owned `0644`), preferably configured in **Rootless Docker** mode or guarded by a restricted Docker socket proxy.
- **Service Separation:**
  - `nginx` / `caddy`: TLS termination, serves Vite static `dist/`, proxies `/api/v1/*` to `127.0.0.1:8081` (`CSP` `script-src 'self'`, `style-src 'self'` preserving CodeMirror 6 self-hosted bundle).
  - `assessment-api.service`: Runs as dedicated non-privileged user `assessment-api` (NOT in `docker` group; `NoNewPrivileges=yes`, `ProtectSystem=strict`).
  - `execution-worker.service`: Prefer deployment on a **dedicated runner VPS** separated from the public API host where practical; when co-located for a 10-student pilot, runs as dedicated user `assessment-worker` (distinct from `assessment-api`), connecting to PostgreSQL strictly as `assessment_worker` and communicating with Rootless Docker or the restricted Docker socket proxy (`worker.concurrency=2` for `2 vCPU / 4 GB`, `3` for `4 vCPU / 8 GB`).
- **Local Development Parity:** Windows Docker Desktop (WSL2 backend) runs PostgreSQL + sandbox containers at `$0` cost; note that Windows Docker Desktop enforces cgroups/namespaces inside WSL2, while Ubuntu 24.04 LTS AppArmor/seccomp profiles MUST be tested and verified on an Ubuntu 24.04 LTS host/CI runner (never claim AppArmor/seccomp enforcement is verified on Windows).
- **Hosting Warning:** Free-tier PaaS platforms (Render Free, Vercel, Heroku Eco, restricted shared containers) generally prohibit Docker daemon access and MUST NOT be assumed viable for production deployment.

### 13.2 Pilot Scaling Constraints (`10` -> `100+` Students)
- At `concurrency = 2` (`256 MB + 48 MB` per sandbox), 10 simultaneous submissions drain in `~10–15 s` within `~2.51 GB` total host RAM.
- Scaling beyond ~`25–30` concurrent coders saturates a single `4 vCPU` VM's Docker daemon and CPU: horizontal expansion moves `execution-worker` onto dedicated stateless Linux worker VMs (`JobQueuePort` remains PostgreSQL `SKIP LOCKED` up to ~50–100 jobs/sec, then swaps cleanly to Redis Streams).

---

## 14. Isolation Alternatives & Trade-Off Analysis

| Runtime Technology | Isolation Boundary | Performance & RAM Overhead | Operational Complexity (Ubuntu 24.04 LTS) | Suitability Verdict |
| :--- | :--- | :--- | :--- | :--- |
| **Hardened Ordinary Docker (`runc`)** | Linux namespaces, cgroups v2, `--cap-drop=ALL`, `--read-only`, custom `seccomp`, AppArmor, non-root `65534`. | **Very Low:** `~100–200 ms` startup overhead; `~256 MB` cgroup per JVM. | **Low:** Standard Docker Engine CE on Ubuntu 24.04 LTS + Windows Docker Desktop parity. | **Adequate & Recommended for 10-student university pilot** when every mandatory control in Section 1–10 is enforced. |
| **gVisor (`runsc`)** | User-space Go kernel intercepting application syscalls (strong protection against Linux kernel 0-days). | **Moderate:** `~150–400 ms` startup; higher syscall/I/O latency (minimal impact on pure stdin/stdout Java benchmarks, noticeable on heavy file I/O). | **Medium:** Drop-in Docker `--runtime=runsc` on Ubuntu 24.04 LTS; requires Linux host (not native on Windows Docker Desktop). | **Best Phase 3+ Upgrade** before exposing the platform to untrusted public internet cohorts. |
| **Kata Containers** | Hardware-virtualized lightweight VM (QEMU / Cloud Hypervisor) per pod/container with dedicated guest kernel. | **Higher:** `~500 ms–1.5 s` boot; higher per-sandbox memory overhead (~`128–256 MB` VM base + JVM). | **High:** Requires nested virtualization / KVM support (often disabled on budget VPS instances) and containerd/CRI integration. | Overkill for a 10-student pilot; consider only on bare-metal / KVM-enabled infrastructure. |
| **Firecracker MicroVMs** | Minimalist KVM-based VMM with dedicated guest kernel per execution (used by AWS Lambda / high-scale judges). | **Low-Moderate:** `< 150 ms` microVM boot once rootfs/kernel snapshot tuned; extra guest kernel RAM overhead. | **Very High:** Requires custom VM rootfs/snapshot lifecycle, vsock stdin/stdout plumbing, and KVM host hardware. | **Not justified for 10-student pilot**; strong option at >`500` concurrent submissions on bare-metal/KVM hosts. |

**Adequacy Conclusion for Ordinary Docker:** For a **10-student authenticated university pilot** with single-file Java 21 `stdin`/`stdout` programs, **hardened ordinary Docker (`runc`) on Ubuntu 24.04 LTS is adequate** provided ALL mandatory controls (pinned digest, `--network=none`, `--read-only`, `--user 65534:65534`, `--cap-drop=ALL`, `no-new-privileges`, custom `seccomp`, AppArmor, strict cgroups/PIDs/ulimits, no Docker socket in API/sandbox, and worker memory output grading) are implemented and verified by the Section 12 adversarial test suite. Moving to `--runtime=runsc` (gVisor) requires zero architectural changes later.

---

## 15. Security Review Hardening Controls (Threat, Control, Residual Risk & Acceptance)

### 15.1 Docker Socket and Worker Compromise
- **Threat:** Compromise of `execution-worker` grants access to the container runtime socket; under direct rootful `/var/run/docker.sock` access on a shared host, an attacker could spawn a `--privileged` container with `-v /:/host` to achieve full host root takeover, read Spring Boot / TLS secrets, and tamper with PostgreSQL credentials.
- **Mandatory Control:**
  - Never expose `/var/run/docker.sock` or Docker TCP API to the Spring Boot API or sandbox containers.
  - **Local Pilot (Windows Docker Desktop):** Worker uses the local WSL2 Docker engine pipe with strict input validation (`$0` dev setup).
  - **Production (Ubuntu 24.04 LTS):** Production MUST enforce either **Rootless Docker** (owned by unprivileged `assessment-worker`) OR a **restricted Docker socket proxy** blocking `Privileged`, host bind mounts, non-`none` networks, and non-sandbox containers; prefer a **dedicated worker VPS separated from the public API host** where practical.
- **Residual Risk:** If co-located on a single pilot VPS without rootless mode, a simultaneous worker RCE and socket-proxy bypass could threaten host confidentiality; separating worker host or running Rootless Docker confines blast radius away from public TLS keys and API sessions.
- **Acceptance Test:** Verify API & sandbox containers return `ENOENT`/`EACCES` on `/var/run/docker.sock`, and verify `--privileged` / host-bind creation requests via the production socket proxy or rootless daemon are denied (`403` / permission error).

### 15.2 Tmpfs Ownership & Read-Only Rootfs Compatibility
- **Threat:** Misconfigured `tmpfs` ownership (default `root:root`) causes `javac` running as `65534:65534` to fail compiling under `--read-only`; conversely, omitting `noexec` allows students to write and execute native ELF binaries.
- **Mandatory Control:** Run sandbox strictly as `--user 65534:65534` with `--read-only` rootfs and explicit mounts `--tmpfs /workspace:rw,noexec,nosuid,nodev,size=32m,uid=65534,gid=65534,mode=0755` (`/workspace/src/Main.java` `0444`, `/workspace/out` `0755` owned `65534:65534`) and `--tmpfs /tmp:rw,noexec,nosuid,nodev,size=16m,uid=65534,gid=65534,mode=0700`. `javac` writes `.class` files and `java` reads them using standard file I/O under `noexec` because the JVM binary itself runs from the read-only image rootfs.
- **Residual Risk:** Student code can read its own `Main.java` and `.class` files and write up to `32 MB`/`16 MB` (`ulimit fsize=4m`) of non-executable temporary data until teardown.
- **Acceptance Test:** Verify `javac -proc:none -d /workspace/out /workspace/src/Main.java` and `java -cp /workspace/out Main` succeed under `65534:65534` + `--read-only` + `noexec`, while writes to `/` fail (`EROFS`) and executing an ELF file in `/workspace` or `/tmp` fails (`EACCES`).

### 15.3 Job Lease Safety (Heartbeats & Fencing Tokens)
- **Threat:** Worker pause or timeout causes `locked_until` expiry and re-dispatch to a second worker while the first worker is still executing, resulting in duplicate sandbox execution and corrupted/overwritten grades.
- **Mandatory Control:** Reconcile `60 s` initial lease (`> 10 s compile + 30 s execution + 5 s cleanup = 45 s` ceiling), renew via **`15 s` conditional heartbeat** (`WHERE id = :id AND status = 'LEASED' AND fencing_token = :token`), atomically increment monotonic `fencing_token` on every claim, guard all result/status writes by `status = 'LEASED' AND fencing_token = :token` (aborting & rolling back on `0` rows), and purge stale partial `coding_test_case_results` on superseded retry before execution.
- **Residual Risk:** Up to `60 s` initial recovery latency if a worker crashes abruptly without heartbeating, plus brief extra container RAM usage until the stale worker's next `15 s` heartbeat or `45 s` watchdog terminates it.
- **Acceptance Test:** Pause Worker A beyond lease expiry, let Worker B claim with `fencing_token = 2` and grade once, then allow Worker A to attempt result persistence with `fencing_token = 1`; assert Worker A writes `0` rows, rolls back cleanly, and kills its container.

### 15.4 PostgreSQL Least Privilege
- **Threat:** Leaked `assessment_worker` DB credentials expose user `password_hash`, `auth_tokens.token_hash`, active `spring_session` rows, unrelated student PII, or migration history; or student API queries expose hidden test inputs/expected outputs.
- **Mandatory Control:** Separate migration ownership (`assessment_migrator`) from `assessment_worker`, revoke default `PUBLIC` schema/table privileges and automatic default grants, grant `assessment_worker` strictly `USAGE` on `public` + column-scoped `SELECT`/`UPDATE` on `coding_problems`, `coding_test_cases`, `coding_submissions`, `execution_jobs`, `INSERT`/`SELECT`/`DELETE` on `coding_test_case_results`, and `INSERT`-only on `audit_logs`, while denying all access to `users`, `auth_tokens`, `account_locks`, `spring_session*`, and `flyway_schema_history`. Enforce student DTO/query projection excluding all hidden test fields.
- **Residual Risk:** Compromised `assessment_worker` can read active `coding_test_cases` required for grading, though never auth secrets, sessions, or user credentials.
- **Acceptance Test:** Execute PostgreSQL Testcontainers integration assertions logged in as `assessment_worker` confirming `SELECT`/`DELETE`/`CREATE` against denied tables/audit logs fail with SQLSTATE `42501`, and verify student API JSON omits all hidden `input_data`, `expected_output`, `actual_output_excerpt`, and `error_excerpt`.

### 15.5 AppArmor and Seccomp Enforcement
- **Threat:** Assuming unverified or OS-incompatible MAC/seccomp guarantees (e.g., relying on Windows Docker Desktop tests for Ubuntu AppArmor) leaves disallowed syscalls or `/proc` interfaces exposed in production.
- **Mandatory Control:** Distinguish Docker's built-in `docker-default` AppArmor profile (mandatory pilot baseline on Ubuntu 24.04 LTS) from an optional future custom `learnforge-java-sandbox` profile (not claimed until tested on Ubuntu 24.04 LTS kernel). Maintain a version-controlled, SHA-256-tracked `seccomp-java-sandbox.json` profile tested directly on Ubuntu 24.04 LTS against both Java 21 execution and blocked-syscall probes. Make no unverified security guarantees from Windows emulation alone.
- **Residual Risk:** Shared-kernel vulnerabilities reachable via legitimate JVM syscalls remain until `runsc` (gVisor) or microVM isolation is enabled.
- **Acceptance Test:** Run CI/staging validation on **Ubuntu 24.04 LTS** verifying `Main.java` passes under `apparmor=docker-default` + versioned `seccomp-java-sandbox.json`, container `Inspect` confirms both profiles are attached, and `ptrace`/`unshare`/`mount` probes fail with `EPERM`/`ENOSYS`.

---

## 16. Remaining Unresolved Decisions & Assumptions

1. **Stdout Comparison Mode:** Confirm default grading comparison rule: normalize `\r\n` -> `\n` and trim trailing whitespace per line + trailing newline by default, with optional strict exact-match mode per problem.
2. **Terminal Status Precedence Under Partial Failures:** When a submission passes some weighted tests (`scorePercent > 0`) but hits `TIME_LIMIT_EXCEEDED` or `RUNTIME_ERROR` on one hidden case, confirm whether terminal status reflects `PASSED`/`FAILED` purely from `scorePercent >= passingScorePercent` (with per-case `TIME_LIMIT_EXCEEDED` recorded in `coding_test_case_results`) or overrides terminal status to `TIME_LIMIT_EXCEEDED`.
3. **Docker Client Library Selection:** Select `docker-java` (supporting both Ubuntu `unix:///var/run/docker.sock` and Windows Docker Desktop `npipe:////./pipe/docker_engine`) vs. a minimal direct HTTP-over-socket client inside `execution-worker`.
4. **KVM / Virtualization Availability Assumption:** Section 14 assumes standard Ubuntu 24.04 LTS cloud VPS instances may lack nested KVM; if dedicated KVM becomes guaranteed later, Firecracker/Kata becomes viable without changing the queue or API contracts.
5. **Exact Base Image SHA-256 Digest:** Must be captured and verified on the target build architecture (`linux/amd64` / `linux/arm64`) at Milestone 2 start using the Section 1.2 procedure (intentionally not fabricated here).
