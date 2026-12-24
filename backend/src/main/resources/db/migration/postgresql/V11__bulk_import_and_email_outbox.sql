-- =============================================================================
-- V11: Bulk Excel User Import + Durable Email Outbox + User Institutional Profile
-- =============================================================================

-- 1. Extend users with optional institutional profile metadata (nullable for backward compatibility)
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS registration_number VARCHAR(64),
    ADD COLUMN IF NOT EXISTS faculty_identifier VARCHAR(64),
    ADD COLUMN IF NOT EXISTS department VARCHAR(120),
    ADD COLUMN IF NOT EXISTS programme VARCHAR(120),
    ADD COLUMN IF NOT EXISTS semester VARCHAR(40),
    ADD COLUMN IF NOT EXISTS section_group VARCHAR(60),
    ADD COLUMN IF NOT EXISTS academic_year VARCHAR(40),
    ADD COLUMN IF NOT EXISTS designation VARCHAR(120);

CREATE UNIQUE INDEX IF NOT EXISTS uq_users_registration_number
    ON users (LOWER(BTRIM(registration_number)))
    WHERE registration_number IS NOT NULL AND CHAR_LENGTH(BTRIM(registration_number)) > 0;

CREATE UNIQUE INDEX IF NOT EXISTS uq_users_faculty_identifier
    ON users (LOWER(BTRIM(faculty_identifier)))
    WHERE faculty_identifier IS NOT NULL AND CHAR_LENGTH(BTRIM(faculty_identifier)) > 0;

-- 2. Bulk User Import Jobs
CREATE TABLE IF NOT EXISTS user_bulk_imports (
    id UUID PRIMARY KEY,
    target_role VARCHAR(20) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    uploaded_by_user_id UUID NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    status VARCHAR(30) NOT NULL,
    total_rows INT NOT NULL,
    created_count INT NOT NULL,
    failed_count INT NOT NULL,
    skipped_count INT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_bulk_import_role CHECK (target_role IN ('STUDENT', 'FACULTY')),
    CONSTRAINT chk_bulk_import_status CHECK (status IN ('COMPLETED', 'PARTIAL_FAILURE', 'FAILED')),
    CONSTRAINT chk_bulk_import_counts CHECK (
        total_rows >= 0 AND created_count >= 0 AND failed_count >= 0 AND skipped_count >= 0
    )
);

CREATE INDEX IF NOT EXISTS idx_bulk_imports_created_at ON user_bulk_imports (created_at DESC);

-- 3. Bulk User Import Row Results (for error reports & safe retry)
CREATE TABLE IF NOT EXISTS user_bulk_import_rows (
    id UUID PRIMARY KEY,
    import_id UUID NOT NULL REFERENCES user_bulk_imports (id) ON DELETE CASCADE,
    row_number INT NOT NULL,
    full_name VARCHAR(150),
    email VARCHAR(320),
    identifier VARCHAR(64),
    department VARCHAR(120),
    programme VARCHAR(120),
    semester VARCHAR(40),
    section_group VARCHAR(60),
    academic_year VARCHAR(40),
    designation VARCHAR(120),
    row_status VARCHAR(20) NOT NULL,
    error_message VARCHAR(500),
    created_user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_bulk_import_row_status CHECK (row_status IN ('CREATED', 'FAILED', 'SKIPPED'))
);

CREATE INDEX IF NOT EXISTS idx_bulk_import_rows_import_id ON user_bulk_import_rows (import_id, row_number);
CREATE INDEX IF NOT EXISTS idx_bulk_import_rows_status ON user_bulk_import_rows (import_id, row_status);

-- 4. Durable Email Outbox (with retry, backoff & status tracking)
CREATE TABLE IF NOT EXISTS email_outbox (
    id UUID PRIMARY KEY,
    recipient_user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    recipient_email VARCHAR(320) NOT NULL,
    email_type VARCHAR(40) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    html_body TEXT NOT NULL,
    text_body TEXT NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 5,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    last_attempt_at TIMESTAMP WITH TIME ZONE,
    sent_at TIMESTAMP WITH TIME ZONE,
    failure_category VARCHAR(60),
    last_error VARCHAR(500),
    provider_message_id VARCHAR(255),
    created_by_user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_email_outbox_type CHECK (
        email_type IN (
            'STUDENT_ACTIVATION',
            'FACULTY_ACTIVATION',
            'ACTIVATION_RESEND',
            'PASSWORD_RESET',
            'ACTIVATION_REMINDER',
            'ACCOUNT_NOTIFICATION'
        )
    ),
    CONSTRAINT chk_email_outbox_status CHECK (
        status IN ('QUEUED', 'SENDING', 'SENT_TO_SMTP', 'FAILED')
    ),
    CONSTRAINT chk_email_outbox_attempts CHECK (attempt_count >= 0 AND max_attempts >= 1)
);

CREATE INDEX IF NOT EXISTS idx_email_outbox_poll ON email_outbox (status, next_attempt_at);
CREATE INDEX IF NOT EXISTS idx_email_outbox_recipient ON email_outbox (recipient_user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_email_outbox_created_at ON email_outbox (created_at DESC);

-- Least-privilege grants for application pool role (assessment_app)
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'assessment_app') THEN
        GRANT SELECT, INSERT, UPDATE ON user_bulk_imports TO assessment_app;
        GRANT SELECT, INSERT, UPDATE ON user_bulk_import_rows TO assessment_app;
        GRANT SELECT, INSERT, UPDATE ON email_outbox TO assessment_app;
    END IF;
END
$$;
