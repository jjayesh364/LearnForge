-- =============================================================================
-- Phase 3 Stage 3.3B-2 — Targeted V4 Schema Amendments (PostgreSQL 16)
-- Executed strictly as assessment_migrator via Flyway AFTER V3 (446223095).
-- Preserves V1 (2061598006), V2 (434902988), and V3 (446223095) untouched.
-- Post-migration DBA step transfers fn_upgrade_faculty_offering(UUID, UUID)
-- ownership strictly to assessment_proc_owner and verifies EXECUTE ACLs.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- BLOCKER A: FACULTY OFFERING VERSION UPGRADE (SECURITY DEFINER + NARROW RLS)
-- -----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION security_internal.fn_upgrade_faculty_offering(
    p_offering_id UUID,
    p_target_course_version_id UUID
)
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_fid UUID;
    v_user_ok BOOLEAN;
    v_assigned_ok BOOLEAN;
    v_offering RECORD;
    v_course_status TEXT;
    v_target_cv RECORD;
    v_curr_cov RECORD;
    v_next_seq INT;
    v_new_cov_id UUID;
    v_now TIMESTAMPTZ := NOW();
BEGIN
    v_fid := security_internal.fn_current_verified_faculty_id();
    IF v_fid IS NULL THEN
        RAISE EXCEPTION 'Faculty identity context is not bound' USING ERRCODE = '42501';
    END IF;

    SELECT EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.id = v_fid
          AND u.role = 'FACULTY'
          AND u.status = 'ACTIVE'
    ) INTO v_user_ok;

    IF NOT COALESCE(v_user_ok, FALSE) THEN
        RAISE EXCEPTION 'Caller is not an ACTIVE faculty user' USING ERRCODE = '42501';
    END IF;

    IF p_offering_id IS NULL OR p_target_course_version_id IS NULL THEN
        RAISE EXCEPTION 'offering_id and target_course_version_id must not be null' USING ERRCODE = '22023';
    END IF;

    SELECT EXISTS (
        SELECT 1
        FROM public.course_offering_faculty cof
        WHERE cof.offering_id = p_offering_id
          AND cof.faculty_user_id = v_fid
          AND cof.status = 'ACTIVE'
    ) INTO v_assigned_ok;

    IF NOT COALESCE(v_assigned_ok, FALSE) THEN
        RAISE EXCEPTION 'Offering not found or faculty lacks ACTIVE assignment' USING ERRCODE = '42501';
    END IF;

    SELECT co.id, co.course_id, co.current_offering_version_id, co.status
    INTO v_offering
    FROM public.course_offerings co
    WHERE co.id = p_offering_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Offering not found or inaccessible' USING ERRCODE = '42501';
    END IF;

    IF v_offering.status IS DISTINCT FROM 'ACTIVE' THEN
        RAISE EXCEPTION 'Cannot upgrade non-ACTIVE offering %', p_offering_id USING ERRCODE = 'P0409';
    END IF;

    SELECT c.status
    INTO v_course_status
    FROM public.courses c
    WHERE c.id = v_offering.course_id;

    IF v_course_status IS DISTINCT FROM 'ACTIVE' THEN
        RAISE EXCEPTION 'Cannot upgrade offering for non-ACTIVE master course %', v_offering.course_id
            USING ERRCODE = 'P0409';
    END IF;

    SELECT cv.id, cv.course_id, cv.status
    INTO v_target_cv
    FROM public.course_versions cv
    WHERE cv.id = p_target_course_version_id;

    IF NOT FOUND
       OR v_target_cv.course_id IS DISTINCT FROM v_offering.course_id
       OR v_target_cv.status IS DISTINCT FROM 'PUBLISHED' THEN
        RAISE EXCEPTION 'Target course version must be PUBLISHED and belong to offering master course'
            USING ERRCODE = 'P0409';
    END IF;

    SELECT cov.id, cov.course_version_id, cov.assignment_sequence
    INTO v_curr_cov
    FROM public.course_offering_versions cov
    WHERE cov.id = v_offering.current_offering_version_id
      AND cov.offering_id = p_offering_id
      AND cov.status = 'ACTIVE'
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Current ACTIVE offering version not found for offering %', p_offering_id
            USING ERRCODE = 'P0409';
    END IF;

    IF v_curr_cov.course_version_id = p_target_course_version_id THEN
        RAISE EXCEPTION 'Offering % is already assigned to course version %', p_offering_id, p_target_course_version_id
            USING ERRCODE = 'P0409';
    END IF;

    SELECT COALESCE(MAX(cov.assignment_sequence), 0) + 1
    INTO v_next_seq
    FROM public.course_offering_versions cov
    WHERE cov.offering_id = p_offering_id;

    v_new_cov_id := gen_random_uuid();

    UPDATE public.course_offering_versions
    SET status = 'SUPERSEDED',
        superseded_at = v_now
    WHERE id = v_curr_cov.id
      AND status = 'ACTIVE';

    INSERT INTO public.course_offering_versions (
        id, offering_id, course_id, course_version_id, assignment_sequence,
        status, assigned_by_user_id, assigned_at
    ) VALUES (
        v_new_cov_id, p_offering_id, v_offering.course_id, p_target_course_version_id,
        v_next_seq, 'ACTIVE', v_fid, v_now
    );

    UPDATE public.course_offerings
    SET current_offering_version_id = v_new_cov_id,
        updated_at = v_now
    WHERE id = p_offering_id;

    INSERT INTO public.audit_logs (
        id, actor_user_id, action, entity_type, entity_id, details, ip_address, created_at
    ) VALUES (
        gen_random_uuid(),
        security_internal.fn_current_verified_actor_id(),
        'FACULTY_OFFERING_VERSION_UPGRADED',
        'COURSE_OFFERING',
        p_offering_id::TEXT,
        JSONB_BUILD_OBJECT(
            'course_id', v_offering.course_id,
            'from_offering_version_id', v_curr_cov.id,
            'from_course_version_id', v_curr_cov.course_version_id,
            'to_offering_version_id', v_new_cov_id,
            'to_course_version_id', p_target_course_version_id,
            'assignment_sequence', v_next_seq
        )::TEXT,
        NULL,
        v_now
    );

    RETURN v_new_cov_id;
