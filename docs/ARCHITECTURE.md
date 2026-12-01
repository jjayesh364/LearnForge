# Phase 1 Architecture & Security Core

## 1. High-Level Request & Trust Boundary Architecture

```
Browser (HTTPS in prod)
  |
  | SameSite=Lax HttpOnly Session Cookie + X-XSRF-TOKEN
  v
React + TypeScript SPA (Vite)
  |
  | /api/v1/*
  v
Spring Boot REST API (Modular Monolith)
  |-- RateLimitFilter (sliding window on /api/v1/auth/login)
  |-- Spring Security FilterChain (Session Fixation rotation, SPA CSRF, CSP, CORS)
  |-- ActiveUserValidationFilter (verifies ACTIVE status & password change gating per request)
  |-- Controllers (thin transport mapping & validation)
  |-- Application Services (transactional domain rules & security invariants)
  |-- Repositories (Spring Data JPA)
  v
PostgreSQL 16 (Flyway-managed schema, JDBC session store)
```

Student-submitted Java code execution is **intentionally excluded** from this application. Future coding execution will run inside an isolated worker boundary via asynchronous queues.

---

## 2. Backend Module Layout (`com.assessment.platform`)

- `config` — `SecurityConfig`, `CorsProperties`, `SpaCsrfTokenRequestHandler`, `AuthBootstrapRunner`
- `security` — `PlatformUserDetails`, `PlatformUserDetailsService`, `ActiveUserValidationFilter`, `LoginRateLimiter`, `RateLimitFilter`, `ClientIpResolver`
- `controller` — `HealthController`, `CsrfController`, `AuthController`, `AdminUserController`, `AdminLockController`, `AdminAuditController`, `FacultyController`, `StudentController`
- `service` — `AuthService`, `UserService`, `AccountLockService`, `TokenService`, `SessionRevocationService`
- `repository` — `UserRepository`, `AuthTokenRepository`, `AccountLockRepository`, `AuditLogRepository`
- `entity` — `User`, `AuthToken`, `AccountLock`, `AuditLog`, and domain enums (`UserRole`, `AccountStatus`, `AuthTokenType`, `LockSource`, `LockStatus`)
- `dto` & `mapper` — Immutable Java `record` DTOs with Bean Validation and dedicated mappers
- `audit` — `AuditService` (`REQUIRES_NEW` transactional persistence + secret redaction) and `AuditAction`
- `exception` — `GlobalExceptionHandler` (`ApiError` normalized error envelope) and domain exceptions

---

## 3. PostgreSQL Schema (`V1__phase1_foundation.sql`)

| Table | Purpose | Key Constraints & Indexes |
| :--- | :--- | :--- |
| `users` | Accounts, Argon2id password hashes, roles, statuses | `uq_users_email`, normalized lowercase trimmed email check, role/status check constraints, password presence check when active/locked, indexes on `role`, `status`, `created_at` |
| `auth_tokens` | Single-use activation & password-reset token hashes | `uq_auth_tokens_hash` (64-char SHA-256 hex), FK to `users`, expiry > created check, indexes on `(user_id, token_type)` and `expires_at` |
| `account_locks` | Full lock & admin-only unlock audit history | FK to target user, locking actor, unlocking actor; `chk_account_locks_unlock_consistency` guarantees resolution metadata matches lock state; indexes on `(user_id, status)` and `locked_at` |
| `audit_logs` | Immutable security & administrative event trail | FK to `actor_user_id` (`ON DELETE SET NULL`), non-empty action/entity checks, indexes on `actor_user_id`, `action`, `(entity_type, entity_id)`, `created_at` |
| `spring_session` / `spring_session_attributes` | Persistent server-side JDBC sessions | `primary_id` PK, unique `session_id` index, `principal_name` index enabling instant cross-session revocation |

---

## 4. Security Controls Implemented

1. **Password Security:** `Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8()` backed by BouncyCastle; plaintext passwords are never stored, returned, or logged.
2. **Token Provisioning Without Fake SMTP:** Creating a user (`POST /api/v1/admin/users`) or re-issuing a token generates a CSPRNG token returned **once** to the provisioning admin while storing only its SHA-256 digest in `auth_tokens`. Activation (`POST /api/v1/auth/activate`) requires strong password setup (`12–128` chars) and marks the token consumed (`used_at`).
3. **Session & CSRF Protection:**
   - Session fixation protection via `.changeSessionId()` on authentication.
   - `HttpOnly`, `SameSite=Lax` session cookie (`ASSESSMENT_SESSION` in `dev`, `__Host-ASSESSMENT_SESSION` + `secure: true` in `prod`).
   - SPA CSRF via `CookieCsrfTokenRepository.withHttpOnlyFalse()` and `SpaCsrfTokenRequestHandler`, explicitly setting `SameSite=Lax` and `Secure` (enabled in `prod` / when `SESSION_COOKIE_SECURE=true`) on `XSRF-TOKEN` while keeping it readable by browser JS for the `X-XSRF-TOKEN` header.
4. **Trusted Proxy Resolution & Rate Limiting:**
   - `server.forward-headers-strategy: none` ensures `ClientIpResolver` only inspects `X-Forwarded-For` (right-to-left, stripping trusted hops) when the immediate socket peer matches an explicitly configured `app.security.trusted-proxies` (`TRUSTED_PROXIES`) IP or CIDR. Direct connections ignore spoofed `X-Forwarded-For` headers.
   - `RateLimitFilter` and `LoginRateLimiter` enforce sliding-window rate limits on `POST /api/v1/auth/login` and `POST /api/v1/auth/activate` with bounded capacity (`max-buckets`) and scheduled/on-demand expiration cleanup. **Single-instance limitation:** rate-limiter buckets reside in per-JVM memory and require a centralized store (such as Redis) when scaling horizontally across multiple replicas.
5. **Immediate Session Revocation:** When an admin deactivates or locks an account, `SessionRevocationService` purges all matching `spring_session` rows by `principal_name` (and `ActiveUserValidationFilter` rejects non-`ACTIVE` requests immediately).
6. **Security Headers & CORS:** Strict Content Security Policy (`frame-ancestors 'none'`, `object-src 'none'`, `script-src 'self'`), `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, and explicit `CORS_ALLOWED_ORIGINS` allowlist with credentials.
7. **Exception Normalization:** `GlobalExceptionHandler` strips internal stack traces and framework details (`server.error.include-message: never`), returning structured `ApiError` JSON payloads.
