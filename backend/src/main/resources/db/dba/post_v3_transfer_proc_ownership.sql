-- =============================================================================
-- Stage 3.3A-2 Post-V3 DBA Ownership Transfer & Function ACL Verification
-- Executed strictly as DBA (assessment_dba in live; postgres in Testcontainers)
-- immediately AFTER Flyway applies V3 as assessment_migrator.
-- NEVER place inside Flyway migration scan paths.
-- =============================================================================

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = CURRENT_USER AND rolsuper = TRUE) THEN
        RAISE EXCEPTION 'post_v3_transfer_proc_ownership must be executed by DBA/superuser (current: %)', CURRENT_USER;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'assessment_proc_owner' AND rolcanlogin = FALSE AND rolsuper = FALSE AND rolbypassrls = FALSE) THEN
        RAISE EXCEPTION 'assessment_proc_owner role missing or has invalid attributes';
    END IF;
END
$$;

ALTER FUNCTION security_internal.fn_verify_hmac_assertion(TEXT, TEXT) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_bind_student_context(TEXT) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_bind_student_read_context(TEXT) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_bind_faculty_context(TEXT) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_bind_faculty_read_context(TEXT) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_current_verified_student_id() OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_current_verified_faculty_id() OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_current_verified_actor_id() OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_purge_expired_identity_nonces(INT) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_create_faculty_offering(UUID, VARCHAR, VARCHAR) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_submit_quiz_attempt(UUID, UUID, UUID, JSONB) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_enqueue_coding_submission(UUID, UUID, VARCHAR, TEXT, UUID) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_cancel_student_submission(UUID) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal._fn_evaluate_chapter_unlock_internal(UUID, UUID, UUID) OWNER TO assessment_proc_owner;
ALTER FUNCTION security_internal.fn_evaluate_chapter_unlock(UUID, UUID) OWNER TO assessment_proc_owner;

REVOKE ALL ON FUNCTION
    security_internal.fn_verify_hmac_assertion(TEXT, TEXT),
    security_internal.fn_bind_student_context(TEXT),
    security_internal.fn_bind_student_read_context(TEXT),
    security_internal.fn_bind_faculty_context(TEXT),
    security_internal.fn_bind_faculty_read_context(TEXT),
    security_internal.fn_current_verified_student_id(),
    security_internal.fn_current_verified_faculty_id(),
    security_internal.fn_current_verified_actor_id(),
    security_internal.fn_purge_expired_identity_nonces(INT),
    security_internal.fn_create_faculty_offering(UUID, VARCHAR, VARCHAR),
    security_internal.fn_submit_quiz_attempt(UUID, UUID, UUID, JSONB),
    security_internal.fn_enqueue_coding_submission(UUID, UUID, VARCHAR, TEXT, UUID),
    security_internal.fn_cancel_student_submission(UUID),
    security_internal._fn_evaluate_chapter_unlock_internal(UUID, UUID, UUID),
    security_internal.fn_evaluate_chapter_unlock(UUID, UUID)
FROM PUBLIC, assessment_app, assessment_worker, assessment_student, assessment_faculty, assessment_migrator;

GRANT EXECUTE ON FUNCTION security_internal.fn_bind_student_context(TEXT) TO assessment_student;
GRANT EXECUTE ON FUNCTION security_internal.fn_bind_student_read_context(TEXT) TO assessment_student;
GRANT EXECUTE ON FUNCTION security_internal.fn_current_verified_student_id() TO assessment_student, assessment_migrator, assessment_proc_owner;
GRANT EXECUTE ON FUNCTION security_internal.fn_submit_quiz_attempt(UUID, UUID, UUID, JSONB) TO assessment_student;
GRANT EXECUTE ON FUNCTION security_internal.fn_enqueue_coding_submission(UUID, UUID, VARCHAR, TEXT, UUID) TO assessment_student;
GRANT EXECUTE ON FUNCTION security_internal.fn_cancel_student_submission(UUID) TO assessment_student;
GRANT EXECUTE ON FUNCTION security_internal.fn_evaluate_chapter_unlock(UUID, UUID) TO assessment_student;

GRANT EXECUTE ON FUNCTION security_internal.fn_bind_faculty_context(TEXT) TO assessment_faculty;
GRANT EXECUTE ON FUNCTION security_internal.fn_bind_faculty_read_context(TEXT) TO assessment_faculty;
GRANT EXECUTE ON FUNCTION security_internal.fn_current_verified_faculty_id() TO assessment_faculty, assessment_proc_owner;
GRANT EXECUTE ON FUNCTION security_internal.fn_create_faculty_offering(UUID, VARCHAR, VARCHAR) TO assessment_faculty;

GRANT EXECUTE ON FUNCTION security_internal.fn_purge_expired_identity_nonces(INT) TO assessment_app;

DO $$
DECLARE
    v_proc_cnt INT;
    v_non_secdef INT;
    v_non_volatile INT;
    v_bad_cfg INT;
    v_bad_obj INT;
BEGIN
    SELECT COUNT(*)
    INTO v_proc_cnt
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proowner = 'assessment_proc_owner'::regrole;

    IF v_proc_cnt <> 15 THEN
        RAISE EXCEPTION 'Expected exactly 15 routines owned by assessment_proc_owner in security_internal, found %', v_proc_cnt;
    END IF;

    SELECT COUNT(*) INTO v_non_secdef
    FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal' AND p.proowner = 'assessment_proc_owner'::regrole AND p.prosecdef = FALSE;

    SELECT COUNT(*) INTO v_non_volatile
    FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal' AND p.proowner = 'assessment_proc_owner'::regrole AND p.provolatile <> 'v';

    SELECT COUNT(*) INTO v_bad_cfg
    FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal' AND p.proowner = 'assessment_proc_owner'::regrole
      AND (p.proconfig IS NULL OR NOT ('search_path=pg_catalog, security_internal' = ANY(p.proconfig)));

    IF v_non_secdef > 0 OR v_non_volatile > 0 OR v_bad_cfg > 0 THEN
        RAISE EXCEPTION 'SECURITY DEFINER routine hardening validation failed (non_secdef=%, non_volatile=%, bad_cfg=%)',
            v_non_secdef, v_non_volatile, v_bad_cfg;
    END IF;

    SELECT COUNT(*) INTO v_bad_obj
    FROM pg_class c
    WHERE c.relowner = 'assessment_proc_owner'::regrole;

    IF v_bad_obj > 0 THEN
        RAISE EXCEPTION 'assessment_proc_owner must own 0 tables/views/sequences, found %', v_bad_obj;
    END IF;
END
$$;