END;
$$;

REVOKE ALL ON FUNCTION security_internal.fn_upgrade_faculty_offering(UUID, UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION security_internal.fn_upgrade_faculty_offering(UUID, UUID) TO assessment_faculty;

-- Minimum column/table grants required by assessment_proc_owner under FORCE RLS
GRANT SELECT (id, offering_id, faculty_user_id, status)
    ON public.course_offering_faculty TO assessment_proc_owner;
GRANT UPDATE (current_offering_version_id, updated_at)
    ON public.course_offerings TO assessment_proc_owner;
GRANT UPDATE (status, superseded_at)
    ON public.course_offering_versions TO assessment_proc_owner;

-- Non-recursive Tier 0 SELECT for assessment_proc_owner (assessment_faculty only)
CREATE POLICY p_cof_proc_sel ON public.course_offering_faculty
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_faculty' THEN (
                faculty_user_id = security_internal.fn_current_verified_faculty_id()
                AND status = 'ACTIVE'
            )
            ELSE FALSE
        END
    );

-- Expand assessment_proc_owner offering SELECT/UPDATE for assigned active Faculty upgrades
DROP POLICY p_co_proc_sel ON public.course_offerings;
CREATE POLICY p_co_proc_sel ON public.course_offerings
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (
                SELECT 1 FROM public.course_offering_enrollments e
                WHERE e.offering_id = course_offerings.id
                  AND e.student_user_id = security_internal.fn_current_verified_student_id()
                  AND e.status = 'ACTIVE'
            )
            WHEN 'assessment_faculty' THEN (
                (course_offerings.created_by_user_id = security_internal.fn_current_verified_faculty_id()
                    AND course_offerings.created_by_role = 'FACULTY')
                OR EXISTS (
                    SELECT 1 FROM public.course_offering_faculty cof
                    WHERE cof.offering_id = course_offerings.id
                      AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                      AND cof.status = 'ACTIVE'
                )
            )
            ELSE FALSE
        END
    );

CREATE POLICY p_co_proc_upd ON public.course_offerings
    FOR UPDATE TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_faculty' THEN EXISTS (
                SELECT 1 FROM public.course_offering_faculty cof
                WHERE cof.offering_id = course_offerings.id
                  AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                  AND cof.status = 'ACTIVE'
            )
            ELSE FALSE
        END
    )
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_faculty' THEN EXISTS (
                SELECT 1 FROM public.course_offering_faculty cof
                WHERE cof.offering_id = course_offerings.id
                  AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                  AND cof.status = 'ACTIVE'
            )
            ELSE FALSE
        END
    );

