-- =============================================================================
-- LearnForge — Neon Stage 2C: Post-Migration Ownership Transfer & Verification
-- =============================================================================
-- Required execution role : neondb_owner
-- Transaction boundary    : Single atomic transaction (psql -1 -v ON_ERROR_STOP=1)
-- Scope                   : Transfers all 16 SECURITY DEFINER routines from
--                           assessment_migrator to assessment_proc_owner,
--                           applies exact EXECUTE ACLs, and runs all
--                           post_v3, post_v4, post_v5, and post_v8 assertions.
-- =============================================================================

\set ON_ERROR_STOP on

-- 1. Neon-compatible preconditions (replaces rolsuper = TRUE check)
DO $$
DECLARE
    v_set_migrator   BOOLEAN;
    v_set_proc_owner BOOLEAN;
    v_proc_cnt       INT;
BEGIN
    IF CURRENT_USER <> 'neondb_owner' THEN
        RAISE EXCEPTION 'neon-post-migrate-ownership.sql must be executed as neondb_owner (current: %)', CURRENT_USER;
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

    SELECT BOOL_OR(m.set_option)
    INTO v_set_migrator
    FROM pg_auth_members m
    JOIN pg_roles r ON r.oid = m.roleid
    JOIN pg_roles u ON u.oid = m.member
    WHERE r.rolname = 'assessment_migrator'
      AND u.rolname = 'neondb_owner';

    SELECT BOOL_OR(m.set_option)
    INTO v_set_proc_owner
    FROM pg_auth_members m
    JOIN pg_roles r ON r.oid = m.roleid
    JOIN pg_roles u ON u.oid = m.member
    WHERE r.rolname = 'assessment_proc_owner'
      AND u.rolname = 'neondb_owner';

    IF NOT COALESCE(v_set_migrator, FALSE) OR NOT COALESCE(v_set_proc_owner, FALSE) THEN
        RAISE EXCEPTION 'neondb_owner lacks SET option for assessment_migrator (%) or assessment_proc_owner (%)',
            v_set_migrator, v_set_proc_owner;
    END IF;

    SELECT COUNT(*)
    INTO v_proc_cnt
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.prosecdef = TRUE
      AND p.proname IN (
          'fn_verify_hmac_assertion',
          'fn_bind_student_context',
          'fn_bind_student_read_context',
          'fn_bind_faculty_context',
          'fn_bind_faculty_read_context',
          'fn_current_verified_student_id',
          'fn_current_verified_faculty_id',
          'fn_current_verified_actor_id',
          'fn_purge_expired_identity_nonces',
          'fn_create_faculty_offering',
          'fn_submit_quiz_attempt',
          'fn_enqueue_coding_submission',
          'fn_cancel_student_submission',
          '_fn_evaluate_chapter_unlock_internal',
          'fn_evaluate_chapter_unlock',
          'fn_upgrade_faculty_offering'
      );

    IF v_proc_cnt <> 16 THEN
        RAISE EXCEPTION 'Expected 16 SECURITY DEFINER routines in security_internal before transfer, found %', v_proc_cnt;
    END IF;
END
$$;

-- 2. Temporarily grant CREATE on security_internal to assessment_proc_owner for PG 18 ownership transfer
SET ROLE assessment_migrator;
GRANT CREATE ON SCHEMA security_internal TO assessment_proc_owner;
RESET ROLE;

-- 3. Transfer all 16 SECURITY DEFINER routines to assessment_proc_owner (exact V3 + V4 + V5 signatures)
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
ALTER FUNCTION security_internal.fn_upgrade_faculty_offering(UUID, UUID) OWNER TO assessment_proc_owner;

-- 4. Immediately revoke temporary CREATE privilege from assessment_proc_owner
SET ROLE assessment_migrator;
REVOKE CREATE ON SCHEMA security_internal FROM assessment_proc_owner;
RESET ROLE;

-- 5. Enforce exact REVOKE ALL / GRANT EXECUTE matrix (preserving post_v3, post_v4, post_v5)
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
    security_internal.fn_evaluate_chapter_unlock(UUID, UUID),
    security_internal.fn_upgrade_faculty_offering(UUID, UUID)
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
GRANT EXECUTE ON FUNCTION security_internal.fn_upgrade_faculty_offering(UUID, UUID) TO assessment_faculty;

GRANT EXECUTE ON FUNCTION security_internal.fn_purge_expired_identity_nonces(INT) TO assessment_app;

