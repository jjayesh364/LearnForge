-- =============================================================================
-- Manual DBA Ownership Transfer & Verification Script (Execute AFTER V12)
-- Run ONLY by DBA/superuser, NEVER by assessment_migrator.
-- NEVER place inside Flyway migration scan paths.
-- =============================================================================

DO $$
DECLARE
    v_is_super BOOLEAN := FALSE;
    v_is_neon_owner BOOLEAN := FALSE;
BEGIN
    SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = CURRENT_USER AND rolsuper = TRUE)
    INTO v_is_super;

    v_is_neon_owner := (CURRENT_USER = 'neondb_owner');

    IF NOT v_is_super AND NOT v_is_neon_owner THEN
        RAISE EXCEPTION 'post_v12_transfer_proc_ownership must be executed by DBA/superuser or neondb_owner (current: %)', CURRENT_USER;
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

    IF v_is_neon_owner THEN
        IF NOT EXISTS (
            SELECT 1
            FROM pg_auth_members m
            JOIN pg_roles r ON r.oid = m.roleid
            JOIN pg_roles u ON u.oid = m.member
            WHERE r.rolname = 'assessment_proc_owner'
              AND u.rolname = 'neondb_owner'
              AND m.set_option = TRUE
        ) THEN
            RAISE EXCEPTION 'neondb_owner lacks SET option for assessment_proc_owner';
        END IF;
    END IF;
END
$$;

ALTER FUNCTION security_internal.fn_record_onlinecompiler_submission_result(
    UUID, VARCHAR, TEXT, TIMESTAMPTZ, TIMESTAMPTZ, JSONB, VARCHAR, VARCHAR
) OWNER TO assessment_proc_owner;

DO $$
DECLARE
    v_proc_cnt INT;
    v_non_secdef INT;
    v_non_volatile INT;
    v_bad_cfg INT;
BEGIN
    SELECT COUNT(*)
    INTO v_proc_cnt
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proowner = 'assessment_proc_owner'::regrole;

    IF v_proc_cnt <> 17 THEN
        RAISE EXCEPTION 'Expected exactly 17 routines owned by assessment_proc_owner in security_internal, found %', v_proc_cnt;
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
        RAISE EXCEPTION 'security_internal SECURITY DEFINER verification failed after V12 (non_secdef=%, non_volatile=%, bad_cfg=%)',
            v_non_secdef, v_non_volatile, v_bad_cfg;
    END IF;

    -- Preserve 0 DELETE invariant on public.* for assessment_proc_owner
    IF EXISTS (
        SELECT 1
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public'
          AND c.relkind = 'r'
          AND has_table_privilege('assessment_proc_owner', c.oid, 'DELETE')
    ) THEN
        RAISE EXCEPTION 'Privilege leak: assessment_proc_owner has DELETE on a public table';
    END IF;

    -- Ensure assessment_proc_owner still has 0 access to hidden test inputs/expected outputs
    IF has_column_privilege('assessment_proc_owner', 'public.coding_test_cases', 'input_data', 'SELECT')
       OR has_column_privilege('assessment_proc_owner', 'public.coding_test_cases', 'expected_output', 'SELECT') THEN
        RAISE EXCEPTION 'Privilege leak: assessment_proc_owner can SELECT input_data or expected_output';
    END IF;

    -- Ensure assessment_student has 0 direct grading write privileges and assessment_app has no INSERT/DELETE on coding_test_case_results
    IF has_table_privilege('assessment_student', 'public.coding_submissions', 'UPDATE')
       OR has_table_privilege('assessment_student', 'public.coding_test_case_results', 'INSERT')
       OR has_table_privilege('assessment_app', 'public.coding_test_case_results', 'INSERT')
       OR has_table_privilege('assessment_app', 'public.coding_test_case_results', 'DELETE') THEN
        RAISE EXCEPTION 'Privilege leak: direct grading write privilege granted to student or app role';
    END IF;

    -- Verify EXECUTE grant on new function is restricted to assessment_student only
    IF NOT has_function_privilege('assessment_student', 'security_internal.fn_record_onlinecompiler_submission_result(uuid, character varying, text, timestamp with time zone, timestamp with time zone, jsonb, character varying, character varying)', 'EXECUTE')
       OR has_function_privilege('public', 'security_internal.fn_record_onlinecompiler_submission_result(uuid, character varying, text, timestamp with time zone, timestamp with time zone, jsonb, character varying, character varying)', 'EXECUTE')
       OR has_function_privilege('assessment_app', 'security_internal.fn_record_onlinecompiler_submission_result(uuid, character varying, text, timestamp with time zone, timestamp with time zone, jsonb, character varying, character varying)', 'EXECUTE')
       OR has_function_privilege('assessment_faculty', 'security_internal.fn_record_onlinecompiler_submission_result(uuid, character varying, text, timestamp with time zone, timestamp with time zone, jsonb, character varying, character varying)', 'EXECUTE')
       OR has_function_privilege('assessment_worker', 'security_internal.fn_record_onlinecompiler_submission_result(uuid, character varying, text, timestamp with time zone, timestamp with time zone, jsonb, character varying, character varying)', 'EXECUTE') THEN
        RAISE EXCEPTION 'EXECUTE privilege verification failed on fn_record_onlinecompiler_submission_result';
    END IF;

    RAISE NOTICE 'Post-V12 verification passed: 17 SECURITY DEFINER functions owned by assessment_proc_owner, strict least-privilege intact.';
END
$$;
