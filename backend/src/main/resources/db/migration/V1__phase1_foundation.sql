-- =============================================================================
-- Phase 1 Foundation & Security Core — Initial PostgreSQL Schema
-- Managed exclusively by Flyway. Do not rely on Hibernate auto-DDL.
-- =============================================================================

-- 1. USERS
CREATE TABLE users (
    id UUID PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    email VARCHAR(320) NOT NULL,
    password_hash VARCHAR(255),
    role VARCHAR(20) NOT NULL,
    status VARCHAR(30) NOT NULL,
    must_change_password BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,

    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT chk_users_email_normalized CHECK (email = LOWER(BTRIM(email)) AND CHAR_LENGTH(email) > 0),
    CONSTRAINT chk_users_name_nonempty CHECK (CHAR_LENGTH(BTRIM(name)) > 0),
    CONSTRAINT chk_users_role CHECK (role IN ('ADMIN', 'FACULTY', 'STUDENT')),
    CONSTRAINT chk_users_status CHECK (status IN ('INVITED', 'ACTIVE', 'INACTIVE', 'LOCKED_INTEGRITY')),
    CONSTRAINT chk_users_password_state CHECK (
        status IN ('INVITED', 'INACTIVE')
        OR password_hash IS NOT NULL
    )
);

CREATE INDEX idx_users_role ON users (role);
CREATE INDEX idx_users_status ON users (status);
CREATE INDEX idx_users_created_at ON users (created_at DESC);

-- 2. AUTH TOKENS (Hashed single-use activation & password-reset tokens)
CREATE TABLE auth_tokens (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    token_type VARCHAR(30) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by_user_id UUID,

    CONSTRAINT fk_auth_tokens_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_auth_tokens_created_by FOREIGN KEY (created_by_user_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT uq_auth_tokens_hash UNIQUE (token_hash),
    CONSTRAINT chk_auth_tokens_type CHECK (token_type IN ('ACCOUNT_ACTIVATION', 'PASSWORD_RESET')),
    CONSTRAINT chk_auth_tokens_expiry CHECK (expires_at > created_at)
);

CREATE INDEX idx_auth_tokens_user_type ON auth_tokens (user_id, token_type);
CREATE INDEX idx_auth_tokens_expires_at ON auth_tokens (expires_at);

-- 3. ACCOUNT LOCKS (History of locks & admin-only unlock reviews)
CREATE TABLE account_locks (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    lock_source VARCHAR(30) NOT NULL DEFAULT 'ADMIN_MANUAL',
    lock_reason VARCHAR(500) NOT NULL,
    status VARCHAR(20) NOT NULL,
    locked_by_user_id UUID,
    locked_at TIMESTAMP WITH TIME ZONE NOT NULL,
    unlocked_by_user_id UUID,
    unlocked_at TIMESTAMP WITH TIME ZONE,
    resolution_reason VARCHAR(500),

    CONSTRAINT fk_account_locks_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_account_locks_locked_by FOREIGN KEY (locked_by_user_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_account_locks_unlocked_by FOREIGN KEY (unlocked_by_user_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_account_locks_source CHECK (lock_source IN ('ADMIN_MANUAL', 'INTEGRITY_ENGINE')),
    CONSTRAINT chk_account_locks_status CHECK (status IN ('ACTIVE_LOCK', 'UNLOCKED')),
    CONSTRAINT chk_account_locks_reason_nonempty CHECK (CHAR_LENGTH(BTRIM(lock_reason)) > 0),
    CONSTRAINT chk_account_locks_unlock_consistency CHECK (
        (status = 'ACTIVE_LOCK' AND unlocked_at IS NULL AND unlocked_by_user_id IS NULL AND resolution_reason IS NULL)
        OR
        (status = 'UNLOCKED' AND unlocked_at IS NOT NULL AND unlocked_by_user_id IS NOT NULL AND CHAR_LENGTH(BTRIM(resolution_reason)) > 0)
    )
);

CREATE INDEX idx_account_locks_user_status ON account_locks (user_id, status);
CREATE INDEX idx_account_locks_locked_at ON account_locks (locked_at DESC);

-- 4. AUDIT LOGS (Append-only security & administrative audit trail)
CREATE TABLE audit_logs (
    id UUID PRIMARY KEY,
    actor_user_id UUID,
    action VARCHAR(80) NOT NULL,
    entity_type VARCHAR(60) NOT NULL,
    entity_id VARCHAR(100),
    details TEXT,
    ip_address VARCHAR(64),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,

    CONSTRAINT fk_audit_logs_actor FOREIGN KEY (actor_user_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_audit_logs_action_nonempty CHECK (CHAR_LENGTH(BTRIM(action)) > 0),
    CONSTRAINT chk_audit_logs_entity_nonempty CHECK (CHAR_LENGTH(BTRIM(entity_type)) > 0)
);

CREATE INDEX idx_audit_logs_actor ON audit_logs (actor_user_id);
CREATE INDEX idx_audit_logs_action ON audit_logs (action);
CREATE INDEX idx_audit_logs_entity ON audit_logs (entity_type, entity_id);
CREATE INDEX idx_audit_logs_created_at ON audit_logs (created_at DESC);

-- 5. SPRING SESSION JDBC TABLES (Flyway-managed, compatible with PostgreSQL)
CREATE TABLE spring_session (
    primary_id CHAR(36) NOT NULL,
    session_id CHAR(36) NOT NULL,
    creation_time BIGINT NOT NULL,
    last_access_time BIGINT NOT NULL,
    max_inactive_interval INT NOT NULL,
    expiry_time BIGINT NOT NULL,
    principal_name VARCHAR(320),
    CONSTRAINT spring_session_pk PRIMARY KEY (primary_id)
);

CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id CHAR(36) NOT NULL,
    attribute_name VARCHAR(200) NOT NULL,
    attribute_bytes BYTEA NOT NULL,
    CONSTRAINT spring_session_attributes_pk PRIMARY KEY (session_primary_id, attribute_name),
    CONSTRAINT spring_session_attributes_fk FOREIGN KEY (session_primary_id) REFERENCES spring_session (primary_id) ON DELETE CASCADE
);
