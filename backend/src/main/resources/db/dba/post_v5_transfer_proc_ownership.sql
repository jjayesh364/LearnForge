-- =============================================================================
-- Stage 3.3B-3A Post-V5 DBA Ownership Transfer, ACL & View Verification
-- Executed strictly as DBA (assessment_dba in live; postgres in Testcontainers)
-- immediately AFTER Flyway applies V5 as assessment_migrator.
-- NEVER place inside Flyway migration scan paths.
-- =============================================================================

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = CURRENT_USER AND rolsuper = TRUE) THEN
        RAISE EXCEPTION 'post_v5_transfer_proc_ownership must be executed by DBA/superuser (current: %)', CURRENT_USER;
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

ALTER FUNCTION security_internal._fn_evaluate_chapter_unlock_internal(UUID, UUID, UUID)
    OWNER TO assessment_proc_owner;

REVOKE ALL ON FUNCTION security_internal._fn_evaluate_chapter_unlock_internal(UUID, UUID, UUID)
    FROM PUBLIC, assessment_app, assessment_worker, assessment_student, assessment_faculty, assessment_migrator;

DO $$
DECLARE
    v_proc_cnt INT;
    v_non_secdef INT;
    v_non_volatile INT;
    v_bad_cfg INT;
    v_bad_acl INT;
    v_bad_obj INT;
    v_view_opts TEXT[];
    v_view_cols INT;
    v_last_col TEXT;
    v_pol_cnt INT;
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
        RAISE EXCEPTION 'security_internal SECURITY DEFINER verification failed after V5 (non_secdef=%, non_volatile=%, bad_cfg=%)',
            v_non_secdef, v_non_volatile, v_bad_cfg;
    END IF;

    -- _fn_evaluate_chapter_unlock_internal must remain internal-only (0 EXECUTE to PUBLIC or login roles)
    IF has_function_privilege('assessment_student', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_faculty', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_app', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_worker', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_migrator', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE') THEN
        RAISE EXCEPTION 'EXECUTE ACL verification failed for _fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)';
    END IF;

    SELECT COUNT(*) INTO v_bad_acl
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proname = '_fn_evaluate_chapter_unlock_internal'
      AND has_function_privilege('public', p.oid, 'EXECUTE');

    IF v_bad_acl > 0 THEN
        RAISE EXCEPTION 'PUBLIC unexpectedly holds EXECUTE on _fn_evaluate_chapter_unlock_internal';
    END IF;

    SELECT COUNT(*) INTO v_bad_obj
    FROM pg_class c
    WHERE c.relowner = 'assessment_proc_owner'::regrole;

    IF v_bad_obj > 0 THEN
        RAISE EXCEPTION 'assessment_proc_owner must own 0 tables/views/sequences, found %', v_bad_obj;
    END IF;

    -- Verify minimal column grants on assessment_attempt_adjustments for assessment_proc_owner
    IF NOT has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'attempt_id', 'SELECT')
       OR NOT has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'new_passed', 'SELECT')
       OR NOT has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'adjusted_at', 'SELECT')
       OR has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'id', 'SELECT')
       OR has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'previous_score_percent', 'SELECT')
       OR has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'new_score_percent', 'SELECT')
       OR has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'previous_passed', 'SELECT')
       OR has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'adjustment_reason', 'SELECT')
       OR has_column_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'adjusted_by_admin_user_id', 'SELECT')
       OR has_table_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'INSERT')
       OR has_table_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'UPDATE')
       OR has_table_privilege('assessment_proc_owner', 'public.assessment_attempt_adjustments', 'DELETE') THEN
        RAISE EXCEPTION 'Column privilege verification failed on assessment_attempt_adjustments for assessment_proc_owner';
    END IF;

    -- Verify source_code SELECT grant and hidden count/weight omission on coding_submissions for assessment_student
    IF NOT has_column_privilege('assessment_student', 'public.coding_submissions', 'source_code', 'SELECT')
       OR has_column_privilege('assessment_student', 'public.coding_submissions', 'passed_count', 'SELECT')
       OR has_column_privilege('assessment_student', 'public.coding_submissions', 'total_count', 'SELECT')
       OR has_column_privilege('assessment_student', 'public.coding_submissions', 'earned_weight', 'SELECT')
       OR has_column_privilege('assessment_student', 'public.coding_submissions', 'total_weight', 'SELECT')
       OR has_column_privilege('assessment_student', 'public.coding_submissions', 'idempotency_key', 'SELECT') THEN
        RAISE EXCEPTION 'Column privilege verification failed on coding_submissions for assessment_student';
    END IF;

    -- Verify v_student_coding_submission_summaries options, columns, and ACL
    IF NOT has_table_privilege('assessment_student', 'public.v_student_coding_submission_summaries', 'SELECT') THEN
        RAISE EXCEPTION 'assessment_student missing SELECT on v_student_coding_submission_summaries';
    END IF;

    SELECT c.reloptions INTO v_view_opts
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relname = 'v_student_coding_submission_summaries'
      AND c.relkind = 'v';

    IF v_view_opts IS NULL
       OR NOT ('security_invoker=true' = ANY(v_view_opts))
       OR NOT ('security_barrier=true' = ANY(v_view_opts)) THEN
        RAISE EXCEPTION 'v_student_coding_submission_summaries must preserve security_invoker=true and security_barrier=true';
    END IF;

    SELECT COUNT(*),
           (SELECT a2.attname FROM pg_attribute a2
            WHERE a2.attrelid = 'public.v_student_coding_submission_summaries'::regclass
              AND a2.attnum > 0 AND NOT a2.attisdropped
            ORDER BY a2.attnum DESC LIMIT 1)
    INTO v_view_cols, v_last_col
    FROM pg_attribute a
    WHERE a.attrelid = 'public.v_student_coding_submission_summaries'::regclass
      AND a.attnum > 0
      AND NOT a.attisdropped;

    IF v_view_cols <> 15 OR v_last_col IS DISTINCT FROM 'source_code' THEN
        RAISE EXCEPTION 'Expected 15 columns ending with source_code in v_student_coding_submission_summaries, got cols=%, last=%',
            v_view_cols, v_last_col;
    END IF;

    IF EXISTS (
        SELECT 1 FROM pg_attribute a
        WHERE a.attrelid = 'public.v_student_coding_submission_summaries'::regclass
          AND a.attname IN ('passed_count', 'total_count', 'earned_weight', 'total_weight', 'idempotency_key')
          AND NOT a.attisdropped
    ) THEN
        RAISE EXCEPTION 'v_student_coding_submission_summaries must not expose hidden test counts/weights or idempotency_key';
    END IF;

    SELECT COUNT(*) INTO v_pol_cnt
    FROM pg_policies
    WHERE schemaname = 'public'
      AND (
          (tablename = 'assessment_attempt_adjustments' AND policyname = 'p_aaa_proc_sel')
          OR (tablename = 'course_versions' AND policyname = 'p_cv_student_sel')
          OR (tablename = 'courses' AND policyname = 'p_courses_student_sel')
          OR (tablename = 'chapters' AND policyname = 'p_chapters_student_sel')
          OR (tablename = 'assessments' AND policyname = 'p_assessments_student_sel')
      );

    IF v_pol_cnt <> 5 THEN
        RAISE EXCEPTION 'Expected all 5 V5 RLS policies to exist, found %', v_pol_cnt;
    END IF;
END
$$;
