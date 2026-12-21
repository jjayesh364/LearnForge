-- =============================================================================
-- Phase 3 Stage 3.4E — AI-First Course Studio & Worker Validation Schema (V8)
-- Executed strictly as assessment_migrator via Flyway AFTER V7 (505064539).
-- Preserves V1-V7 migrations, existing data, RLS isolation, and security boundaries.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. AI GENERATION JOBS & MULTI-FILE SOURCE EXTRACTION TRACKING
-- -----------------------------------------------------------------------------

ALTER TABLE public.ai_generation_jobs
    DROP CONSTRAINT IF EXISTS chk_aigj_source_type;

ALTER TABLE public.ai_generation_jobs
    ADD CONSTRAINT chk_aigj_source_type CHECK (
        source_type IN (
            'SYLLABUS_TEXT',
            'PDF_UPLOAD',
            'PPTX_UPLOAD',
            'PPT_UPLOAD',
            'DOCX_UPLOAD',
            'TXT_UPLOAD',
            'MULTI_SOURCE_COURSE'
        )
    );

ALTER TABLE public.ai_generation_jobs
    DROP CONSTRAINT IF EXISTS chk_aigj_status;

ALTER TABLE public.ai_generation_jobs
    ADD CONSTRAINT chk_aigj_status CHECK (
        status IN (
            'PENDING',
            'RUNNING',
            'GENERATED_PENDING_REVIEW',
            'PARTIALLY_REVIEWED',
            'COMPLETED',
            'FAILED',
            'CANCELLED'
        )
    );

ALTER TABLE public.ai_generation_jobs
    ADD COLUMN job_scope VARCHAR(30) NOT NULL DEFAULT 'PROPOSAL_BATCH',
    ADD COLUMN target_chapter_id UUID,
    ADD COLUMN course_language VARCHAR(50) NOT NULL DEFAULT 'English',
    ADD COLUMN difficulty_level VARCHAR(60) NOT NULL DEFAULT 'University undergraduate',
    ADD COLUMN programming_language VARCHAR(30) NOT NULL DEFAULT 'Java 21',
    ADD COLUMN use_uploaded_documents BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN use_online_materials BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN current_stage VARCHAR(60),
    ADD COLUMN stage_message VARCHAR(500),
    ADD COLUMN chapters_planned INT NOT NULL DEFAULT 0,
    ADD COLUMN chapters_completed INT NOT NULL DEFAULT 0,
    ADD COLUMN error_category VARCHAR(60),
    ADD COLUMN error_message VARCHAR(1000),
    ADD COLUMN completed_at TIMESTAMP WITH TIME ZONE,
    ADD CONSTRAINT fk_aigj_target_chapter
        FOREIGN KEY (target_chapter_id) REFERENCES public.chapters (id) ON DELETE SET NULL,
    ADD CONSTRAINT chk_aigj_scope
        CHECK (job_scope IN ('PROPOSAL_BATCH', 'FULL_COURSE_DRAFT', 'CHAPTER_REGENERATION')),
    ADD CONSTRAINT chk_aigj_chapters_planned CHECK (chapters_planned >= 0),
    ADD CONSTRAINT chk_aigj_chapters_completed CHECK (chapters_completed >= 0);

CREATE INDEX IF NOT EXISTS idx_aigj_version_created
    ON public.ai_generation_jobs (target_course_version_id, created_at DESC);