DROP POLICY p_cov_proc_sel ON public.course_offering_versions;
CREATE POLICY p_cov_proc_sel ON public.course_offering_versions
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (
                SELECT 1 FROM public.course_offering_enrollments e
                WHERE e.offering_id = course_offering_versions.offering_id
                  AND e.student_user_id = security_internal.fn_current_verified_student_id()
                  AND e.status = 'ACTIVE'
            )
            WHEN 'assessment_faculty' THEN EXISTS (
                SELECT 1 FROM public.course_offering_faculty cof
                WHERE cof.offering_id = course_offering_versions.offering_id
                  AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                  AND cof.status = 'ACTIVE'
            )
            ELSE FALSE
        END
    );

DROP POLICY p_cov_proc_ins ON public.course_offering_versions;
CREATE POLICY p_cov_proc_ins ON public.course_offering_versions
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_faculty' THEN (
                (
                    assignment_sequence = 1
                    AND EXISTS (
                        SELECT 1 FROM public.course_offerings co
                        WHERE co.id = course_offering_versions.offering_id
                          AND co.created_by_user_id = security_internal.fn_current_verified_faculty_id()
                          AND co.created_by_role = 'FACULTY'
                    )
                )
                OR (
                    assignment_sequence > 1
                    AND assigned_by_user_id = security_internal.fn_current_verified_faculty_id()
                    AND status = 'ACTIVE'
                    AND EXISTS (
                        SELECT 1 FROM public.course_offering_faculty cof
                        WHERE cof.offering_id = course_offering_versions.offering_id
                          AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                          AND cof.status = 'ACTIVE'
                    )
                )
            )
            ELSE FALSE
        END
    );

CREATE POLICY p_cov_proc_upd ON public.course_offering_versions
    FOR UPDATE TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_faculty' THEN (
                status = 'ACTIVE'
                AND EXISTS (
                    SELECT 1 FROM public.course_offering_faculty cof
                    WHERE cof.offering_id = course_offering_versions.offering_id
                      AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                      AND cof.status = 'ACTIVE'
                )
            )
            ELSE FALSE
        END
    )
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_faculty' THEN (
                status = 'SUPERSEDED'
                AND EXISTS (
                    SELECT 1 FROM public.course_offering_faculty cof
                    WHERE cof.offering_id = course_offering_versions.offering_id
                      AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                      AND cof.status = 'ACTIVE'
                )
            )
            ELSE FALSE
        END
    );

-- -----------------------------------------------------------------------------
-- BLOCKER B: EXPIRING FACULTY DRAFT EDIT PERMISSIONS
-- -----------------------------------------------------------------------------

ALTER TABLE public.course_edit_permissions
    ADD COLUMN expires_at TIMESTAMP WITH TIME ZONE,
    ADD CONSTRAINT chk_cep_expires_after_granted CHECK (expires_at IS NULL OR expires_at > granted_at);

-- Recreate all 41 Faculty RLS policies referencing course_edit_permissions to enforce:
--   cep.faculty_user_id = fn_fid() AND cep.status = 'ACTIVE' AND cep.revoked_at IS NULL
--   AND (cep.expires_at IS NULL OR cep.expires_at > NOW())

