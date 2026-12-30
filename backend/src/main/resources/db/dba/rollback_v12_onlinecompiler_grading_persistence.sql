-- =============================================================================
-- Manual DBA Rollback Script for V12 OnlineCompiler Grading Persistence
-- Non-destructive: drops only the V12 function, policies, and narrow grants.
-- =============================================================================

DROP FUNCTION IF EXISTS security_internal.fn_record_onlinecompiler_submission_result(
    UUID, VARCHAR, TEXT, TIMESTAMPTZ, TIMESTAMPTZ, JSONB, VARCHAR, VARCHAR
);

DROP POLICY IF EXISTS p_tc_proc_sel ON public.coding_test_cases;
DROP POLICY IF EXISTS p_cr_proc_sel ON public.coding_test_case_results;
DROP POLICY IF EXISTS p_cr_proc_ins ON public.coding_test_case_results;

DROP POLICY IF EXISTS p_cs_proc_upd ON public.coding_submissions;
CREATE POLICY p_cs_proc_upd ON public.coding_submissions
    FOR UPDATE TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id() AND status = 'QUEUED')
            ELSE FALSE
        END
    )
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id() AND status = 'CANCELLED')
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
                AND EXISTS (SELECT 1 FROM public.coding_submissions cs WHERE cs.id = execution_jobs.submission_id AND cs.student_user_id = security_internal.fn_current_verified_student_id())
            )
            ELSE FALSE
        END
    )
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                status IN ('PENDING', 'LEASED', 'CANCELLED')
                AND EXISTS (SELECT 1 FROM public.coding_submissions cs WHERE cs.id = execution_jobs.submission_id AND cs.student_user_id = security_internal.fn_current_verified_student_id())
            )
            ELSE FALSE
        END
    );

REVOKE SELECT, INSERT ON public.coding_test_case_results FROM assessment_proc_owner;
REVOKE SELECT ON public.coding_test_cases FROM assessment_proc_owner;
REVOKE UPDATE ON public.coding_submissions FROM assessment_proc_owner;
GRANT UPDATE (status, completed_at) ON public.coding_submissions TO assessment_proc_owner;
