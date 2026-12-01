# Phase 1 REST API Reference (`/api/v1`)

All state-changing requests (`POST`, `PUT`, `PATCH`, `DELETE`) require CSRF validation via the `XSRF-TOKEN` cookie and `X-XSRF-TOKEN` header. Session authentication uses an `HttpOnly` cookie (`ASSESSMENT_SESSION` / `__Host-ASSESSMENT_SESSION`).

## 1. Public & CSRF Endpoints

| Method | Path | Auth | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/health` | Public | Application & PostgreSQL connectivity health check (`200 UP` or `503 DEGRADED`) |
| `GET` | `/actuator/health` | Public (details for `ADMIN`) | Spring Boot Actuator health endpoint |
| `GET` | `/api/v1/auth/csrf` | Public | Issues/refreshes CSRF token cookie and returns header metadata |
| `POST` | `/api/v1/auth/login` | Public (rate-limited) | Authenticates active user with `{ email, password }`; rotates session ID; returns `UserResponse` |
| `POST` | `/api/v1/auth/activate` | Public (rate-limited) | Consumes one-time token + `{ token, newPassword }` (`12–128` chars) to activate account / reset password |

---

## 2. Authenticated Session Endpoints

| Method | Path | Auth | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/auth/me` | Any authenticated active role | Returns current `UserResponse` (allowed even while `mustChangePassword=true`) |
| `POST` | `/api/v1/auth/logout` | Any authenticated active role | Invalidates session and clears security context |
| `POST` | `/api/v1/auth/change-password` | Any authenticated active role | Verifies `{ currentPassword, newPassword }`, updates Argon2id hash, clears `mustChangePassword` |

---

## 3. Admin Endpoints (`ROLE_ADMIN` Only)

Requests from `FACULTY` or `STUDENT` return `403 ACCESS_DENIED`.

| Method | Path | Description |
| :--- | :--- | :--- |
| `GET` | `/api/v1/admin/dashboard` | Returns user counts by status/role, active lock count, and 10 most recent audit log entries |
| `GET` | `/api/v1/admin/users` | Paginated user list (`role`, `status`, `search`, `page`, `size`) |
| `POST` | `/api/v1/admin/users` | Creates `INVITED` user `{ name, email, role }` and returns `UserResponse` + one-time `ACCOUNT_ACTIVATION` token |
| `GET` | `/api/v1/admin/users/{id}` | Returns `UserDetailResponse` with user record and full `lockHistory` |
| `PATCH` | `/api/v1/admin/users/{id}/status` | Transitions status (`ACTIVE` / `INACTIVE`); prevents self-deactivation; revokes sessions on deactivation |
| `POST` | `/api/v1/admin/users/{id}/reissue-token` | Invalidates unused tokens and issues a fresh one-time `ACCOUNT_ACTIVATION` or `PASSWORD_RESET` token |
| `GET` | `/api/v1/admin/locks` | Paginated lock history (`status`, `page`, `size`) |
| `POST` | `/api/v1/admin/users/{id}/lock` | Locks user (`ADMIN_MANUAL`) with mandatory `{ lockReason }` and revokes active sessions immediately |
| `POST` | `/api/v1/admin/locks/{lockId}/unlock` | Unlocks active lock with mandatory `{ resolutionReason }`, preserving history |
| `GET` | `/api/v1/admin/audit-logs` | Paginated audit trail (`action`, `entityType`, `actorUserId`, `page`, `size`) |

---

## 4. Role Workspace Placeholders

| Method | Path | Required Role | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/faculty/overview` | `FACULTY` | Verified server-side RBAC confirmation endpoint (`PHASE_1_FOUNDATION_READY`) |
| `GET` | `/api/v1/student/overview` | `STUDENT` | Verified server-side RBAC confirmation endpoint (`PHASE_1_FOUNDATION_READY`) |