-- 1. public.course_versions
DROP POLICY p_cv_faculty_sel ON public.course_versions;
CREATE POLICY p_cv_faculty_sel ON public.course_versions
    FOR SELECT TO assessment_faculty
    USING (
        status = 'PUBLISHED'
        OR EXISTS (
            SELECT 1 FROM public.course_edit_permissions cep
            WHERE cep.course_id = course_versions.course_id
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_cv_faculty_upd ON public.course_versions;
CREATE POLICY p_cv_faculty_upd ON public.course_versions
    FOR UPDATE TO assessment_faculty
    USING (
        status = 'DRAFT'
        AND EXISTS (
            SELECT 1 FROM public.course_edit_permissions cep
            WHERE cep.course_id = course_versions.course_id
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        status = 'DRAFT'
        AND EXISTS (
            SELECT 1 FROM public.course_edit_permissions cep
            WHERE cep.course_id = course_versions.course_id
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 2. public.courses
DROP POLICY p_courses_faculty_sel ON public.courses;
CREATE POLICY p_courses_faculty_sel ON public.courses
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            WHERE cv.course_id = courses.id AND cv.status = 'PUBLISHED'
        )
        OR EXISTS (
            SELECT 1 FROM public.course_edit_permissions cep
            WHERE cep.course_id = courses.id
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 3. public.chapters
DROP POLICY p_chapters_faculty_sel ON public.chapters;
CREATE POLICY p_chapters_faculty_sel ON public.chapters
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            WHERE cv.id = chapters.course_version_id
              AND (
                  cv.status = 'PUBLISHED'
                  OR EXISTS (
                      SELECT 1 FROM public.course_edit_permissions cep
                      WHERE cep.course_id = cv.course_id
                        AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                        AND cep.status = 'ACTIVE'
                        AND cep.revoked_at IS NULL
                        AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
                  )
              )
        )
    );

DROP POLICY p_chapters_faculty_ins ON public.chapters;
CREATE POLICY p_chapters_faculty_ins ON public.chapters
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cv.id = chapters.course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_chapters_faculty_upd ON public.chapters;
CREATE POLICY p_chapters_faculty_upd ON public.chapters
    FOR UPDATE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cv.id = chapters.course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cv.id = chapters.course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_chapters_faculty_del ON public.chapters;
CREATE POLICY p_chapters_faculty_del ON public.chapters
    FOR DELETE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cv.id = chapters.course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 4. public.lessons
DROP POLICY p_lessons_faculty_sel ON public.lessons;
CREATE POLICY p_lessons_faculty_sel ON public.lessons
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            WHERE c.id = lessons.chapter_id
              AND (
                  cv.status = 'PUBLISHED'
                  OR EXISTS (
                      SELECT 1 FROM public.course_edit_permissions cep
                      WHERE cep.course_id = cv.course_id
                        AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                        AND cep.status = 'ACTIVE'
                        AND cep.revoked_at IS NULL
                        AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
                  )
              )
        )
    );

DROP POLICY p_lessons_faculty_ins ON public.lessons;
CREATE POLICY p_lessons_faculty_ins ON public.lessons
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE c.id = lessons.chapter_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_lessons_faculty_upd ON public.lessons;
CREATE POLICY p_lessons_faculty_upd ON public.lessons
    FOR UPDATE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE c.id = lessons.chapter_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE c.id = lessons.chapter_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_lessons_faculty_del ON public.lessons;
CREATE POLICY p_lessons_faculty_del ON public.lessons
    FOR DELETE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE c.id = lessons.chapter_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 5. public.learning_materials
DROP POLICY p_lm_faculty_sel ON public.learning_materials;
CREATE POLICY p_lm_faculty_sel ON public.learning_materials
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.lessons l
            JOIN public.chapters c ON c.id = l.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            WHERE l.id = learning_materials.lesson_id
              AND (
                  cv.status = 'PUBLISHED'
                  OR EXISTS (
                      SELECT 1 FROM public.course_edit_permissions cep
                      WHERE cep.course_id = cv.course_id
                        AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                        AND cep.status = 'ACTIVE'
                        AND cep.revoked_at IS NULL
                        AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
                  )
              )
        )
    );

DROP POLICY p_lm_faculty_ins ON public.learning_materials;
CREATE POLICY p_lm_faculty_ins ON public.learning_materials
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.lessons l
            JOIN public.chapters c ON c.id = l.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE l.id = learning_materials.lesson_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_lm_faculty_upd ON public.learning_materials;
CREATE POLICY p_lm_faculty_upd ON public.learning_materials
    FOR UPDATE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.lessons l
            JOIN public.chapters c ON c.id = l.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE l.id = learning_materials.lesson_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.lessons l
            JOIN public.chapters c ON c.id = l.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE l.id = learning_materials.lesson_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_lm_faculty_del ON public.learning_materials;
CREATE POLICY p_lm_faculty_del ON public.learning_materials
    FOR DELETE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.lessons l
            JOIN public.chapters c ON c.id = l.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE l.id = learning_materials.lesson_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 6. public.assessments
DROP POLICY p_assessments_faculty_sel ON public.assessments;
CREATE POLICY p_assessments_faculty_sel ON public.assessments
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            WHERE cv.id = assessments.course_version_id
              AND (
                  cv.status = 'PUBLISHED'
                  OR EXISTS (
                      SELECT 1 FROM public.course_edit_permissions cep
                      WHERE cep.course_id = cv.course_id
                        AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                        AND cep.status = 'ACTIVE'
                        AND cep.revoked_at IS NULL
                        AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
                  )
              )
        )
    );

DROP POLICY p_assessments_faculty_ins ON public.assessments;
CREATE POLICY p_assessments_faculty_ins ON public.assessments
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cv.id = assessments.course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_assessments_faculty_upd ON public.assessments;
CREATE POLICY p_assessments_faculty_upd ON public.assessments
    FOR UPDATE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cv.id = assessments.course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cv.id = assessments.course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_assessments_faculty_del ON public.assessments;
