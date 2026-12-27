# LearnForge — Transactional Email Setup (DevCapture, SMTP, and Brevo HTTPS)

LearnForge routes all activation, resend, and password-reset emails asynchronously through `EmailOutboxService` (`email_outbox` table) and delegates delivery to a single `EmailSender` bean selected by `MAIL_PROVIDER` (`app.mail.provider`).

---

## 1. Local Development Providers (Unchanged)

- **DevCapture (`MAIL_PROVIDER=dev-capture`, default):**
  - Captures emails in memory without sending network traffic (`MAIL_DEV_CAPTURE_ENABLED=true`).
  - Recommended for automated tests and offline local development.
- **Local Gmail SMTP (`MAIL_PROVIDER=smtp`):**
  - Uses Spring `JavaMailSender` with `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `MAIL_FROM_ADDRESS`, and `MAIL_FROM_NAME`.
  - Note: Render free web services block outbound SMTP ports (`25`, `465`, `587`), so use `brevo` in Render production.

---

## 2. Production Brevo HTTPS Setup (`MAIL_PROVIDER=brevo`)

### A. Brevo Account & API Key
1. Sign in to Brevo and navigate to **SMTP & API → API Keys**.
2. Generate a **v3 API key** (do not use an SMTP key).
3. Store the key strictly in your deployment secret manager as `BREVO_API_KEY` (never commit it to Git).

### B. Domain & Sender Verification (Recommended for Deliverability)
1. Under **Settings → Senders, Domains, IPs → Domains**, add your custom LearnForge domain (free webmail domains such as `@gmail.com` cannot be DKIM-authenticated).
2. Publish the DNS records provided by Brevo at your DNS registrar:
   - **DKIM:** `TXT` or `CNAME` record (`mail._domainkey.<your-domain>`).
   - **SPF:** `TXT` record authorizing Brevo (`include:spf.brevo.com` if applicable to your Brevo setup).
   - **DMARC:** `TXT` record at `_dmarc.<your-domain>` (e.g. `v=DMARC1; p=none;`).
3. Verify the sender address (e.g. `noreply@<your-domain>`) under **Senders**.

### C. Required Production Environment Variables (Names Only)

| Variable | Example / Default | Purpose |
|---|---|---|
| `MAIL_PROVIDER` | `brevo` | Selects `BrevoEmailSender` (`https://api.brevo.com/v3/smtp/email`) |
| `BREVO_API_KEY` | *(secret)* | Sent in `api-key` request header; startup fails fast if blank |
| `BREVO_BASE_URL` | `https://api.brevo.com` | Optional override for Brevo API base URL |
| `BREVO_CONNECT_TIMEOUT_MS` | `5000` | HTTP connect timeout in milliseconds |
| `BREVO_REQUEST_TIMEOUT_MS` | `10000` | HTTP read/request timeout in milliseconds |
| `MAIL_FROM_ADDRESS` | `noreply@<your-domain>` | Verified sender email address |
| `MAIL_FROM_NAME` | `LearnForge` | Sender display name |
| `MAIL_SUPPORT_EMAIL` | `learnforgeteam@gmail.com` | Support contact shown in email templates |
| `APP_PUBLIC_BASE_URL` | `https://<your-web-origin>` | Base URL used for `/activate?token=...` links |
| `MAIL_DEV_CAPTURE_ENABLED` | `false` | Must be `false` in production |
