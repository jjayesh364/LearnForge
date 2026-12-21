-- =============================================================================
-- Phase 3 Stage 3.3B-3A — Targeted V5 Student Schema Amendments (PostgreSQL 16)
-- Executed strictly as assessment_migrator via Flyway AFTER V4 (-1774185130).
-- Preserves V1 (2061598006), V2 (434902988), V3 (446223095), and V4 (-1774185130).
-- Post-migration DBA step restores _fn_evaluate_chapter_unlock_internal(UUID, UUID, UUID)
-- ownership strictly to assessment_proc_owner and verifies ACLs/policies/views.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- GAP-1: ADMIN SCORE ADJUSTMENTS AND CHAPTER UNLOCKING
-- -----------------------------------------------------------------------------

-- Deterministic index for latest Admin adjustment lookup per attempt
CREATE INDEX IF NOT EXISTS idx_aaa_attempt_adjusted_at
    ON public.assessment_attempt_adjustments (attempt_id, adjusted_at DESC);

-- Minimum column-level SELECT for routine owner (_fn_evaluate_chapter_unlock_internal)
GRANT SELECT (attempt_id, new_passed, adjusted_at)
    ON public.assessment_attempt_adjustments TO assessment_proc_owner;

-- Narrow role-safe SELECT RLS policy for assessment_proc_owner (student-context only)
CREATE POLICY p_aaa_proc_sel ON public.assessment_attempt_adjustments
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (
                SELECT 1
                FROM public.assessment_attempts aa
                WHERE aa.id = assessment_attempt_adjustments.attempt_id
                  AND aa.student_user_id = security_internal.fn_current_verified_student_id()
            )
            ELSE FALSE
        END
    );

-- #14 (Internal Only): Monotonic chapter unlock evaluator (with Admin adjustment precedence)
CREATE OR REPLACE FUNCTION security_internal._fn_evaluate_chapter_unlock_internal(
    p_student_id UUID,
    p_offering_id UUID,
    p_target_chapter_id UUID
)
RETURNS JSONB
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_user_active BOOLEAN;
    v_enrollment RECORD;
    v_target RECORD;
    v_prior RECORD;
    v_existing RECORD;
    v_prior_unlocked BOOLEAN;
    v_quiz_ok BOOLEAN;
    v_coding_ok BOOLEAN;
    v_now TIMESTAMPTZ := NOW();