CREATE TABLE public.ai_generation_job_sources (
    id UUID PRIMARY KEY,
    job_id UUID NOT NULL,
    source_order INT NOT NULL,
    source_role VARCHAR(30) NOT NULL,
    source_type VARCHAR(20) NOT NULL,
    sanitized_filename VARCHAR(120),
    source_title VARCHAR(255),
    file_sha256 VARCHAR(64) NOT NULL,
    unit_count INT NOT NULL DEFAULT 1,
    extracted_char_count INT NOT NULL DEFAULT 0,
    extracted_text TEXT NOT NULL,
    unit_boundaries_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    warnings_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_aigjs_job FOREIGN KEY (job_id) REFERENCES public.ai_generation_jobs (id) ON DELETE CASCADE,
    CONSTRAINT uq_aigjs_job_order UNIQUE (job_id, source_order),
    CONSTRAINT chk_aigjs_order_positive CHECK (source_order >= 1),
    CONSTRAINT chk_aigjs_role CHECK (source_role IN ('SYLLABUS', 'STUDY_MATERIAL')),
    CONSTRAINT chk_aigjs_type CHECK (source_type IN ('SYLLABUS_TEXT', 'PDF_UPLOAD', 'PPTX_UPLOAD', 'PPT_UPLOAD', 'DOCX_UPLOAD', 'TXT_UPLOAD')),
    CONSTRAINT chk_aigjs_filename_nonblank CHECK (sanitized_filename IS NULL OR CHAR_LENGTH(BTRIM(sanitized_filename)) > 0),
    CONSTRAINT chk_aigjs_units_nonneg CHECK (unit_count >= 0),
    CONSTRAINT chk_aigjs_chars_nonneg CHECK (extracted_char_count >= 0)
);

CREATE INDEX idx_aigjs_job_role
    ON public.ai_generation_job_sources (job_id, source_role, source_order);

REVOKE ALL ON public.ai_generation_job_sources
    FROM PUBLIC, assessment_student, assessment_faculty, assessment_worker, assessment_proc_owner;
GRANT SELECT, INSERT, DELETE ON public.ai_generation_job_sources TO assessment_app;
GRANT SELECT ON public.ai_generation_job_sources TO assessment_faculty;

ALTER TABLE public.ai_generation_job_sources ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ai_generation_job_sources FORCE ROW LEVEL SECURITY;

CREATE POLICY p_ai_generation_job_sources_app_sel ON public.ai_generation_job_sources
    FOR SELECT TO assessment_app USING (TRUE);
CREATE POLICY p_ai_generation_job_sources_app_ins ON public.ai_generation_job_sources
    FOR INSERT TO assessment_app WITH CHECK (TRUE);
CREATE POLICY p_ai_generation_job_sources_app_del ON public.ai_generation_job_sources
    FOR DELETE TO assessment_app USING (TRUE);

