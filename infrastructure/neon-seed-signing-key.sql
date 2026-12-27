-- =============================================================================
-- LearnForge — Neon Stage 2C: Atomic HMAC Signing-Key Seed (Version 1)
-- =============================================================================
-- Required execution role : neondb_owner (switches to assessment_migrator via SET)
-- Transaction boundary    : Single atomic transaction (psql -1 -v ON_ERROR_STOP=1)
-- Secret handling         : Reads DB_ASSERTION_HMAC_KEY_1 from process env via
--                           psql \getenv (never CLI args, never echoed/logged).
-- =============================================================================

\set ECHO none
\set QUIET on
\set ON_ERROR_STOP on
\set hmac_b64 ''
\getenv hmac_b64 DB_ASSERTION_HMAC_KEY_1

SET ROLE assessment_migrator;

-- 1. Verify signing_keys structure, ownership, and RLS state before seeding
DO $$
DECLARE
    v_owner TEXT;
    v_rls   BOOLEAN;
    v_force BOOLEAN;
    v_pols  INT;
BEGIN
    SELECT pg_get_userbyid(c.relowner), c.relrowsecurity, c.relforcerowsecurity
    INTO v_owner, v_rls, v_force
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'security_internal'
      AND c.relname = 'signing_keys'
      AND c.relkind = 'r';

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Precondition failed: security_internal.signing_keys does not exist';
    END IF;

    IF v_owner <> 'assessment_migrator' THEN
        RAISE EXCEPTION 'Precondition failed: signing_keys owner must be assessment_migrator (found: %)', v_owner;
    END IF;

    IF NOT v_rls OR NOT v_force THEN
        RAISE EXCEPTION 'Precondition failed: signing_keys must have ENABLE and FORCE ROW LEVEL SECURITY';
    END IF;

    SELECT COUNT(*) INTO v_pols
    FROM pg_policies
    WHERE schemaname = 'security_internal'
      AND tablename = 'signing_keys';

    IF v_pols <> 1 THEN
        RAISE EXCEPTION 'Precondition failed: expected exactly 1 policy on signing_keys, found %', v_pols;
    END IF;
END
$$;

-- 2. Stage secret in transaction-local GUC without printing rows (\gset assigns boolean only)
SELECT (set_config('app.seed_hmac_b64', :'hmac_b64', true) IS NULL) AS _hmac_missing \gset

-- 3. Temporarily lift FORCE ROW LEVEL SECURITY inside this atomic transaction only
ALTER TABLE security_internal.signing_keys NO FORCE ROW LEVEL SECURITY;

-- 4. Insert version 1 if absent, or verify exact secret/status/expiry without exposing secrets
DO $$
DECLARE
    v_b64      TEXT;
    v_secret   BYTEA;
    v_existing RECORD;
BEGIN
    v_b64 := NULLIF(BTRIM(current_setting('app.seed_hmac_b64', true)), '');
    PERFORM set_config('app.seed_hmac_b64', '', true);

    IF v_b64 IS NULL THEN
        RAISE EXCEPTION 'DB_ASSERTION_HMAC_KEY_1 is missing or empty in environment';
    END IF;

    v_secret := decode(v_b64, 'base64');
    IF v_secret IS NULL OR OCTET_LENGTH(v_secret) < 32 THEN
        RAISE EXCEPTION 'Decoded DB_ASSERTION_HMAC_KEY_1 must be at least 32 bytes';
    END IF;

    SELECT key_secret, status, expires_at
    INTO v_existing
    FROM security_internal.signing_keys
    WHERE key_version = 1
    FOR UPDATE;

    IF NOT FOUND THEN
        INSERT INTO security_internal.signing_keys (key_version, key_secret, status)
        VALUES (1, v_secret, 'ACTIVE');
    ELSE
        IF v_existing.key_secret IS DISTINCT FROM v_secret THEN
            RAISE EXCEPTION 'Signing key version 1 already exists with a different secret (refusing to overwrite)';
        END IF;
        IF v_existing.status IS DISTINCT FROM 'ACTIVE' THEN
            RAISE EXCEPTION 'Signing key version 1 already exists with unexpected status: %', v_existing.status;
        END IF;
        IF v_existing.expires_at IS NOT NULL THEN
            RAISE EXCEPTION 'Signing key version 1 already exists with unexpected expires_at: %', v_existing.expires_at;
        END IF;
    END IF;
END
$$;

-- 5. Restore FORCE ROW LEVEL SECURITY before commit and verify final RLS state
ALTER TABLE security_internal.signing_keys FORCE ROW LEVEL SECURITY;

DO $$
DECLARE
    v_rls   BOOLEAN;
    v_force BOOLEAN;
BEGIN
    SELECT c.relrowsecurity, c.relforcerowsecurity
    INTO v_rls, v_force
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'security_internal'
      AND c.relname = 'signing_keys'
      AND c.relkind = 'r';

    IF NOT COALESCE(v_rls, FALSE) OR NOT COALESCE(v_force, FALSE) THEN
        RAISE EXCEPTION 'Post-seed verification failed: signing_keys RLS not active (rls=%, force=%)', v_rls, v_force;
    END IF;
END
$$;

RESET ROLE;