BEGIN
    IF p_student_id IS NULL OR p_offering_id IS NULL OR p_target_chapter_id IS NULL THEN
        RETURN JSONB_BUILD_OBJECT('unlocked', FALSE, 'unlocked_at', NULL, 'reason_code', 'INELIGIBLE');
    END IF;

    SELECT EXISTS (
        SELECT 1 FROM public.users u
        WHERE u.id = p_student_id AND u.status = 'ACTIVE' AND u.role = 'STUDENT'
    ) INTO v_user_active;

    IF NOT COALESCE(v_user_active, FALSE) THEN
        RETURN JSONB_BUILD_OBJECT('unlocked', FALSE, 'unlocked_at', NULL, 'reason_code', 'INELIGIBLE');
    END IF;

    SELECT e.id AS enrollment_id,
           co.status AS offering_status,
           co.current_offering_version_id AS cov_id,
           cov.course_version_id AS course_version_id,
           cov.status AS cov_status,
           cv.status AS cv_status
    INTO v_enrollment
    FROM public.course_offering_enrollments e
    JOIN public.course_offerings co ON co.id = e.offering_id
    JOIN public.course_offering_versions cov ON cov.id = co.current_offering_version_id
    JOIN public.course_versions cv ON cv.id = cov.course_version_id
    WHERE e.offering_id = p_offering_id
      AND e.student_user_id = p_student_id
      AND e.status = 'ACTIVE'
    FOR SHARE OF e;

    IF NOT FOUND
       OR v_enrollment.offering_status <> 'ACTIVE'
       OR v_enrollment.cov_status <> 'ACTIVE'
       OR v_enrollment.cv_status <> 'PUBLISHED' THEN
        RETURN JSONB_BUILD_OBJECT('unlocked', FALSE, 'unlocked_at', NULL, 'reason_code', 'INELIGIBLE');
    END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended(v_enrollment.enrollment_id::TEXT || ':' || p_target_chapter_id::TEXT, 0));

    SELECT c.id, c.course_version_id, c.chapter_order, c.lineage_id
    INTO v_target
    FROM public.chapters c
    WHERE c.id = p_target_chapter_id
      AND c.course_version_id = v_enrollment.course_version_id;

    IF NOT FOUND THEN
        RETURN JSONB_BUILD_OBJECT('unlocked', FALSE, 'unlocked_at', NULL, 'reason_code', 'INELIGIBLE');
    END IF;

    SELECT scu.unlocked_at
    INTO v_existing
    FROM public.student_chapter_unlocks scu
    WHERE scu.enrollment_id = v_enrollment.enrollment_id
      AND (scu.chapter_id = v_target.id OR scu.chapter_lineage_id = v_target.lineage_id)
    LIMIT 1;

    IF FOUND THEN
        RETURN JSONB_BUILD_OBJECT('unlocked', TRUE, 'unlocked_at', v_existing.unlocked_at, 'reason_code', 'ALREADY_UNLOCKED');
    END IF;

    IF v_target.chapter_order = 1 THEN
        INSERT INTO public.student_chapter_unlocks (
            id, enrollment_id, student_user_id, offering_id, offering_version_id,
            course_version_id, chapter_id, chapter_lineage_id, unlock_reason, unlocked_at
        ) VALUES (
            gen_random_uuid(), v_enrollment.enrollment_id, p_student_id, p_offering_id, v_enrollment.cov_id,
            v_enrollment.course_version_id, v_target.id, v_target.lineage_id, 'CHAPTER_1_BASE_UNLOCK', v_now
        ) ON CONFLICT DO NOTHING;

        RETURN JSONB_BUILD_OBJECT('unlocked', TRUE, 'unlocked_at', v_now, 'reason_code', 'CHAPTER_1_BASE_UNLOCK');
    END IF;

    SELECT c.id, c.chapter_order, c.lineage_id
    INTO v_prior
    FROM public.chapters c
    WHERE c.course_version_id = v_enrollment.course_version_id
      AND c.chapter_order = v_target.chapter_order - 1;

    IF NOT FOUND THEN
        RETURN JSONB_BUILD_OBJECT('unlocked', FALSE, 'unlocked_at', NULL, 'reason_code', 'INELIGIBLE');
    END IF;

    v_prior_unlocked := (v_prior.chapter_order = 1) OR EXISTS (
        SELECT 1 FROM public.student_chapter_unlocks scu
        WHERE scu.enrollment_id = v_enrollment.enrollment_id
          AND (scu.chapter_id = v_prior.id OR scu.chapter_lineage_id = v_prior.lineage_id)
    );

    IF NOT v_prior_unlocked THEN
        RETURN JSONB_BUILD_OBJECT('unlocked', FALSE, 'unlocked_at', NULL, 'reason_code', 'DUAL_GATE_INCOMPLETE');
    END IF;

    -- Gate 1: Every active required QUIZ on prior chapter must be passed in CURRENT active offering_version_id
    -- Latest Admin adjustment by adjusted_at (new_passed) takes precedence over original assessment_attempts.passed
    SELECT EXISTS (
        SELECT 1 FROM public.assessments a
        WHERE a.chapter_id = v_prior.id
          AND a.course_version_id = v_enrollment.course_version_id
          AND a.assessment_type = 'QUIZ'
          AND a.is_required = TRUE
          AND a.is_active = TRUE
    ) AND NOT EXISTS (
        SELECT 1 FROM public.assessments a
        WHERE a.chapter_id = v_prior.id
          AND a.course_version_id = v_enrollment.course_version_id
          AND a.assessment_type = 'QUIZ'
          AND a.is_required = TRUE
          AND a.is_active = TRUE
          AND NOT EXISTS (
              SELECT 1 FROM public.assessment_attempts aa
              WHERE aa.assessment_id = a.id
                AND aa.student_user_id = p_student_id
                AND aa.enrollment_id = v_enrollment.enrollment_id
                AND aa.offering_id = p_offering_id
                AND aa.offering_version_id = v_enrollment.cov_id
                AND aa.status = 'SUBMITTED'
                AND COALESCE(
                    (
                        SELECT adj.new_passed
                        FROM public.assessment_attempt_adjustments adj
                        WHERE adj.attempt_id = aa.id
                        ORDER BY adj.adjusted_at DESC
                        LIMIT 1
                    ),
                    aa.passed
                ) = TRUE
          )
    ) INTO v_quiz_ok;

    -- Gate 2: Every active required CODING on prior chapter must be passed with EXACT offering & cov (never NULL)
    SELECT EXISTS (
        SELECT 1 FROM public.assessments a
        WHERE a.chapter_id = v_prior.id
          AND a.course_version_id = v_enrollment.course_version_id
          AND a.assessment_type = 'CODING'
          AND a.is_required = TRUE
          AND a.is_active = TRUE
          AND a.coding_problem_id IS NOT NULL
    ) AND NOT EXISTS (
        SELECT 1 FROM public.assessments a
        WHERE a.chapter_id = v_prior.id
          AND a.course_version_id = v_enrollment.course_version_id
          AND a.assessment_type = 'CODING'
          AND a.is_required = TRUE
          AND a.is_active = TRUE
          AND NOT EXISTS (
              SELECT 1 FROM public.coding_submissions cs
              WHERE cs.problem_id = a.coding_problem_id
                AND cs.assessment_id = a.id
                AND cs.student_user_id = p_student_id
                AND cs.enrollment_id = v_enrollment.enrollment_id
                AND cs.offering_id = p_offering_id
                AND cs.offering_version_id = v_enrollment.cov_id
                AND cs.offering_id IS NOT NULL
                AND cs.offering_version_id IS NOT NULL
                AND cs.passed = TRUE
          )
    ) INTO v_coding_ok;

    IF NOT (COALESCE(v_quiz_ok, FALSE) AND COALESCE(v_coding_ok, FALSE)) THEN
        RETURN JSONB_BUILD_OBJECT('unlocked', FALSE, 'unlocked_at', NULL, 'reason_code', 'DUAL_GATE_INCOMPLETE');
    END IF;

    INSERT INTO public.student_chapter_unlocks (
        id, enrollment_id, student_user_id, offering_id, offering_version_id,
        course_version_id, chapter_id, chapter_lineage_id, unlock_reason, unlocked_at
    ) VALUES (
        gen_random_uuid(), v_enrollment.enrollment_id, p_student_id, p_offering_id, v_enrollment.cov_id,
        v_enrollment.course_version_id, v_target.id, v_target.lineage_id, 'DUAL_GATE_PASSED', v_now
    ) ON CONFLICT DO NOTHING;

    INSERT INTO public.audit_logs (
        id, actor_user_id, action, entity_type, entity_id, details, ip_address, created_at
    ) VALUES (
        gen_random_uuid(),
        p_student_id,
        'CHAPTER_UNLOCKED',
        'CHAPTER',
        v_target.id::TEXT,
        JSONB_BUILD_OBJECT('offering_id', p_offering_id, 'offering_version_id', v_enrollment.cov_id, 'enrollment_id', v_enrollment.enrollment_id)::TEXT,
        NULL,
        v_now
    );

    RETURN JSONB_BUILD_OBJECT('unlocked', TRUE, 'unlocked_at', v_now, 'reason_code', 'UNLOCKED');
