-- =============================================================================
-- Stage 3.3B-2 Post-V4 DBA Ownership Transfer & Function ACL Verification
-- Executed strictly as DBA (assessment_dba in live; postgres in Testcontainers)
-- immediately AFTER Flyway applies V4 as assessment_migrator.
-- NEVER place inside Flyway migration scan paths.
-- =============================================================================

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = CURRENT_USER AND rolsuper = TRUE) THEN
        RAISE EXCEPTION 'post_v4_transfer_proc_ownership must be executed by DBA/superuser (current: %)', CURRENT_USER;
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM pg_roles
        WHERE rolname = 'assessment_proc_owner'
          AND rolcanlogin = FALSE
          AND rolsuper = FALSE
          AND rolbypassrls = FALSE
    ) THEN
        RAISE EXCEPTION 'assessment_proc_owner role missing or has invalid attributes';
    END IF;
END
$$;

ALTER FUNCTION security_internal.fn_upgrade_faculty_offering(UUID, UUID) OWNER TO assessment_proc_owner;

REVOKE ALL ON FUNCTION security_internal.fn_upgrade_faculty_offering(UUID, UUID)
    FROM PUBLIC, assessment_app, assessment_worker, assessment_student, assessment_faculty, assessment_migrator;

GRANT EXECUTE ON FUNCTION security_internal.fn_upgrade_faculty_offering(UUID, UUID) TO assessment_faculty;

DO $$
DECLARE
    v_proc_cnt INT;
    v_non_secdef INT;
    v_non_volatile INT;
    v_bad_cfg INT;
    v_bad_acl INT;
BEGIN
    SELECT COUNT(*)
    INTO v_proc_cnt
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proowner = 'assessment_proc_owner'::regrole;

    IF v_proc_cnt <> 16 THEN
        RAISE EXCEPTION 'Expected exactly 16 routines owned by assessment_proc_owner in security_internal, found %', v_proc_cnt;
    END IF;

    SELECT COUNT(*) INTO v_non_secdef
    FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proowner = 'assessment_proc_owner'::regrole
      AND p.prosecdef = FALSE;

    SELECT COUNT(*) INTO v_non_volatile
    FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proowner = 'assessment_proc_owner'::regrole
      AND p.provolatile <> 'v';

    SELECT COUNT(*) INTO v_bad_cfg
    FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proowner = 'assessment_proc_owner'::regrole
      AND (p.proconfig IS NULL OR NOT ('search_path=pg_catalog, security_internal' = ANY(p.proconfig)));

    IF v_non_secdef > 0 OR v_non_volatile > 0 OR v_bad_cfg > 0 THEN
        RAISE EXCEPTION 'security_internal SECURITY DEFINER verification failed after V4 (non_secdef=%, non_volatile=%, bad_cfg=%)',
            v_non_secdef, v_non_volatile, v_bad_cfg;
    END IF;

    IF NOT has_function_privilege('assessment_faculty', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_app', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_student', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_worker', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_migrator', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE') THEN
        RAISE EXCEPTION 'EXECUTE ACL verification failed for security_internal.fn_upgrade_faculty_offering(uuid,uuid)';
    END IF;

    SELECT COUNT(*) INTO v_bad_acl
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proname = 'fn_upgrade_faculty_offering'
      AND has_function_privilege('public', p.oid, 'EXECUTE');

    IF v_bad_acl > 0 THEN
        RAISE EXCEPTION 'PUBLIC unexpectedly holds EXECUTE on fn_upgrade_faculty_offering';
    END IF;
END
$$;
