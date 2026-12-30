-- =============================================================================
-- V12: Narrowly Scoped SECURITY DEFINER Grading Persistence for OnlineCompiler
-- =============================================================================
-- Preserves least-privilege RLS:
--   - assessment_student and assessment_app receive ZERO direct UPDATE/INSERT/DELETE
--     grants on coding_submissions, execution_jobs, or coding_test_case_results.
--   - assessment_proc_owner retains 0 DELETE on public.* and 0 access to
--     coding_test_cases.input_data / expected_output.
--   - All scoring, weighted totals, hidden-test redaction, ownership checks,
--     terminal-state protection, and audit logging happen atomically inside DB.
-- =============================================================================

-- 1. Minimal column/table grants for assessment_proc_owner
GRANT SELECT (id, problem_id, case_order, is_public, weight)
    ON public.coding_test_cases TO assessment_proc_owner;

GRANT UPDATE (
    status, compiler_output, passed_count, total_count,
    earned_weight, total_weight, score_percent, passed,
    started_at, completed_at
) ON public.coding_submissions TO assessment_proc_owner;

GRANT SELECT, INSERT ON public.coding_test_case_results TO assessment_proc_owner;

DROP POLICY IF EXISTS p_tc_proc_sel ON public.coding_test_cases;
CREATE POLICY p_tc_proc_sel ON public.coding_test_cases
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (
                SELECT 1
                FROM public.coding_submissions cs
                WHERE cs.problem_id = coding_test_cases.problem_id
                  AND cs.student_user_id = security_internal.fn_current_verified_student_id()
            )
            ELSE FALSE
        END
    );

-- 2. Scoped RLS policy updates for assessment_proc_owner (only when SESSION_USER = assessment_student)
DROP POLICY IF EXISTS p_cs_proc_upd ON public.coding_submissions;
CREATE POLICY p_cs_proc_upd ON public.coding_submissions
    FOR UPDATE TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                submission_kind = 'STUDENT'
                AND student_user_id = security_internal.fn_current_verified_student_id()
            )
            ELSE FALSE
        END
    )
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                submission_kind = 'STUDENT'
                AND student_user_id = security_internal.fn_current_verified_student_id()
                AND status IN (
                    'PASSED', 'FAILED', 'COMPILATION_ERROR', 'RUNTIME_ERROR',
                    'TIME_LIMIT_EXCEEDED', 'MEMORY_LIMIT_EXCEEDED', 'SYSTEM_ERROR', 'CANCELLED'
                )
            )
            ELSE FALSE
        END
    );

DROP POLICY IF EXISTS p_ej_proc_upd ON public.execution_jobs;
CREATE POLICY p_ej_proc_upd ON public.execution_jobs
    FOR UPDATE TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                status IN ('PENDING', 'LEASED')
                AND EXISTS (
                    SELECT 1
                    FROM public.coding_submissions cs
                    WHERE cs.id = execution_jobs.submission_id
                      AND cs.student_user_id = security_internal.fn_current_verified_student_id()
                )
            )
            ELSE FALSE
        END
    )
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                status IN ('PENDING', 'LEASED', 'CANCELLED', 'COMPLETED', 'DEAD_LETTER')
                AND EXISTS (
                    SELECT 1
                    FROM public.coding_submissions cs
                    WHERE cs.id = execution_jobs.submission_id
                      AND cs.student_user_id = security_internal.fn_current_verified_student_id()
                )
            )
            ELSE FALSE
        END
    );

DROP POLICY IF EXISTS p_cr_proc_sel ON public.coding_test_case_results;
CREATE POLICY p_cr_proc_sel ON public.coding_test_case_results
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (
                SELECT 1
                FROM public.coding_submissions cs
                WHERE cs.id = coding_test_case_results.submission_id
                  AND cs.student_user_id = security_internal.fn_current_verified_student_id()
            )
            ELSE FALSE
        END
    );

DROP POLICY IF EXISTS p_cr_proc_ins ON public.coding_test_case_results;
CREATE POLICY p_cr_proc_ins ON public.coding_test_case_results
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (
                SELECT 1
                FROM public.coding_submissions cs
                WHERE cs.id = coding_test_case_results.submission_id
                  AND cs.submission_kind = 'STUDENT'
                  AND cs.student_user_id = security_internal.fn_current_verified_student_id()
            )
            ELSE FALSE
        END
    );

-- 3. Narrowly scoped SECURITY DEFINER grading persistence function
CREATE OR REPLACE FUNCTION security_internal.fn_record_onlinecompiler_submission_result(
    p_submission_id UUID,
    p_status VARCHAR(30),
    p_compiler_output TEXT,
    p_started_at TIMESTAMPTZ,
    p_completed_at TIMESTAMPTZ,
    p_results JSONB,
    p_job_status VARCHAR(30),
    p_last_error_code VARCHAR(80)
)
RETURNS BOOLEAN
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_sid UUID;
    v_sub RECORD;
    v_passing_score INT;
    v_expected_case_count INT;
    v_expected_total_weight INT;
    v_incoming_count INT;
    v_distinct_count INT;
    v_invalid_count INT;
    v_passed_count INT;
    v_earned_weight INT;
    v_total_weight INT;
    v_score_percent INT;
    v_passed BOOLEAN;
    v_final_status VARCHAR(30);
    v_safe_compiler_output TEXT;
    v_started TIMESTAMPTZ := COALESCE(p_started_at, NOW());
    v_completed TIMESTAMPTZ := COALESCE(p_completed_at, NOW());