END;
$$;

-- -----------------------------------------------------------------------------
-- GAP-2: HISTORICAL CODING-ONLY METADATA VISIBILITY (ACYCLIC DAG PRESERVED)
-- -----------------------------------------------------------------------------

-- course_versions (Tier 2A -> Tier 0/1 only)
DROP POLICY p_cv_student_sel ON public.course_versions;
CREATE POLICY p_cv_student_sel ON public.course_versions
    FOR SELECT TO assessment_student
    USING (
        (
            status = 'PUBLISHED'
            AND EXISTS (
                SELECT 1
                FROM public.course_offerings o
                JOIN public.course_offering_versions cov ON cov.id = o.current_offering_version_id
                JOIN public.course_offering_enrollments e ON e.offering_id = o.id
                WHERE cov.course_version_id = course_versions.id
                  AND o.status = 'ACTIVE'
                  AND cov.status = 'ACTIVE'
                  AND e.student_user_id = security_internal.fn_current_verified_student_id()
                  AND e.status = 'ACTIVE'
            )
        )
        OR (
            status IN ('PUBLISHED', 'ARCHIVED')
            AND (
                EXISTS (
                    SELECT 1
                    FROM public.assessment_attempts aa
                    WHERE aa.course_version_id = course_versions.id
                      AND aa.student_user_id = security_internal.fn_current_verified_student_id()
                )
                OR EXISTS (
                    SELECT 1
                    FROM public.course_offering_versions cov
                    JOIN public.coding_submissions cs ON cs.offering_version_id = cov.id
                    WHERE cov.course_version_id = course_versions.id
                      AND cs.student_user_id = security_internal.fn_current_verified_student_id()
                )
            )
        )
    );