-- 6. Combined post_v3 + post_v4 + post_v5 + post_v8 security assertions
DO $$
DECLARE
    v_proc_cnt     INT;
    v_non_secdef   INT;
    v_non_volatile INT;
    v_bad_cfg      INT;
    v_bad_acl      INT;
    v_bad_obj      INT;
    v_view_opts    TEXT[];
    v_view_cols    INT;
    v_last_col     TEXT;
    v_pol_cnt      INT;
    v_tbl_cnt      INT;
    v_rls_cnt      INT;
    v_owner_cnt    INT;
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

    -- Confirm temporary CREATE on security_internal was revoked and assessment_proc_owner owns 0 objects
    IF has_schema_privilege('assessment_proc_owner', 'security_internal', 'CREATE')
       OR NOT has_schema_privilege('assessment_proc_owner', 'security_internal', 'USAGE') THEN
        RAISE EXCEPTION 'Schema privilege verification failed for assessment_proc_owner on security_internal';
    END IF;

    SELECT COUNT(*) INTO v_bad_obj
    FROM pg_class c
    WHERE c.relowner = 'assessment_proc_owner'::regrole;

    IF v_bad_obj > 0 THEN
        RAISE EXCEPTION 'assessment_proc_owner must own 0 tables/views/sequences, found %', v_bad_obj;
    END IF;

    -- Confirm PUBLIC has 0 EXECUTE on all 16 routines
    SELECT COUNT(*) INTO v_bad_acl
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'security_internal'
      AND p.proowner = 'assessment_proc_owner'::regrole
      AND has_function_privilege('public', p.oid, 'EXECUTE');

    IF v_bad_acl > 0 THEN
        RAISE EXCEPTION 'PUBLIC unexpectedly holds EXECUTE on % security_internal routine(s)', v_bad_acl;
    END IF;

    -- Confirm internal-only routines have 0 EXECUTE to all login roles
    IF has_function_privilege('assessment_student', 'security_internal.fn_verify_hmac_assertion(text,text)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_faculty', 'security_internal.fn_verify_hmac_assertion(text,text)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_app', 'security_internal.fn_verify_hmac_assertion(text,text)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_worker', 'security_internal.fn_verify_hmac_assertion(text,text)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_migrator', 'security_internal.fn_verify_hmac_assertion(text,text)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_student', 'security_internal.fn_current_verified_actor_id()'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_faculty', 'security_internal.fn_current_verified_actor_id()'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_app', 'security_internal.fn_current_verified_actor_id()'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_worker', 'security_internal.fn_current_verified_actor_id()'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_migrator', 'security_internal.fn_current_verified_actor_id()'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_student', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_faculty', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_app', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_worker', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_migrator', 'security_internal._fn_evaluate_chapter_unlock_internal(uuid,uuid,uuid)'::regprocedure, 'EXECUTE') THEN
        RAISE EXCEPTION 'Internal-only routine EXECUTE ACL leak detected';
    END IF;

    -- post_v4 ACL check
    IF NOT has_function_privilege('assessment_faculty', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_app', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_student', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_worker', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE')
       OR has_function_privilege('assessment_migrator', 'security_internal.fn_upgrade_faculty_offering(uuid,uuid)'::regprocedure, 'EXECUTE') THEN
        RAISE EXCEPTION 'EXECUTE ACL verification failed for security_internal.fn_upgrade_faculty_offering(uuid,uuid)';
    END IF;

    -- post_v5 checks: assessment_attempt_adjustments grants for assessment_proc_owner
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

    -- post_v5 checks: coding_submissions & v_student_coding_submission_summaries
    IF NOT has_column_privilege('assessment_student', 'public.coding_submissions', 'source_code', 'SELECT')
       OR has_column_privilege('assessment_student', 'public.coding_submissions', 'passed_count', 'SELECT')
       OR has_column_privilege('assessment_student', 'public.coding_submissions', 'total_count', 'SELECT')
       OR has_column_privilege('assessment_student', 'public.coding_submissions', 'earned_weight', 'SELECT')
       OR has_column_privilege('assessment_student', 'public.coding_submissions', 'total_weight', 'SELECT')
       OR has_column_privilege('assessment_student', 'public.coding_submissions', 'idempotency_key', 'SELECT') THEN
        RAISE EXCEPTION 'Column privilege verification failed on coding_submissions for assessment_student';
    END IF;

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

    -- post_v8 checks: V8 RLS/ownership & privilege isolation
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

    IF has_table_privilege('public', 'public.coding_problem_solutions', 'SELECT')
       OR has_table_privilege('assessment_student', 'public.coding_problem_solutions', 'SELECT')
       OR has_table_privilege('assessment_faculty', 'public.coding_problem_solutions', 'SELECT')
       OR has_table_privilege('assessment_faculty', 'public.coding_problem_solutions', 'UPDATE')
       OR has_table_privilege('assessment_worker', 'public.coding_problem_solutions', 'SELECT')
       OR has_table_privilege('assessment_proc_owner', 'public.coding_problem_solutions', 'SELECT') THEN
        RAISE EXCEPTION 'Privilege leak detected on public.coding_problem_solutions';
    END IF;

    IF has_column_privilege('assessment_faculty', 'public.chapters', 'review_status', 'UPDATE')
       OR has_column_privilege('assessment_faculty', 'public.lessons', 'review_status', 'UPDATE')
       OR has_column_privilege('assessment_faculty', 'public.assessments', 'review_status', 'UPDATE')
       OR has_column_privilege('assessment_faculty', 'public.coding_problems', 'validation_status', 'UPDATE') THEN
        RAISE EXCEPTION 'Privilege leak detected: assessment_faculty can UPDATE review_status or validation_status';
    END IF;
END
$$;