CREATE POLICY p_assessments_faculty_del ON public.assessments
    FOR DELETE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cv.id = assessments.course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 7. public.assessment_questions
DROP POLICY p_aq_faculty_sel ON public.assessment_questions;
CREATE POLICY p_aq_faculty_sel ON public.assessment_questions
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.assessments a
            JOIN public.course_versions cv ON cv.id = a.course_version_id
            WHERE a.id = assessment_questions.assessment_id
              AND (
                  cv.status = 'PUBLISHED'
                  OR EXISTS (
                      SELECT 1 FROM public.course_edit_permissions cep
                      WHERE cep.course_id = cv.course_id
                        AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                        AND cep.status = 'ACTIVE'
                        AND cep.revoked_at IS NULL
                        AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
                  )
              )
        )
    );

DROP POLICY p_aq_faculty_ins ON public.assessment_questions;
CREATE POLICY p_aq_faculty_ins ON public.assessment_questions
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.assessments a
            JOIN public.course_versions cv ON cv.id = a.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE a.id = assessment_questions.assessment_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_aq_faculty_upd ON public.assessment_questions;
CREATE POLICY p_aq_faculty_upd ON public.assessment_questions
    FOR UPDATE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.assessments a
            JOIN public.course_versions cv ON cv.id = a.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE a.id = assessment_questions.assessment_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.assessments a
            JOIN public.course_versions cv ON cv.id = a.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE a.id = assessment_questions.assessment_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_aq_faculty_del ON public.assessment_questions;
CREATE POLICY p_aq_faculty_del ON public.assessment_questions
    FOR DELETE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.assessments a
            JOIN public.course_versions cv ON cv.id = a.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE a.id = assessment_questions.assessment_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 8. public.question_options
DROP POLICY p_qo_faculty_sel ON public.question_options;
CREATE POLICY p_qo_faculty_sel ON public.question_options
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.assessment_questions aq
            JOIN public.assessments a ON a.id = aq.assessment_id
            JOIN public.course_versions cv ON cv.id = a.course_version_id
            WHERE aq.id = question_options.question_id
              AND (
                  cv.status = 'PUBLISHED'
                  OR EXISTS (
                      SELECT 1 FROM public.course_edit_permissions cep
                      WHERE cep.course_id = cv.course_id
                        AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                        AND cep.status = 'ACTIVE'
                        AND cep.revoked_at IS NULL
                        AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
                  )
              )
        )
    );

DROP POLICY p_qo_faculty_ins ON public.question_options;
CREATE POLICY p_qo_faculty_ins ON public.question_options
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.assessment_questions aq
            JOIN public.assessments a ON a.id = aq.assessment_id
            JOIN public.course_versions cv ON cv.id = a.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE aq.id = question_options.question_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_qo_faculty_upd ON public.question_options;
CREATE POLICY p_qo_faculty_upd ON public.question_options
    FOR UPDATE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.assessment_questions aq
            JOIN public.assessments a ON a.id = aq.assessment_id
            JOIN public.course_versions cv ON cv.id = a.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE aq.id = question_options.question_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.assessment_questions aq
            JOIN public.assessments a ON a.id = aq.assessment_id
            JOIN public.course_versions cv ON cv.id = a.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE aq.id = question_options.question_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_qo_faculty_del ON public.question_options;
CREATE POLICY p_qo_faculty_del ON public.question_options
    FOR DELETE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.assessment_questions aq
            JOIN public.assessments a ON a.id = aq.assessment_id
            JOIN public.course_versions cv ON cv.id = a.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE aq.id = question_options.question_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 9. public.coding_problems
DROP POLICY p_cp_faculty_sel ON public.coding_problems;
CREATE POLICY p_cp_faculty_sel ON public.coding_problems
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            WHERE c.id = coding_problems.chapter_id
              AND (
                  cv.status = 'PUBLISHED'
                  OR EXISTS (
                      SELECT 1 FROM public.course_edit_permissions cep
                      WHERE cep.course_id = cv.course_id
                        AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                        AND cep.status = 'ACTIVE'
                        AND cep.revoked_at IS NULL
                        AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
                  )
              )
        )
    );

DROP POLICY p_cp_faculty_ins ON public.coding_problems;
CREATE POLICY p_cp_faculty_ins ON public.coding_problems
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE c.id = coding_problems.chapter_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_cp_faculty_upd ON public.coding_problems;
CREATE POLICY p_cp_faculty_upd ON public.coding_problems
    FOR UPDATE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE c.id = coding_problems.chapter_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE c.id = coding_problems.chapter_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_cp_faculty_del ON public.coding_problems;
