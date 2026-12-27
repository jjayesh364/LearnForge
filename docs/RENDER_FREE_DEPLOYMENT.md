# LearnForge — Render Free-Tier Deployment Guide (₹0 Budget)

This deployment configuration runs the Spring Boot backend on Render's free Docker web service connected to the existing Neon PostgreSQL `neondb` database (Stage 2C complete), with Brevo disabled until free sender options are verified.

## 1. Files Used

- [backend/Dockerfile](file:///D:/CollegePlatform/learnforge-platform/backend/Dockerfile): Multi-stage Java 21 Maven build and non-root (`1001:1001`) JRE 21 runtime with `-XX:MaxRAMPercentage=70.0 -XX:+UseSerialGC` and `-Dserver.port=${PORT:-8081}`.
- [render.yaml](file:///D:/CollegePlatform/learnforge-platform/render.yaml): Render Blueprint (`plan: free`, `runtime: docker`, `healthCheckPath: /actuator/health`, `SPRING_PROFILES_ACTIVE=prod,neon`, `FLYWAY_ENABLED=false`).

## 2. Required Secret Environment Variables (`sync: false` in Render Dashboard)

Set these in the Render service Environment tab (never commit values):

- `DB_HOST` (Neon production direct endpoint host)
- `DB_PASSWORD` (`assessment_app` password)
- `DB_FACULTY_PASSWORD` (`assessment_faculty` password)
- `DB_STUDENT_PASSWORD` (`assessment_student` password)
- `DB_ASSERTION_HMAC_KEY_1` (matching `security_internal.signing_keys` version `1`)
- `BOOTSTRAP_ADMIN_NAME`, `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD` (for initial Admin creation)
- `GEMINI_API_KEY` (optional, for AI course/repair features)

## 3. Non-Secret Defaults Configured in `render.yaml`

- **Profiles & Migrations:** `SPRING_PROFILES_ACTIVE=prod,neon`, `FLYWAY_ENABLED=false`, `SPRING_FLYWAY_ENABLED=false`
- **Neon Database:** `DB_PORT=5432`, `DB_NAME=neondb`, `DB_SSL_MODE=require`, `DB_USERNAME=assessment_app`, `DB_FACULTY_USERNAME=assessment_faculty`, `DB_STUDENT_USERNAME=assessment_student`, `DB_TRIPLE_POOL_ENABLED=true`, `DB_ASSERTION_ENABLED=true`, `DB_ASSERTION_ACTIVE_KEY_VERSION=1`
- **Tauri Desktop Auth:** `CORS_ALLOWED_ORIGINS=http://tauri.localhost`, `SESSION_COOKIE_SECURE=true`, `SESSION_COOKIE_SAME_SITE=none`, `CSRF_COOKIE_SAME_SITE=none`
- **Email (Brevo kept disabled):** `MAIL_PROVIDER=dev-capture`, `MAIL_DEV_CAPTURE_ENABLED=false`, `MAIL_OUTBOX_ENABLED=false`
- **AI:** `AI_PROVIDER=gemini`, `GEMINI_MODEL=gemini-3.5-flash-lite`

## 4. Local Development Preservation

Local `infrastructure/start-backend-local.ps1` and `SERVER_PORT:8081` are unchanged (`server.port: ${SERVER_PORT:${PORT:8081}}`).
