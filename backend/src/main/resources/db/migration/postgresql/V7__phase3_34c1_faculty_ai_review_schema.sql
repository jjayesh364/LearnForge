-- =============================================================================
-- Phase 3 Stage 3.4C-1 — Faculty AI Review Schema & Security Migration
-- Executed strictly as assessment_migrator via Flyway AFTER V6.
-- Preserves V1-V6 migrations and all existing records cleanly.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. COURSE_EDIT_PERMISSIONS: OPTIONAL VERSION-SPECIFIC SCOPE
-- -----------------------------------------------------------------------------

ALTER TABLE public.course_edit_permissions
    ADD COLUMN course_version_id UUID,
    ADD CONSTRAINT fk_cep_course_version_same_course
        FOREIGN KEY (course_version_id, course_id)
        REFERENCES public.course_versions (id, course_id)
        ON DELETE CASCADE;

DROP INDEX IF EXISTS public.uq_course_edit_perm_active;
CREATE UNIQUE INDEX uq_course_edit_perm_active
    ON public.course_edit_permissions (course_id, faculty_user_id, course_version_id)
    NULLS NOT DISTINCT
    WHERE status = 'ACTIVE';

CREATE INDEX IF NOT EXISTS idx_course_edit_perm_version
    ON public.course_edit_permissions (course_version_id, faculty_user_id, status);

-- -----------------------------------------------------------------------------
-- 2. AI_GENERATION_JOBS: SANITIZED FILENAME, NARROW FACULTY UPDATE, NO DIRECT GENERATION
-- -----------------------------------------------------------------------------

ALTER TABLE public.ai_generation_jobs
    ADD COLUMN sanitized_filename VARCHAR(120),
    ADD CONSTRAINT chk_aigj_sanitized_filename_nonblank
        CHECK (sanitized_filename IS NULL OR CHAR_LENGTH(BTRIM(sanitized_filename)) > 0);

REVOKE INSERT ON public.ai_generation_jobs FROM assessment_faculty;
DROP POLICY IF EXISTS p_aigj_faculty_ins ON public.ai_generation_jobs;

GRANT UPDATE (status, updated_at) ON public.ai_generation_jobs TO assessment_faculty;

-- -----------------------------------------------------------------------------
-- 3. AI_GENERATION_PROPOSALS: OPTION-A FACULTY STATUSES & COLUMN-SCOPED ACL
-- -----------------------------------------------------------------------------

ALTER TABLE public.ai_generation_proposals
    DROP CONSTRAINT IF EXISTS chk_aigp_review_status;

ALTER TABLE public.ai_generation_proposals
    ADD CONSTRAINT chk_aigp_review_status CHECK (
        review_status IN (
            'PENDING',
            'FACULTY_ACCEPTED',
            'FACULTY_EDITED',
            'FACULTY_REJECTED',
            'ACCEPTED',
            'EDITED_ACCEPTED',
            'REJECTED'
        )
    );

REVOKE UPDATE ON public.ai_generation_proposals FROM assessment_faculty;
GRANT UPDATE (edited_payload, review_status, updated_at)
    ON public.ai_generation_proposals TO assessment_faculty;

-- -----------------------------------------------------------------------------
-- 4. AI_PROPOSAL_REVIEW_HISTORY: FACULTY STATUSES & ROLE ATTRIBUTION (APPEND-ONLY)
-- -----------------------------------------------------------------------------

ALTER TABLE public.ai_proposal_review_history
    ADD COLUMN reviewer_role VARCHAR(20) NOT NULL DEFAULT 'ADMIN',
    ADD CONSTRAINT chk_aprh_reviewer_role CHECK (reviewer_role IN ('ADMIN', 'FACULTY'));

ALTER TABLE public.ai_proposal_review_history
    DROP CONSTRAINT IF EXISTS chk_aprh_new_status;

ALTER TABLE public.ai_proposal_review_history
    ADD CONSTRAINT chk_aprh_new_status CHECK (
        new_status IN (
            'PENDING',
            'FACULTY_ACCEPTED',
            'FACULTY_EDITED',
            'FACULTY_REJECTED',
            'ACCEPTED',
            'EDITED_ACCEPTED',
            'REJECTED'
        )
    );

ALTER TABLE public.ai_proposal_review_history
    ADD CONSTRAINT chk_aprh_previous_status CHECK (
        previous_status IN (
            'PENDING',
            'FACULTY_ACCEPTED',
            'FACULTY_EDITED',
            'FACULTY_REJECTED',
            'ACCEPTED',
            'EDITED_ACCEPTED',
            'REJECTED'
        )
    );

-- -----------------------------------------------------------------------------
-- 5. HARDEN COURSE_VERSIONS AGAINST FACULTY REVIEW_STATUS / PUBLISH / ARCHIVE
-- -----------------------------------------------------------------------------

