-- =============================================================================
-- LearnForge — Neon Stage 2C: Final Read-Only Security Verification
-- =============================================================================
-- Required execution role : neondb_owner (read-only assertions)
-- Transaction boundary    : Single read-only transaction (psql -1 -v ON_ERROR_STOP=1)
-- =============================================================================

\set ON_ERROR_STOP on

DO $$
DECLARE
    v_flyway_ok      INT;
    v_flyway_bad     INT;
    v_proc_cnt       INT;
    v_non_secdef     INT;
    v_non_volatile   INT;
    v_bad_cfg        INT;
    v_bad_acl        INT;
    v_bad_obj        INT;
    v_rls            BOOLEAN;
    v_force          BOOLEAN;
    v_unsafe_roles   INT;
    v_sec_privs      INT;
    v_key_status     TEXT;
    v_key_expires    TIMESTAMP WITH TIME ZONE;
BEGIN
    IF CURRENT_USER <> 'neondb_owner' THEN
        RAISE EXCEPTION 'neon-final-verification.sql must be executed as neondb_owner (current: %)', CURRENT_USER;
    END IF;

    -- 1. Flyway V1-V11 completion check
    SELECT COUNT(*) FILTER (WHERE success = TRUE),
           COUNT(*) FILTER (WHERE success = FALSE)
    INTO v_flyway_ok, v_flyway_bad
    FROM public.flyway_schema_history
    WHERE version IN ('1', '2', '3', '4', '5', '6', '7', '8', '9', '10', '11');

    IF v_flyway_ok <> 11 OR v_flyway_bad <> 0 THEN
        RAISE EXCEPTION 'Flyway V1-V11 verification failed (ok=%, failed=%)', v_flyway_ok, v_flyway_bad;
    END IF;

    -- 2. All 16 SECURITY DEFINER routines owned by assessment_proc_owner
    SELECT COUNT(*),
           COUNT(*) FILTER (WHERE p.prosecdef = FALSE),
           COUNT(*) FILTER (WHERE p.provolatile <> 'v'),
           COUNT(*) FILTER (WHERE p.proconfig IS NULL OR NOT ('search_path=pg_catalog, security_internal' = ANY(p.proconfig)))
    INTO v_proc_cnt, v_non_secdef, v_non_volatile, v_bad_cfg
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proowner = 'assessment_proc_owner'::regrole;

    IF v_proc_cnt <> 16 OR v_non_secdef > 0 OR v_non_volatile > 0 OR v_bad_cfg > 0 THEN
        RAISE EXCEPTION 'Function ownership/hardening check failed (cnt=%, non_secdef=%, non_volatile=%, bad_cfg=%)',
            v_proc_cnt, v_non_secdef, v_non_volatile, v_bad_cfg;
    END IF;

    -- 3. Exact EXECUTE matrix & zero PUBLIC EXECUTE
    SELECT COUNT(*) INTO v_bad_acl
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proowner = 'assessment_proc_owner'::regrole
      AND has_function_privilege('public', p.oid, 'EXECUTE');

    IF v_bad_acl > 0 THEN
        RAISE EXCEPTION 'PUBLIC holds EXECUTE on % security_internal routine(s)', v_bad_acl;
    END IF;

    IF has_function_privilege('assessment_student', 'security_internal.fn_verify_hmac_assertion(text,text)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_faculty', 'security_internal.fn_verify_hmac_assertion(text,text)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_app', 'security_internal.fn_verify_hmac_assertion(text,text)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_worker', 'security_internal.fn_verify_hmac_assertion(text,text)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_student', 'security_internal.fn_current_verified_actor_id()'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_faculty', 'security_internal.fn_current_verified_actor_id()'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_app', 'security_internal.fn_current_verified_actor_id()'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_worker', 'security_internal.fn_current_verified_actor_id()'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_student', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_faculty', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_app', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_worker', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE') THEN
        RAISE EXCEPTION 'Internal-only routine EXECUTE leak detected';
    END IF;

    IF NOT has_function_privilege('assessment_student', 'security_internal.fn_bind_student_context(text)'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_student', 'security_internal.fn_bind_student_read_context(text)'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_student', 'security_internal.fn_current_verified_student_id()'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_student', 'security_internal.fn_submit_quiz_attempt(uuid,uuid,uuid,jsonb)'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_student', 'security_internal.fn_enqueue_coding_submission(uuid,uuid,varchar,text,uuid)'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_student', 'security_internal.fn_cancel_student_submission(uuid)'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_student', 'security_internal.fn_evaluate_chapter_unlock(uuid,uuid)'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_faculty', 'security_internal.fn_bind_faculty_context(text)'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_faculty', 'security_internal.fn_bind_faculty_read_context(text)'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_faculty', 'security_internal.fn_current_verified_faculty_id()'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_faculty', 'security_internal.fn_create_faculty_offering(uuid,varchar,varchar)'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_faculty', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE')
       OR NOT has_function_privilege('assessment_app', 'security_internal.fn_purge_expired_identity_nonces(integer)'::regprocedure, 'EXECUTE') THEN
        RAISE EXCEPTION 'Missing expected EXECUTE grant in security_internal';
    END IF;

    -- 4. assessment_proc_owner schema & object boundary
    IF has_schema_privilege('assessment_proc_owner', 'security_internal', 'CREATE')
       OR NOT has_schema_privilege('assessment_proc_owner', 'security_internal', 'USAGE') THEN
        RAISE EXCEPTION 'assessment_proc_owner schema privilege check failed on security_internal';
    END IF;

    SELECT COUNT(*) INTO v_bad_obj FROM pg_class WHERE relowner = 'assessment_proc_owner'::regrole;
    IF v_bad_obj > 0 THEN
        RAISE EXCEPTION 'assessment_proc_owner unexpectedly owns % relation(s)', v_bad_obj;
    END IF;

    -- 5. signing_keys RLS & key_version = 1 presence (never selecting key_secret)
    SELECT c.relrowsecurity, c.relforcerowsecurity
    INTO v_rls, v_force
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'security_internal' AND c.relname = 'signing_keys' AND c.relkind = 'r';

    IF NOT v_rls OR NOT v_force THEN
        RAISE EXCEPTION 'signing_keys must have ENABLE and FORCE ROW LEVEL SECURITY';
    END IF;

    -- Check key_version = 1 via assessment_proc_owner (permitted by p_signing_keys_proc_sel)
    SET LOCAL ROLE assessment_proc_owner;
    SELECT status, expires_at INTO v_key_status, v_key_expires
    FROM security_internal.signing_keys
    WHERE key_version = 1;
    RESET ROLE;

    IF v_key_status IS DISTINCT FROM 'ACTIVE' OR v_key_expires IS NOT NULL THEN
        RAISE EXCEPTION 'signing_keys version 1 verification failed (status=%, expires_at=%)',
            COALESCE(v_key_status, '<missing>'), v_key_expires;
    END IF;

    -- 6. Required V1 runtime grants & negative boundary checks
    IF NOT has_table_privilege('assessment_app', 'public.users', 'SELECT, INSERT, UPDATE')
       OR has_table_privilege('assessment_app', 'public.users', 'DELETE')
       OR NOT has_table_privilege('assessment_app', 'public.auth_tokens', 'SELECT, INSERT, UPDATE')
       OR has_table_privilege('assessment_app', 'public.auth_tokens', 'DELETE')
       OR NOT has_table_privilege('assessment_app', 'public.account_locks', 'SELECT, INSERT, UPDATE')
       OR has_table_privilege('assessment_app', 'public.account_locks', 'DELETE')
       OR NOT has_table_privilege('assessment_app', 'public.audit_logs', 'SELECT, INSERT')
       OR has_table_privilege('assessment_app', 'public.audit_logs', 'UPDATE')
       OR has_table_privilege('assessment_app', 'public.audit_logs', 'DELETE')
       OR NOT has_table_privilege('assessment_app', 'public.spring_session', 'SELECT, INSERT, UPDATE, DELETE')
       OR NOT has_table_privilege('assessment_app', 'public.spring_session_attributes', 'SELECT, INSERT, UPDATE, DELETE')
       OR has_table_privilege('assessment_app', 'public.flyway_schema_history', 'SELECT')
       OR NOT has_table_privilege('assessment_worker', 'public.audit_logs', 'INSERT')
       OR has_table_privilege('assessment_worker', 'public.audit_logs', 'SELECT') THEN
        RAISE EXCEPTION 'V1 runtime grant verification failed';
    END IF;

    -- 7. Runtime roles have no superuser/bypassrls or unexpected security_internal privileges
    SELECT COUNT(*) INTO v_unsafe_roles
    FROM pg_roles
    WHERE rolname IN ('assessment_app', 'assessment_faculty', 'assessment_student', 'assessment_worker', 'assessment_migrator', 'assessment_proc_owner')
      AND (rolsuper OR rolbypassrls OR rolcreatedb OR rolcreaterole OR rolinherit);

    IF v_unsafe_roles > 0 THEN
        RAISE EXCEPTION 'Detected % role(s) with unsafe privileges', v_unsafe_roles;
    END IF;

    SELECT COUNT(*) INTO v_sec_privs
    FROM pg_roles r
    WHERE r.rolname IN ('assessment_app', 'assessment_faculty', 'assessment_student', 'assessment_worker')
      AND (
          has_schema_privilege(r.oid, 'security_internal', 'USAGE')
          OR has_schema_privilege(r.oid, 'security_internal', 'CREATE')
          OR has_table_privilege(r.oid, 'security_internal.signing_keys', 'SELECT')
      );

    IF v_sec_privs > 0 THEN
        RAISE EXCEPTION 'Runtime role(s) hold unexpected privileges on security_internal';
    END IF;
END
$$;

SELECT 'STAGE_2C_VERIFICATION_OK' AS status;
