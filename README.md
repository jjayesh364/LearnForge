# University Assessment Platform — Phase 1 Foundation & Security Core

> **Temporary Codename Note:** The directory `learnforge-platform` uses the temporary planning codename "LearnForge". Application packages (`com.assessment.platform`), API endpoints, and UI branding intentionally use neutral naming (`University Assessment Platform`) until a final product name is chosen.

This repository contains **Phase 1 only** (Foundation & Security Core) of the greenfield rewrite of the Online Quiz Management System. Both the legacy application (`OnlineQuizManagementSystem`) and the pre-existing `modern-platform` directory are preserved untouched.

---

## Implemented Phase 1 Scope

1. **Authentication & Credential Security**
   - Session-based authentication (`POST /api/v1/auth/login`, `POST /api/v1/auth/logout`, `GET /api/v1/auth/me`) backed by PostgreSQL (`spring-session-jdbc`).
   - Argon2id password hashing (`Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8()` + BouncyCastle `1.79`).
   - Mandatory first-login password change enforcement (`mustChangePassword`).
   - Cryptographic single-use activation & password-reset tokens stored strictly as SHA-256 hashes with expiry enforcement (`POST /api/v1/auth/activate`). No fake SMTP delivery exists.
   - Generic authentication failure responses (`401`) and IP/email sliding-window login rate limiting (`429`).
2. **Role-Based Access Control (RBAC)**
   - Backend-enforced `ADMIN`, `FACULTY`, and `STUDENT` roles via Spring Security URL rules and `@PreAuthorize` method security.
   - Placeholder Phase 1 endpoints for `FACULTY` (`/api/v1/faculty/overview`) and `STUDENT` (`/api/v1/student/overview`).
3. **Admin User Provisioning & Lifecycle**
   - Manual user creation (`INVITED` status + single-use activation token returned once to the provisioning admin).
   - Paginated user listing with search, role, and status filters; account detail view; activation/deactivation with immediate active session revocation; one-time token re-issuance.
4. **Admin Account Lock & Unlock Governance**
   - Lock/unlock workflow with mandatory lock and resolution reasons, preserving complete `account_locks` history.
   - Immediate JDBC session revocation on lock or deactivation (`ActiveUserValidationFilter` + `SessionRevocationService`).
   - Admin-only unlock workflow.
5. **Centralized Security Audit Trail**
   - Append-only `audit_logs` persisted via `Propagation.REQUIRES_NEW` with automatic redaction of sensitive keys (`password`, `token`, `secret`, `hash`, etc.) and client IP recording.
6. **Accessible React + TypeScript Frontend**
   - React 18, TypeScript, Vite, Tailwind CSS, React Router, and TanStack Query SPA with CSRF synchronization (`X-XSRF-TOKEN`) and role-guarded routes.

**Out of Scope (Deferred to Phase 2+):** Courses, chapters, MCQs, coding assessments, Excel bulk import, AI question generation, and automated integrity strikes. **No student Java code execution exists in this application.**

---

## Technology Stack

| Layer | Technology |
| :--- | :--- |
| Backend | Java 21 LTS, Spring Boot `3.4.13`, Spring Security, Spring Data JPA, Hibernate (`ddl-auto: validate`), Bean Validation, Spring Session JDBC, Actuator |
| Password Hashing | Argon2id (`bcprov-jdk18on` `1.79`) |
| Database & Migrations | PostgreSQL 16 (`infrastructure/docker-compose.yml`), Flyway (`V1__phase1_foundation.sql`) |
| Frontend | React `18.3`, TypeScript `5.6`, Vite `5.4`, Tailwind CSS `3.4`, React Router `7.1`, TanStack Query `5.62` |
| Testing | JUnit 5, Spring Security Test, MockMvc + H2 (`MODE=PostgreSQL` with Flyway), Testcontainers (Docker IT), Vitest + React Testing Library |

---

## Local Development Setup

### Prerequisites
- JDK 21 LTS
- Maven 3.10+
- Node.js 20+ / npm
- PostgreSQL 16 (via Docker Compose or local PostgreSQL instance)