-- courses (Tier 2B -> Tier 0/1/2A only)
DROP POLICY p_courses_student_sel ON public.courses;
CREATE POLICY p_courses_student_sel ON public.courses
    FOR SELECT TO assessment_student
    USING (
        EXISTS (
            SELECT 1
            FROM public.course_offerings o
            JOIN public.course_offering_versions cov ON cov.id = o.current_offering_version_id
            JOIN public.course_offering_enrollments e ON e.offering_id = o.id
            JOIN public.course_versions cv ON cv.id = cov.course_version_id
            WHERE o.course_id = courses.id
              AND o.status = 'ACTIVE'
              AND cov.status = 'ACTIVE'
              AND cv.status = 'PUBLISHED'
              AND e.student_user_id = security_internal.fn_current_verified_student_id()
              AND e.status = 'ACTIVE'
        )
        OR EXISTS (
            SELECT 1
            FROM public.assessment_attempts aa
            JOIN public.course_versions cv ON cv.id = aa.course_version_id
            WHERE cv.course_id = courses.id
              AND aa.student_user_id = security_internal.fn_current_verified_student_id()
        )
        OR EXISTS (
            SELECT 1
            FROM public.course_offerings o
            JOIN public.coding_submissions cs ON cs.offering_id = o.id
            WHERE o.course_id = courses.id
              AND cs.student_user_id = security_internal.fn_current_verified_student_id()
        )
    );

-- chapters (Tier 2B -> Tier 0/1/2A only; NEVER references assessments or coding_problems)
DROP POLICY p_chapters_student_sel ON public.chapters;
CREATE POLICY p_chapters_student_sel ON public.chapters
    FOR SELECT TO assessment_student
    USING (
        EXISTS (
            SELECT 1
            FROM public.course_offerings o
            JOIN public.course_offering_versions cov ON cov.id = o.current_offering_version_id
            JOIN public.course_versions cv ON cv.id = cov.course_version_id
            JOIN public.course_offering_enrollments e ON e.offering_id = o.id
            WHERE cov.course_version_id = chapters.course_version_id
              AND o.status = 'ACTIVE'
              AND cov.status = 'ACTIVE'
              AND cv.status = 'PUBLISHED'
              AND e.student_user_id = security_internal.fn_current_verified_student_id()
              AND e.status = 'ACTIVE'
        )
        OR EXISTS (
            SELECT 1
            FROM public.assessment_attempts aa
            WHERE aa.chapter_id = chapters.id
              AND aa.student_user_id = security_internal.fn_current_verified_student_id()
        )
        OR EXISTS (
            SELECT 1
            FROM public.course_offering_versions cov
            JOIN public.coding_submissions cs ON cs.offering_version_id = cov.id
            WHERE cov.course_version_id = chapters.course_version_id
              AND cs.student_user_id = security_internal.fn_current_verified_student_id()
        )
    );

-- assessments (Tier 2C -> Tier 0/1/2A/2B only)
DROP POLICY p_assessments_student_sel ON public.assessments;
CREATE POLICY p_assessments_student_sel ON public.assessments
    FOR SELECT TO assessment_student
    USING (
        EXISTS (
            SELECT 1
            FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_offering_versions cov ON cov.course_version_id = cv.id
            JOIN public.course_offerings o ON o.current_offering_version_id = cov.id
            JOIN public.course_offering_enrollments e ON e.offering_id = o.id
            WHERE c.id = assessments.chapter_id
              AND o.status = 'ACTIVE'
              AND cov.status = 'ACTIVE'
              AND cv.status = 'PUBLISHED'
              AND e.student_user_id = security_internal.fn_current_verified_student_id()
              AND e.status = 'ACTIVE'
              AND (
                  c.chapter_order = 1
                  OR EXISTS (
                      SELECT 1
                      FROM public.student_chapter_unlocks scu
                      WHERE scu.enrollment_id = e.id
                        AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id)
                  )
              )
        )
        OR EXISTS (
            SELECT 1
            FROM public.assessment_attempts aa
            WHERE aa.assessment_id = assessments.id
              AND aa.student_user_id = security_internal.fn_current_verified_student_id()
        )
        OR EXISTS (
            SELECT 1
            FROM public.coding_submissions cs
            WHERE cs.assessment_id = assessments.id
              AND cs.student_user_id = security_internal.fn_current_verified_student_id()
        )
    );

-- -----------------------------------------------------------------------------
-- GAP-3: OWN SUBMITTED JAVA SOURCE VISIBILITY
-- -----------------------------------------------------------------------------

GRANT SELECT (source_code) ON public.coding_submissions TO assessment_student;

-- Append cs.source_code at end so CREATE OR REPLACE VIEW preserves column positions and existing grants
CREATE OR REPLACE VIEW public.v_student_coding_submission_summaries
WITH (security_invoker = true, security_barrier = true) AS
SELECT cs.id,
       cs.assessment_id,
       cs.problem_id,
       cs.offering_id,
       cs.offering_version_id,
       cs.enrollment_id,
       cs.file_name,
       cs.status,
       cs.score_percent,
       cs.passed,
       cs.compiler_output,
       cs.submitted_at,
       cs.started_at,
       cs.completed_at,
       cs.source_code
FROM public.coding_submissions cs;