REVOKE UPDATE ON public.course_versions FROM assessment_faculty;
GRANT UPDATE (title, description, updated_at)
    ON public.course_versions TO assessment_faculty;

CREATE OR REPLACE FUNCTION public.fn_trg_protect_course_version_lifecycle()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
DECLARE
    v_chap RECORD;
    v_quiz_count INT;
    v_coding_count INT;
    v_missing_q INT;
    v_missing_tc INT;
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.status IN ('PUBLISHED', 'ARCHIVED') THEN
            RAISE EXCEPTION 'Cannot delete PUBLISHED or ARCHIVED course_version %', OLD.id USING ERRCODE = '42501';
        END IF;
        RETURN OLD;
    END IF;

    IF SESSION_USER = 'assessment_faculty' THEN
        IF NEW.review_status IS DISTINCT FROM OLD.review_status
           OR NEW.status IS DISTINCT FROM OLD.status
           OR NEW.published_by_admin_user_id IS DISTINCT FROM OLD.published_by_admin_user_id
           OR NEW.published_at IS DISTINCT FROM OLD.published_at
           OR NEW.archived_by_admin_user_id IS DISTINCT FROM OLD.archived_by_admin_user_id
           OR NEW.archived_at IS DISTINCT FROM OLD.archived_at THEN
            RAISE EXCEPTION 'Faculty cannot modify review_status, publication, or archive fields on course_versions'
                USING ERRCODE = '42501';
        END IF;
    END IF;

    IF OLD.status = 'ARCHIVED' THEN
        RAISE EXCEPTION 'Archived course_version % is strictly immutable', OLD.id USING ERRCODE = '42501';
    END IF;

    IF OLD.status = 'PUBLISHED' THEN
        IF NEW.status <> 'ARCHIVED'
           OR NEW.id IS DISTINCT FROM OLD.id
           OR NEW.course_id IS DISTINCT FROM OLD.course_id
           OR NEW.version_number IS DISTINCT FROM OLD.version_number
           OR NEW.title IS DISTINCT FROM OLD.title
           OR NEW.description IS DISTINCT FROM OLD.description
           OR NEW.creation_source IS DISTINCT FROM OLD.creation_source
           OR NEW.review_status IS DISTINCT FROM OLD.review_status
           OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
           OR NEW.published_by_admin_user_id IS DISTINCT FROM OLD.published_by_admin_user_id
           OR NEW.published_at IS DISTINCT FROM OLD.published_at
           OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
            RAISE EXCEPTION 'PUBLISHED course_version % fields are immutable (only PUBLISHED -> ARCHIVED archive transition permitted)', OLD.id
                USING ERRCODE = '42501';
        END IF;
    END IF;

    IF OLD.status = 'DRAFT' AND NEW.status IN ('PUBLISHED', 'ARCHIVED') THEN
        IF SESSION_USER = 'assessment_faculty' THEN
            RAISE EXCEPTION 'Faculty cannot publish or archive course_versions' USING ERRCODE = '42501';
        END IF;
        IF NEW.status = 'ARCHIVED' THEN
            RAISE EXCEPTION 'Cannot archive DRAFT course_version directly without publishing' USING ERRCODE = '42501';
        END IF;
        IF NEW.review_status = 'PENDING_REVIEW' OR NEW.review_status = 'REJECTED' THEN
            RAISE EXCEPTION 'Course version % must be APPROVED before publishing', NEW.id USING ERRCODE = 'P0001';
        END IF;

        IF NOT EXISTS (SELECT 1 FROM public.chapters c WHERE c.course_version_id = NEW.id) THEN
            RAISE EXCEPTION 'Cannot publish course_version % with zero chapters', NEW.id USING ERRCODE = 'P0001';
        END IF;

        FOR v_chap IN SELECT c.id, c.chapter_order FROM public.chapters c WHERE c.course_version_id = NEW.id ORDER BY c.chapter_order LOOP
            SELECT COUNT(*) INTO v_quiz_count
            FROM public.assessments a
            WHERE a.chapter_id = v_chap.id AND a.course_version_id = NEW.id AND a.assessment_type = 'QUIZ' AND a.is_required = TRUE AND a.is_active = TRUE;

            SELECT COUNT(*) INTO v_coding_count
            FROM public.assessments a
            WHERE a.chapter_id = v_chap.id AND a.course_version_id = NEW.id AND a.assessment_type = 'CODING' AND a.is_required = TRUE AND a.is_active = TRUE;

            IF v_quiz_count = 0 OR v_coding_count = 0 THEN
                RAISE EXCEPTION 'Chapter % in version % requires both active required QUIZ and CODING assessments before publish', v_chap.chapter_order, NEW.id
                    USING ERRCODE = 'P0001';
            END IF;

            SELECT COUNT(*) INTO v_missing_q
            FROM public.assessments a
            WHERE a.chapter_id = v_chap.id AND a.assessment_type = 'QUIZ' AND a.is_required = TRUE AND a.is_active = TRUE
              AND NOT EXISTS (
                  SELECT 1 FROM public.assessment_questions aq
                  WHERE aq.assessment_id = a.id AND aq.is_active = TRUE
                    AND EXISTS (SELECT 1 FROM public.question_options qo WHERE qo.question_id = aq.id AND qo.is_active = TRUE AND qo.is_correct = TRUE)
              );
            IF v_missing_q > 0 THEN
                RAISE EXCEPTION 'Quiz assessment in chapter % lacks an active question with a correct option', v_chap.chapter_order
                    USING ERRCODE = 'P0001';
            END IF;

            SELECT COUNT(*) INTO v_missing_tc
            FROM public.assessments a
            WHERE a.chapter_id = v_chap.id AND a.assessment_type = 'CODING' AND a.is_required = TRUE AND a.is_active = TRUE
              AND NOT EXISTS (SELECT 1 FROM public.coding_test_cases tc WHERE tc.problem_id = a.coding_problem_id);
            IF v_missing_tc > 0 THEN
                RAISE EXCEPTION 'Coding assessment in chapter % lacks test cases', v_chap.chapter_order
                    USING ERRCODE = 'P0001';
            END IF;
        END LOOP;
    END IF;

    RETURN NEW;