CREATE POLICY p_cp_faculty_del ON public.coding_problems
    FOR DELETE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.chapters c
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE c.id = coding_problems.chapter_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 10. public.coding_test_cases (preserves offering-assigned READ visibility on published problems)
DROP POLICY p_tc_faculty_sel ON public.coding_test_cases;
CREATE POLICY p_tc_faculty_sel ON public.coding_test_cases
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.coding_problems cp
            JOIN public.chapters c ON c.id = cp.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            WHERE cp.id = coding_test_cases.problem_id
              AND (
                  cv.status = 'PUBLISHED'
                  OR EXISTS (
                      SELECT 1 FROM public.course_edit_permissions cep
                      WHERE cep.course_id = cv.course_id
                        AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                        AND cep.status = 'ACTIVE'
                        AND cep.revoked_at IS NULL
                        AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
                  )
                  OR EXISTS (
                      SELECT 1 FROM public.assessments a
                      JOIN public.course_offering_versions cov ON cov.course_version_id = a.course_version_id
                      JOIN public.course_offering_faculty cof ON cof.offering_id = cov.offering_id
                      WHERE a.coding_problem_id = cp.id
                        AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id()
                        AND cof.status = 'ACTIVE'
                  )
              )
        )
    );

DROP POLICY p_tc_faculty_ins ON public.coding_test_cases;
CREATE POLICY p_tc_faculty_ins ON public.coding_test_cases
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.coding_problems cp
            JOIN public.chapters c ON c.id = cp.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cp.id = coding_test_cases.problem_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_tc_faculty_upd ON public.coding_test_cases;
CREATE POLICY p_tc_faculty_upd ON public.coding_test_cases
    FOR UPDATE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.coding_problems cp
            JOIN public.chapters c ON c.id = cp.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cp.id = coding_test_cases.problem_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.coding_problems cp
            JOIN public.chapters c ON c.id = cp.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cp.id = coding_test_cases.problem_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_tc_faculty_del ON public.coding_test_cases;
CREATE POLICY p_tc_faculty_del ON public.coding_test_cases
    FOR DELETE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.coding_problems cp
            JOIN public.chapters c ON c.id = cp.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cp.id = coding_test_cases.problem_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 11. public.ai_generation_jobs
DROP POLICY p_aigj_faculty_sel ON public.ai_generation_jobs;
CREATE POLICY p_aigj_faculty_sel ON public.ai_generation_jobs
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cv.id = ai_generation_jobs.target_course_version_id
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_aigj_faculty_ins ON public.ai_generation_jobs;
CREATE POLICY p_aigj_faculty_ins ON public.ai_generation_jobs
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        requested_by_user_id = security_internal.fn_current_verified_faculty_id()
        AND EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE cv.id = ai_generation_jobs.target_course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 12. public.ai_generation_proposals
DROP POLICY p_aigp_faculty_sel ON public.ai_generation_proposals;
CREATE POLICY p_aigp_faculty_sel ON public.ai_generation_proposals
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.ai_generation_jobs aj
            JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE aj.id = ai_generation_proposals.job_id
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_aigp_faculty_upd ON public.ai_generation_proposals;
CREATE POLICY p_aigp_faculty_upd ON public.ai_generation_proposals
    FOR UPDATE TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.ai_generation_jobs aj
            JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE aj.id = ai_generation_proposals.job_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.ai_generation_jobs aj
            JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE aj.id = ai_generation_proposals.job_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- 13. public.ai_proposal_review_history
DROP POLICY p_aprh_faculty_sel ON public.ai_proposal_review_history;
CREATE POLICY p_aprh_faculty_sel ON public.ai_proposal_review_history
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.ai_generation_proposals ap
            JOIN public.ai_generation_jobs aj ON aj.id = ap.job_id
            JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE ap.id = ai_proposal_review_history.proposal_id
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY p_aprh_faculty_ins ON public.ai_proposal_review_history;
CREATE POLICY p_aprh_faculty_ins ON public.ai_proposal_review_history
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        reviewer_user_id = security_internal.fn_current_verified_faculty_id()
        AND EXISTS (
            SELECT 1 FROM public.ai_generation_proposals ap
            JOIN public.ai_generation_jobs aj ON aj.id = ap.job_id
            JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id
            WHERE ap.id = ai_proposal_review_history.proposal_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );
