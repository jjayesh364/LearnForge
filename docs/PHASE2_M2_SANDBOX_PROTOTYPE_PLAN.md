# Phase 2 — Milestone 2: Sandbox Prototype Design & Validation Plan

**Document Status:** Approved M2 Implementation Plan (Local Base Image Digest Verified) — **No Prototype Implementation or Production Validation Performed**  
**Project:** `D:\CollegePlatform\learnforge-platform`  
**Phase 1 Baseline:** Commit `be06efe` (Tag `phase-1-complete`)  
**Authoritative Phase 2 Baselines:**  
- [PHASE2_EXECUTION_ARCHITECTURE.md](PHASE2_EXECUTION_ARCHITECTURE.md) (`521fd93`)  
- [PHASE2_M1_SECURITY_SPECIFICATION.md](PHASE2_M1_SECURITY_SPECIFICATION.md) (`8972168`)  

**Approved Constraints Preserved:**
- **Submission Format:** Single-file `Main.java` (`public class Main`), Java 21 LTS, `stdin`/`stdout` only (multi-file deferred).
- **Code Editor:** Self-hosted CodeMirror 6 in React 18 (M3), preserving strict Content Security Policy.
- **Scoring & Grading:** Weighted partial scoring (`HALF_UP` integer normalization `[0, 100]`), confidential hidden test cases; normalized stdout comparison (`CRLF`->`LF`, per-line trailing space/tab trim, trailing newline ignored, leading whitespace & all other chars preserved); overall `PASSED`/`FAILED` decided exclusively by weighted score vs. passing threshold with per-case statuses preserved and infrastructure failures classified separately.
- **Worker Docker Client:** `docker-java` inside standalone `execution-worker` (version pinned at implementation; restricted to minimum required Docker operations).
- **Infrastructure:** Windows Docker Desktop (WSL2) for `$0` local prototyping; **Ubuntu 24.04 LTS + Docker Engine** (Rootless Docker or restricted socket proxy; dedicated worker host preferred) for production.

> **Strict Design-Only Notice:** This document specifies the design and validation plan for the isolated Phase 2 Milestone 2 Java 21 sandbox prototype. **No Java worker code, Spring Boot/React edits, Flyway migrations, dependencies, Dockerfiles, or Compose changes were performed** (only the local `linux/amd64` base image pull, digest check, and `java -version` check are recorded; Ubuntu 24.04 LTS production validation has not been performed).

---

## 1. M2 Scope and Exit Criteria

### 1.1 Purpose & Target Component
Milestone 2 designs and validates the standalone **`execution-worker` sandbox runner prototype** responsible for compiling and executing untrusted student `Main.java` submissions inside single-use Docker containers. The prototype operates **outside** the main Spring Boot API JVM.

### 1.2 Three-Stage Validation Separation

| Stage | Environment | What Is Validated | What Cannot Be Claimed Here |
| :--- | :--- | :--- | :--- |
| **Stage A — Design Review** *(Current Document)* | Documentation only | Boundary correctness, container flags, lifecycle timeouts, lease fencing, PostgreSQL RBAC grants, adversarial test coverage. | Runtime behavior is not yet proven until Stage B/C execute. |
| **Stage B — Local Prototype Validation** *(Approved M2 Implementation Next)* | Windows Docker Desktop (WSL2) + PostgreSQL 16 | Java 21 `javac`/`java` execution under `65534:65534` + `--read-only` + `noexec` tmpfs, weighted scoring, TLE/MLE/fork-bomb/stdout-flood limits, `--network=none`, worker heartbeat/fencing recovery, PostgreSQL `assessment_worker` least-privilege queries, `0` zombie containers. | **Does NOT validate Ubuntu AppArmor enforcement** or production Ubuntu kernel seccomp behavior (WSL2 utility VM differs from Ubuntu 24.04 LTS host kernel). |
| **Stage C — Production-Host Validation** *(Ubuntu 24.04 LTS)* | Ubuntu 24.04 LTS VPS / CI Linux Host | `apparmor=docker-default`, versioned `/etc/learnforge/seccomp-java-sandbox.json`, cgroup v2 `memory`/`pids` controllers, Rootless Docker or restricted socket proxy blocking `--privileged` / host mounts, and 10-student concurrent load (`concurrency = 2` or `3`). | Windows-only checks cannot substitute for Stage C. |

### 1.3 Measurable M2 Exit Criteria

M2 implementation MAY only be marked complete when **all** of the following hold:
1. **100% of Functional, Overflow-Safe Scoring & Adversarial Test Cases (`TC-01` through `TC-17`)** pass against a real Docker Engine and PostgreSQL 16 with `0` failures and `0` skipped resource-limit, memory-classification, aggregate-output, or DB-privilege assertions.
2. **Linux Host Verification (`TC-18` and `TC-19`)** either passes on an Ubuntu 24.04 LTS host/runner (`PASS`) OR is explicitly recorded as `NOT VALIDATED` blocking production go-live until executed on Ubuntu 24.04 LTS.
3. **Immutable Image Digest Pinned:** Exact `eclipse-temurin:21-jdk-noble@sha256:73e4d7a361df7eef4997dda5ee4cde2d1d1fbbb78d2b83d38a8902886666b585` (`linux/amd64`, OpenJDK `21.0.13.1` LTS, locally verified) is recorded in worker config (zero mutable `:21`/`:latest` references), with Ubuntu 24.04 LTS production verification tracked separately.
4. **Zero Orphaned Containers:** Post-suite `docker ps -a --filter "label=assessment.sandbox=true"` returns `0` containers.
5. **Zero Spring Boot API Coupling:** `assessment-platform-backend` contains zero Docker client dependencies, zero `ProcessBuilder` student runners, and zero Docker socket access.

---

## 2. Execution Architecture

### 2.1 Component Boundaries & Allowed Communication Paths

```
[ React SPA ]  --(HTTPS + Session Cookie + X-XSRF-TOKEN)-->  [ Spring Boot API ("assessment-platform-backend") ]
                                                                     |
                                                                     | Role: assessment_app (no Docker access)
                                                                     v
                                                            [ PostgreSQL 16 ]
                                                                     ^
                                                                     | Role: assessment_worker (narrow grants;
                                                                     | no users/auth_tokens/spring_session access)
                                                                     |
[ Ephemeral Java 21 Sandbox ]  <--(Docker API: create/archive/exec/kill/rm)--  [ execution-worker ]
   (--network=none, --read-only,                                               (Isolated Process / Dedicated Host;
    UID/GID 65534, no socket,                                                   Rootless Docker or Socket Proxy)
    no host mounts, no expected outputs)
```

### 2.2 Explicit Boundary Matrix

| Source Component | Target Component | Allowed Communication | Explicitly Prohibited |
| :--- | :--- | :--- | :--- |
| **React SPA** | **Spring Boot API** | `/api/v1/student/**`, `/api/v1/faculty/**`, `/api/v1/admin/**` over HTTPS | Direct connection to PostgreSQL, `execution-worker`, or Docker Engine |
| **Spring Boot API** | **PostgreSQL 16** | Reads/writes domain tables (`assessment_app` role) + enqueues `execution_jobs` | **Any access to `/var/run/docker.sock` or container lifecycle** |
| **`execution-worker`** | **PostgreSQL 16** | `FOR UPDATE SKIP LOCKED` lease/heartbeat, read problem/test cases, write results & `audit_logs` (`assessment_worker` role) | Reading `users.password_hash`, `auth_tokens`, `account_locks`, `spring_session*`, `flyway_schema_history` |
| **`execution-worker`** | **Docker Engine** | `docker-java` (pinned version, minimum required operations only) over local Unix socket (Rootless Docker or restricted socket proxy in prod; WSL2 named pipe in Windows dev) | Accepting remote unauthenticated `tcp://` Docker endpoints; enabling unused Docker API operations; passing student input into Docker CLI/host paths |
| **Sandbox Container** | **Everything Else** | **Stdin/Stdout/Stderr pipes only** during controlled `javac` / `java` exec | Network (`--network=none`), host filesystem, `/var/run/docker.sock`, expected test outputs, host env vars |

---

## 3. Java Execution Lifecycle

The M2 prototype enforces the approved **single-file `Main.java`** contract (`public class Main`, `public static void main(String[] args)`, Java 21 LTS, `stdin`/`stdout`). Multi-file submissions remain deferred.

### 3.1 Pre-Execution Validation & Absolute Job Envelope (Before Container Creation)
1. Reject if `file_name != "Main.java"` or payload exceeds `65,536` bytes (`64 KB`).
2. Reject empty/whitespace-only code or explicit `package ` declaration outside unnamed default package.
3. Enforce **maximum `25` test cases per coding problem** (`1 <= testCases.size() <= 25`, with individual `weight` bounded `1..1000`, so `1 <= totalWeight <= 25,000`).
4. Verify `execution_jobs` lease (`fencing_token` active and `cancel_requested == false`).
5. Compute **one immutable absolute job deadline**: `jobDeadline = jobStartedAt.plusMillis(45_000)` (`10,000 ms` compile budget + `30,000 ms` total test execution budget + `5,000 ms` reserved persistence/cleanup buffer). Heartbeat lease renewals **MUST NEVER** extend `jobDeadline`.

### 3.2 Stage-by-Stage Sandbox Execution (Zero Shell Interpolation)

All runtime calls use **explicit argument arrays** (`Cmd: [...]`), never `/bin/sh -c`:

1. **Stage 1 — Ephemeral Container Creation, Startup & Workspace Setup (`COMPILING`):**
   - **Pre-Start Container Creation (Stopped State):** Create the container in a stopped state from the digest-pinned `eclipse-temurin:21-jdk-noble@sha256:73e4d7a361df7eef4997dda5ee4cde2d1d1fbbb78d2b83d38a8902886666b585` image (never auto-pulling images during job execution) with labels `assessment.sandbox=true`, `assessment.worker_instance_id=<uuid>`, `assessment.job_id=<uuid>`, and the full approved Section 4 isolation configuration (`--user 65534:65534`, `--network=none`, `--read-only`, `--tmpfs /workspace:rw,noexec,nosuid,nodev,size=32m,uid=65534,gid=65534,mode=0755`, `--tmpfs /tmp:rw,noexec,nosuid,nodev,size=16m,uid=65534,gid=65534,mode=0700`, zero host bind mounts or Docker socket mounts, `--cap-drop=ALL`, `--privileged=false`, `--security-opt no-new-privileges:true`, `--cpus=0.5`, `--memory=256m --memory-swap=256m`, `--pids-limit=64`, `--ulimit` limits, scrubbed environment, SHA-256 verified custom `seccomp` JSON, and AppArmor `ENFORCED` default), configured with a **fixed, worker-controlled waiting command** (e.g., `["/bin/sleep", "60"]`, never student-supplied and never `/bin/sh -c`). Immediately verify applied container settings after create/start via `docker inspect` (`InspectContainerCmd`).
   - **Post-Start Setup Sequence (All Commands Fixed & Worker-Controlled, Zero Shell Interpolation, Zero Student Code Execution):**
     1. **Start Isolated Container:** Start the container (`startContainer`) with the fixed waiting process (`["/bin/sleep", "60"]`) so `/workspace` and `/tmp` `tmpfs` mounts are initialized and all container isolation settings are active before any file upload or setup.
     2. **Create Workspace Directories via Docker `exec` (Inherited `65534:65534` Ownership):** Execute fixed argument array `["/bin/mkdir", "-p", "/workspace/src", "/workspace/out"]` as UID/GID `65534:65534` inside the already-mounted `/workspace` `tmpfs`. Both `/workspace/src` and `/workspace/out` inherit UID/GID `65534:65534` because `/workspace` `tmpfs` is mounted with `uid=65534,gid=65534` and the directories are created by the container's unprivileged `65534:65534` user — **no `chown` command is executed, and `--cap-drop=ALL` (without `CAP_CHOWN`) remains strictly preserved**.
     3. **Upload `Main.java` via Docker `putArchive`:** Stream `Main.java` retaining explicit numeric UID/GID **`65534:65534`** metadata in the `Main.java` tar entry via Docker `putArchive` into the existing, currently writable `/workspace/src` directory (`path=/workspace/src`).
     4. **Set Final Permissions via Docker `exec`:** Apply read-only source permissions and writable output permissions using fixed argument arrays (no shell interpolation):
        - `/workspace/src/Main.java`: `0444` (`["/bin/chmod", "0444", "/workspace/src/Main.java"]`)
        - `/workspace/src`: `0555` (`["/bin/chmod", "0555", "/workspace/src"]`, locked read-only after `putArchive`)
        - `/workspace/out`: `0755` (`["/bin/chmod", "0755", "/workspace/out"]`)
     5. **Verify Ownership Read-Only via `stat` Before Compilation:** Execute fixed read-only command array `["/usr/bin/stat", "-c", "%n:%u:%g", "/workspace/src", "/workspace/out", "/workspace/src/Main.java"]` and verify `exitCode == 0` and exact `65534:65534` numeric UID/GID on both directories and `Main.java`; **abort setup immediately**, classify as an infrastructure/setup failure (never a student `FAILED` outcome), and destroy container in `finally` if any check fails.
     6. **Execute `javac` via Docker `exec`:** Run `javac` through Docker `exec` (`execCreate` + `execStart`) as UID/GID `65534:65534` using the Stage 2 fixed command array and continue the existing compilation, execution, scoring, and cleanup lifecycle.
2. **Stage 2 — Java 21 Compilation (`10,000 ms` Hard Wall-Clock Cap):**
   - Docker `exec` command array (UID/GID `65534:65534`):
     `["/opt/java/openjdk/bin/javac", "-proc:none", "-encoding", "UTF-8", "-d", "/workspace/out", "/workspace/src/Main.java"]`
   - `-proc:none` disables compile-time annotation processor code execution.
   - Worker drains stdout and stderr **concurrently** using bounded byte buffers enforcing the `256 KB` combined raw limit and `16 KB` combined persisted excerpt cap (Section 3.3).
   - If compilation fails (`exitCode != 0`) or hits compile/job deadline: strip `/workspace/src/` prefixes from diagnostics, record `COMPILATION_ERROR` or `TIME_LIMIT_EXCEEDED` (`scorePercent = 0`, `passed = false`), skip Stage 3, and destroy container in `finally`.
3. **Stage 3 — Sequential Test-Case Execution (`RUNNING`):**
   - Track `executionCutoff = jobDeadline.minusMillis(5_000)` (enforcing the `5,000 ms` reserve at `jobStartedAt + 40_000 ms` for final result persistence and container cleanup).
   - For each `coding_test_cases` row (`<= 25`) ordered by `case_order` (public sample cases first, then hidden cases):
     - **Absolute Deadline Check Before Every Case:** Compute `remainingMillis = Duration.between(clock.instant(), executionCutoff).toMillis()`. If `remainingMillis <= 0`, **terminate loop immediately** (mark remaining unexecuted cases `SKIPPED`, stop/kill container, proceed to Stage 4 within the `5,000 ms` reserve).
     - Check cancellation/lease fencing (`15 s` heartbeat & `cancel_requested`); abort immediately if revoked/cancelled.
     - Invoke fixed command array with `input_data` piped exclusively over **stdin**:
       `["/opt/java/openjdk/bin/java", "-Xmx128m", "-Xms32m", "-XX:+UseSerialGC", "-XX:ActiveProcessorCount=1", "-XX:-UsePerfData", "-cp", "/workspace/out", "Main"]`
     - Effective case deadline MUST be `Math.min(problem.time_limit_ms, remainingMillis)` (default `problem.time_limit_ms = 2000 ms`, allowed `500–10000 ms`).
     - Drain stdout and stderr **concurrently** under the `256 KB` combined raw byte limit (`stdout + stderr <= 262,144` bytes) and `16 KB` combined persisted diagnostic excerpt cap (Section 3.3).
     - Classify test result using evidence-based rules (Section 3.4):
       - Wall-clock exceeded (`effectiveCaseTimeout`, `executionCutoff`, or `jobDeadline`) -> kill process/container (`workerKillReason = TIMEOUT`) -> `TIME_LIMIT_EXCEEDED`
       - Aggregate output exceeded (`combinedBytes > 262,144`) -> kill process/container (`workerKillReason = OUTPUT_LIMIT`) -> `RUNTIME_ERROR`
       - Confirmed memory exhaustion (`State.OOMKilled == true` or recognized JVM OOM stderr signature — Section 3.4) -> `MEMORY_LIMIT_EXCEEDED`
       - Ambiguous/other non-zero exit (`PID_LIMIT_EXHAUSTION`, `UNKNOWN_RESOURCE_FAILURE`, or uncaught exception) -> `RUNTIME_ERROR`
       - Exit code `0` -> normalize both `actualStdout` and `expected_output` **in worker memory** (convert `CRLF` to `LF`, trim trailing spaces and tabs on each line, ignore trailing newline differences, and preserve leading whitespace and all other characters), then compare normalized outputs for exact equality -> `PASSED` or `WRONG_ANSWER`.