### 1. Start PostgreSQL
Copy the environment templates and set strong local credentials (never commit `.env` files):

```powershell
Copy-Item infrastructure\.env.example infrastructure\.env
Copy-Item .env.example .env
# Edit both .env files with matching POSTGRES_DB / POSTGRES_USER / POSTGRES_PASSWORD
```

Start PostgreSQL on `127.0.0.1:5433`:

```powershell
docker compose -f infrastructure/docker-compose.yml --env-file infrastructure/.env up -d
```

### 2. Configure First-Admin Bootstrap (Optional First Boot Only)
Zero hardcoded passwords exist in source code or migrations. To seed the initial `ADMIN` account when zero `ADMIN` rows exist in PostgreSQL, supply these environment variables on first launch (and remove them once logged in):

```powershell
$env:DB_PASSWORD="YOUR_STRONG_LOCAL_DB_PASSWORD"
$env:BOOTSTRAP_ADMIN_NAME="Platform Administrator"
$env:BOOTSTRAP_ADMIN_EMAIL="admin@university.edu"
$env:BOOTSTRAP_ADMIN_PASSWORD="YOUR_STRONG_12_PLUS_CHAR_PASSWORD"
```

On first sign-in with bootstrap credentials, `mustChangePassword` is `true`, redirecting the admin to `/change-password`.

### 3. Run the Backend (`http://127.0.0.1:8081`)

```powershell
cd backend
mvn spring-boot:run
```

Flyway runs `db/migration/V1__phase1_foundation.sql` automatically on startup, and Hibernate validates entity mappings (`ddl-auto: validate`).

### 4. Run the Frontend (`http://127.0.0.1:5173`)

```powershell
cd frontend
npm install
npm run dev
```

Vite proxies `/api` and `/actuator` requests to `http://127.0.0.1:8081` so cookies and CSRF tokens share the same origin during development.

### Production Reverse-Proxy & Trusted Proxy Configuration
- Leave `TRUSTED_PROXIES` unset/empty when clients connect directly so `X-Forwarded-For` headers are ignored.
- When running behind a TLS-terminating reverse proxy (e.g., Nginx on the same host), activate `SPRING_PROFILES_ACTIVE=prod` (enabling `Secure` + `SameSite=Lax` on both `__Host-ASSESSMENT_SESSION` and `XSRF-TOKEN`) and explicitly set `TRUSTED_PROXIES=127.0.0.1,::1` (or your proxy CIDR) so `ClientIpResolver` resolves the rightmost untrusted hop safely.

---

## Running Tests

### Backend Unit & Security Integration Tests (H2 PostgreSQL Mode + Flyway)

```powershell
cd backend
mvn test
```

### Backend PostgreSQL Container Integration Test (Requires Docker)

```powershell
cd backend
mvn verify -Dit.test=PostgresFlywayMigrationIT
```

### Frontend Unit & Build Verification

```powershell
cd frontend
npm run build
npm test
```

---

## Windows Desktop Application (Tauri 2)

LearnForge also ships as an installable Windows 10/11 (x64) desktop client powered by **Tauri 2** and WebView2, connecting over HTTPS to the hosted Spring Boot backend:

```powershell
# Desktop development mode (uses Vite dev server & proxy)
cd frontend
npm run tauri:dev

# Production Windows NSIS installer build
$env:VITE_DESKTOP_APP = "true"
$env:VITE_API_BASE_URL = "https://api.your-university-domain.edu"
npm run tauri:build -- --bundles nsis
```

See [Windows Desktop Application Guide](docs/DESKTOP_APPLICATION.md) for architecture, MSVC prerequisites, cross-origin CORS/cookie requirements, and automated GitHub Releases.

---

## Additional Documentation
- [Architecture & Security Design](docs/ARCHITECTURE.md)
- [Phase 1 REST API Reference](docs/API.md)
- [Windows Desktop Application Guide](docs/DESKTOP_APPLICATION.md)