BEGIN
    v_sid := security_internal.fn_current_verified_student_id();
    IF v_sid IS NULL THEN
        RAISE EXCEPTION 'Student identity context is not bound' USING ERRCODE = '42501';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.users u
        WHERE u.id = v_sid AND u.role = 'STUDENT' AND u.status = 'ACTIVE'
    ) THEN
        RAISE EXCEPTION 'Student account is not ACTIVE' USING ERRCODE = '42501';
    END IF;

    IF p_status IS NULL OR p_status NOT IN (
        'PASSED', 'FAILED', 'COMPILATION_ERROR', 'RUNTIME_ERROR',
        'TIME_LIMIT_EXCEEDED', 'MEMORY_LIMIT_EXCEEDED', 'SYSTEM_ERROR'
    ) THEN
        RAISE EXCEPTION 'Invalid submission grading status: %', p_status USING ERRCODE = '22023';
    END IF;

    IF p_job_status IS NULL OR p_job_status NOT IN ('COMPLETED', 'DEAD_LETTER') THEN
        RAISE EXCEPTION 'Invalid execution job status: %', p_job_status USING ERRCODE = '22023';
    END IF;

    IF p_results IS NULL OR jsonb_typeof(p_results) <> 'array' THEN
        RAISE EXCEPTION 'p_results must be a JSON array' USING ERRCODE = '22023';
    END IF;

    -- Serialize concurrent grading / cancellation attempts on this submission
    SELECT cs.id, cs.problem_id, cs.student_user_id, cs.status, cs.submission_kind,
           cs.offering_id, cs.offering_version_id, cs.enrollment_id, cs.assessment_id
    INTO v_sub
    FROM public.coding_submissions cs
    WHERE cs.id = p_submission_id
      AND cs.student_user_id = v_sid
      AND cs.submission_kind = 'STUDENT'
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Coding submission not found or inaccessible' USING ERRCODE = '42501';
    END IF;

    -- Idempotency & terminal protection: never overwrite CANCELLED or already-graded submissions
    IF v_sub.status <> 'QUEUED' THEN
        RETURN FALSE;
    END IF;

    SELECT cp.passing_score_percent
    INTO v_passing_score
    FROM public.coding_problems cp
    WHERE cp.id = v_sub.problem_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Coding problem not found for submission' USING ERRCODE = '42501';
    END IF;

    SELECT COUNT(*), COALESCE(SUM(tc.weight), 0)
    INTO v_expected_case_count, v_expected_total_weight
    FROM public.coding_test_cases tc
    WHERE tc.problem_id = v_sub.problem_id;

    v_incoming_count := jsonb_array_length(p_results);

    IF v_incoming_count = 0 THEN
        IF p_status IN ('PASSED', 'FAILED') THEN
            RAISE EXCEPTION 'Test case results are required for PASSED/FAILED grading' USING ERRCODE = '22023';
        END IF;
        v_passed_count := 0;
        v_earned_weight := 0;
        v_total_weight := v_expected_total_weight;
        v_score_percent := 0;
        v_passed := FALSE;
        v_final_status := p_status;
    ELSE
        -- Validate every incoming test case against v_sub.problem_id, reject duplicates & invalid outcomes
        WITH parsed AS (
            SELECT
                NULLIF(elem->>'testCaseId', '')::UUID AS test_case_id,
                elem->>'outcome' AS outcome,
                COALESCE((elem->>'passed')::BOOLEAN, FALSE) AS passed
            FROM jsonb_array_elements(p_results) AS elem
        )
        SELECT
            COUNT(*),
            COUNT(DISTINCT p.test_case_id),
            COUNT(*) FILTER (
                WHERE p.test_case_id IS NULL
                   OR tc.id IS NULL
                   OR p.outcome IS NULL
                   OR p.outcome NOT IN (
                       'PASSED', 'WRONG_ANSWER', 'TIME_LIMIT_EXCEEDED',
                       'MEMORY_LIMIT_EXCEEDED', 'RUNTIME_ERROR', 'SKIPPED'
                   )
            ),
            COUNT(*) FILTER (WHERE p.passed = TRUE AND p.outcome = 'PASSED'),
            COALESCE(SUM(tc.weight) FILTER (WHERE p.passed = TRUE AND p.outcome = 'PASSED'), 0),
            COALESCE(SUM(tc.weight), 0)
        INTO v_incoming_count, v_distinct_count, v_invalid_count, v_passed_count, v_earned_weight, v_total_weight
        FROM parsed p
        LEFT JOIN public.coding_test_cases tc
          ON tc.id = p.test_case_id
         AND tc.problem_id = v_sub.problem_id;

        IF v_invalid_count > 0 THEN
            RAISE EXCEPTION 'Invalid, foreign, or malformed test case result payload' USING ERRCODE = '22023';
        END IF;

        IF v_distinct_count <> v_incoming_count THEN
            RAISE EXCEPTION 'Duplicate test_case_id in grading results' USING ERRCODE = '22023';
        END IF;

        IF p_status IN ('PASSED', 'FAILED') AND v_incoming_count <> v_expected_case_count THEN
            RAISE EXCEPTION 'Incomplete test case results (expected %, received %)', v_expected_case_count, v_incoming_count
                USING ERRCODE = '22023';
        END IF;

        v_score_percent := CASE
            WHEN v_total_weight > 0 THEN ROUND((v_earned_weight::NUMERIC * 100.0) / v_total_weight::NUMERIC)::INT
            ELSE 0
        END;

        IF p_status IN ('PASSED', 'FAILED') THEN
            v_passed := (v_score_percent >= v_passing_score);
            v_final_status := CASE WHEN v_passed THEN 'PASSED' ELSE 'FAILED' END;
        ELSE
            v_passed := FALSE;
            v_final_status := p_status;
        END IF;
    END IF;

    v_safe_compiler_output := CASE
        WHEN p_compiler_output IS NULL THEN NULL
        ELSE LEFT(p_compiler_output, 16384)
    END;

    UPDATE public.coding_submissions
    SET status = v_final_status,
        compiler_output = v_safe_compiler_output,
        passed_count = v_passed_count,
        total_count = CASE WHEN v_incoming_count > 0 THEN v_incoming_count ELSE v_expected_case_count END,
        earned_weight = v_earned_weight,
        total_weight = v_total_weight,
        score_percent = v_score_percent,
        passed = v_passed,
        started_at = v_started,
        completed_at = v_completed
    WHERE id = v_sub.id
      AND status = 'QUEUED';

    UPDATE public.execution_jobs
    SET status = p_job_status,
        last_error_code = CASE WHEN p_last_error_code IS NULL THEN NULL ELSE LEFT(p_last_error_code, 80) END,
        updated_at = v_completed
    WHERE submission_id = v_sub.id
      AND status IN ('PENDING', 'LEASED');

    IF v_incoming_count > 0 THEN
        INSERT INTO public.coding_test_case_results (
            id, submission_id, test_case_id, case_order, is_public, weight,
            outcome, passed, execution_time_ms, exit_code,
            actual_output_excerpt, error_excerpt
        )
        SELECT
            gen_random_uuid(),
            v_sub.id,
            tc.id,
            tc.case_order,
            tc.is_public,
            tc.weight,
            p.outcome,
            (p.passed AND p.outcome = 'PASSED'),
            p.execution_time_ms,
            p.exit_code,
            CASE
                WHEN tc.is_public AND p.actual_output_excerpt IS NOT NULL
                    THEN LEFT(p.actual_output_excerpt, 8192)
                ELSE NULL
            END,
            CASE
                WHEN tc.is_public AND p.error_excerpt IS NOT NULL
                    THEN LEFT(p.error_excerpt, 8192)
                ELSE NULL
            END
        FROM (
            SELECT
                (elem->>'testCaseId')::UUID AS test_case_id,
                elem->>'outcome' AS outcome,
                COALESCE((elem->>'passed')::BOOLEAN, FALSE) AS passed,
                (elem->>'executionTimeMs')::INT AS execution_time_ms,
                (elem->>'exitCode')::INT AS exit_code,
                elem->>'actualOutputExcerpt' AS actual_output_excerpt,
                elem->>'errorExcerpt' AS error_excerpt
            FROM jsonb_array_elements(p_results) AS elem
        ) p
        JOIN public.coding_test_cases tc
          ON tc.id = p.test_case_id
         AND tc.problem_id = v_sub.problem_id;
    END IF;

    INSERT INTO public.audit_logs (
        id, actor_user_id, action, entity_type, entity_id, details, ip_address, created_at
    ) VALUES (
        gen_random_uuid(),
        security_internal.fn_current_verified_actor_id(),
        'CODING_SUBMISSION_GRADED',
        'CODING_SUBMISSION',
        v_sub.id::TEXT,
        JSONB_BUILD_OBJECT(
            'offering_id', v_sub.offering_id,
            'offering_version_id', v_sub.offering_version_id,
            'status', v_final_status,
            'score_percent', v_score_percent,
            'passed', v_passed,
            'job_status', p_job_status
        )::TEXT,
        NULL,
        v_completed
    );

    RETURN TRUE;
END;
$$;

REVOKE ALL ON FUNCTION security_internal.fn_record_onlinecompiler_submission_result(
    UUID, VARCHAR, TEXT, TIMESTAMPTZ, TIMESTAMPTZ, JSONB, VARCHAR, VARCHAR
) FROM PUBLIC, assessment_app, assessment_faculty, assessment_worker, assessment_proc_owner;

GRANT EXECUTE ON FUNCTION security_internal.fn_record_onlinecompiler_submission_result(
    UUID, VARCHAR, TEXT, TIMESTAMPTZ, TIMESTAMPTZ, JSONB, VARCHAR, VARCHAR
) TO assessment_student;