CREATE POLICY p_aigjs_faculty_sel ON public.ai_generation_job_sources
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (
            SELECT 1
            FROM public.ai_generation_jobs aj
            JOIN public.course_versions cv ON cv.id = aj.target_course_version_id
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE aj.id = ai_generation_job_sources.job_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- -----------------------------------------------------------------------------
-- 2. CURRICULUM REVIEW STATE & STRUCTURED METADATA (PRESERVES LEGACY DEFAULTS)
-- -----------------------------------------------------------------------------

ALTER TABLE public.chapters
    ADD COLUMN learning_objectives JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN topics_covered JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN estimated_learning_minutes INT,
    ADD COLUMN review_status VARCHAR(30) NOT NULL DEFAULT 'APPROVED',
    ADD COLUMN review_notes VARCHAR(1000),
    ADD COLUMN reviewed_by_user_id UUID,
    ADD COLUMN reviewed_at TIMESTAMP WITH TIME ZONE,
    ADD CONSTRAINT fk_chapters_reviewed_by FOREIGN KEY (reviewed_by_user_id) REFERENCES public.users (id),
    ADD CONSTRAINT chk_chapters_est_minutes
        CHECK (estimated_learning_minutes IS NULL OR estimated_learning_minutes BETWEEN 1 AND 10000),
    ADD CONSTRAINT chk_chapters_review_status
        CHECK (review_status IN ('PENDING_REVIEW', 'REVIEWED', 'CHANGES_REQUIRED', 'APPROVED'));

REVOKE UPDATE ON public.chapters FROM assessment_faculty;
GRANT UPDATE (title, summary, chapter_order, learning_objectives, topics_covered, estimated_learning_minutes, updated_at)
    ON public.chapters TO assessment_faculty;

ALTER TABLE public.lessons
    ADD COLUMN learning_objectives JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN review_status VARCHAR(30) NOT NULL DEFAULT 'APPROVED',
    ADD COLUMN review_notes VARCHAR(1000),
    ADD COLUMN reviewed_by_user_id UUID,
    ADD COLUMN reviewed_at TIMESTAMP WITH TIME ZONE,
    ADD CONSTRAINT fk_lessons_reviewed_by FOREIGN KEY (reviewed_by_user_id) REFERENCES public.users (id),
    ADD CONSTRAINT chk_lessons_review_status
        CHECK (review_status IN ('PENDING_REVIEW', 'APPROVED', 'CHANGES_REQUIRED'));

REVOKE UPDATE ON public.lessons FROM assessment_faculty;
GRANT UPDATE (title, content_markdown, lesson_order, learning_objectives, updated_at)
    ON public.lessons TO assessment_faculty;

ALTER TABLE public.learning_materials
    ADD COLUMN source_filename VARCHAR(255),
    ADD COLUMN source_reference VARCHAR(255),
    ADD COLUMN verification_status VARCHAR(30) NOT NULL DEFAULT 'UNVERIFIED',
    ADD CONSTRAINT chk_lm_verification_status
        CHECK (verification_status IN ('UNVERIFIED', 'VERIFIED', 'NEEDS_REVIEW'));

ALTER TABLE public.assessments
    ADD COLUMN review_status VARCHAR(30) NOT NULL DEFAULT 'APPROVED',
    ADD COLUMN review_notes VARCHAR(1000),
    ADD COLUMN reviewed_by_user_id UUID,
    ADD COLUMN reviewed_at TIMESTAMP WITH TIME ZONE,
    ADD CONSTRAINT fk_assessments_reviewed_by FOREIGN KEY (reviewed_by_user_id) REFERENCES public.users (id),
    ADD CONSTRAINT chk_assessments_review_status
        CHECK (review_status IN ('PENDING_REVIEW', 'APPROVED', 'CHANGES_REQUIRED'));

REVOKE UPDATE ON public.assessments FROM assessment_faculty;
GRANT UPDATE (title, instructions_markdown, passing_score_percent, is_required, is_active, updated_at)
    ON public.assessments TO assessment_faculty;

-- -----------------------------------------------------------------------------
-- 3. CODING PROBLEMS, ADMIN-ONLY REFERENCE SOLUTIONS & WORKER VALIDATION
-- -----------------------------------------------------------------------------

ALTER TABLE public.coding_problems
    ADD COLUMN input_format TEXT,
    ADD COLUMN output_format TEXT,
    ADD COLUMN constraints_text TEXT,
    ADD COLUMN difficulty VARCHAR(20) NOT NULL DEFAULT 'MEDIUM',
    ADD COLUMN validation_status VARCHAR(20) NOT NULL DEFAULT 'NOT_REQUIRED',
    ADD COLUMN validation_stage VARCHAR(30),
    ADD COLUMN starter_validation_submission_id UUID,
    ADD COLUMN last_validation_submission_id UUID,
    ADD COLUMN last_validation_summary VARCHAR(1000),
    ADD COLUMN last_validated_at TIMESTAMP WITH TIME ZONE,
    ADD CONSTRAINT chk_cp_difficulty CHECK (difficulty IN ('EASY', 'MEDIUM', 'HARD')),
    ADD CONSTRAINT chk_cp_validation_status
        CHECK (validation_status IN ('NOT_REQUIRED', 'UNVALIDATED', 'QUEUED', 'VALID', 'INVALID'));

REVOKE UPDATE ON public.coding_problems FROM assessment_faculty;
GRANT UPDATE (
    title, prompt_markdown, starter_code, passing_score_percent,
    time_limit_ms, memory_limit_mb, input_format, output_format,
    constraints_text, difficulty, updated_at
) ON public.coding_problems TO assessment_faculty;

CREATE TABLE public.coding_problem_solutions (
    problem_id UUID PRIMARY KEY,
    reference_solution_code TEXT NOT NULL,
    updated_by_user_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_cps_problem FOREIGN KEY (problem_id) REFERENCES public.coding_problems (id) ON DELETE CASCADE,
    CONSTRAINT fk_cps_updated_by FOREIGN KEY (updated_by_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_cps_code_size CHECK (OCTET_LENGTH(reference_solution_code) > 0 AND OCTET_LENGTH(reference_solution_code) <= 65536)
);

REVOKE ALL ON public.coding_problem_solutions
    FROM PUBLIC, assessment_student, assessment_faculty, assessment_worker, assessment_proc_owner;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.coding_problem_solutions TO assessment_app;

ALTER TABLE public.coding_problem_solutions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.coding_problem_solutions FORCE ROW LEVEL SECURITY;

CREATE POLICY p_coding_problem_solutions_app_sel ON public.coding_problem_solutions
    FOR SELECT TO assessment_app USING (TRUE);
CREATE POLICY p_coding_problem_solutions_app_ins ON public.coding_problem_solutions
    FOR INSERT TO assessment_app WITH CHECK (TRUE);
CREATE POLICY p_coding_problem_solutions_app_upd ON public.coding_problem_solutions
    FOR UPDATE TO assessment_app USING (TRUE) WITH CHECK (TRUE);
CREATE POLICY p_coding_problem_solutions_app_del ON public.coding_problem_solutions
    FOR DELETE TO assessment_app USING (TRUE);

CREATE OR REPLACE FUNCTION public.fn_trg_protect_published_coding_solution()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
DECLARE
    v_version_status TEXT;
BEGIN
    SELECT cv.status INTO v_version_status
    FROM public.coding_problems cp
    JOIN public.chapters c ON c.id = cp.chapter_id
    JOIN public.course_versions cv ON cv.id = c.course_version_id
    WHERE cp.id = CASE WHEN TG_OP = 'DELETE' THEN OLD.problem_id ELSE NEW.problem_id END;

    IF v_version_status IN ('PUBLISHED', 'ARCHIVED') THEN
        RAISE EXCEPTION 'Cannot mutate coding reference solution on % course_version', v_version_status
            USING ERRCODE = '42501';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$;

CREATE TRIGGER trg_protect_published_coding_solution
    BEFORE INSERT OR UPDATE OR DELETE ON public.coding_problem_solutions
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_published_coding_solution();

-- Protect hidden test cases from Faculty (is_public = TRUE only for assessment_faculty)
DROP POLICY IF EXISTS p_tc_faculty_sel ON public.coding_test_cases;
CREATE POLICY p_tc_faculty_sel ON public.coding_test_cases
    FOR SELECT TO assessment_faculty
    USING (
        is_public = TRUE
        AND EXISTS (
            SELECT 1
            FROM public.coding_problems cp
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

DROP POLICY IF EXISTS p_tc_faculty_ins ON public.coding_test_cases;
CREATE POLICY p_tc_faculty_ins ON public.coding_test_cases
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        is_public = TRUE
        AND EXISTS (
            SELECT 1
            FROM public.coding_problems cp
            JOIN public.chapters c ON c.id = cp.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE cp.id = coding_test_cases.problem_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY IF EXISTS p_tc_faculty_upd ON public.coding_test_cases;
CREATE POLICY p_tc_faculty_upd ON public.coding_test_cases
    FOR UPDATE TO assessment_faculty
    USING (
        is_public = TRUE
        AND EXISTS (
            SELECT 1
            FROM public.coding_problems cp
            JOIN public.chapters c ON c.id = cp.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE cp.id = coding_test_cases.problem_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    )
    WITH CHECK (
        is_public = TRUE
        AND EXISTS (
            SELECT 1
            FROM public.coding_problems cp
            JOIN public.chapters c ON c.id = cp.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE cp.id = coding_test_cases.problem_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

DROP POLICY IF EXISTS p_tc_faculty_del ON public.coding_test_cases;
CREATE POLICY p_tc_faculty_del ON public.coding_test_cases
    FOR DELETE TO assessment_faculty
    USING (
        is_public = TRUE
        AND EXISTS (
            SELECT 1
            FROM public.coding_problems cp
            JOIN public.chapters c ON c.id = cp.chapter_id
            JOIN public.course_versions cv ON cv.id = c.course_version_id
            JOIN public.course_edit_permissions cep
              ON cep.course_id = cv.course_id
             AND (cep.course_version_id IS NULL OR cep.course_version_id = cv.id)
            WHERE cp.id = coding_test_cases.problem_id
              AND cv.status = 'DRAFT'
              AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cep.status = 'ACTIVE'
              AND cep.revoked_at IS NULL
              AND (cep.expires_at IS NULL OR cep.expires_at > NOW())
        )
    );

-- Admin isolated worker validation submissions
ALTER TABLE public.coding_submissions
    ADD COLUMN submission_kind VARCHAR(20) NOT NULL DEFAULT 'STUDENT',
    ADD CONSTRAINT chk_cs_submission_kind CHECK (submission_kind IN ('STUDENT', 'ADMIN_VALIDATION'));

GRANT INSERT ON public.coding_submissions, public.execution_jobs TO assessment_app;

CREATE POLICY p_coding_submissions_app_ins ON public.coding_submissions
    FOR INSERT TO assessment_app
    WITH CHECK (submission_kind = 'ADMIN_VALIDATION' AND offering_id IS NULL);

CREATE POLICY p_execution_jobs_app_ins ON public.execution_jobs
    FOR INSERT TO assessment_app
    WITH CHECK (
        EXISTS (
            SELECT 1
            FROM public.coding_submissions cs
            WHERE cs.id = execution_jobs.submission_id
              AND cs.submission_kind = 'ADMIN_VALIDATION'
        )
    );

DROP POLICY IF EXISTS p_cs_student_sel ON public.coding_submissions;
CREATE POLICY p_cs_student_sel ON public.coding_submissions
    FOR SELECT TO assessment_student
    USING (
        submission_kind = 'STUDENT'
        AND student_user_id = security_internal.fn_current_verified_student_id()
    );

DROP POLICY IF EXISTS p_cs_faculty_sel ON public.coding_submissions;
CREATE POLICY p_cs_faculty_sel ON public.coding_submissions
    FOR SELECT TO assessment_faculty
    USING (
        submission_kind = 'STUDENT'
        AND EXISTS (
            SELECT 1
            FROM public.course_offering_faculty cof
            WHERE cof.offering_id = coding_submissions.offering_id
              AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id()
              AND cof.status = 'ACTIVE'
        )
    );

-- -----------------------------------------------------------------------------
-- 4. PUBLICATION GOVERNANCE GUARD (REVIEW APPROVAL + CODING WORKER VALIDATION)
-- -----------------------------------------------------------------------------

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
    v_unapproved_lessons INT;
    v_unapproved_assessments INT;
    v_invalid_coding INT;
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

        FOR v_chap IN SELECT c.id, c.chapter_order, c.review_status FROM public.chapters c WHERE c.course_version_id = NEW.id ORDER BY c.chapter_order LOOP
            IF v_chap.review_status <> 'APPROVED' THEN
                RAISE EXCEPTION 'Chapter % in version % must be APPROVED before publishing (current: %)',
                    v_chap.chapter_order, NEW.id, v_chap.review_status USING ERRCODE = 'P0001';
            END IF;

            SELECT COUNT(*) INTO v_unapproved_lessons
            FROM public.lessons l
            WHERE l.chapter_id = v_chap.id AND l.review_status <> 'APPROVED';
            IF v_unapproved_lessons > 0 THEN
                RAISE EXCEPTION 'Chapter % in version % has % lesson(s) pending approval',
                    v_chap.chapter_order, NEW.id, v_unapproved_lessons USING ERRCODE = 'P0001';
            END IF;

            SELECT COUNT(*) INTO v_unapproved_assessments
            FROM public.assessments a
            WHERE a.chapter_id = v_chap.id AND a.course_version_id = NEW.id AND a.is_required = TRUE AND a.is_active = TRUE
              AND a.review_status <> 'APPROVED';
            IF v_unapproved_assessments > 0 THEN
                RAISE EXCEPTION 'Chapter % in version % has required assessment(s) pending approval',
                    v_chap.chapter_order, NEW.id USING ERRCODE = 'P0001';
            END IF;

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

            SELECT COUNT(*) INTO v_invalid_coding
            FROM public.assessments a
            JOIN public.coding_problems cp ON cp.id = a.coding_problem_id
            WHERE a.chapter_id = v_chap.id AND a.assessment_type = 'CODING' AND a.is_required = TRUE AND a.is_active = TRUE
              AND cp.validation_status IN ('UNVALIDATED', 'QUEUED', 'INVALID');
            IF v_invalid_coding > 0 THEN
                RAISE EXCEPTION 'Coding assessment in chapter % has not passed isolated Java 21 worker validation', v_chap.chapter_order
                    USING ERRCODE = 'P0001';
            END IF;
        END LOOP;
    END IF;

    RETURN NEW;
END;
$$;
