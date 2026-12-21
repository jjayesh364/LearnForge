-- =============================================================================
-- Stage 3.4E Post-V8 DBA Verification & Ownership Gate
-- Executed strictly as DBA (assessment_dba in live; postgres in Testcontainers)
-- immediately AFTER Flyway applies V8 as assessment_migrator.
-- NEVER place inside Flyway migration scan paths.
-- =============================================================================

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = CURRENT_USER AND rolsuper = TRUE) THEN
        RAISE EXCEPTION 'post_v8_transfer_proc_ownership must be executed by DBA/superuser (current: %)', CURRENT_USER;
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

DO $$
DECLARE
    v_proc_cnt INT;
    v_non_secdef INT;
    v_non_volatile INT;
    v_bad_cfg INT;
    v_tbl_cnt INT;
    v_rls_cnt INT;
    v_owner_cnt INT;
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
        RAISE EXCEPTION 'security_internal SECURITY DEFINER verification failed after V8 (non_secdef=%, non_volatile=%, bad_cfg=%)',
            v_non_secdef, v_non_volatile, v_bad_cfg;
    END IF;

    -- Verify new V8 tables have ENABLE + FORCE RLS and assessment_migrator ownership
    SELECT COUNT(*),
           COUNT(*) FILTER (WHERE c.relrowsecurity AND c.relforcerowsecurity),
           COUNT(*) FILTER (WHERE pg_get_userbyid(c.relowner) = 'assessment_migrator')
    INTO v_tbl_cnt, v_rls_cnt, v_owner_cnt
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind = 'r'
      AND c.relname IN ('ai_generation_job_sources', 'coding_problem_solutions');

    IF v_tbl_cnt <> 2 OR v_rls_cnt <> 2 OR v_owner_cnt <> 2 THEN
        RAISE EXCEPTION 'V8 table ownership/RLS verification failed (tbl=%, rls=%, owner=%)', v_tbl_cnt, v_rls_cnt, v_owner_cnt;
    END IF;

    -- Verify reference solution table is inaccessible to Student, Faculty, Worker, ProcOwner, and PUBLIC
    IF has_table_privilege('public', 'public.coding_problem_solutions', 'SELECT')
       OR has_table_privilege('assessment_student', 'public.coding_problem_solutions', 'SELECT')
       OR has_table_privilege('assessment_faculty', 'public.coding_problem_solutions', 'SELECT')
       OR has_table_privilege('assessment_faculty', 'public.coding_problem_solutions', 'UPDATE')
       OR has_table_privilege('assessment_worker', 'public.coding_problem_solutions', 'SELECT')
       OR has_table_privilege('assessment_proc_owner', 'public.coding_problem_solutions', 'SELECT') THEN
        RAISE EXCEPTION 'Privilege leak detected on public.coding_problem_solutions';
    END IF;

    -- Verify Faculty cannot update governance/validation columns on chapters, lessons, assessments, or coding_problems
    IF has_column_privilege('assessment_faculty', 'public.chapters', 'review_status', 'UPDATE')
       OR has_column_privilege('assessment_faculty', 'public.lessons', 'review_status', 'UPDATE')
       OR has_column_privilege('assessment_faculty', 'public.assessments', 'review_status', 'UPDATE')
       OR has_column_privilege('assessment_faculty', 'public.coding_problems', 'validation_status', 'UPDATE') THEN
        RAISE EXCEPTION 'Privilege leak detected: assessment_faculty can UPDATE review_status or validation_status';
    END IF;
END
$$;
