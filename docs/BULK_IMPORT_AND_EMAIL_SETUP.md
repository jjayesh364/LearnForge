# LearnForge — Bulk Excel Import & Email Delivery Guide

## 1. Overview
LearnForge supports bulk Student and Faculty account provisioning via `.xlsx` Excel workbooks, backed by a durable PostgreSQL email outbox (`email_outbox`) and configurable SMTP delivery.

Passwords are never stored in Excel files or sent by email. Every newly provisioned user receives a single-use cryptographic activation link (with only the SHA-256 hash stored in `auth_tokens`) and sets their own password on `/activate`.

---

## 2. Excel Templates

### Student Template (`GET /api/v1/admin/bulk-imports/templates/student`)
| Column | Header | Required | Notes |
|---|---|---|---|
| A | `Full Name*` | Yes | Minimum 2 characters |
| B | `Email*` | Yes | Valid unique institutional email |
| C | `Registration Number*` | Yes | Unique student registration ID |
| D | `Department` | No | e.g. `Computer Science` |
| E | `Programme` | No | e.g. `B.Tech CSE` |
| F | `Semester` | No | e.g. `Semester 3` |
| G | `Section / Group` | No | e.g. `Section A` |
| H | `Academic Year` | No | e.g. `2026-2027` |

### Faculty Template (`GET /api/v1/admin/bulk-imports/templates/faculty`)
| Column | Header | Required | Notes |
|---|---|---|---|
| A | `Full Name*` | Yes | Minimum 2 characters |
| B | `Institutional Email*` | Yes | Valid unique institutional email |
| C | `Faculty Identifier*` | Yes | Unique faculty ID |
| D | `Department` | No | e.g. `Computer Science` |
| E | `Designation` | No | e.g. `Associate Professor` |

Limits: `.xlsx` format only, max `5 MB`, max `2,000` rows per upload.

---

## 3. Email Delivery Architecture

### Durable Outbox Lifecycle
1. When an account is created (manually or via bulk import), or when a password reset / activation resend is requested, an email job is persisted in `email_outbox` with status `QUEUED`.
2. The scheduled outbox processor claims due rows with PostgreSQL `FOR UPDATE SKIP LOCKED`, transitions them to `SENDING`, and invokes `EmailSender`.
3. On SMTP acceptance, the row transitions to `SENT_TO_SMTP`.
4. On transient failure, `attempt_count` increments and `next_attempt_at` is scheduled with exponential backoff (`baseBackoffSeconds * 2^(attempt-1)`). After `maxAttempts`, status becomes `FAILED` and Admins can inspect `failure_category` / `last_error` and click **Retry**.

### Environment Variables (Placeholders Only)
```bash
# Mail provider: "dev-capture" (local dev) or "smtp" (production)
MAIL_PROVIDER=smtp
MAIL_DEV_CAPTURE_ENABLED=false
MAIL_FROM_ADDRESS=noreply@your-university.edu
MAIL_FROM_NAME=LearnForge
MAIL_SUPPORT_EMAIL=support@your-university.edu
APP_PUBLIC_BASE_URL=https://learnforge.your-university.edu

# SMTP settings (required when MAIL_PROVIDER=smtp)
SMTP_HOST=smtp.your-provider.com
SMTP_PORT=587
SMTP_USERNAME=your-smtp-username
SMTP_PASSWORD=your-smtp-password-secret
SMTP_AUTH=true
SMTP_STARTTLS=true
```

---

## 4. Endpoints Added
- **Bulk Import (ADMIN only):**
  - `GET /api/v1/admin/bulk-imports/templates/{role}`
  - `POST /api/v1/admin/bulk-imports/preview`
  - `POST /api/v1/admin/bulk-imports/execute`
  - `GET /api/v1/admin/bulk-imports`
  - `GET /api/v1/admin/bulk-imports/{importId}`
  - `POST /api/v1/admin/bulk-imports/{importId}/retry`
  - `GET /api/v1/admin/bulk-imports/{importId}/error-report`
- **Email Outbox & Pending Activations (ADMIN only):**
  - `GET /api/v1/admin/emails/pending-activations`
  - `POST /api/v1/admin/emails/pending-activations/{userId}/resend`
  - `GET /api/v1/admin/emails/outbox`
  - `POST /api/v1/admin/emails/outbox/{outboxId}/retry`
  - `GET /api/v1/admin/emails/dev-captured` (returns 404 when `MAIL_DEV_CAPTURE_ENABLED=false`)
- **Public Self-Service Account Recovery (rate-limited, non-enumerating):**
  - `POST /api/v1/auth/forgot-password`
  - `POST /api/v1/auth/resend-activation`
