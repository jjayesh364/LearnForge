# Execution Worker (`execution-worker`)

> **Status: Phase 2 Milestone 2 — Docker Client & Isolated Container Lifecycle Stage**
> Implements isolated Docker Engine transport detection, startup health checks, SHA-256 verified custom `seccomp-java-sandbox.json` (not yet validated against live `javac`/`java` execution), fail-closed `AppArmorMode.ENFORCED` default, complete `docker inspect` verification, and label-scoped fail-closed orphan cleanup. **No student Java compilation/execution or PostgreSQL lease persistence is implemented yet.**

## Isolation Boundary
- Completely independent Maven project (`execution-worker/pom.xml`) with **no** parent POM or dependency coupling to `backend/` (`assessment-platform-backend`).
- Holds `docker-java` dependencies strictly inside this standalone worker so the Spring Boot API remains decoupled from the Docker Engine.

## Package Structure (`com.assessment.worker`)
- `config` — Worker and sandbox configuration models (future M2)
- `docker` — `docker-java` client wrapper and `assessment.sandbox=true` label-scoped reaper (future M2)
- `execution` — Ephemeral sandbox setup, `javac`/`java` execution, stream budgets, and memory classification (future M2)
- `grading` — Stdout normalization and `BigDecimal` `HALF_UP` weighted scoring (future M2)
- `db` — PostgreSQL JDBC job leasing, heartbeats, fencing, and result persistence (future M2)

## Build & Test (JDK 21 LTS, Maven 3.10+)

Ensure `JAVA_HOME` points to your JDK 21 LTS installation (target `<maven.compiler.release>21</maven.compiler.release>`):

```powershell
$env:JAVA_HOME="<path-to-jdk-21>"
mvn -f execution-worker/pom.xml test
```