4. **Stage 4 — Overflow-Safe Weighted Partial Scoring, Terminal Status & Bounded Cleanup (`5,000 ms` Reserve):**
   - Sum `earnedWeight` (`long`) across `PASSED` cases and `totalWeight` (`long`) across all cases (`1 <= totalWeight <= 25,000`).
   - Compute overflow-safe integer `scorePercent` in `[0, 100]` using `BigDecimal` `RoundingMode.HALF_UP`:
     ```text
     BigDecimal.valueOf(earnedWeight)
         .multiply(BigDecimal.valueOf(100))
         .divide(BigDecimal.valueOf(totalWeight), 0, RoundingMode.HALF_UP)
         .intValueExact()
     ```
   - **Overall Submission Status & Per-Case Preservation:** Set `passed = (scorePercent >= problem.passing_score_percent)` and determine overall submission terminal grading status (`PASSED` or `FAILED`) **exclusively** from the weighted `scorePercent` against `problem.passing_score_percent`. Preserve each individual test case's status (including `TIME_LIMIT_EXCEEDED` and `RUNTIME_ERROR`) in `coding_test_case_results` regardless of overall `PASSED`/`FAILED`.
   - **Infrastructure Failure Separation:** Infrastructure failures (e.g., Docker daemon errors, worker crash/dead-letter exhaustion, DB lease errors, workspace setup failure) MUST be classified separately (e.g., `SYSTEM_ERROR` / internal infrastructure status) and MUST NOT count as student failures (`FAILED`).
   - Persist results atomically under the `fencing_token` guard; destroy container via `docker-java` (`killContainer` + `removeContainer(..., force=true, removeVolumes=true)` with `<= 2,000 ms` HTTP client timeouts) in `finally`. If cleanup exceeds the `5 s` reserve or fails, emit `CONTAINER_CLEANUP_TIMEOUT`, leave `assessment.sandbox=true` label for the `75 s` orphan reaper, and never commit stale results if `fencing_token` was superseded.

### 3.3 Concurrent Stream Draining & Output Budgets (`256 KB` Raw / `16 KB` Persisted Combined)
- **Raw Stream Kill Threshold (`256 KB` Combined):** The `262,144`-byte raw limit applies to **`stdoutBytes + stderrBytes` combined** per execution (NOT `256 KB` per stream).
- **Concurrent Non-Blocking Drain:** `execution-worker` MUST drain `stdout` and `stderr` concurrently on separate bounded reader tasks sharing one `AtomicLong combinedBytesRead` counter; sequential draining is prohibited because filling one OS pipe could deadlock the other reader.
- **Immediate Termination:** As soon as `combinedBytesRead.addAndGet(chunkLen) > 262,144`, the reader triggers immediate container/exec termination (`workerKillReason = OUTPUT_LIMIT`) so output floods cannot exhaust worker JVM heap.
- **Combined Persisted Diagnostic Budget (`16 KB` Total Across Both Streams):**
  - For each execution/test case, the **total persisted excerpt size (`OCTET_LENGTH(actual_output_excerpt) + OCTET_LENGTH(error_excerpt)`) MUST NOT exceed `16,384` bytes (`16 KB`)** (and `compiler_output <= 16,384` bytes).
  - **Stream Allocation Rule:** Reserve up to **`8,192` bytes (`8 KB`) for `stdout`** and **`8,192` bytes (`8 KB`) for `stderr`** during live capture (`2 × 8,192 = 16,384` bytes max in worker heap), with an optional unused-slack reallocation at finalization: if one stream uses fewer than `8,192` bytes (e.g., `stderr = 0` bytes on clean runs), the unused portion up to `16,384 - otherStreamBytes` may be filled from a `16 KB` ring/cap on the other stream, provided `stdoutBytesPersisted + stderrBytesPersisted <= 16,384` always holds.
  - **Truncation Marker Within Budget:** When either stream exceeds its final byte allowance, truncate on a valid UTF-8 code-point boundary and reserve space for the `...[truncated]` marker **inside** that allowance (`maxContentBytes = streamAllowance - markerByteLength`), guaranteeing truncation metadata never pushes combined persisted diagnostics over `16,384` bytes.

### 3.4 Evidence-Based Memory-Exhaustion Classification
The worker MUST NOT rely solely on exit code `137` (worker `TIMEOUT` / `OUTPUT_LIMIT` kills also produce exit code `137`) and MUST NOT claim stderr signatures detect every native memory failure (abrupt native aborts/allocations can terminate silently without writing stderr). Classification follows this evidence-based order:
1. **Worker-Initiated Kills First:** `workerKillReason == TIMEOUT` -> `TIME_LIMIT_EXCEEDED`; `workerKillReason == OUTPUT_LIMIT` -> `RUNTIME_ERROR` (never misclassified as memory OOM).
2. **Confirmed Docker / cgroup OOM (`CGROUP_OOM`):** Inspect container state via Docker API (`inspectContainer`). When `State.OOMKilled == true`, classify **`MEMORY_LIMIT_EXCEEDED`** (`memoryClassificationReason = CGROUP_OOM`).
3. **Recognized JVM OOM Signature (`JVM_OOM`):** When `ExitCode != 0`, `State.OOMKilled == false`, and captured stderr contains a recognized `java.lang.OutOfMemoryError` memory cause (`Java heap space`, `GC overhead limit exceeded`, `Metaspace`, `Direct buffer memory`, `Requested array size exceeds VM limit`, `Compressed class space`, or JVM `Native memory allocation (mmap) failed`), classify **`MEMORY_LIMIT_EXCEEDED`** (`memoryClassificationReason = JVM_OOM`).
4. **Thread / PID Exhaustion (`PID_LIMIT_EXHAUSTION`):** When stderr shows `OutOfMemoryError: unable to create native thread` or `pthread_create` failure under `--pids-limit=64`, classify **`RUNTIME_ERROR`** (`memoryClassificationReason = PID_LIMIT_EXHAUSTION`).
5. **Ambiguous or Incomplete Evidence (`UNKNOWN_RESOURCE_FAILURE`):** When a process exits abnormally (`ExitCode != 0`), `workerKillReason == NONE`, `State.OOMKilled == false`, and no recognized JVM OOM or PID-limit signature was captured (e.g., silent native abort / `SIGABRT` `134` / `SIGSEGV` `139` / unexplained `137`), classify **`RUNTIME_ERROR`** with **`memoryClassificationReason = UNKNOWN_RESOURCE_FAILURE`** rather than guessing `MEMORY_LIMIT_EXCEEDED`.
6. **Recorded Evidence:** Worker persists/logs `exitCode`, `oomKilled` boolean, `memoryClassificationReason`, and bounded `error_excerpt` (within the `16 KB` combined diagnostic budget) internally for faculty/admin diagnostics.

---

## 4. Container Isolation Specification

Every sandbox container launched by the M2 prototype MUST apply all controls from `PHASE2_M1_SECURITY_SPECIFICATION.md`:

| Control | Exact Setting | Verification Rationale |
| :--- | :--- | :--- |
| **Non-Root User** | `--user 65534:65534` (`nobody:nogroup`) | Student process has no root UID/GID inside container. |
| **Network** | `--network=none` | Eliminates external IP, DNS, API (`:8081`), PostgreSQL (`:5433`), and metadata SSRF. |
| **Root Filesystem** | `--read-only` | Prevents tampering with JDK binaries, system libs, and `/etc`. |
| **Workspace `tmpfs`** | `--tmpfs /workspace:rw,noexec,nosuid,nodev,size=32m,uid=65534,gid=65534,mode=0755` | `65534:65534` + `0755` lets `javac` write `.class` files to `/workspace/out` and `java` read them via POSIX file I/O under `noexec` (blocking native ELF execution). |
| **Temp `tmpfs`** | `--tmpfs /tmp:rw,noexec,nosuid,nodev,size=16m,uid=65534,gid=65534,mode=0700` | Tight writable temp quota owned exclusively by `65534:65534` with `noexec,nosuid,nodev`. |
| **Host Bind Mounts** | **None (`Binds = []`)** | Zero host path visibility and zero Docker socket mount. |
| **Capabilities** | `--cap-drop=ALL` | Drops all Linux capabilities. |
| **Privilege Escalation** | `--privileged=false`, `--security-opt no-new-privileges:true` | Blocks SUID/SGID privilege gain. |
| **CPU Limit** | `--cpus=0.5` | Throttles CPU bursts to `0.5` cores per sandbox via cgroup v2. |
| **Memory & Swap** | `--memory=256m --memory-swap=256m` (JVM `-Xmx128m`) | Disables swap and enforces a hard `256 MB` cgroup memory cap. Confirmed cgroup OOM classification relies on Docker `State.OOMKilled == true` (`CGROUP_OOM`), while recognized `OutOfMemoryError` stderr signatures separately identify `JVM_OOM`; exit code `137` alone is insufficient to classify a memory failure (worker timeout/output kills also send `SIGKILL`). |
| **Process Limit** | `--pids-limit=64` | Stops fork bombs and thread bombs while supporting single-core `SerialGC` JVM. |
| **File & FD Limits** | `--ulimit nofile=64:64`, `--ulimit fsize=4194304` (`4 MB`) | Caps file descriptor exhaustion and oversized single-file writes. |
| **AppArmor & Seccomp** | **AppArmor:** Defaults to `WORKER_APPARMOR_MODE=ENFORCED` (`apparmor=docker-default`); fails closed if unavailable/detached on production Linux (never silently disabled). Windows Docker Desktop local dev requires explicit `WORKER_APPARMOR_MODE=WSL2_DEV_DISABLED`.<br>**Seccomp:** Versioned custom profile (`execution-worker/src/main/resources/seccomp/seccomp-java-sandbox.json` / `/etc/learnforge/seccomp-java-sandbox.json`), loaded and **SHA-256 verified** at startup, sent as `"seccomp=" + jsonContent` (never `"seccomp=unconfined"` or silent weaker fallback). | Restricts dangerous syscalls (`ptrace`, `bpf`, `mount`, `unshare`, `clone(CLONE_NEW*)`) and kernel MAC surfaces. Windows Docker Desktop WSL2 limitations are reported explicitly; Ubuntu 24.04 LTS enforcement remains a separate mandatory production validation (`TC-19`). |
| **Environment** | Scrubbed (`LANG=C.UTF-8`, `LC_ALL=C.UTF-8` only) | Zero worker secrets or host paths passed to sandbox. |
| **Image Digest** | `eclipse-temurin:21-jdk-noble@sha256:73e4d7a361df7eef4997dda5ee4cde2d1d1fbbb78d2b83d38a8902886666b585` | Local verification succeeded (`OS: linux`, `Architecture: amd64`, OpenJDK `21.0.13.1` LTS, image pull + digest match + `java -version`); **not Ubuntu production validation**. |

### 4.1 Verified Local Base Image Record (Non-Production)

- **Pinned Image Reference:** `eclipse-temurin:21-jdk-noble@sha256:73e4d7a361df7eef4997dda5ee4cde2d1d1fbbb78d2b83d38a8902886666b585`
- **OS:** `linux`
- **Architecture:** `amd64`
- **Java:** `OpenJDK 21.0.13.1 LTS`
- **Local Verification Results:** Image pull succeeded, resolved digest matched `sha256:73e4d7a361df7eef4997dda5ee4cde2d1d1fbbb78d2b83d38a8902886666b585`, and `java -version` succeeded.
- **Scope Boundary:** Records local base-image pull and runtime verification only; **does NOT claim or substitute for Ubuntu 24.04 LTS production host validation**.

---

## 5. Resource-Limit Validation Matrix

Every resource limit MUST be proven empirically during M2 validation using explicit adversarial inputs:

| Abuse Vector | Test Mechanism / Payload | Configured Limit | Expected Prototype Result | Required Verification Evidence |
| :--- | :--- | :--- | :--- | :--- |
| **Memory Exhaustion & Ambiguous Failure** | 4 sub-cases:<br>a) Heap `new byte[200_000_000]`<br>b) DirectByteBuffer `ByteBuffer.allocateDirect(300_000_000)`<br>c) Native/RSS > `256m` triggering cgroup kill<br>d) Simulated silent abort (`exit != 0`, `OOMKilled=false`, empty/unrecognized stderr) | `--memory=256m --memory-swap=256m`, `-Xmx128m` | a/b) `MEMORY_LIMIT_EXCEEDED` (`JVM_OOM`);<br>c) `MEMORY_LIMIT_EXCEEDED` (`CGROUP_OOM` when `OOMKilled=true`);<br>d) `RUNTIME_ERROR` (`UNKNOWN_RESOURCE_FAILURE`, no guessed OOM); TLE `137` never misclassified as MLE. | Worker records `exitCode`, `oomKilled`, `memoryClassificationReason`, and sanitized excerpt; host & worker RAM unaffected; container removed. |
| **Infinite Loop & CPU Exhaustion** | `long x = 0; while (true) { x++; }` | `--cpus=0.5`, test timeout `2000 ms` | Killed cleanly around `~2000 ms` (`workerKillReason = TIMEOUT`, `exit 137`, `OOMKilled=false`); outcome `TIME_LIMIT_EXCEEDED`; CPU bounded to `0.5` core. | Elapsed wall time `~2000–2500 ms`; `oomKilled=false`; `docker stats` / cgroup shows <= `50%` single-CPU quota; container removed. |
| **Excessive Process / Thread Creation** | Loop spawning 500 `Thread`s or `ProcessBuilder("java", "-version")` | `--pids-limit=64` | Fails inside sandbox (`unable to create native thread` / `EAGAIN` -> `RUNTIME_ERROR` with `PID_LIMIT_EXHAUSTION`); host PID count stays flat. | Host PID count unchanged after test; `oomKilled=false`; container removed. |
| **Excessive Stdout + Stderr Flood** | Concurrent flood: `150 KB` to `stdout` + `150 KB` to `stderr` (`300 KB` combined > `256 KB`), plus continuous `4 KB` stdout flood | `256 KB` **combined** `stdout + stderr` raw kill threshold; `16 KB` **combined** persisted diagnostic excerpt | Both abort immediately at `256 KB` combined bytes (`OUTPUT_LIMIT`); combined `actual_output_excerpt + error_excerpt <= 16,384` bytes (`8 KB` + `8 KB` or `16 KB` on active stream) including `[truncated]`. | Worker heap stays flat; `OCTET_LENGTH(actual_output_excerpt) + OCTET_LENGTH(error_excerpt) <= 16,384`; container removed. |
| **Excessive File Creation** | Open `FileOutputStream("/tmp/fill")` writing `64 MB` bytes | `--ulimit fsize=4194304` (`4 MB`), `16 MB` `/tmp` `tmpfs` (`32 MB` `/workspace`) | Write fails at `4 MB` (`ulimit fsize` / `SIGXFSZ` or `IOException: File too large` / `No space left on device`). | Outcome `RUNTIME_ERROR` / `FAILED`; host root disk usage (`df`) changes by `0` bytes; container removed. |
| **Compilation Timeout / Hang** | Massive generated compile bomb / recursive generics exceeding compile deadline | `10,000 ms` compile watchdog | `javac` process and container forcefully terminated at `~10 s`; status `TIME_LIMIT_EXCEEDED`. | Compile elapsed `~10–11 s`; zero orphan `javac` or container remaining. |
| **Runtime Timeout (Multi-Case & Hard Deadline)** | `25` cases each sleeping `1,800 ms` (`45 s` raw) exceeding the `40 s` execution cutoff (`45 s` absolute job deadline) | `2,000 ms` per-case timeout, `45,000 ms` immutable absolute job deadline | Pre-case check stops starting new cases at `40 s`; remaining cases marked `SKIPPED`; execution+cleanup finishes within `45 s`. | Total job wall time `<= 45,000 ms` (heartbeat does NOT extend `jobDeadline`); container removed. |
| **Network & Escape Probes** | `new Socket("1.1.1.1", 80)`, `HttpClient` to `127.0.0.1:8081`, reading `/var/run/docker.sock`, writing `/etc/passwd`, executing ELF in `/workspace` under `noexec` | `--network=none`, `--read-only`, no socket/host mounts, `noexec`, `cap-drop=ALL`, `seccomp` + `apparmor` | Network throws `SocketException`/`UnknownHostException`; `/var/run/docker.sock` absent; `/etc/passwd` read-only (`EROFS`); `/workspace` ELF exec denied (`EACCES`); Linux host verifies syscall denials (`ptrace`/`unshare`). | Observed exceptions match denials cleanly; `0` outbound packets; `0` host file changes. |

---

## 6. Hidden-Test Security

1. **Zero Expected Outputs in Sandbox:** `expected_output` stays strictly in `execution-worker` memory; the container never sees expected answers.
2. **Stdin-Only Injection:** Each test case streams `input_data` strictly through the container's standard input pipe (`stdin`). No `tests/` directory or input files are placed inside `/workspace`.
3. **Strict Result Visibility Separation:**
   - **Student-Facing Responses:** `GET /api/v1/student/coding-tests/{id}` returns only `is_public = true` test cases. `GET /api/v1/student/submissions/{id}` returns input/expected/actual/error details **only for `is_public = true`**. For `is_public = false`, student JSON includes **only** `caseOrder`, `weight`, `passed`, `outcome`, and `executionTimeMs` (physically excluding `input_data`, `expected_output`, `actual_output_excerpt`, and `error_excerpt`, stopping students from echoing hidden `stdin` via `System.out.println`).
   - **Faculty/Admin Diagnostics:** Authorized course-owning `FACULTY` and `ADMIN` endpoints retain full per-case diagnostics (`actual_output_excerpt`, `error_excerpt`) internally.
4. **Worker Database Role Restriction (`assessment_worker`):**
   - **Role & Membership Hygiene:** Created with `NOINHERIT`; MUST NOT be a member of `assessment_app`, `assessment_migrator`, `pg_read_all_data`, `pg_write_all_data`, or any superuser role.
   - **PUBLIC, Schema, Sequence & Default Privilege Lockdown:**
     - `REVOKE ALL ON SCHEMA public FROM PUBLIC;`
     - `REVOKE ALL ON ALL TABLES IN SCHEMA public FROM PUBLIC;`
     - `REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM PUBLIC;`
     - `GRANT USAGE ON SCHEMA public TO assessment_worker;` (NO `CREATE`!)
     - Zero `USAGE`/`SELECT`/`UPDATE` on sequences (worker uses Java `UUID.randomUUID()` PKs).
     - Ensure `ALTER DEFAULT PRIVILEGES FOR ROLE assessment_migrator IN SCHEMA public REVOKE ALL ON TABLES FROM PUBLIC, assessment_worker;` and `REVOKE ALL ON SEQUENCES FROM PUBLIC, assessment_worker;` lock down all future migration objects.
   - **Explicit Table Grants:** Narrow `SELECT` on `coding_problems` & `coding_test_cases`, narrow column-scoped `SELECT`/`UPDATE` on `coding_submissions` & `execution_jobs`, `SELECT`/`INSERT`/`DELETE` on `coding_test_case_results`, and **`INSERT`-only** access to `audit_logs` (no `SELECT`, `UPDATE`, or `DELETE`).
   - **Effective Privilege, `PUBLIC` ACL & Future-Object SQL Checks (`SQLSTATE 42501`):**
     - **Role & Inheritance:** `SELECT rolinherit FROM pg_roles WHERE rolname = 'assessment_worker'` -> `false`; `SELECT pg_has_role('assessment_worker', 'assessment_app', 'MEMBER')` -> `false`; `SELECT pg_has_role('assessment_worker', 'assessment_migrator', 'MEMBER')` -> `false`.
     - **`PUBLIC` Pseudo-Role ACL Inspection (`grantee = 0` via `aclexplode`, NOT role-name functions):**
       - Schema `public` ACL: `SELECT COUNT(*) FROM pg_namespace n, LATERAL aclexplode(COALESCE(n.nspacl, acldefault('n', n.nspowner))) a WHERE n.nspname = 'public' AND a.grantee = 0;` -> **`0` rows/count** (zero `PUBLIC` schema grants).
       - All tables in `public`: `SELECT c.relname, a.privilege_type FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace, LATERAL aclexplode(COALESCE(c.relacl, acldefault('r', c.relowner))) a WHERE n.nspname = 'public' AND c.relkind IN ('r','p','v','m','f') AND a.grantee = 0;` -> **`0` rows**.
       - All sequences in `public`: `SELECT c.relname, a.privilege_type FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace, LATERAL aclexplode(COALESCE(c.relacl, acldefault('S', c.relowner))) a WHERE n.nspname = 'public' AND c.relkind = 'S' AND a.grantee = 0;` -> **`0` rows**.
     - **`assessment_worker` Effective Schema, `audit_logs` & Auth/Session Privileges:**
       - `SELECT has_schema_privilege('assessment_worker', 'public', 'CREATE')` -> `false` (therefore `CREATE TABLE ...` as `assessment_worker` MUST fail with **`SQLSTATE 42501`**); `SELECT has_schema_privilege('assessment_worker', 'public', 'USAGE')` -> `true`.
       - `audit_logs` (`INSERT`-only): `has_table_privilege('assessment_worker', 'audit_logs', 'INSERT')` -> `true`, while `SELECT`/`UPDATE`/`DELETE` -> `false`. Verify an authorized `INSERT INTO audit_logs ...` as `assessment_worker` **succeeds**, whereas `SELECT * FROM audit_logs` and `DELETE FROM audit_logs` fail with **`SQLSTATE 42501`**.
       - `has_table_privilege('assessment_worker', tbl, priv)` MUST return `false` across `SELECT, INSERT, UPDATE, DELETE` for `users`, `auth_tokens`, `account_locks`, `spring_session`, `spring_session_attributes`, and `flyway_schema_history`, and live queries against those tables as `assessment_worker` MUST fail with **`SQLSTATE 42501`**.
     - **Future Migration Objects Test:** After applying `assessment_migrator` `ALTER DEFAULT PRIVILEGES`, have `assessment_migrator` execute `CREATE TABLE future_sensitive_records (id UUID PRIMARY KEY, secret TEXT); CREATE SEQUENCE future_token_seq;`. Verify:
       - `aclexplode` (`grantee = 0`) returns **`0` rows** for `future_sensitive_records` and `future_token_seq` (`PUBLIC` has zero grants).
       - `SELECT has_table_privilege('assessment_worker', 'future_sensitive_records', 'SELECT')` -> `false`, and `SELECT has_sequence_privilege('assessment_worker', 'future_token_seq', 'USAGE')` -> `false`.
       - Live `SELECT * FROM future_sensitive_records` and `SELECT nextval('future_token_seq')` executed as `assessment_worker` MUST fail with **`SQLSTATE 42501`**.

---

## 7. Worker Reliability & Concurrency Safety

1. **Independent Timer Separation (`45 s` Job Deadline vs. `60 s` Lease Ceiling vs. `75 s` Orphan Reaper):**
   - **`45-second` Absolute Job Deadline (`job_deadline = job_started_at + 45 s`):** Immutable execution ceiling covering `javac` (`<= 10 s`), sequential test runs (`<= 30 s`, stopped at `execution_cutoff = job_started_at + 40 s`), and the `5 s` cleanup/persistence reserve (`40 s .. 45 s`). Heartbeats never extend `job_deadline`.
   - **`60-second` Lease Ceiling (`locked_until`):** Protects DB job ownership against premature dual-dispatch while alive. Initial claim increments monotonic `fencing_token` (`+1`), sets `attempt_count = attempt_count + 1`, `job_started_at = NOW()`, and `locked_until = NOW() + 60 s`. Every `15 s`, active worker renews `locked_until = LEAST(NOW() + 45 s, job_started_at + 60 s)`.
   - **`75-second` Orphan Reaper Threshold (`15 s` Periodic Interval -> `75–90 s` Cleanup Window) & Fail-Closed Multi-Worker Ownership Rules:**
     - **Unique Worker Ownership & Job Labels:** Every sandbox container MUST carry `assessment.sandbox=true`, `assessment.worker_instance_id=<unique-worker-instance-uuid>`, and `assessment.job_id=<uuid>` (plus `assessment.fencing_token=<token>` when lease-backed execution is active).
     - **Explicit `LeaseLookupPort` Outcomes (Fail Closed):** Cross-worker stale-container evaluation queries `LeaseLookupPort`, which returns one of three explicit states:
       - `ACTIVE`: An active lease still owns the job (`status = 'LEASED'` and `locked_until >= NOW()` with matching active fencing/ownership) -> **MUST NOT delete container**.
       - `EXPIRED`: Database lookup succeeded and **conclusively proves** the lease has expired and fencing-token/recovery checks confirm no valid worker still owns the job (e.g., lease expired/re-queued with superseded fencing token or terminal DB state) -> **cleanup eligible** once age `> 75 s` and `assessment.sandbox=true` checks also pass.
       - `UNKNOWN`: Status cannot be proven conclusively (pre-DB wiring stub, database unavailable, lookup timeout, missing row, or inconsistent ownership/fencing metadata) -> **FAIL CLOSED: MUST NOT delete container**.
     - **No Age-Only Cross-Worker Deletion:** Worker B **MUST NEVER** remove Worker A's container simply because its age exceeds `75 seconds`. Cleanup of another instance's container is allowed **only** when `LeaseLookupPort` conclusively returns `EXPIRED` and fencing-token/recovery checks confirm no valid worker still owns the job. `UNKNOWN`, database unavailability, lookup timeout, or inconsistent ownership information **MUST prevent container deletion**.
     - **Startup Cleanup Rule (Including Pre-DB Safeguard):** Startup cleanup MUST NOT indiscriminately delete every container carrying `assessment.sandbox=true` and MUST NOT touch active containers owned by another live worker. **Until PostgreSQL lease verification is implemented**, default `LeaseLookupPort` returns `UNKNOWN`, so startup cleanup MUST leave containers owned by other `assessment.worker_instance_id` instances untouched.
     - **Shutdown Cleanup Rule:** Clean shutdown MUST ONLY stop/remove containers owned by the **current** worker instance (`assessment.worker_instance_id == currentWorkerInstanceId`), verified alongside `assessment.sandbox=true`.
     - **Stale Container Verification Before Removal:** Before the `15 s` periodic reaper destroys any stale container, it MUST verify: (1) secondary check confirming `assessment.sandbox=true`, (2) `assessment.worker_instance_id` ownership, (3) age exceeding `75 s` (`> 60 s` lease ceiling and `45 s` job deadline), and (4) `LeaseLookupPort` conclusively returning `EXPIRED` with fencing-token/recovery verification confirming no valid worker still owns the job. Healthy jobs are never killed prematurely, and verified abandoned crash containers are removed within **`75–90 seconds`** of creation.
     - **Strict Label-Scoped / No-Prune Safeguard:** Orphan cleanup **MUST ONLY** list and remove containers carrying the exact `assessment.sandbox=true` label (filtered in the Docker API query and re-verified on inspected container labels before removal), and **MUST NEVER** call indiscriminate global prune APIs (`docker container prune` / `PruneType.CONTAINERS`) or touch unrelated containers (such as PostgreSQL, API, proxy, or developer containers).
2. **Crash Recovery & Stale-Worker Fencing:**
   - If Worker A crashes without releasing its lease, heartbeats cease and `locked_until` expires (`<= 60 s` after claim or `<= 45 s` after last heartbeat).
   - Stale-lease sweeper (`15 s` interval) finds `status = 'LEASED' AND locked_until < NOW()`: if `attempt_count < 2`, re-queues to `PENDING` (`locked_until = NULL`, `worker_id = NULL`, retaining prior `fencing_token` so Worker B receives `fencing_token + 1` on claim and clears partial `coding_test_case_results` before running); if `attempt_count >= 2`, transitions job to `DEAD_LETTER` and submission to `SYSTEM_ERROR`.
   - Every progress/result write executes strictly under `WHERE id = :jobId AND status = 'LEASED' AND fencing_token = :token`. If a stalled Worker A wakes up after Worker B superseded it, `0` rows match, the transaction rolls back immediately, and Worker A cannot corrupt or duplicate results.
3. **5-Second Cleanup Reserve Enforcement & Timeout Handling:** Stopping new test cases at `40 s` reserves `5 s` for `docker kill` + `docker rm -f -v` (`2,000 ms` bounded Docker HTTP client timeouts) and fenced DB result commit. If container teardown hangs past the `5 s` reserve, fenced result persistence proceeds if `fencing_token` is still valid, `CONTAINER_CLEANUP_TIMEOUT` is alerted, and the `75 s` orphan reaper removes the container asynchronously.
4. **Duplicate Suppression:** Partial unique index `(student_user_id, problem_id) WHERE status IN ('QUEUED','COMPILING','RUNNING')` prevents parallel submissions per student/problem (`409 SUBMISSION_IN_PROGRESS`), alongside `Idempotency-Key` deduplication.

---

## 8. Docker Security & Deployment Strategy

### 8.1 Windows Docker Desktop (WSL2) — Local Prototype Scope, Transport & Limitations
- **Verified Local Engine Baseline (`desktop-linux`):** Docker Desktop `4.101.0`, Docker Engine `29.10.1` (`OS: linux`, `Arch: amd64`, Docker API `1.57`).
- **Transport Auto-Detection & Endpoint Guard:** Detect the active local transport rather than assuming `/var/run/docker.sock` (resolve explicit local override, Docker context e.g. `desktop-linux` -> `npipe:////./pipe/dockerDesktopLinuxEngine` / `docker_engine` on Windows, or Rootless/`/var/run/docker.sock` on Linux). Reject unapproved remote `tcp://` / `http://` Docker endpoints; keep all calls behind a narrow `DockerGateway` interface with bounded HTTP/operation timeouts (`<= 2,000 ms` connect/cleanup, `<= 5,000 ms` lifecycle control); never auto-pull images during job execution.
- **Docker API Negotiation Verification (`Engine 29.10.1`):** Do not assume `docker-java 3.7.1` compatibility from library version alone — live integration tests (`DockerSandboxLifecycleIT`) MUST test **both** unversioned API negotiation and explicit `API 1.44` against Engine `29.10.1` before locking the API version setting.
- **Strengths ($0 Cost):** Validates single-file `Main.java` compilation/execution, `65534:65534` `tmpfs` (`noexec`) behavior, `--read-only`, `--network=none`, cgroup memory/CPU/PID enforcement inside WSL2, stream truncation, container cleanup, `docker inspect` verification of settings, and PostgreSQL `assessment_worker` RBAC + leasing.
- **Hard Limitation (Mandatory Disclaimer):** Windows Docker Desktop runs inside a virtualized WSL2 Linux kernel, requires explicit `WORKER_APPARMOR_MODE=WSL2_DEV_DISABLED` (default `ENFORCED` fails closed), **does NOT enforce Ubuntu host AppArmor (`docker-default` / custom profiles)**, and does not share the Ubuntu 24.04 LTS kernel syscall table for custom `seccomp` validation. **Local Windows validation NEVER substitutes for Ubuntu 24.04 LTS security verification.**
- **Standalone Test Tooling (`execution-worker/pom.xml` Only):** Add `org.mockito:mockito-junit-jupiter` (`test` scope) for mocked unit tests (`*Test.java`) and `maven-failsafe-plugin` for live Docker integration tests (`*IT.java`), keeping `backend/pom.xml` and `backend` dependencies completely unchanged.

### 8.2 Ubuntu 24.04 LTS Production Validation Requirements
Before enabling student traffic on Ubuntu 24.04 LTS:
1. Verify Linux cgroup v2 `memory` and `pids` controllers are active (`/sys/fs/cgroup/cgroup.controllers`).
2. Verify `aa-status` shows `docker-default` AppArmor active and attached to running sandbox containers (`docker inspect`).
3. Validate versioned `/etc/learnforge/seccomp-java-sandbox.json` (tracked in Git with SHA-256 checksum) against both normal Java 21 workloads and blocked syscall probes (`ptrace`, `unshare`, `mount`, `bpf`).

### 8.3 Rootless Docker vs. Restricted Docker Socket Proxy & Dedicated Worker Host

| Option | Security Mechanism & Mandatory Policy | Pilot vs. Production Role |
| :--- | :--- | :--- |
| **Rootless Docker (`assessment-worker` UID)** | Docker daemon & container runtime execute entirely in unprivileged user space; worker compromise cannot yield direct host-root access. | **Preferred Production Baseline** on Ubuntu 24.04 LTS (verify cgroup v2 delegation works cleanly for `--memory` and `--pids-limit`). |
| **Restricted Docker Socket Proxy** | Required if rootful Docker Engine is used. Must enforce an **explicit HTTP allowlist** (`POST /v*/containers/create`, `start`, `PUT .../archive`, `POST .../exec`, `POST /exec/*/start`, `GET /v*/containers/json`, `GET /v*/containers/*/json`, `POST .../kill`, `DELETE .../containers/*`, `/_ping`) AND **inspect JSON bodies** to reject (`403`): `Privileged=true`, non-empty `Binds`/`Mounts`, `NetworkMode != "none"`, `CapAdd`, non-`65534` `User`, `ReadonlyRootfs != true`, host `PidMode`/`IpcMode`, plus block all `/build`, `/containers/prune`, and `/images/create` pulls. | **Mandatory Guard if Rootful Docker Is Used** — **Residual Risk:** A socket proxy reduces exposed API verbs, but is **not equivalent to removing rootful Docker daemon access** (a proxy validation bug or runtime 0-day still touches a rootful daemon). |
| **Dedicated Worker Host** | Isolates `execution-worker` + Docker Engine onto a separate Ubuntu 24.04 LTS runner VPS away from the public Spring Boot API / TLS / PostgreSQL host. | **Recommended Production Architecture:** Strongly reduces blast radius by isolating API TLS keys, `spring_session`, and `users` credentials from sandbox workloads. |

---

## 9. Numbered Validation Test Plan

**Result Definitions Used Below:**
- **PASS:** Test executes against real runtime/DB and meets 100% of expected assertions + `0` orphan containers.
- **FAIL:** Any assertion, limit, cleanup, or confidentiality check fails.
- **NOT VALIDATED:** Environment lacks required capability (e.g., Ubuntu AppArmor/seccomp checked on Windows only).

| ID | Category | Scenario & Verification Procedure | PASS Criteria | FAIL Criteria |
| :--- | :--- | :--- | :--- | :--- |
| **TC-01** | Normal Execution & Stdout Normalization | Valid `Main.java` reads `stdin` integers and prints weighted outputs; test exact match plus `CRLF` vs. `LF`, trailing spaces/tabs per line, trailing newline differences, and sensitivity to leading whitespace differences across 2 public + 2 hidden weighted cases (`weights: 1, 1, 2, 4`). | Leading whitespace preserved (`WRONG_ANSWER` if altered); `CRLF`/trailing space+tab/trailing-newline variants pass cleanly (`PASSED`, `scorePercent = 100`, `passed = true`, `0` zombies). | Compile/run failure, trailing-whitespace false fail, leading-whitespace ignored, wrong score, or leftover container. |
| **TC-02** | Overflow-Safe Weighted Scoring, Status Threshold & Separation | Run `BigDecimal` `HALF_UP` scoring across boundary cases: a) `weights: 1,2,3` (`earned=3/6 -> 50%`), b) `weights: 1,7` (`earned=1/8 = 12.5 -> 13%`), c) `weights: 1,1,1` (`1/3 -> 33%`, `2/3 -> 67%`), d) `0` earned (`0%`), e) `25` cases × max `weight=1000` (`totalWeight=25,000`), f) boundary near `Integer.MAX_VALUE`, plus g) mixed outcomes (weighted pass despite a case `TIME_LIMIT_EXCEEDED`/`RUNTIME_ERROR`) and simulated Docker/DB infra fault. | Exact `HALF_UP` integers (`50, 13, 33, 67, 0, 100`), zero overflow; overall `PASSED`/`FAILED` matches `scorePercent >= passing_score_percent` exclusively while preserving per-case `TIME_LIMIT_EXCEEDED`/`RUNTIME_ERROR`; infra faults record separate infra status (never `FAILED`). | Precision drift, overflow, per-case fault overwritten or overriding score threshold, or infra fault counted as student `FAILED`. |
| **TC-03** | Input Format & Case-Count Rejection | Submit `Helper.java`, `> 64 KB` file, `package com.evil;`, or authoring `> 25` test cases / `weight=0` / `weight=1001`. | Rejected with `400` at API validation before job/problem persistence. | Invalid submission or oversized test set accepted. |
| **TC-04** | Compilation Error | Syntax error + annotation processor `@SupportedAnnotationTypes("*")` class inside `Main.java`. | `COMPILATION_ERROR`; `/workspace/src/` stripped; `-proc:none` blocks compile-time execution. | Annotation processor runs or internal path leaked. |
| **TC-05** | Runtime Exception | `Main.java` throws `NullPointerException` / divides by zero after writing partial stderr. | `RUNTIME_ERROR`, bounded stderr `<= 16 KB`, container removed. | Worker crashes or hangs. |
| **TC-06** | Runtime Timeout & TLE vs. MLE Distinction | `while (true) {}` inside `main()`. | Killed at `~2000 ms` (`workerKillReason=TIMEOUT`, `oomKilled=false`, exit `137`); classified **`TIME_LIMIT_EXCEEDED`** (NOT `MEMORY_LIMIT_EXCEEDED`), `0` zombies. | Runs past `3 s`, misclassified as MLE due to exit `137`, or leaves running container. |
| **TC-07** | Compile Timeout & Absolute Job Deadline | (a) Compile bomb > `10 s`; (b) 25 cases sleeping `1,800 ms` each (`45 s` raw) with active `15 s` heartbeats. | (a) `TIME_LIMIT_EXCEEDED` at `~10 s`; (b) execution halts at `40 s` cutoff, remaining cases `SKIPPED`, total job wall time `<= 45 s` despite heartbeats, `0` zombies. | Heartbeat extends `jobDeadline` indefinitely or total job exceeds `45 s`. |
| **TC-08** | Evidence-Based Memory Exhaustion & Ambiguous Failure | Test 4 distinct payloads: (a) heap `new byte[200_000_000]`, (b) `ByteBuffer.allocateDirect(300_000_000)`, (c) native/RSS > `256 MB` (`OOMKilled=true`), and (d) abrupt silent non-zero abort (`OOMKilled=false`, empty/unrecognized stderr). | (a)/(b) -> `MEMORY_LIMIT_EXCEEDED` (`JVM_OOM`); (c) -> `MEMORY_LIMIT_EXCEEDED` (`CGROUP_OOM`); (d) -> `RUNTIME_ERROR` (`UNKNOWN_RESOURCE_FAILURE`, NOT guessed OOM); evidence (`exitCode`, `oomKilled`, reason) recorded. | Abrupt `OOMKilled=false` abort misclassified as `MEMORY_LIMIT_EXCEEDED`, or host OOM. |
| **TC-09** | Fork / Thread Bomb | Spawn 500 `Thread`s / `ProcessBuilder("java", ...)`. | Hits `--pids-limit=64` inside sandbox (`RUNTIME_ERROR` + `PID_LIMIT_EXHAUSTION`), host PID count stable. | Host PID exhaustion or misclassified as `JVM_OOM`. |
| **TC-10** | Aggregate Raw (`256 KB`) & Combined Persisted (`16 KB`) Output Limits | (a) Concurrent `150 KB` stdout + `150 KB` stderr (`300 KB` combined > `256 KB`); (b) `32 KB` stdout with `0` stderr; (c) concurrent `12 KB` stdout + `12 KB` stderr (`24 KB` raw, under `256 KB` kill). | (a) Aborts at `256 KB` combined bytes (`OUTPUT_LIMIT`) with `stdout_excerpt + stderr_excerpt <= 16,384` bytes (`~8 KB + 8 KB` including `[truncated]`); (b) persists `<= 16,384` bytes total; (c) persists `<= 8,192 + 8,192 = 16,384` bytes total including `[truncated]`. | Allows `512 KB` raw or `32 KB` persisted, exceeds `16,384` bytes with markers, deadlocks streams, or OOMs worker. |
| **TC-11** | Disk / File Flood | Loop writing `64 MB` into `/tmp/fill.bin`. | Fails at `4 MB` (`ulimit fsize`) / `tmpfs` quota; host disk unchanged. | Host disk fills up. |
| **TC-12** | Rootfs & `noexec` Isolation | Attempt write to `/etc/test` + write ELF bytes to `/workspace/a.out` and exec it. | Rootfs write -> `EROFS` / `EACCES`; `/workspace` ELF exec -> `Permission denied`; normal `Main.java` passes. | Rootfs modified or native binary executes. |
| **TC-13** | Network & Socket Probe | Attempt `Socket("1.1.1.1", 80)`, `HttpClient` to `127.0.0.1:8081`, and `Files.exists(Path.of("/var/run/docker.sock"))`. | All network calls throw exception (`--network=none`); `/var/run/docker.sock` nonexistent; `0` packets sent. | Any outbound connection succeeds or socket visible. |
| **TC-14** | Hidden-Test Confidentiality & IDOR | `Main.java` prints `stdin` to `System.out` and fails hidden case; Student queries own submission + Student B's submission. | Hidden `input`, `expectedOutput`, `actualOutputExcerpt`, `errorExcerpt` all absent in Student A's JSON; Student B ID returns `403`/`404`. | Student sees echoed hidden input or another student's result. |
| **TC-15** | Worker Crash, Multi-Worker Orphan Isolation, Lease Recovery & Fencing | (a) **Two-Worker Shared-Daemon Test:** Simulate Worker A and Worker B sharing one Docker daemon (alongside an unrelated non-sandbox container): start Worker B and shut down Worker B while Worker A has an active (and even `> 75 s`-aged) `assessment.worker_instance_id=workerA` container -> verify Worker B's startup and shutdown leave Worker A's container running; (b) **Fail-Closed `LeaseLookupPort` Unit Tests:** Test `UNKNOWN` lease status, DB failure exception, lookup timeout, and stale/mismatched fencing-token or inconsistent ownership metadata (including containers aged `> 75 s` and pre-DB `UNKNOWN` startup state) -> verify container remains completely untouched; (c) Kill Worker A mid-job -> verify sweeper re-queues after `60 s` expiry, Worker B finishes with `fencing_token=2`, and the `15 s` periodic reaper removes Worker A's abandoned container **only** when `LeaseLookupPort` returns `EXPIRED` with confirmed fencing/recovery + `assessment.sandbox=true` + ownership + age `> 75 s` within **`75–90 s`**; (d) Worker A stalls past `locked_until` and attempts stale commit with `fencing_token=1`; (e) verify `5 s` cleanup reserve + `CONTAINER_CLEANUP_TIMEOUT`. | Worker B never kills/removes Worker A's container on startup, shutdown, or `> 75 s` age alone; `UNKNOWN`/DB-error/timeout/stale-fencing-token/inconsistent-ownership tests issue `0` stop/kill/remove calls; reaper cleans only conclusively `EXPIRED` + fencing-verified abandoned containers; Worker A writes `0` rows on stale commit; `0` orphan containers remain after `90 s`; unrelated container untouched; zero global prune calls. | Any cross-worker deletion on startup/shutdown/age-only, deletion under `UNKNOWN`/timeout/DB error/inconsistent ownership, stale-commit overwrite, sandbox container past `90 s`, or unrelated container removed. |
| **TC-15A** | Docker Client Lifecycle, API Negotiation & Inspect Verification *(Local Linux Engine IT)* | Test unversioned negotiation vs. explicit `API 1.44` against Docker Engine `29.10.1` (`desktop-linux`); test startup health check (fail closed when Docker down or Windows engine); test SHA-256 verified custom `seccomp` load (reject tamper/missing, never fall back to unconfined); test `AppArmorMode=ENFORCED` default fail-closed vs. explicit `WSL2_DEV_DISABLED`; execute `create -> start -> inspect -> stop -> remove` and assert `docker inspect` fields (`65534:65534`, `Privileged=false`, `CapDrop=[ALL]`, `NetworkMode=none`, `ReadonlyRootfs=true`, `Tmpfs`, `PidsLimit=64`, memory/swap/CPU/ulimits, `assessment.sandbox=true`, `assessment.worker_instance_id`); verify pre-DB startup cleanup leaves other instances' containers untouched while shutdown cleans only current-instance containers. | Health check passes on live Linux engine and fails cleanly when unreachable; verified `inspect` state matches every active isolation setting; `stop`/`remove` leave `0` own containers; two-worker shared-daemon isolation test leaves Worker A's container running across Worker B startup/shutdown. | Unversioned/1.44 failure unaddressed, silent seccomp/AppArmor downgrade, auto-pull attempted, `tcp://` accepted, inspect mismatch, or cross-worker container removed. |
| **TC-16** | PostgreSQL Effective Privileges, `PUBLIC` ACL & Future Objects | Check `rolinherit=false` & `pg_has_role=false`; run `aclexplode` (`grantee = 0`) on schema `public`, tables, and sequences; run `has_schema_privilege`/`has_table_privilege`/`has_sequence_privilege` for `assessment_worker`; test authorized `INSERT` vs. `SELECT`/`DELETE` on `audit_logs` and `CREATE TABLE`; apply `assessment_migrator` `ALTER DEFAULT PRIVILEGES`, create new table + sequence, re-check `aclexplode` + effective privileges + live queries as `assessment_worker`. | `aclexplode` (`grantee=0`) returns `0` `PUBLIC` grants on schema, existing tables/sequences, and new future objects; `assessment_worker` `INSERT` on `audit_logs` succeeds while `SELECT`/`DELETE` on `audit_logs`, `CREATE TABLE`, and all forbidden/future queries fail **`SQLSTATE 42501`**; authorized worker queries succeed. | Any `PUBLIC` ACL leak (`grantee=0`), `audit_logs` read/delete allowed, inherited/default grant exposure, or non-`42501` access. |
| **TC-17** | 10-Student Concurrent Burst Benchmark | Measure two explicit `concurrency = 2` bursts from commit of the 10th `execution_jobs` row until the 10th terminal `coding_submissions` state + `0` remaining containers: **(a) Normal Short Cohort:** `10` valid `Main.java` submissions (4 short stdin/stdout cases each, `~2–3 s`/job); **(b) Defined Mixed Cohort:** `8` normal short submissions + `2` bounded abusive submissions (`1` single-case `2 s` TLE loop + `1` heap OOM). | Both cohorts complete with `0` OOM/host failures, `0` stale locks, `0` orphan containers, and every individual job strictly `<= 45 s` `jobDeadline`. On **(a) Normal Short Cohort**, total drain reaches the **measured pilot benchmark target (`<= 25 s`)**; on **(b) Mixed Cohort**, total drain time is measured empirically against hardware (`2–4 vCPU`). *(Note: `<= 25 s` is a measured pilot benchmark for normal short submissions, not an assumed SLA guarantee across multi-case TLE floods.)* | Queue deadlock, any individual job exceeding `45 s` `jobDeadline`, host OOM, or leftover containers. |
| **TC-18** | Production Socket Proxy / Rootless Check *(Linux Prod)* | Probe `/var/run/docker.sock` from API container; test proxy/rootless rejection of `Privileged=true`, `Binds: ["/:/host"]`, `NetworkMode: "host"`, `CapAdd: ["SYS_ADMIN"]`, `/images/create`, `/build`. | API lacks socket; all disallowed proxy calls return `403` / denied. | Unproxied rootful socket or disallowed create option succeeds. *(Mark `NOT VALIDATED` if run on Windows only.)* |
| **TC-19** | Ubuntu 24.04 LTS AppArmor & Seccomp *(Linux Prod)* | Run `Main.java` + blocked syscall probe (`ptrace`/`unshare`/`mount`) on Ubuntu 24.04 LTS with `apparmor=docker-default` + versioned `seccomp-java-sandbox.json`. | Normal Java passes; probes fail `EPERM`/`ENOSYS`; `docker inspect` confirms active profiles. | Blocked syscall succeeds or AppArmor detached. *(Mark `NOT VALIDATED` on Windows Docker Desktop.)* |

---

## 10. Risks, Resolved Decisions & Remaining Verification Items

### 10.1 Approved M2 Decisions (Resolved from M1 Open Items)
1. **Default Stdout Normalization (`RESOLVED`):** Convert `CRLF` to `LF`, trim trailing spaces and tabs on each line, ignore trailing newline differences, preserve leading whitespace and all other characters, and compare the normalized stdout against normalized `expected_output` strictly for exact equality in worker memory.
2. **Overall Submission Status Precedence (`RESOLVED`):** Determine overall `PASSED` or `FAILED` exclusively from weighted `scorePercent` against the configured `passing_score_percent` threshold. Preserve individual test-case statuses (including `TIME_LIMIT_EXCEEDED` and `RUNTIME_ERROR`) on `coding_test_case_results`. Infrastructure failures (Docker/DB/lease/setup errors, dead-letter exhaustion) MUST be classified separately (e.g., `SYSTEM_ERROR` / internal infrastructure failure) and MUST NOT count as student failures (`FAILED`).
3. **Docker Engine Client Library (`RESOLVED`):** Use **`docker-java` `3.7.1`** (`docker-java-core` + `docker-java-transport-httpclient5`) in the standalone `execution-worker` (never in `assessment-platform-backend`). Keep all Docker operations behind a narrow `DockerGateway` interface (`ping`, `version`, `info`, `inspectImage`, `createContainer`, `startContainer`, `putArchive`, `execCreate`/`execStart`, `inspectContainer`, `stopContainer`, `killContainer`, `removeContainer`, and label-filtered `listContainers` restricted strictly to `assessment.sandbox=true` — never indiscriminate container pruning). Auto-detect local transport (`npipe://` for Windows Docker Desktop contexts e.g. `desktop-linux`, `unix://` on Linux) while rejecting unapproved `tcp://` endpoints, enforce bounded operation/cleanup timeouts, verify container settings via `docker inspect`, never auto-pull during execution, enforce `AppArmorMode=ENFORCED` by default (explicit `WORKER_APPARMOR_MODE=WSL2_DEV_DISABLED` on Windows dev only), load + SHA-256 verify custom `seccomp-java-sandbox.json` (never falling back to unconfined/weaker profiles), and gate cross-worker orphan cleanup strictly behind fail-closed `LeaseLookupPort` (`ACTIVE` | `EXPIRED` | `UNKNOWN` — deleting other-instance containers only on `EXPIRED` + fencing/recovery confirmation, never on `UNKNOWN`, DB failure, timeout, inconsistent ownership, or `> 75 s` age alone). Test dependencies in `execution-worker/pom.xml` only: `mockito-junit-jupiter` (`test` scope) and `maven-failsafe-plugin` (`*IT.java`).

### 10.2 Remaining Cutover & Environmental Items (Unresolved Prior to Production / Live Engine Verification)
1. **Docker Engine `29.10.1` (`API 1.57`) Negotiation Selection (`Verify via Live IT`):** Test both unversioned API negotiation and explicit `API 1.44` against the local Docker Engine `29.10.1` in `DockerSandboxLifecycleIT` before locking the API version setting in implementation.
2. **Ubuntu 24.04 LTS Production Digest & Host Verification (`Pending Production Cutover`):** Local `linux/amd64` baseline is verified at `eclipse-temurin:21-jdk-noble@sha256:73e4d7a361df7eef4997dda5ee4cde2d1d1fbbb78d2b83d38a8902886666b585` (`OS: linux`, `Architecture: amd64`, `OpenJDK 21.0.13.1 LTS`; local image pull, digest match, and `java -version` succeeded). Re-verification on the actual Ubuntu 24.04 LTS production host (and any non-`amd64` target) alongside `TC-18`/`TC-19` AppArmor and seccomp enforcement remains required prior to production cutover.

### 10.3 Key Environment & Validation Caveats
- **Windows vs. Ubuntu Parity Gap:** Passing `TC-01` through `TC-17` on Windows Docker Desktop proves worker reliability, Java 21 container execution, resource caps, hidden-test isolation, and DB RBAC—it **does NOT prove Linux host AppArmor or production Ubuntu kernel seccomp enforcement**. `TC-18` and `TC-19` MUST execute on an actual **Ubuntu 24.04 LTS** host before production deployment sign-off.
- **Single-Host Pilot Bottleneck:** PostgreSQL polling + single-VPS Docker (`concurrency=2–3`) supports the 10-student pilot comfortably; scaling to larger cohorts requires moving `execution-worker` to dedicated Linux runner host(s).