END;
$$;

-- -----------------------------------------------------------------------------
-- 6. VERSION-SCOPED FACULTY RLS POLICIES (TABLES 1-10 FROM V4)
-- -----------------------------------------------------------------------------

-- 1. public.course_versions
DROP POLICY p_cv_faculty_sel ON public.course_versions;
CREATE POLICY p_cv_faculty_sel ON public.course_versions
    FOR SELECT TO assessment_faculty
    USING (
        status = 'PUBLISHED'
        OR EXISTS (
            SELECT 1 FROM public.course_edit_permissions cep
            WHERE cep.course_id = course_versions.course_id
              AND (cep.course_version_id IS NULL OR cep.course_version_id = course_versions.id)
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
              AND (cep.course_version_id IS NULL OR cep.course_version_id = course_versions.id)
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
              AND (cep.course_version_id IS NULL OR cep.course_version_id = course_versions.id)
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
              AND (cep.course_version_id IS NULL OR EXISTS (SELECT 1 FROM public.course_versions cv2 WHERE cv2.id = cep.course_version_id AND cv2.course_id = courses.id))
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
                        AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
                        AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
                        AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
                        AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
                        AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
                        AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
                        AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
                        AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE cp.id = coding_test_cases.problem_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );


-- -----------------------------------------------------------------------------
-- 7. AI TABLE FACULTY RLS POLICIES (OPTION A + VERSION-SCOPED PERMISSIONS)
-- -----------------------------------------------------------------------------

-- 11. public.ai_generation_jobs
DROP POLICY p_aigj_faculty_sel ON public.ai_generation_jobs;
CREATE POLICY p_aigj_faculty_sel ON public.ai_generation_jobs
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE cv.id = ai_generation_jobs.target_course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

CREATE POLICY p_aigj_faculty_upd ON public.ai_generation_jobs
    FOR UPDATE TO assessment_faculty
    USING (
        status IN ('GENERATED_PENDING_REVIEW', 'PARTIALLY_REVIEWED', 'COMPLETED')
        AND EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE cv.id = ai_generation_jobs.target_course_version_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        status IN ('PARTIALLY_REVIEWED', 'COMPLETED')
        AND EXISTS (
            SELECT 1 FROM public.course_versions cv
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE aj.id = ai_generation_proposals.job_id
              AND cv.status = 'DRAFT'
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
        review_status IN ('PENDING', 'FACULTY_ACCEPTED', 'FACULTY_EDITED', 'FACULTY_REJECTED')
        AND applied_entity_id IS NULL
        AND EXISTS (
            SELECT 1 FROM public.ai_generation_jobs aj
            JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE aj.id = ai_generation_proposals.job_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        review_status IN ('FACULTY_ACCEPTED', 'FACULTY_EDITED', 'FACULTY_REJECTED')
        AND applied_entity_id IS NULL
        AND EXISTS (
            SELECT 1 FROM public.ai_generation_jobs aj
            JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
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
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE ap.id = ai_proposal_review_history.proposal_id
              AND cv.status = 'DRAFT'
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
        AND reviewer_role = 'FACULTY'
        AND new_status IN ('FACULTY_ACCEPTED', 'FACULTY_EDITED', 'FACULTY_REJECTED')
        AND EXISTS (
            SELECT 1 FROM public.ai_generation_proposals ap
            JOIN public.ai_generation_jobs aj ON aj.id = ap.job_id
            JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE ap.id = ai_proposal_review_history.proposal_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );
