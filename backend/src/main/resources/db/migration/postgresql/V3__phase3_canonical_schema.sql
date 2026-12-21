-- =============================================================================
-- Phase 3 Stage 3.3A-2 — Canonical Course, Offering, Assessment, Enrollment,
-- Concurrency & Role-Safe Security Schema (PostgreSQL 16)
-- Executed strictly as assessment_migrator via Flyway AFTER Stage B.
-- Preserves V1 (2061598006) and V2 (434902988) untouched.
-- Post-migration DBA step transfers 15 security_internal routines to
-- assessment_proc_owner.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. PRECONDITIONS (Validate pre-created roles, security_internal, pgcrypto)
-- -----------------------------------------------------------------------------
DO $$
DECLARE
    v_role TEXT;
    v_schema_owner TEXT;
    v_ext_schema TEXT;
BEGIN
    FOREACH v_role IN ARRAY ARRAY[
        'assessment_migrator',
        'assessment_proc_owner',
        'assessment_app',
        'assessment_worker',
        'assessment_student',
        'assessment_faculty'
    ] LOOP
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = v_role) THEN
            RAISE EXCEPTION 'Precondition failed: required role % does not exist', v_role;
        END IF;
    END LOOP;

    SELECT pg_get_userbyid(n.nspowner)
    INTO v_schema_owner
    FROM pg_namespace n
    WHERE n.nspname = 'security_internal';

    IF v_schema_owner IS NULL OR v_schema_owner <> 'assessment_migrator' THEN
        RAISE EXCEPTION 'Precondition failed: schema security_internal must already exist and be owned by assessment_migrator (found: %)', COALESCE(v_schema_owner, '<missing>');
    END IF;

    SELECT n.nspname
    INTO v_ext_schema
    FROM pg_extension e
    JOIN pg_namespace n ON n.oid = e.extnamespace
    WHERE e.extname = 'pgcrypto';

    IF v_ext_schema IS NULL OR v_ext_schema <> 'security_internal' THEN
        RAISE EXCEPTION 'Precondition failed: pgcrypto must be installed in security_internal (found: %)', COALESCE(v_ext_schema, '<missing>');
    END IF;

    IF NOT has_function_privilege('assessment_proc_owner', 'security_internal.hmac(bytea,bytea,text)'::regprocedure, 'EXECUTE') THEN
        RAISE EXCEPTION 'Precondition failed: assessment_proc_owner must hold EXECUTE on security_internal.hmac(bytea,bytea,text)';
    END IF;
END
$$;

-- Tighten default privileges for future objects created by assessment_migrator
ALTER DEFAULT PRIVILEGES FOR ROLE assessment_migrator IN SCHEMA public
    REVOKE ALL ON TABLES FROM PUBLIC, assessment_worker, assessment_student, assessment_faculty;
ALTER DEFAULT PRIVILEGES FOR ROLE assessment_migrator IN SCHEMA public
    REVOKE ALL ON SEQUENCES FROM PUBLIC, assessment_worker, assessment_student, assessment_faculty;
ALTER DEFAULT PRIVILEGES FOR ROLE assessment_migrator IN SCHEMA security_internal
    REVOKE ALL ON TABLES FROM PUBLIC, assessment_app, assessment_worker, assessment_student, assessment_faculty;
ALTER DEFAULT PRIVILEGES FOR ROLE assessment_migrator IN SCHEMA security_internal
    REVOKE ALL ON FUNCTIONS FROM PUBLIC;

-- -----------------------------------------------------------------------------
-- 2. SECURITY_INTERNAL TABLES (HMAC signing keys & replay-protection nonces)
-- -----------------------------------------------------------------------------
CREATE TABLE security_internal.signing_keys (
    key_version INT PRIMARY KEY,
    key_secret BYTEA NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT chk_signing_keys_version_positive CHECK (key_version >= 1),
    CONSTRAINT chk_signing_keys_secret_len CHECK (OCTET_LENGTH(key_secret) >= 32),
    CONSTRAINT chk_signing_keys_status CHECK (status IN ('ACTIVE', 'VERIFY_ONLY', 'RETIRED'))
);

CREATE TABLE security_internal.used_identity_nonces (
    nonce UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    db_role VARCHAR(32) NOT NULL,
    consumed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,

    CONSTRAINT chk_used_identity_nonces_role CHECK (db_role IN ('assessment_student', 'assessment_faculty'))
);

CREATE INDEX idx_used_identity_nonces_expiry_nonce
    ON security_internal.used_identity_nonces (expires_at, nonce);

REVOKE ALL ON TABLE security_internal.signing_keys, security_internal.used_identity_nonces FROM PUBLIC;

-- -----------------------------------------------------------------------------
-- 3. MASTER COURSES, EDIT PERMISSIONS, VERSIONS & CURRICULUM
-- -----------------------------------------------------------------------------
CREATE TABLE public.courses (
    id UUID PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    owner_admin_user_id UUID NOT NULL,
    creation_source VARCHAR(30) NOT NULL DEFAULT 'MANUAL',
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_courses_owner_admin FOREIGN KEY (owner_admin_user_id) REFERENCES public.users (id),
    CONSTRAINT uq_courses_code UNIQUE (code),
    CONSTRAINT chk_courses_code_nonempty CHECK (CHAR_LENGTH(BTRIM(code)) > 0),
    CONSTRAINT chk_courses_title_nonempty CHECK (CHAR_LENGTH(BTRIM(title)) > 0),
    CONSTRAINT chk_courses_creation_source CHECK (creation_source IN ('MANUAL', 'EXCEL_IMPORT', 'AI_GENERATED')),
    CONSTRAINT chk_courses_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE UNIQUE INDEX uq_courses_code_normalized ON public.courses (UPPER(BTRIM(code)));
CREATE INDEX idx_courses_owner_admin ON public.courses (owner_admin_user_id);

CREATE TABLE public.course_edit_permissions (
    id UUID PRIMARY KEY,
    course_id UUID NOT NULL,
    faculty_user_id UUID NOT NULL,
    granted_by_admin_user_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    granted_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    revoked_at TIMESTAMP WITH TIME ZONE,
    revoked_by_admin_user_id UUID,
    notes VARCHAR(500),

    CONSTRAINT fk_cep_course FOREIGN KEY (course_id) REFERENCES public.courses (id) ON DELETE CASCADE,
    CONSTRAINT fk_cep_faculty FOREIGN KEY (faculty_user_id) REFERENCES public.users (id),
    CONSTRAINT fk_cep_granted_by FOREIGN KEY (granted_by_admin_user_id) REFERENCES public.users (id),
    CONSTRAINT fk_cep_revoked_by FOREIGN KEY (revoked_by_admin_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_cep_status CHECK (status IN ('ACTIVE', 'REVOKED')),
    CONSTRAINT chk_cep_revoke_consistency CHECK (
        (status = 'ACTIVE' AND revoked_at IS NULL)
        OR (status = 'REVOKED' AND revoked_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_course_edit_perm_active
    ON public.course_edit_permissions (course_id, faculty_user_id)
    WHERE status = 'ACTIVE';
CREATE INDEX idx_course_edit_perm_faculty ON public.course_edit_permissions (faculty_user_id, status);

CREATE TABLE public.course_versions (
    id UUID PRIMARY KEY,
    course_id UUID NOT NULL,
    version_number INT NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    creation_source VARCHAR(30) NOT NULL DEFAULT 'MANUAL',
    review_status VARCHAR(30) NOT NULL DEFAULT 'APPROVED',
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    created_by_user_id UUID NOT NULL,
    published_by_admin_user_id UUID,
    published_at TIMESTAMP WITH TIME ZONE,
    archived_by_admin_user_id UUID,
    archived_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_course_versions_course FOREIGN KEY (course_id) REFERENCES public.courses (id),
    CONSTRAINT fk_course_versions_created_by FOREIGN KEY (created_by_user_id) REFERENCES public.users (id),
    CONSTRAINT fk_course_versions_published_by FOREIGN KEY (published_by_admin_user_id) REFERENCES public.users (id),
    CONSTRAINT fk_course_versions_archived_by FOREIGN KEY (archived_by_admin_user_id) REFERENCES public.users (id),
    CONSTRAINT uq_course_versions_course_num UNIQUE (course_id, version_number),
    CONSTRAINT uq_course_versions_id_course UNIQUE (id, course_id),
    CONSTRAINT chk_course_versions_num_positive CHECK (version_number >= 1),
    CONSTRAINT chk_course_versions_title_nonempty CHECK (CHAR_LENGTH(BTRIM(title)) > 0),
    CONSTRAINT chk_course_versions_source CHECK (creation_source IN ('MANUAL', 'EXCEL_IMPORT', 'AI_GENERATED')),
    CONSTRAINT chk_course_versions_review_status CHECK (review_status IN ('NOT_REQUIRED', 'PENDING_REVIEW', 'APPROVED', 'REJECTED')),
    CONSTRAINT chk_course_versions_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    CONSTRAINT chk_course_versions_publish_consistency CHECK (
        (status = 'DRAFT' AND published_at IS NULL AND archived_at IS NULL)
        OR (status = 'PUBLISHED' AND published_at IS NOT NULL AND published_by_admin_user_id IS NOT NULL AND review_status IN ('NOT_REQUIRED', 'APPROVED') AND archived_at IS NULL)
        OR (status = 'ARCHIVED' AND published_at IS NOT NULL AND published_by_admin_user_id IS NOT NULL AND archived_at IS NOT NULL AND archived_by_admin_user_id IS NOT NULL)
    )
);

CREATE INDEX idx_course_versions_course_status ON public.course_versions (course_id, status);

CREATE TABLE public.chapters (
    id UUID PRIMARY KEY,
    course_version_id UUID NOT NULL,
    lineage_id UUID NOT NULL,
    chapter_order INT NOT NULL,
    title VARCHAR(255) NOT NULL,
    summary TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_chapters_course_version FOREIGN KEY (course_version_id) REFERENCES public.course_versions (id) ON DELETE CASCADE,
    CONSTRAINT uq_chapters_version_order UNIQUE (course_version_id, chapter_order),
    CONSTRAINT uq_chapters_version_lineage UNIQUE (course_version_id, lineage_id),
    CONSTRAINT uq_chapters_id_version UNIQUE (id, course_version_id),
    CONSTRAINT uq_chapters_id_version_lineage UNIQUE (id, course_version_id, lineage_id),
    CONSTRAINT chk_chapters_order_positive CHECK (chapter_order >= 1),
    CONSTRAINT chk_chapters_title_nonempty CHECK (CHAR_LENGTH(BTRIM(title)) > 0)
);

CREATE INDEX idx_chapters_version_order ON public.chapters (course_version_id, chapter_order);

CREATE TABLE public.lessons (
    id UUID PRIMARY KEY,
    chapter_id UUID NOT NULL,
    lesson_order INT NOT NULL,
    title VARCHAR(255) NOT NULL,
    content_markdown TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_lessons_chapter FOREIGN KEY (chapter_id) REFERENCES public.chapters (id) ON DELETE CASCADE,
    CONSTRAINT uq_lessons_chapter_order UNIQUE (chapter_id, lesson_order),
    CONSTRAINT chk_lessons_order_positive CHECK (lesson_order >= 1),
    CONSTRAINT chk_lessons_title_nonempty CHECK (CHAR_LENGTH(BTRIM(title)) > 0)
);

CREATE TABLE public.learning_materials (
    id UUID PRIMARY KEY,
    lesson_id UUID NOT NULL,
    material_order INT NOT NULL,
    material_type VARCHAR(30) NOT NULL,
    title VARCHAR(255) NOT NULL,
    content_url TEXT,
    content_text TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_learning_materials_lesson FOREIGN KEY (lesson_id) REFERENCES public.lessons (id) ON DELETE CASCADE,
    CONSTRAINT uq_learning_materials_lesson_order UNIQUE (lesson_id, material_order),
    CONSTRAINT chk_learning_materials_order_positive CHECK (material_order >= 1),
    CONSTRAINT chk_learning_materials_type CHECK (material_type IN ('DOCUMENT', 'REFERENCE_LINK', 'CODE_SAMPLE', 'VIDEO_LINK', 'SLIDES')),
    CONSTRAINT chk_learning_materials_title_nonempty CHECK (CHAR_LENGTH(BTRIM(title)) > 0)
);

-- Link V2 coding_problems.chapter_id cleanly without altering V2 historical SQL
ALTER TABLE public.coding_problems
    ADD CONSTRAINT fk_coding_problems_chapter FOREIGN KEY (chapter_id) REFERENCES public.chapters (id),
    ADD CONSTRAINT uq_coding_problems_id_chapter UNIQUE (id, chapter_id);

CREATE TABLE public.assessments (
    id UUID PRIMARY KEY,
    course_version_id UUID NOT NULL,
    chapter_id UUID NOT NULL,
    assessment_type VARCHAR(20) NOT NULL,
    title VARCHAR(255) NOT NULL,
    instructions_markdown TEXT,
    passing_score_percent INT NOT NULL,
    is_required BOOLEAN NOT NULL DEFAULT TRUE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    coding_problem_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_assessments_chapter_version FOREIGN KEY (chapter_id, course_version_id) REFERENCES public.chapters (id, course_version_id) ON DELETE CASCADE,
    CONSTRAINT fk_assessments_coding_problem FOREIGN KEY (coding_problem_id, chapter_id) REFERENCES public.coding_problems (id, chapter_id),
    CONSTRAINT uq_assessments_id_version UNIQUE (id, course_version_id),
    CONSTRAINT uq_assessments_id_chapter_version UNIQUE (id, chapter_id, course_version_id),
    CONSTRAINT chk_assessments_type CHECK (assessment_type IN ('QUIZ', 'CODING')),
    CONSTRAINT chk_assessments_title_nonempty CHECK (CHAR_LENGTH(BTRIM(title)) > 0),
    CONSTRAINT chk_assessments_passing_score CHECK (passing_score_percent BETWEEN 1 AND 100),
    CONSTRAINT chk_assessments_type_coding_problem CHECK (
        (assessment_type = 'QUIZ' AND coding_problem_id IS NULL)
        OR (assessment_type = 'CODING' AND coding_problem_id IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_assessments_active_coding_problem
    ON public.assessments (coding_problem_id)
    WHERE is_active = TRUE AND coding_problem_id IS NOT NULL;
CREATE INDEX idx_assessments_chapter_type ON public.assessments (chapter_id, assessment_type, is_active);

CREATE TABLE public.assessment_questions (
    id UUID PRIMARY KEY,
    assessment_id UUID NOT NULL,
    question_order INT NOT NULL,
    question_type VARCHAR(20) NOT NULL,
    prompt_markdown TEXT NOT NULL,
    points NUMERIC(8,2) NOT NULL DEFAULT 1.00,
    explanation_markdown TEXT,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_aq_assessment FOREIGN KEY (assessment_id) REFERENCES public.assessments (id) ON DELETE CASCADE,
    CONSTRAINT uq_aq_order UNIQUE (assessment_id, question_order),
    CONSTRAINT chk_aq_order_positive CHECK (question_order >= 1),
    CONSTRAINT chk_aq_type CHECK (question_type IN ('SINGLE_CHOICE', 'MULTIPLE_CHOICE')),
    CONSTRAINT chk_aq_prompt_nonempty CHECK (CHAR_LENGTH(BTRIM(prompt_markdown)) > 0),
    CONSTRAINT chk_aq_points_positive CHECK (points > 0)
);

CREATE TABLE public.question_options (
    id UUID PRIMARY KEY,
    question_id UUID NOT NULL,
    option_order INT NOT NULL,
    option_text TEXT NOT NULL,
    is_correct BOOLEAN NOT NULL DEFAULT FALSE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_qo_question FOREIGN KEY (question_id) REFERENCES public.assessment_questions (id) ON DELETE CASCADE,
    CONSTRAINT uq_qo_order UNIQUE (question_id, option_order),
    CONSTRAINT chk_qo_order_positive CHECK (option_order >= 1),
    CONSTRAINT chk_qo_text_nonempty CHECK (CHAR_LENGTH(BTRIM(option_text)) > 0)
);

-- -----------------------------------------------------------------------------
-- 4. OFFERINGS, IMMUTABLE VERSIONS, FACULTY, GROUPS, ENROLLMENTS, TRANSFERS
-- -----------------------------------------------------------------------------
CREATE TABLE public.course_offerings (
    id UUID PRIMARY KEY,
    course_id UUID NOT NULL,
    current_offering_version_id UUID NOT NULL,
    title VARCHAR(255) NOT NULL,
    academic_term VARCHAR(100) NOT NULL,
    created_by_user_id UUID NOT NULL,
    created_by_role VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_course_offerings_course FOREIGN KEY (course_id) REFERENCES public.courses (id),
    CONSTRAINT fk_course_offerings_created_by FOREIGN KEY (created_by_user_id) REFERENCES public.users (id),
    CONSTRAINT uq_course_offerings_id_course UNIQUE (id, course_id),
    CONSTRAINT chk_course_offerings_title_nonempty CHECK (CHAR_LENGTH(BTRIM(title)) > 0),
    CONSTRAINT chk_course_offerings_term_nonempty CHECK (CHAR_LENGTH(BTRIM(academic_term)) > 0),
    CONSTRAINT chk_course_offerings_creator_role CHECK (created_by_role IN ('ADMIN', 'FACULTY')),
    CONSTRAINT chk_course_offerings_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE INDEX idx_course_offerings_course_status ON public.course_offerings (course_id, status);

CREATE TABLE public.course_offering_versions (
    id UUID PRIMARY KEY,
    offering_id UUID NOT NULL,
    course_id UUID NOT NULL,
    course_version_id UUID NOT NULL,
    assignment_sequence INT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    assigned_by_user_id UUID NOT NULL,
    assigned_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    superseded_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT fk_cov_offering_course FOREIGN KEY (offering_id, course_id) REFERENCES public.course_offerings (id, course_id),
    CONSTRAINT fk_cov_version_course FOREIGN KEY (course_version_id, course_id) REFERENCES public.course_versions (id, course_id),
    CONSTRAINT fk_cov_assigned_by FOREIGN KEY (assigned_by_user_id) REFERENCES public.users (id),
    CONSTRAINT uq_cov_offering_sequence UNIQUE (offering_id, assignment_sequence),
    CONSTRAINT uq_cov_id_offering UNIQUE (id, offering_id),
    CONSTRAINT uq_cov_id_course UNIQUE (id, course_id),
    CONSTRAINT uq_cov_id_offering_version UNIQUE (id, offering_id, course_version_id),
    CONSTRAINT chk_cov_sequence_positive CHECK (assignment_sequence >= 1),
    CONSTRAINT chk_cov_status CHECK (status IN ('ACTIVE', 'SUPERSEDED')),
    CONSTRAINT chk_cov_superseded_consistency CHECK (
        (status = 'ACTIVE' AND superseded_at IS NULL)
        OR (status = 'SUPERSEDED' AND superseded_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_cov_one_active_per_offering
    ON public.course_offering_versions (offering_id)
    WHERE status = 'ACTIVE';

ALTER TABLE public.course_offerings
    ADD CONSTRAINT fk_course_offerings_current_cov
        FOREIGN KEY (current_offering_version_id, id)
        REFERENCES public.course_offering_versions (id, offering_id)
        DEFERRABLE INITIALLY DEFERRED,
    ADD CONSTRAINT fk_course_offerings_current_cov_course
        FOREIGN KEY (current_offering_version_id, course_id)
        REFERENCES public.course_offering_versions (id, course_id)
        DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE public.course_offering_faculty (
    id UUID PRIMARY KEY,
    offering_id UUID NOT NULL,
    faculty_user_id UUID NOT NULL,
    assignment_role VARCHAR(30) NOT NULL DEFAULT 'PRIMARY_INSTRUCTOR',
    assignment_source VARCHAR(30) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    assigned_by_user_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    removed_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT fk_cof_offering FOREIGN KEY (offering_id) REFERENCES public.course_offerings (id) ON DELETE CASCADE,
    CONSTRAINT fk_cof_faculty FOREIGN KEY (faculty_user_id) REFERENCES public.users (id),
    CONSTRAINT fk_cof_assigned_by FOREIGN KEY (assigned_by_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_cof_role CHECK (assignment_role IN ('PRIMARY_INSTRUCTOR', 'CO_INSTRUCTOR')),
    CONSTRAINT chk_cof_source CHECK (assignment_source IN ('ADMIN_ASSIGNED', 'CREATOR_INITIAL')),
    CONSTRAINT chk_cof_status CHECK (status IN ('ACTIVE', 'REMOVED')),
    CONSTRAINT chk_cof_remove_consistency CHECK (
        (status = 'ACTIVE' AND removed_at IS NULL)
        OR (status = 'REMOVED' AND removed_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_cof_creator_initial_per_offering
    ON public.course_offering_faculty (offering_id)
    WHERE assignment_source = 'CREATOR_INITIAL';
CREATE UNIQUE INDEX uq_cof_active_offering_faculty
    ON public.course_offering_faculty (offering_id, faculty_user_id)
    WHERE status = 'ACTIVE';
CREATE INDEX idx_cof_faculty_status ON public.course_offering_faculty (faculty_user_id, status);

CREATE TABLE public.student_groups (
    id UUID PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(255) NOT NULL,
    academic_term VARCHAR(100),
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_by_user_id UUID NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_sg_created_by FOREIGN KEY (created_by_user_id) REFERENCES public.users (id),
    CONSTRAINT uq_sg_code UNIQUE (code),
    CONSTRAINT chk_sg_code_nonempty CHECK (CHAR_LENGTH(BTRIM(code)) > 0),
    CONSTRAINT chk_sg_name_nonempty CHECK (CHAR_LENGTH(BTRIM(name)) > 0),
    CONSTRAINT chk_sg_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE TABLE public.student_group_members (
    id UUID PRIMARY KEY,
    group_id UUID NOT NULL,
    student_user_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    added_by_user_id UUID,
    added_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    removed_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT fk_sgm_group FOREIGN KEY (group_id) REFERENCES public.student_groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_sgm_student FOREIGN KEY (student_user_id) REFERENCES public.users (id),
    CONSTRAINT fk_sgm_added_by FOREIGN KEY (added_by_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_sgm_status CHECK (status IN ('ACTIVE', 'REMOVED')),
    CONSTRAINT chk_sgm_remove_consistency CHECK (
        (status = 'ACTIVE' AND removed_at IS NULL)
        OR (status = 'REMOVED' AND removed_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_sgm_active_group_student
    ON public.student_group_members (group_id, student_user_id)
    WHERE status = 'ACTIVE';

CREATE TABLE public.course_offering_group_mappings (
    id UUID PRIMARY KEY,
    offering_id UUID NOT NULL,
    group_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    mapped_by_user_id UUID NOT NULL,
    mapped_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    unmapped_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT fk_cogm_offering FOREIGN KEY (offering_id) REFERENCES public.course_offerings (id) ON DELETE CASCADE,
    CONSTRAINT fk_cogm_group FOREIGN KEY (group_id) REFERENCES public.student_groups (id),
    CONSTRAINT fk_cogm_mapped_by FOREIGN KEY (mapped_by_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_cogm_status CHECK (status IN ('ACTIVE', 'UNMAPPED')),
    CONSTRAINT chk_cogm_unmap_consistency CHECK (
        (status = 'ACTIVE' AND unmapped_at IS NULL)
        OR (status = 'UNMAPPED' AND unmapped_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_cogm_active_offering_group
    ON public.course_offering_group_mappings (offering_id, group_id)
    WHERE status = 'ACTIVE';

CREATE TABLE public.course_offering_enrollments (
    id UUID PRIMARY KEY,
    offering_id UUID NOT NULL,
    course_id UUID NOT NULL,
    student_user_id UUID NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    enrolled_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    ended_at TIMESTAMP WITH TIME ZONE,
    ended_reason VARCHAR(255),

    CONSTRAINT fk_coe_offering_course FOREIGN KEY (offering_id, course_id) REFERENCES public.course_offerings (id, course_id),
    CONSTRAINT fk_coe_student FOREIGN KEY (student_user_id) REFERENCES public.users (id),
    CONSTRAINT uq_coe_id_student_offering UNIQUE (id, student_user_id, offering_id),
    CONSTRAINT chk_coe_status CHECK (status IN ('ACTIVE', 'DROPPED', 'TRANSFERRED_OUT')),
    CONSTRAINT chk_coe_ended_consistency CHECK (
        (status = 'ACTIVE' AND ended_at IS NULL)
        OR (status IN ('DROPPED', 'TRANSFERRED_OUT') AND ended_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_active_student_master_course
    ON public.course_offering_enrollments (student_user_id, course_id)
    WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX uq_active_student_offering
    ON public.course_offering_enrollments (student_user_id, offering_id)
    WHERE status = 'ACTIVE';
CREATE INDEX idx_coe_offering_student ON public.course_offering_enrollments (offering_id, student_user_id, status);

CREATE TABLE public.course_offering_enrollment_sources (
    id UUID PRIMARY KEY,
    enrollment_id UUID NOT NULL,
    source_type VARCHAR(20) NOT NULL,
    group_id UUID,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    added_by_user_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    removed_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT fk_coes_enrollment FOREIGN KEY (enrollment_id) REFERENCES public.course_offering_enrollments (id) ON DELETE CASCADE,
    CONSTRAINT fk_coes_group FOREIGN KEY (group_id) REFERENCES public.student_groups (id),
    CONSTRAINT fk_coes_added_by FOREIGN KEY (added_by_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_coes_source_type CHECK (source_type IN ('DIRECT', 'GROUP')),
    CONSTRAINT chk_coes_group_consistency CHECK (
        (source_type = 'DIRECT' AND group_id IS NULL)
        OR (source_type = 'GROUP' AND group_id IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_coes_active_direct
    ON public.course_offering_enrollment_sources (enrollment_id)
    WHERE source_type = 'DIRECT' AND is_active = TRUE;
CREATE UNIQUE INDEX uq_coes_active_group
    ON public.course_offering_enrollment_sources (enrollment_id, group_id)
    WHERE source_type = 'GROUP' AND is_active = TRUE;

CREATE TABLE public.course_offering_transfers (
    id UUID PRIMARY KEY,
    course_id UUID NOT NULL,
    student_user_id UUID NOT NULL,
    from_offering_id UUID NOT NULL,
    to_offering_id UUID NOT NULL,
    from_enrollment_id UUID NOT NULL,
    to_enrollment_id UUID NOT NULL,
    initiated_by_user_id UUID NOT NULL,
    reason VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_cot_course FOREIGN KEY (course_id) REFERENCES public.courses (id),
    CONSTRAINT fk_cot_student FOREIGN KEY (student_user_id) REFERENCES public.users (id),
    CONSTRAINT fk_cot_from_offering_course FOREIGN KEY (from_offering_id, course_id) REFERENCES public.course_offerings (id, course_id),
    CONSTRAINT fk_cot_to_offering_course FOREIGN KEY (to_offering_id, course_id) REFERENCES public.course_offerings (id, course_id),
    CONSTRAINT fk_cot_from_enrollment FOREIGN KEY (from_enrollment_id, student_user_id, from_offering_id) REFERENCES public.course_offering_enrollments (id, student_user_id, offering_id),
    CONSTRAINT fk_cot_to_enrollment FOREIGN KEY (to_enrollment_id, student_user_id, to_offering_id) REFERENCES public.course_offering_enrollments (id, student_user_id, offering_id),
    CONSTRAINT fk_cot_initiated_by FOREIGN KEY (initiated_by_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_cot_distinct_offerings CHECK (from_offering_id <> to_offering_id AND from_enrollment_id <> to_enrollment_id)
);

CREATE INDEX idx_cot_student_created ON public.course_offering_transfers (student_user_id, created_at DESC);

CREATE TABLE public.chapter_deadlines (
    id UUID PRIMARY KEY,
    offering_id UUID NOT NULL,
    offering_version_id UUID NOT NULL,
    course_version_id UUID NOT NULL,
    chapter_id UUID NOT NULL,
    due_at TIMESTAMP WITH TIME ZONE NOT NULL,
    block_after_deadline BOOLEAN NOT NULL DEFAULT FALSE,
    updated_by_user_id UUID NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_cd_cov FOREIGN KEY (offering_version_id, offering_id, course_version_id) REFERENCES public.course_offering_versions (id, offering_id, course_version_id),
    CONSTRAINT fk_cd_chapter FOREIGN KEY (chapter_id, course_version_id) REFERENCES public.chapters (id, course_version_id),
    CONSTRAINT fk_cd_updated_by FOREIGN KEY (updated_by_user_id) REFERENCES public.users (id),
    CONSTRAINT uq_cd_cov_chapter UNIQUE (offering_version_id, chapter_id)
);

CREATE TABLE public.chapter_deadline_history (
    id UUID PRIMARY KEY,
    chapter_deadline_id UUID NOT NULL,
    previous_due_at TIMESTAMP WITH TIME ZONE,
    new_due_at TIMESTAMP WITH TIME ZONE NOT NULL,
    previous_block_after_deadline BOOLEAN,
    new_block_after_deadline BOOLEAN NOT NULL,
    change_reason VARCHAR(500),
    changed_by_user_id UUID NOT NULL,
    changed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_cdh_deadline FOREIGN KEY (chapter_deadline_id) REFERENCES public.chapter_deadlines (id),
    CONSTRAINT fk_cdh_changed_by FOREIGN KEY (changed_by_user_id) REFERENCES public.users (id)
);

-- -----------------------------------------------------------------------------
-- 5. STUDENT UNLOCKS, ATTEMPTS, CODING SUBMISSIONS CONTEXT, IMPORT & AI TABLES
-- -----------------------------------------------------------------------------
CREATE TABLE public.student_chapter_unlocks (
    id UUID PRIMARY KEY,
    enrollment_id UUID NOT NULL,
    student_user_id UUID NOT NULL,
    offering_id UUID NOT NULL,
    offering_version_id UUID NOT NULL,
    course_version_id UUID NOT NULL,
    chapter_id UUID NOT NULL,
    chapter_lineage_id UUID NOT NULL,
    unlock_reason VARCHAR(40) NOT NULL,
    unlocked_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_scu_enrollment FOREIGN KEY (enrollment_id, student_user_id, offering_id) REFERENCES public.course_offering_enrollments (id, student_user_id, offering_id),
    CONSTRAINT fk_scu_cov FOREIGN KEY (offering_version_id, offering_id, course_version_id) REFERENCES public.course_offering_versions (id, offering_id, course_version_id),
    CONSTRAINT fk_scu_chapter FOREIGN KEY (chapter_id, course_version_id, chapter_lineage_id) REFERENCES public.chapters (id, course_version_id, lineage_id),
    CONSTRAINT uq_scu_enrollment_chapter UNIQUE (enrollment_id, chapter_id),
    CONSTRAINT uq_scu_enrollment_lineage UNIQUE (enrollment_id, chapter_lineage_id),
    CONSTRAINT chk_scu_reason CHECK (unlock_reason IN ('CHAPTER_1_BASE_UNLOCK', 'DUAL_GATE_PASSED'))
);

CREATE INDEX idx_scu_student_offering ON public.student_chapter_unlocks (student_user_id, offering_id);
CREATE INDEX idx_scu_enrollment_lineage ON public.student_chapter_unlocks (enrollment_id, chapter_lineage_id);

CREATE TABLE public.assessment_attempts (
    id UUID PRIMARY KEY,
    assessment_id UUID NOT NULL,
    chapter_id UUID NOT NULL,
    course_version_id UUID NOT NULL,
    offering_id UUID NOT NULL,
    offering_version_id UUID NOT NULL,
    enrollment_id UUID NOT NULL,
    student_user_id UUID NOT NULL,
    attempt_key UUID NOT NULL,
    status VARCHAR(20) NOT NULL,
    raw_score NUMERIC(8,2) NOT NULL DEFAULT 0,
    max_score NUMERIC(8,2) NOT NULL DEFAULT 0,
    score_percent INT NOT NULL DEFAULT 0,
    passed BOOLEAN NOT NULL DEFAULT FALSE,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    submitted_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT fk_aa_assessment_chapter_version FOREIGN KEY (assessment_id, chapter_id, course_version_id) REFERENCES public.assessments (id, chapter_id, course_version_id),
    CONSTRAINT fk_aa_cov FOREIGN KEY (offering_version_id, offering_id, course_version_id) REFERENCES public.course_offering_versions (id, offering_id, course_version_id),
    CONSTRAINT fk_aa_enrollment FOREIGN KEY (enrollment_id, student_user_id, offering_id) REFERENCES public.course_offering_enrollments (id, student_user_id, offering_id),
    CONSTRAINT uq_aa_attempt_key UNIQUE (student_user_id, enrollment_id, assessment_id, attempt_key),
    CONSTRAINT chk_aa_status CHECK (status IN ('IN_PROGRESS', 'SUBMITTED')),
    CONSTRAINT chk_aa_score_percent CHECK (score_percent BETWEEN 0 AND 100),
    CONSTRAINT chk_aa_scores_valid CHECK (raw_score >= 0 AND max_score >= 0 AND raw_score <= max_score),
    CONSTRAINT chk_aa_submit_consistency CHECK (
        (status = 'IN_PROGRESS' AND submitted_at IS NULL)
        OR (status = 'SUBMITTED' AND submitted_at IS NOT NULL)
    )
);

CREATE INDEX idx_aa_student_enrollment_assessment ON public.assessment_attempts (student_user_id, enrollment_id, offering_version_id, assessment_id, passed);
CREATE INDEX idx_aa_offering ON public.assessment_attempts (offering_id, student_user_id);

CREATE TABLE public.attempt_answers (
    id UUID PRIMARY KEY,
    attempt_id UUID NOT NULL,
    question_id UUID NOT NULL,
    selected_option_ids JSONB NOT NULL,
    question_points NUMERIC(8,2) NOT NULL,
    earned_points NUMERIC(8,2) NOT NULL,
    is_fully_correct BOOLEAN NOT NULL,
    answered_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_ans_attempt FOREIGN KEY (attempt_id) REFERENCES public.assessment_attempts (id) ON DELETE RESTRICT,
    CONSTRAINT fk_ans_question FOREIGN KEY (question_id) REFERENCES public.assessment_questions (id),
    CONSTRAINT uq_ans_attempt_question UNIQUE (attempt_id, question_id),
    CONSTRAINT chk_ans_points CHECK (question_points > 0 AND earned_points >= 0 AND earned_points <= question_points)
);

CREATE INDEX idx_ans_question ON public.attempt_answers (question_id);

CREATE TABLE public.assessment_attempt_adjustments (
    id UUID PRIMARY KEY,
    attempt_id UUID NOT NULL,
    previous_score_percent INT NOT NULL,
    new_score_percent INT NOT NULL,
    previous_passed BOOLEAN NOT NULL,
    new_passed BOOLEAN NOT NULL,
    adjustment_reason VARCHAR(500) NOT NULL,
    adjusted_by_admin_user_id UUID NOT NULL,
    adjusted_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_aaa_attempt FOREIGN KEY (attempt_id) REFERENCES public.assessment_attempts (id) ON DELETE RESTRICT,
    CONSTRAINT fk_aaa_admin FOREIGN KEY (adjusted_by_admin_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_aaa_scores CHECK (previous_score_percent BETWEEN 0 AND 100 AND new_score_percent BETWEEN 0 AND 100),
    CONSTRAINT chk_aaa_reason_nonempty CHECK (CHAR_LENGTH(BTRIM(adjustment_reason)) > 0)
);

-- Additive offering/enrollment/assessment context columns & split partial indexes on V2 coding_submissions
ALTER TABLE public.coding_submissions
    ADD COLUMN offering_id UUID,
    ADD COLUMN offering_version_id UUID,
    ADD COLUMN enrollment_id UUID,
    ADD COLUMN assessment_id UUID,
    ADD CONSTRAINT chk_coding_submissions_offering_context_paired CHECK (
        (offering_id IS NULL AND offering_version_id IS NULL AND enrollment_id IS NULL AND assessment_id IS NULL)
        OR (offering_id IS NOT NULL AND offering_version_id IS NOT NULL AND enrollment_id IS NOT NULL AND assessment_id IS NOT NULL)
    ),
    ADD CONSTRAINT fk_coding_submissions_enrollment
        FOREIGN KEY (enrollment_id, student_user_id, offering_id)
        REFERENCES public.course_offering_enrollments (id, student_user_id, offering_id),
    ADD CONSTRAINT fk_coding_submissions_cov
        FOREIGN KEY (offering_version_id, offering_id)
        REFERENCES public.course_offering_versions (id, offering_id),
    ADD CONSTRAINT fk_coding_submissions_assessment
        FOREIGN KEY (assessment_id)
        REFERENCES public.assessments (id);

DROP INDEX IF EXISTS public.uq_coding_submissions_inflight_student_problem;
DROP INDEX IF EXISTS public.uq_coding_submissions_idempotency;

CREATE UNIQUE INDEX uq_coding_submissions_inflight_offering
    ON public.coding_submissions (student_user_id, offering_id, enrollment_id, problem_id)
    WHERE offering_id IS NOT NULL AND status IN ('QUEUED', 'COMPILING', 'RUNNING');

CREATE UNIQUE INDEX uq_coding_submissions_inflight_legacy
    ON public.coding_submissions (student_user_id, problem_id)
    WHERE offering_id IS NULL AND status IN ('QUEUED', 'COMPILING', 'RUNNING');

CREATE UNIQUE INDEX uq_coding_submissions_idempotency_offering
    ON public.coding_submissions (student_user_id, offering_id, enrollment_id, problem_id, idempotency_key)
    WHERE offering_id IS NOT NULL AND idempotency_key IS NOT NULL;

CREATE UNIQUE INDEX uq_coding_submissions_idempotency_legacy
    ON public.coding_submissions (student_user_id, problem_id, idempotency_key)
    WHERE offering_id IS NULL AND idempotency_key IS NOT NULL;

CREATE INDEX idx_coding_submissions_offering_lookup
    ON public.coding_submissions (student_user_id, offering_id, offering_version_id, enrollment_id, problem_id, passed)
    WHERE offering_id IS NOT NULL;

-- Excel import & AI generation workflow tables
CREATE TABLE public.course_import_jobs (
    id UUID PRIMARY KEY,
    target_course_id UUID,
    target_course_version_id UUID,
    uploaded_by_admin_user_id UUID NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_sha256 VARCHAR(64) NOT NULL,
    status VARCHAR(30) NOT NULL,
    total_rows INT NOT NULL DEFAULT 0,
    valid_rows INT NOT NULL DEFAULT 0,
    error_count INT NOT NULL DEFAULT 0,
    preview_summary JSONB,
    confirmed_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_cij_course FOREIGN KEY (target_course_id) REFERENCES public.courses (id),
    CONSTRAINT fk_cij_version FOREIGN KEY (target_course_version_id) REFERENCES public.course_versions (id),
    CONSTRAINT fk_cij_admin FOREIGN KEY (uploaded_by_admin_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_cij_status CHECK (status IN ('VALIDATED_PREVIEW', 'VALIDATION_FAILED', 'CONFIRMED_IMPORTED', 'CANCELLED', 'FAILED')),
    CONSTRAINT chk_cij_counts CHECK (total_rows >= 0 AND valid_rows >= 0 AND error_count >= 0)
);

CREATE TABLE public.course_import_errors (
    id UUID PRIMARY KEY,
    import_job_id UUID NOT NULL,
    sheet_name VARCHAR(100) NOT NULL,
    row_number INT NOT NULL,
    column_name VARCHAR(100),
    error_code VARCHAR(60) NOT NULL,
    error_message TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_cie_job FOREIGN KEY (import_job_id) REFERENCES public.course_import_jobs (id) ON DELETE CASCADE,
    CONSTRAINT chk_cie_row_positive CHECK (row_number >= 1)
);

CREATE TABLE public.ai_generation_jobs (
    id UUID PRIMARY KEY,
    target_course_version_id UUID NOT NULL,
    requested_by_user_id UUID NOT NULL,
    provider_name VARCHAR(80) NOT NULL DEFAULT 'MOCK_DETERMINISTIC',
    source_type VARCHAR(20) NOT NULL,
    source_title VARCHAR(255),
    source_text TEXT,
    source_file_sha256 VARCHAR(64),
    status VARCHAR(30) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_aigj_version FOREIGN KEY (target_course_version_id) REFERENCES public.course_versions (id),
    CONSTRAINT fk_aigj_requested_by FOREIGN KEY (requested_by_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_aigj_source_type CHECK (source_type IN ('SYLLABUS_TEXT', 'PDF_UPLOAD')),
    CONSTRAINT chk_aigj_status CHECK (status IN ('PENDING', 'GENERATED_PENDING_REVIEW', 'PARTIALLY_REVIEWED', 'COMPLETED', 'FAILED', 'CANCELLED'))
);

CREATE TABLE public.ai_generation_proposals (
    id UUID PRIMARY KEY,
    job_id UUID NOT NULL,
    proposal_type VARCHAR(30) NOT NULL,
    proposal_order INT NOT NULL,
    proposed_payload JSONB NOT NULL,
    edited_payload JSONB,
    source_trace VARCHAR(500),
    review_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    applied_entity_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_aigp_job FOREIGN KEY (job_id) REFERENCES public.ai_generation_jobs (id) ON DELETE CASCADE,
    CONSTRAINT uq_aigp_job_order UNIQUE (job_id, proposal_order),
    CONSTRAINT chk_aigp_type CHECK (proposal_type IN ('CHAPTER_OUTLINE', 'LESSON_OUTLINE', 'MCQ_QUESTION', 'CODING_PROBLEM')),
    CONSTRAINT chk_aigp_order_positive CHECK (proposal_order >= 1),
    CONSTRAINT chk_aigp_review_status CHECK (review_status IN ('PENDING', 'ACCEPTED', 'EDITED_ACCEPTED', 'REJECTED'))
);

CREATE TABLE public.ai_proposal_review_history (
    id UUID PRIMARY KEY,
    proposal_id UUID NOT NULL,
    previous_status VARCHAR(20) NOT NULL,
    new_status VARCHAR(20) NOT NULL,
    reviewer_user_id UUID NOT NULL,
    review_notes VARCHAR(500),
    reviewed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_aprh_proposal FOREIGN KEY (proposal_id) REFERENCES public.ai_generation_proposals (id) ON DELETE RESTRICT,
    CONSTRAINT fk_aprh_reviewer FOREIGN KEY (reviewer_user_id) REFERENCES public.users (id),
    CONSTRAINT chk_aprh_new_status CHECK (new_status IN ('PENDING', 'ACCEPTED', 'EDITED_ACCEPTED', 'REJECTED'))
);

-- -----------------------------------------------------------------------------
-- 6. INTEGRITY & IMMUTABILITY TRIGGERS (Owned by assessment_migrator)
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.fn_trg_reject_append_only_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
BEGIN
    RAISE EXCEPTION 'Table % is append-only; % operations are prohibited', TG_TABLE_NAME, TG_OP
        USING ERRCODE = '42501';
END;
$$;

CREATE OR REPLACE FUNCTION public.fn_trg_protect_course_offering_creator_immutability()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
       OR NEW.created_by_role IS DISTINCT FROM OLD.created_by_role
       OR NEW.course_id IS DISTINCT FROM OLD.course_id THEN
        RAISE EXCEPTION 'Offering creator attribution (created_by_user_id, created_by_role) and course_id are immutable'
            USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;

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

CREATE OR REPLACE FUNCTION public.fn_trg_protect_published_curriculum_child()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
DECLARE
    v_version_status TEXT;
    v_target_id UUID;
BEGIN
    IF TG_OP = 'DELETE' THEN
        v_target_id := OLD.id;
    ELSE
        v_target_id := NEW.id;
    END IF;

    IF TG_TABLE_NAME = 'chapters' THEN
        SELECT cv.status INTO v_version_status FROM public.course_versions cv
        WHERE cv.id = CASE WHEN TG_OP = 'DELETE' THEN OLD.course_version_id ELSE NEW.course_version_id END;
    ELSIF TG_TABLE_NAME = 'lessons' THEN
        SELECT cv.status INTO v_version_status FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id
        WHERE c.id = CASE WHEN TG_OP = 'DELETE' THEN OLD.chapter_id ELSE NEW.chapter_id END;
    ELSIF TG_TABLE_NAME = 'learning_materials' THEN
        SELECT cv.status INTO v_version_status FROM public.lessons l JOIN public.chapters c ON c.id = l.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id
        WHERE l.id = CASE WHEN TG_OP = 'DELETE' THEN OLD.lesson_id ELSE NEW.lesson_id END;
    ELSIF TG_TABLE_NAME = 'assessments' THEN
        SELECT cv.status INTO v_version_status FROM public.course_versions cv
        WHERE cv.id = CASE WHEN TG_OP = 'DELETE' THEN OLD.course_version_id ELSE NEW.course_version_id END;
    ELSIF TG_TABLE_NAME = 'assessment_questions' THEN
        SELECT cv.status INTO v_version_status FROM public.assessments a JOIN public.course_versions cv ON cv.id = a.course_version_id
        WHERE a.id = CASE WHEN TG_OP = 'DELETE' THEN OLD.assessment_id ELSE NEW.assessment_id END;
    ELSIF TG_TABLE_NAME = 'question_options' THEN
        SELECT cv.status INTO v_version_status FROM public.assessment_questions aq JOIN public.assessments a ON a.id = aq.assessment_id JOIN public.course_versions cv ON cv.id = a.course_version_id
        WHERE aq.id = CASE WHEN TG_OP = 'DELETE' THEN OLD.question_id ELSE NEW.question_id END;
    ELSIF TG_TABLE_NAME = 'coding_problems' THEN
        IF (TG_OP = 'DELETE' AND OLD.chapter_id IS NULL) OR (TG_OP <> 'DELETE' AND NEW.chapter_id IS NULL) THEN
            RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
        END IF;
        SELECT cv.status INTO v_version_status FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id
        WHERE c.id = CASE WHEN TG_OP = 'DELETE' THEN OLD.chapter_id ELSE NEW.chapter_id END;
    ELSIF TG_TABLE_NAME = 'coding_test_cases' THEN
        SELECT cv.status INTO v_version_status
        FROM public.coding_problems cp LEFT JOIN public.chapters c ON c.id = cp.chapter_id LEFT JOIN public.course_versions cv ON cv.id = c.course_version_id
        WHERE cp.id = CASE WHEN TG_OP = 'DELETE' THEN OLD.problem_id ELSE NEW.problem_id END;
        IF v_version_status IS NULL THEN
            RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
        END IF;
    END IF;

    IF v_version_status IN ('PUBLISHED', 'ARCHIVED') THEN
        RAISE EXCEPTION 'Cannot % % (%) because parent course_version is %', TG_OP, TG_TABLE_NAME, v_target_id, v_version_status
            USING ERRCODE = '42501';
    END IF;

    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$;

CREATE OR REPLACE FUNCTION public.fn_trg_protect_course_offering_version_immutability()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'course_offering_versions rows cannot be deleted' USING ERRCODE = '42501';
    END IF;
    IF OLD.status = 'SUPERSEDED' THEN
        RAISE EXCEPTION 'SUPERSEDED course_offering_version % is immutable', OLD.id USING ERRCODE = '42501';
    END IF;
    IF NEW.id IS DISTINCT FROM OLD.id
       OR NEW.offering_id IS DISTINCT FROM OLD.offering_id
       OR NEW.course_id IS DISTINCT FROM OLD.course_id
       OR NEW.course_version_id IS DISTINCT FROM OLD.course_version_id
       OR NEW.assignment_sequence IS DISTINCT FROM OLD.assignment_sequence
       OR NEW.assigned_by_user_id IS DISTINCT FROM OLD.assigned_by_user_id
       OR NEW.assigned_at IS DISTINCT FROM OLD.assigned_at
       OR NEW.status <> 'SUPERSEDED' THEN
        RAISE EXCEPTION 'course_offering_versions fields are immutable (only ACTIVE -> SUPERSEDED permitted)'
            USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION public.fn_trg_protect_enrollment_lifecycle()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'course_offering_enrollments cannot be deleted; use DROPPED or TRANSFERRED_OUT' USING ERRCODE = '42501';
    END IF;
    IF OLD.status IN ('DROPPED', 'TRANSFERRED_OUT') THEN
        RAISE EXCEPTION 'Closed enrollment % (%) is immutable', OLD.id, OLD.status USING ERRCODE = '42501';
    END IF;
    IF NEW.id IS DISTINCT FROM OLD.id
       OR NEW.offering_id IS DISTINCT FROM OLD.offering_id
       OR NEW.course_id IS DISTINCT FROM OLD.course_id
       OR NEW.student_user_id IS DISTINCT FROM OLD.student_user_id
       OR NEW.enrolled_at IS DISTINCT FROM OLD.enrolled_at THEN
        RAISE EXCEPTION 'Enrollment core identity keys cannot be modified' USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION public.fn_trg_validate_coding_submission_context()
RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
DECLARE
    v_a_prob UUID;
    v_a_type TEXT;
    v_a_cv UUID;
    v_cov_cv UUID;
BEGIN
    IF NEW.offering_id IS NULL THEN
        RETURN NEW;
    END IF;

    SELECT a.coding_problem_id, a.assessment_type, a.course_version_id
    INTO v_a_prob, v_a_type, v_a_cv
    FROM public.assessments a
    WHERE a.id = NEW.assessment_id;

    SELECT cov.course_version_id
    INTO v_cov_cv
    FROM public.course_offering_versions cov
    WHERE cov.id = NEW.offering_version_id;

    IF v_a_type IS DISTINCT FROM 'CODING'
       OR v_a_prob IS DISTINCT FROM NEW.problem_id
       OR v_a_cv IS DISTINCT FROM v_cov_cv THEN
        RAISE EXCEPTION 'coding_submissions assessment/problem/offering_version mismatch'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_audit_logs_append_only
    BEFORE UPDATE OR DELETE ON public.audit_logs
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_reject_append_only_mutation();

CREATE TRIGGER trg_chapter_deadline_history_append_only
    BEFORE UPDATE OR DELETE ON public.chapter_deadline_history
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_reject_append_only_mutation();

CREATE TRIGGER trg_attempt_adjustments_append_only
    BEFORE UPDATE OR DELETE ON public.assessment_attempt_adjustments
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_reject_append_only_mutation();

CREATE TRIGGER trg_ai_proposal_review_history_append_only
    BEFORE UPDATE OR DELETE ON public.ai_proposal_review_history
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_reject_append_only_mutation();

CREATE TRIGGER trg_course_offering_transfers_append_only
    BEFORE UPDATE OR DELETE ON public.course_offering_transfers
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_reject_append_only_mutation();

CREATE TRIGGER trg_student_chapter_unlocks_monotonic
    BEFORE UPDATE OR DELETE ON public.student_chapter_unlocks
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_reject_append_only_mutation();

CREATE TRIGGER trg_protect_course_offering_creator_immutability
    BEFORE UPDATE ON public.course_offerings
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_course_offering_creator_immutability();

CREATE TRIGGER trg_protect_course_version_lifecycle
    BEFORE UPDATE OR DELETE ON public.course_versions
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_course_version_lifecycle();

CREATE TRIGGER trg_protect_chapters_published
    BEFORE INSERT OR UPDATE OR DELETE ON public.chapters
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_published_curriculum_child();

CREATE TRIGGER trg_protect_lessons_published
    BEFORE INSERT OR UPDATE OR DELETE ON public.lessons
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_published_curriculum_child();

CREATE TRIGGER trg_protect_materials_published
    BEFORE INSERT OR UPDATE OR DELETE ON public.learning_materials
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_published_curriculum_child();

CREATE TRIGGER trg_protect_assessments_published
    BEFORE INSERT OR UPDATE OR DELETE ON public.assessments
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_published_curriculum_child();

CREATE TRIGGER trg_protect_questions_published
    BEFORE INSERT OR UPDATE OR DELETE ON public.assessment_questions
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_published_curriculum_child();

CREATE TRIGGER trg_protect_options_published
    BEFORE INSERT OR UPDATE OR DELETE ON public.question_options
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_published_curriculum_child();

CREATE TRIGGER trg_protect_coding_problems_published
    BEFORE INSERT OR UPDATE OR DELETE ON public.coding_problems
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_published_curriculum_child();

CREATE TRIGGER trg_protect_coding_test_cases_published
    BEFORE INSERT OR UPDATE OR DELETE ON public.coding_test_cases
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_published_curriculum_child();

CREATE TRIGGER trg_protect_cov_immutability
    BEFORE UPDATE OR DELETE ON public.course_offering_versions
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_course_offering_version_immutability();

CREATE TRIGGER trg_protect_enrollment_lifecycle
    BEFORE UPDATE OR DELETE ON public.course_offering_enrollments
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_enrollment_lifecycle();

CREATE TRIGGER trg_validate_coding_submission_context_ins
    BEFORE INSERT ON public.coding_submissions
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_validate_coding_submission_context();

CREATE TRIGGER trg_validate_coding_submission_context_upd
    BEFORE UPDATE OF offering_id, offering_version_id, enrollment_id, assessment_id, problem_id ON public.coding_submissions
    FOR EACH ROW EXECUTE FUNCTION public.fn_trg_validate_coding_submission_context();

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA public FROM PUBLIC;

-- -----------------------------------------------------------------------------
-- 7. 15 VOLATILE SECURITY DEFINER ROUTINES IN security_internal
--    Created by assessment_migrator; DBA post-V3 step transfers ownership
--    strictly to assessment_proc_owner and enforces REVOKE/GRANT matrix.
-- -----------------------------------------------------------------------------

-- #1 (Internal Only): Cryptographic HMAC-SHA256 & claim verification
CREATE OR REPLACE FUNCTION security_internal.fn_verify_hmac_assertion(
    p_assertion TEXT,
    p_expected_role TEXT
)
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_dot_pos INT;
    v_payload TEXT;
    v_sig_hex TEXT;
    v_parts TEXT[];
    v_kid INT;
    v_sub UUID;
    v_role TEXT;
    v_db TEXT;
    v_sid TEXT;
    v_iat_ms BIGINT;
    v_exp_ms BIGINT;
    v_nonce UUID;
    v_now_ms BIGINT;
    v_secret BYTEA;
    v_computed_mac BYTEA;
    v_sig_bytes BYTEA;
    v_diff INT := 0;
    i INT;
BEGIN
    IF p_expected_role IS NULL OR p_expected_role NOT IN ('assessment_student', 'assessment_faculty') THEN
        RAISE EXCEPTION 'Unsupported expected role in identity verification' USING ERRCODE = '42501';
    END IF;

    IF p_assertion IS NULL OR CHAR_LENGTH(p_assertion) < 40 OR CHAR_LENGTH(p_assertion) > 1024 THEN
        RAISE EXCEPTION 'Malformed identity assertion length' USING ERRCODE = '42501';
    END IF;

    v_dot_pos := STRPOS(p_assertion, '.');
    IF v_dot_pos <= 1 OR STRPOS(SUBSTR(p_assertion, v_dot_pos + 1), '.') <> 0 THEN
        RAISE EXCEPTION 'Malformed identity assertion envelope' USING ERRCODE = '42501';
    END IF;

    v_payload := SUBSTR(p_assertion, 1, v_dot_pos - 1);
    v_sig_hex := SUBSTR(p_assertion, v_dot_pos + 1);

    IF v_sig_hex !~ '^[0-9a-f]{64}$' THEN
        RAISE EXCEPTION 'Malformed identity assertion signature encoding' USING ERRCODE = '42501';
    END IF;

    v_parts := STRING_TO_ARRAY(v_payload, '|');
    IF ARRAY_LENGTH(v_parts, 1) IS DISTINCT FROM 9 THEN
        RAISE EXCEPTION 'Malformed identity assertion claim count' USING ERRCODE = '42501';
    END IF;

    IF v_parts[1] IS DISTINCT FROM 'v1'
       OR v_parts[2] !~ '^kid=[0-9]+$'
       OR v_parts[3] !~ '^sub=[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
       OR v_parts[4] !~ '^role=assessment_(student|faculty)$'
       OR v_parts[5] !~ '^db=[^|]+$'
       OR v_parts[6] !~ '^sid=[0-9a-f]{64}$'
       OR v_parts[7] !~ '^iat=[0-9]+$'
       OR v_parts[8] !~ '^exp=[0-9]+$'
       OR v_parts[9] !~ '^nonce=[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' THEN
        RAISE EXCEPTION 'Malformed identity assertion claim format' USING ERRCODE = '42501';
    END IF;

    v_kid := SUBSTR(v_parts[2], 5)::INT;
    v_sub := SUBSTR(v_parts[3], 5)::UUID;
    v_role := SUBSTR(v_parts[4], 6);
    v_db := SUBSTR(v_parts[5], 4);
    v_sid := SUBSTR(v_parts[6], 5);
    v_iat_ms := SUBSTR(v_parts[7], 5)::BIGINT;
    v_exp_ms := SUBSTR(v_parts[8], 5)::BIGINT;
    v_nonce := SUBSTR(v_parts[9], 7)::UUID;

    IF v_role IS DISTINCT FROM SESSION_USER::TEXT OR v_role IS DISTINCT FROM p_expected_role THEN
        RAISE EXCEPTION 'Identity assertion role mismatch (session=%, token=%, expected=%)', SESSION_USER, v_role, p_expected_role
            USING ERRCODE = '42501';
    END IF;

    IF v_db IS DISTINCT FROM current_database()::TEXT THEN
        RAISE EXCEPTION 'Identity assertion database mismatch' USING ERRCODE = '42501';
    END IF;

    IF (v_exp_ms - v_iat_ms) <= 0 OR (v_exp_ms - v_iat_ms) > 15000 THEN
        RAISE EXCEPTION 'Identity assertion validity window outside (0, 15s] bound' USING ERRCODE = '42501';
    END IF;

    v_now_ms := FLOOR(EXTRACT(EPOCH FROM NOW()) * 1000)::BIGINT;
    IF v_now_ms < (v_iat_ms - 5000) OR v_now_ms > (v_exp_ms + 5000) THEN
        RAISE EXCEPTION 'Identity assertion expired or not yet valid (clock skew +-5s exceeded)' USING ERRCODE = '42501';
    END IF;

    SELECT sk.key_secret
    INTO v_secret
    FROM security_internal.signing_keys sk
    WHERE sk.key_version = v_kid
      AND sk.status IN ('ACTIVE', 'VERIFY_ONLY')
      AND (sk.expires_at IS NULL OR sk.expires_at > NOW());

    IF v_secret IS NULL THEN
        RAISE EXCEPTION 'Unknown, retired, or expired signing key version %', v_kid USING ERRCODE = '42501';
    END IF;

    v_computed_mac := security_internal.hmac(convert_to(v_payload, 'UTF8'), v_secret, 'sha256');
    v_sig_bytes := decode(v_sig_hex, 'hex');

    IF OCTET_LENGTH(v_computed_mac) <> 32 OR OCTET_LENGTH(v_sig_bytes) <> 32 THEN
        RAISE EXCEPTION 'Unexpected HMAC digest length' USING ERRCODE = '42501';
    END IF;

    FOR i IN 0..31 LOOP
        v_diff := v_diff | (get_byte(v_computed_mac, i) # get_byte(v_sig_bytes, i));
    END LOOP;

    IF v_diff <> 0 THEN
        RAISE EXCEPTION 'Identity assertion signature verification failed' USING ERRCODE = '42501';
    END IF;

    RETURN v_sub;
END;
$$;

-- #2: Student READ WRITE TX context binding with atomic nonce consumption
CREATE OR REPLACE FUNCTION security_internal.fn_bind_student_context(p_assertion TEXT)
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_sub UUID;
    v_parts TEXT[];
    v_exp_ms BIGINT;
    v_nonce UUID;
    v_expires_at TIMESTAMPTZ;
    v_inserted_nonce UUID;
BEGIN
    v_sub := security_internal.fn_verify_hmac_assertion(p_assertion, 'assessment_student');
    v_parts := STRING_TO_ARRAY(SPLIT_PART(p_assertion, '.', 1), '|');
    v_exp_ms := SUBSTR(v_parts[8], 5)::BIGINT;
    v_nonce := SUBSTR(v_parts[9], 7)::UUID;
    v_expires_at := TO_TIMESTAMP(v_exp_ms / 1000.0) + INTERVAL '60 seconds';

    INSERT INTO security_internal.used_identity_nonces (nonce, user_id, db_role, expires_at)
    VALUES (v_nonce, v_sub, 'assessment_student', v_expires_at)
    ON CONFLICT (nonce) DO NOTHING
    RETURNING nonce INTO v_inserted_nonce;

    IF v_inserted_nonce IS NULL THEN
        RAISE EXCEPTION 'Identity assertion replay rejected' USING ERRCODE = '42501';
    END IF;

    PERFORM set_config('app.actor_assertion', p_assertion, true);
    RETURN v_sub;
END;
$$;

-- #3: Student READ ONLY (or READ WRITE) context binding (bounded <=25s acceptance window)
CREATE OR REPLACE FUNCTION security_internal.fn_bind_student_read_context(p_assertion TEXT)
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_sub UUID;
BEGIN
    v_sub := security_internal.fn_verify_hmac_assertion(p_assertion, 'assessment_student');
    PERFORM set_config('app.actor_assertion', p_assertion, true);
    RETURN v_sub;
END;
$$;

-- #4: Faculty READ WRITE TX context binding with atomic nonce consumption
CREATE OR REPLACE FUNCTION security_internal.fn_bind_faculty_context(p_assertion TEXT)
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_sub UUID;
    v_parts TEXT[];
    v_exp_ms BIGINT;
    v_nonce UUID;
    v_expires_at TIMESTAMPTZ;
    v_inserted_nonce UUID;
BEGIN
    v_sub := security_internal.fn_verify_hmac_assertion(p_assertion, 'assessment_faculty');
    v_parts := STRING_TO_ARRAY(SPLIT_PART(p_assertion, '.', 1), '|');
    v_exp_ms := SUBSTR(v_parts[8], 5)::BIGINT;
    v_nonce := SUBSTR(v_parts[9], 7)::UUID;
    v_expires_at := TO_TIMESTAMP(v_exp_ms / 1000.0) + INTERVAL '60 seconds';

    INSERT INTO security_internal.used_identity_nonces (nonce, user_id, db_role, expires_at)
    VALUES (v_nonce, v_sub, 'assessment_faculty', v_expires_at)
    ON CONFLICT (nonce) DO NOTHING
    RETURNING nonce INTO v_inserted_nonce;

    IF v_inserted_nonce IS NULL THEN
        RAISE EXCEPTION 'Identity assertion replay rejected' USING ERRCODE = '42501';
    END IF;

    PERFORM set_config('app.actor_assertion', p_assertion, true);
    RETURN v_sub;
END;
$$;

-- #5: Faculty READ ONLY (or READ WRITE) context binding (bounded <=25s acceptance window)
CREATE OR REPLACE FUNCTION security_internal.fn_bind_faculty_read_context(p_assertion TEXT)
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_sub UUID;
BEGIN
    v_sub := security_internal.fn_verify_hmac_assertion(p_assertion, 'assessment_faculty');
    PERFORM set_config('app.actor_assertion', p_assertion, true);
    RETURN v_sub;
END;
$$;

-- #6: Per-evaluation Student verifier (fail-closed on non-student SESSION_USER)
CREATE OR REPLACE FUNCTION security_internal.fn_current_verified_student_id()
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_assertion TEXT;
BEGIN
    IF SESSION_USER::TEXT <> 'assessment_student' THEN
        RAISE EXCEPTION 'fn_current_verified_student_id invoked from disallowed role: %', SESSION_USER
            USING ERRCODE = '42501';
    END IF;

    v_assertion := NULLIF(current_setting('app.actor_assertion', true), '');
    IF v_assertion IS NULL THEN
        RETURN NULL;
    END IF;

    RETURN security_internal.fn_verify_hmac_assertion(v_assertion, 'assessment_student');
END;
$$;

-- #7: Per-evaluation Faculty verifier (fail-closed on non-faculty SESSION_USER)
CREATE OR REPLACE FUNCTION security_internal.fn_current_verified_faculty_id()
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_assertion TEXT;
BEGIN
    IF SESSION_USER::TEXT <> 'assessment_faculty' THEN
        RAISE EXCEPTION 'fn_current_verified_faculty_id invoked from disallowed role: %', SESSION_USER
            USING ERRCODE = '42501';
    END IF;

    v_assertion := NULLIF(current_setting('app.actor_assertion', true), '');
    IF v_assertion IS NULL THEN
        RETURN NULL;
    END IF;

    RETURN security_internal.fn_verify_hmac_assertion(v_assertion, 'assessment_faculty');
END;
$$;

-- #8 (Internal Only): Role-safe actor identity dispatcher (CASE SESSION_USER)
CREATE OR REPLACE FUNCTION security_internal.fn_current_verified_actor_id()
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
BEGIN
    CASE SESSION_USER::TEXT
        WHEN 'assessment_student' THEN
            RETURN security_internal.fn_current_verified_student_id();
        WHEN 'assessment_faculty' THEN
            RETURN security_internal.fn_current_verified_faculty_id();
        ELSE
            RAISE EXCEPTION 'Unsupported session role % for verified actor identity', SESSION_USER
                USING ERRCODE = '42501';
    END CASE;
END;
$$;

-- #9: Nonce expiration purge (assessment_app only; advisory lock + PK batch DELETE)
CREATE OR REPLACE FUNCTION security_internal.fn_purge_expired_identity_nonces(
    p_batch_limit INT DEFAULT 1000
)
RETURNS INT
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_limit INT;
    v_deleted INT := 0;
BEGIN
    IF NOT pg_try_advisory_xact_lock(hashtext('security_internal.fn_purge_expired_identity_nonces')) THEN
        RETURN 0;
    END IF;

    v_limit := LEAST(GREATEST(COALESCE(p_batch_limit, 1000), 1), 5000);

    DELETE FROM security_internal.used_identity_nonces
    WHERE nonce IN (
        SELECT uin.nonce
        FROM security_internal.used_identity_nonces uin
        WHERE uin.expires_at < NOW() - INTERVAL '5 seconds'
        ORDER BY uin.expires_at, uin.nonce
        LIMIT v_limit
    );

    GET DIAGNOSTICS v_deleted = ROW_COUNT;
    RETURN v_deleted;
END;
$$;

-- #10: Faculty Course Offering Creation (Option A — any PUBLISHED master course)
CREATE OR REPLACE FUNCTION security_internal.fn_create_faculty_offering(
    p_course_version_id UUID,
    p_title VARCHAR(255),
    p_academic_term VARCHAR(100)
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
    v_course_id UUID;
    v_cv_status TEXT;
    v_offering_id UUID;
    v_cov_id UUID;
    v_title TEXT;
    v_term TEXT;
BEGIN
    v_fid := security_internal.fn_current_verified_faculty_id();
    IF v_fid IS NULL THEN
        RAISE EXCEPTION 'Faculty identity context is not bound' USING ERRCODE = '42501';
    END IF;

    SELECT EXISTS (
        SELECT 1 FROM public.users u
        WHERE u.id = v_fid AND u.role = 'FACULTY' AND u.status = 'ACTIVE'
    ) INTO v_user_ok;

    IF NOT COALESCE(v_user_ok, FALSE) THEN
        RAISE EXCEPTION 'Caller is not an ACTIVE faculty user' USING ERRCODE = '42501';
    END IF;

    v_title := BTRIM(p_title);
    v_term := BTRIM(p_academic_term);
    IF v_title IS NULL OR CHAR_LENGTH(v_title) = 0 OR v_term IS NULL OR CHAR_LENGTH(v_term) = 0 THEN
        RAISE EXCEPTION 'Offering title and academic_term must be non-empty' USING ERRCODE = '22023';
    END IF;

    SELECT cv.course_id, cv.status
    INTO v_course_id, v_cv_status
    FROM public.course_versions cv
    JOIN public.courses co_m ON co_m.id = cv.course_id
    WHERE cv.id = p_course_version_id
      AND co_m.status = 'ACTIVE';

    IF v_course_id IS NULL OR v_cv_status IS DISTINCT FROM 'PUBLISHED' THEN
        RAISE EXCEPTION 'Offerings can only be created for ACTIVE courses with PUBLISHED versions'
            USING ERRCODE = 'P0409';
    END IF;

    v_offering_id := gen_random_uuid();
    v_cov_id := gen_random_uuid();

    INSERT INTO public.course_offerings (
        id, course_id, current_offering_version_id, title, academic_term,
        created_by_user_id, created_by_role, status, created_at, updated_at
    ) VALUES (
        v_offering_id, v_course_id, v_cov_id, v_title, v_term,
        v_fid, 'FACULTY', 'ACTIVE', NOW(), NOW()
    );

    INSERT INTO public.course_offering_versions (
        id, offering_id, course_id, course_version_id, assignment_sequence,
        status, assigned_by_user_id, assigned_at
    ) VALUES (
        v_cov_id, v_offering_id, v_course_id, p_course_version_id, 1,
        'ACTIVE', v_fid, NOW()
    );

    INSERT INTO public.course_offering_faculty (
        id, offering_id, faculty_user_id, assignment_role, assignment_source,
        status, assigned_by_user_id, created_at
    ) VALUES (
        gen_random_uuid(), v_offering_id, v_fid, 'PRIMARY_INSTRUCTOR', 'CREATOR_INITIAL',
        'ACTIVE', v_fid, NOW()
    );

    INSERT INTO public.audit_logs (
        id, actor_user_id, action, entity_type, entity_id, details, ip_address, created_at
    ) VALUES (
        gen_random_uuid(),
        security_internal.fn_current_verified_actor_id(),
        'FACULTY_OFFERING_CREATED',
        'COURSE_OFFERING',
        v_offering_id::TEXT,
        JSONB_BUILD_OBJECT('course_id', v_course_id, 'course_version_id', p_course_version_id, 'offering_version_id', v_cov_id)::TEXT,
        NULL,
        NOW()
    );

    RETURN v_offering_id;
END;
$$;

-- #14 (Internal Only): Monotonic chapter unlock evaluator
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
                AND aa.passed = TRUE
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

-- #15: Student-callable chapter unlock entrypoint
CREATE OR REPLACE FUNCTION security_internal.fn_evaluate_chapter_unlock(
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
    v_sid UUID;
BEGIN
    v_sid := security_internal.fn_current_verified_student_id();
    IF v_sid IS NULL THEN
        RAISE EXCEPTION 'Student identity context is not bound' USING ERRCODE = '42501';
    END IF;
    RETURN security_internal._fn_evaluate_chapter_unlock_internal(v_sid, p_offering_id, p_target_chapter_id);
END;
$$;

-- #11: Student MCQ Quiz Submission & Grading (supports partial credit & auto-unlock)
CREATE OR REPLACE FUNCTION security_internal.fn_submit_quiz_attempt(
    p_offering_id UUID,
    p_assessment_id UUID,
    p_attempt_key UUID,
    p_answers_json JSONB
)
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_sid UUID;
    v_enrollment RECORD;
    v_assessment RECORD;
    v_unlocked BOOLEAN;
    v_deadline RECORD;
    v_existing_id UUID;
    v_attempt_id UUID;
    v_q RECORD;
    v_selected_arr JSONB;
    v_sel_count INT;
    v_correct_total INT;
    v_c_hit INT;
    v_w_hit INT;
    v_earned NUMERIC(8,2);
    v_fully_correct BOOLEAN;
    v_raw_score NUMERIC(8,2) := 0;
    v_max_score NUMERIC(8,2) := 0;
    v_score_percent INT := 0;
    v_passed BOOLEAN := FALSE;
    v_next_chapter_id UUID;
    v_now TIMESTAMPTZ := NOW();
BEGIN
    v_sid := security_internal.fn_current_verified_student_id();
    IF v_sid IS NULL THEN
        RAISE EXCEPTION 'Student identity context is not bound' USING ERRCODE = '42501';
    END IF;

    IF p_attempt_key IS NULL OR p_answers_json IS NULL OR JSONB_TYPEOF(p_answers_json) <> 'object' THEN
        RAISE EXCEPTION 'Invalid quiz attempt payload' USING ERRCODE = '22023';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.users u
        WHERE u.id = v_sid AND u.role = 'STUDENT' AND u.status = 'ACTIVE'
    ) THEN
        RAISE EXCEPTION 'Student account is not ACTIVE' USING ERRCODE = '42501';
    END IF;

    -- Lock order [1]: course_offering_enrollments (FOR SHARE blocks concurrent UPDATE/Transfer; advisory lock serializes student TXs on this enrollment)
    SELECT e.id AS enrollment_id,
           co.status AS offering_status,
           co.current_offering_version_id AS cov_id,
           cov.course_version_id,
           cov.status AS cov_status,
           cv.status AS cv_status
    INTO v_enrollment
    FROM public.course_offering_enrollments e
    JOIN public.course_offerings co ON co.id = e.offering_id
    JOIN public.course_offering_versions cov ON cov.id = co.current_offering_version_id
    JOIN public.course_versions cv ON cv.id = cov.course_version_id
    WHERE e.offering_id = p_offering_id
      AND e.student_user_id = v_sid
      AND e.status = 'ACTIVE'
    FOR SHARE OF e;

    IF NOT FOUND
       OR v_enrollment.offering_status <> 'ACTIVE'
       OR v_enrollment.cov_status <> 'ACTIVE'
       OR v_enrollment.cv_status <> 'PUBLISHED' THEN
        RAISE EXCEPTION 'Student does not hold an ACTIVE enrollment in an ACTIVE offering' USING ERRCODE = '42501';
    END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended('enroll_op:' || v_enrollment.enrollment_id::TEXT, 0));

    -- Idempotency check
    SELECT aa.id INTO v_existing_id
    FROM public.assessment_attempts aa
    WHERE aa.student_user_id = v_sid
      AND aa.enrollment_id = v_enrollment.enrollment_id
      AND aa.assessment_id = p_assessment_id
      AND aa.attempt_key = p_attempt_key;

    IF FOUND THEN
        RETURN v_existing_id;
    END IF;

    SELECT a.id, a.chapter_id, a.course_version_id, a.assessment_type, a.passing_score_percent,
           a.is_active, c.chapter_order, c.lineage_id
    INTO v_assessment
    FROM public.assessments a
    JOIN public.chapters c ON c.id = a.chapter_id
    WHERE a.id = p_assessment_id
      AND a.course_version_id = v_enrollment.course_version_id;

    IF NOT FOUND OR v_assessment.assessment_type <> 'QUIZ' OR v_assessment.is_active = FALSE THEN
        RAISE EXCEPTION 'Active QUIZ assessment not found in current offering version' USING ERRCODE = '42501';
    END IF;

    v_unlocked := (v_assessment.chapter_order = 1) OR EXISTS (
        SELECT 1 FROM public.student_chapter_unlocks scu
        WHERE scu.enrollment_id = v_enrollment.enrollment_id
          AND (scu.chapter_id = v_assessment.chapter_id OR scu.chapter_lineage_id = v_assessment.lineage_id)
    );
    IF NOT v_unlocked THEN
        RAISE EXCEPTION 'Target chapter is locked for this student' USING ERRCODE = '42501';
    END IF;

    SELECT cd.due_at, cd.block_after_deadline
    INTO v_deadline
    FROM public.chapter_deadlines cd
    WHERE cd.offering_version_id = v_enrollment.cov_id
      AND cd.chapter_id = v_assessment.chapter_id;

    IF FOUND AND v_deadline.block_after_deadline = TRUE AND v_now > v_deadline.due_at THEN
        RAISE EXCEPTION 'Chapter deadline has passed and submissions are blocked by policy' USING ERRCODE = '42501';
    END IF;

    v_attempt_id := gen_random_uuid();

    INSERT INTO public.assessment_attempts (
        id, assessment_id, chapter_id, course_version_id, offering_id,
        offering_version_id, enrollment_id, student_user_id, attempt_key,
        status, raw_score, max_score, score_percent, passed, started_at, submitted_at
    ) VALUES (
        v_attempt_id, v_assessment.id, v_assessment.chapter_id, v_enrollment.course_version_id,
        p_offering_id, v_enrollment.cov_id, v_enrollment.enrollment_id, v_sid, p_attempt_key,
        'IN_PROGRESS', 0, 0, 0, FALSE, v_now, NULL
    );

    FOR v_q IN
        SELECT aq.id, aq.question_type, aq.points
        FROM public.assessment_questions aq
        WHERE aq.assessment_id = v_assessment.id
          AND aq.is_active = TRUE
        ORDER BY aq.question_order
    LOOP
        v_max_score := v_max_score + v_q.points;
        v_selected_arr := COALESCE(p_answers_json -> v_q.id::TEXT, '[]'::JSONB);

        IF JSONB_TYPEOF(v_selected_arr) <> 'array' THEN
            RAISE EXCEPTION 'Selected option IDs for question % must be a JSON array', v_q.id USING ERRCODE = '22023';
        END IF;

        SELECT COUNT(DISTINCT s.opt_id) INTO v_sel_count
        FROM JSONB_ARRAY_ELEMENTS_TEXT(v_selected_arr) AS s(opt_id);

        IF v_q.question_type = 'SINGLE_CHOICE' AND v_sel_count > 1 THEN
            RAISE EXCEPTION 'SINGLE_CHOICE question % cannot receive multiple selected options', v_q.id USING ERRCODE = '22023';
        END IF;

        IF EXISTS (
            SELECT 1 FROM JSONB_ARRAY_ELEMENTS_TEXT(v_selected_arr) AS s(opt_id)
            WHERE s.opt_id !~ '^[0-9a-fA-F-]{36}$'
               OR NOT EXISTS (
                   SELECT 1 FROM public.question_options qo
                   WHERE qo.id = s.opt_id::UUID AND qo.question_id = v_q.id AND qo.is_active = TRUE
               )
        ) THEN
            RAISE EXCEPTION 'Invalid or inactive option selected for question %', v_q.id USING ERRCODE = '22023';
        END IF;

        SELECT COUNT(*) INTO v_correct_total
        FROM public.question_options qo
        WHERE qo.question_id = v_q.id AND qo.is_active = TRUE AND qo.is_correct = TRUE;

        SELECT COUNT(DISTINCT qo.id) FILTER (WHERE qo.is_correct = TRUE),
               COUNT(DISTINCT qo.id) FILTER (WHERE qo.is_correct = FALSE)
        INTO v_c_hit, v_w_hit
        FROM JSONB_ARRAY_ELEMENTS_TEXT(v_selected_arr) AS s(opt_id)
        JOIN public.question_options qo ON qo.id = s.opt_id::UUID
        WHERE qo.question_id = v_q.id AND qo.is_active = TRUE;

        IF v_correct_total = 0 THEN
            v_earned := 0;
            v_fully_correct := FALSE;
        ELSIF v_q.question_type = 'SINGLE_CHOICE' THEN
            IF v_c_hit = 1 AND v_w_hit = 0 THEN
                v_earned := v_q.points;
                v_fully_correct := TRUE;
            ELSE
                v_earned := 0;
                v_fully_correct := FALSE;
            END IF;
        ELSE
            v_earned := ROUND(GREATEST(0::NUMERIC, (v_c_hit - v_w_hit)::NUMERIC / v_correct_total) * v_q.points, 2);
            v_fully_correct := (v_c_hit = v_correct_total AND v_w_hit = 0);
        END IF;

        v_raw_score := v_raw_score + v_earned;

        INSERT INTO public.attempt_answers (
            id, attempt_id, question_id, selected_option_ids,
            question_points, earned_points, is_fully_correct, answered_at
        ) VALUES (
            gen_random_uuid(), v_attempt_id, v_q.id, v_selected_arr,
            v_q.points, v_earned, v_fully_correct, v_now
        );
    END LOOP;

    IF v_max_score > 0 THEN
        v_score_percent := ROUND((v_raw_score / v_max_score) * 100)::INT;
    END IF;
    v_passed := (v_score_percent >= v_assessment.passing_score_percent);

    UPDATE public.assessment_attempts
    SET status = 'SUBMITTED',
        raw_score = v_raw_score,
        max_score = v_max_score,
        score_percent = v_score_percent,
        passed = v_passed,
        submitted_at = v_now
    WHERE id = v_attempt_id;

    INSERT INTO public.audit_logs (
        id, actor_user_id, action, entity_type, entity_id, details, ip_address, created_at
    ) VALUES (
        gen_random_uuid(),
        security_internal.fn_current_verified_actor_id(),
        'QUIZ_ATTEMPT_SUBMITTED',
        'ASSESSMENT_ATTEMPT',
        v_attempt_id::TEXT,
        JSONB_BUILD_OBJECT('offering_id', p_offering_id, 'assessment_id', p_assessment_id, 'score_percent', v_score_percent, 'passed', v_passed)::TEXT,
        NULL,
        v_now
    );

    IF v_passed THEN
        SELECT c2.id INTO v_next_chapter_id
        FROM public.chapters c2
        WHERE c2.course_version_id = v_enrollment.course_version_id
          AND c2.chapter_order = v_assessment.chapter_order + 1;

        IF v_next_chapter_id IS NOT NULL THEN
            PERFORM security_internal._fn_evaluate_chapter_unlock_internal(v_sid, p_offering_id, v_next_chapter_id);
        END IF;
    END IF;

    RETURN v_attempt_id;
END;
$$;

-- #12: Student Coding Submission Enqueue (Global Lock Order [1] -> [2] -> [3] -> [4])
CREATE OR REPLACE FUNCTION security_internal.fn_enqueue_coding_submission(
    p_offering_id UUID,
    p_assessment_id UUID,
    p_file_name VARCHAR(255),
    p_source_code TEXT,
    p_idempotency_key UUID
)
RETURNS UUID
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_sid UUID;
    v_enrollment RECORD;
    v_assessment RECORD;
    v_unlocked BOOLEAN;
    v_deadline RECORD;
    v_existing_sub_id UUID;
    v_inflight_sub_id UUID;
    v_sub_id UUID;
    v_job_id UUID;
    v_now TIMESTAMPTZ := NOW();
BEGIN
    v_sid := security_internal.fn_current_verified_student_id();
    IF v_sid IS NULL THEN
        RAISE EXCEPTION 'Student identity context is not bound' USING ERRCODE = '42501';
    END IF;

    IF p_file_name IS DISTINCT FROM 'Main.java' OR p_source_code IS NULL OR OCTET_LENGTH(p_source_code) = 0 OR OCTET_LENGTH(p_source_code) > 65536 THEN
        RAISE EXCEPTION 'Invalid submission file_name or source_code size (must be Main.java <= 64 KB)' USING ERRCODE = '22023';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.users u
        WHERE u.id = v_sid AND u.role = 'STUDENT' AND u.status = 'ACTIVE'
    ) THEN
        RAISE EXCEPTION 'Student account is not ACTIVE' USING ERRCODE = '42501';
    END IF;

    -- Global Lock Order [1]: course_offering_enrollments FOR SHARE (blocks concurrent Transfer/Drop UPDATE) + advisory lock serializes enqueues
    SELECT e.id AS enrollment_id,
           co.status AS offering_status,
           co.current_offering_version_id AS cov_id,
           cov.course_version_id,
           cov.status AS cov_status,
           cv.status AS cv_status
    INTO v_enrollment
    FROM public.course_offering_enrollments e
    JOIN public.course_offerings co ON co.id = e.offering_id
    JOIN public.course_offering_versions cov ON cov.id = co.current_offering_version_id
    JOIN public.course_versions cv ON cv.id = cov.course_version_id
    WHERE e.offering_id = p_offering_id
      AND e.student_user_id = v_sid
      AND e.status = 'ACTIVE'
    FOR SHARE OF e;

    IF NOT FOUND
       OR v_enrollment.offering_status <> 'ACTIVE'
       OR v_enrollment.cov_status <> 'ACTIVE'
       OR v_enrollment.cv_status <> 'PUBLISHED' THEN
        RAISE EXCEPTION 'Student does not hold an ACTIVE enrollment in an ACTIVE offering' USING ERRCODE = '42501';
    END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended('enroll_op:' || v_enrollment.enrollment_id::TEXT, 0));

    SELECT a.id, a.chapter_id, a.course_version_id, a.assessment_type, a.is_active,
           a.coding_problem_id, c.chapter_order, c.lineage_id
    INTO v_assessment
    FROM public.assessments a
    JOIN public.chapters c ON c.id = a.chapter_id
    WHERE a.id = p_assessment_id
      AND a.course_version_id = v_enrollment.course_version_id;

    IF NOT FOUND OR v_assessment.assessment_type <> 'CODING' OR v_assessment.is_active = FALSE OR v_assessment.coding_problem_id IS NULL THEN
        RAISE EXCEPTION 'Active CODING assessment not found in current offering version' USING ERRCODE = '42501';
    END IF;

    v_unlocked := (v_assessment.chapter_order = 1) OR EXISTS (
        SELECT 1 FROM public.student_chapter_unlocks scu
        WHERE scu.enrollment_id = v_enrollment.enrollment_id
          AND (scu.chapter_id = v_assessment.chapter_id OR scu.chapter_lineage_id = v_assessment.lineage_id)
    );
    IF NOT v_unlocked THEN
        RAISE EXCEPTION 'Target chapter is locked for this student' USING ERRCODE = '42501';
    END IF;

    SELECT cd.due_at, cd.block_after_deadline
    INTO v_deadline
    FROM public.chapter_deadlines cd
    WHERE cd.offering_version_id = v_enrollment.cov_id
      AND cd.chapter_id = v_assessment.chapter_id;

    IF FOUND AND v_deadline.block_after_deadline = TRUE AND v_now > v_deadline.due_at THEN
        RAISE EXCEPTION 'Chapter deadline has passed and submissions are blocked by policy' USING ERRCODE = '42501';
    END IF;

    IF p_idempotency_key IS NOT NULL THEN
        SELECT cs.id INTO v_existing_sub_id
        FROM public.coding_submissions cs
        WHERE cs.student_user_id = v_sid
          AND cs.offering_id = p_offering_id
          AND cs.enrollment_id = v_enrollment.enrollment_id
          AND cs.problem_id = v_assessment.coding_problem_id
          AND cs.idempotency_key = p_idempotency_key::TEXT;

        IF FOUND THEN
            RETURN v_existing_sub_id;
        END IF;
    END IF;

    SELECT cs.id INTO v_inflight_sub_id
    FROM public.coding_submissions cs
    WHERE cs.student_user_id = v_sid
      AND cs.offering_id = p_offering_id
      AND cs.enrollment_id = v_enrollment.enrollment_id
      AND cs.problem_id = v_assessment.coding_problem_id
      AND cs.status IN ('QUEUED', 'COMPILING', 'RUNNING')
    FOR SHARE OF cs;

    IF FOUND THEN
        RAISE EXCEPTION 'An active coding submission (%) is already in flight for this problem', v_inflight_sub_id
            USING ERRCODE = 'P0409';
    END IF;

    v_sub_id := gen_random_uuid();
    v_job_id := gen_random_uuid();

    INSERT INTO public.coding_submissions (
        id, problem_id, student_user_id, idempotency_key, file_name, source_code,
        status, submitted_at, offering_id, offering_version_id, enrollment_id, assessment_id
    ) VALUES (
        v_sub_id, v_assessment.coding_problem_id, v_sid,
        CASE WHEN p_idempotency_key IS NOT NULL THEN p_idempotency_key::TEXT ELSE NULL END,
        'Main.java', p_source_code, 'QUEUED', v_now,
        p_offering_id, v_enrollment.cov_id, v_enrollment.enrollment_id, v_assessment.id
    );

    INSERT INTO public.execution_jobs (
        id, submission_id, status, attempt_count, max_attempts, fencing_token,
        cancel_requested, created_at, updated_at
    ) VALUES (
        v_job_id, v_sub_id, 'PENDING', 0, 2, 0, FALSE, v_now, v_now
    );

    INSERT INTO public.audit_logs (
        id, actor_user_id, action, entity_type, entity_id, details, ip_address, created_at
    ) VALUES (
        gen_random_uuid(),
        security_internal.fn_current_verified_actor_id(),
        'CODING_SUBMISSION_QUEUED',
        'CODING_SUBMISSION',
        v_sub_id::TEXT,
        JSONB_BUILD_OBJECT('offering_id', p_offering_id, 'offering_version_id', v_enrollment.cov_id, 'job_id', v_job_id)::TEXT,
        NULL,
        v_now
    );

    RETURN v_sub_id;
END;
$$;

-- #13: Student Submission Cancellation (Global Lock Order [2] -> [3] -> [4]; never overwrites LEASED)
CREATE OR REPLACE FUNCTION security_internal.fn_cancel_student_submission(p_submission_id UUID)
RETURNS BOOLEAN
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = pg_catalog, security_internal
AS $$
DECLARE
    v_sid UUID;
    v_job RECORD;
    v_sub_status TEXT;
    v_now TIMESTAMPTZ := NOW();
BEGIN
    v_sid := security_internal.fn_current_verified_student_id();
    IF v_sid IS NULL THEN
        RAISE EXCEPTION 'Student identity context is not bound' USING ERRCODE = '42501';
    END IF;

    -- Global Lock Order [2]: execution_jobs ordered by id BEFORE [3] coding_submissions
    SELECT ej.id, ej.status
    INTO v_job
    FROM public.execution_jobs ej
    WHERE ej.submission_id = p_submission_id
    ORDER BY ej.id
    FOR UPDATE OF ej;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Owned submission/job % not found', p_submission_id USING ERRCODE = '42501';
    END IF;

    -- Global Lock Order [3]: coding_submissions (ej FOR UPDATE at [2] already guards concurrent worker transitions)
    SELECT cs.status INTO v_sub_status
    FROM public.coding_submissions cs
    WHERE cs.id = p_submission_id
      AND cs.student_user_id = v_sid;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Owned submission % not found', p_submission_id USING ERRCODE = '42501';
    END IF;

    IF v_job.status IN ('COMPLETED', 'DEAD_LETTER', 'CANCELLED') THEN
        RETURN FALSE;
    END IF;

    IF v_job.status = 'PENDING' THEN
        UPDATE public.execution_jobs
        SET status = 'CANCELLED',
            cancel_requested = TRUE,
            last_error_code = 'CANCELLED_BY_STUDENT',
            updated_at = v_now
        WHERE id = v_job.id;

        IF v_sub_status IN ('QUEUED', 'COMPILING', 'RUNNING') THEN
            UPDATE public.coding_submissions
            SET status = 'CANCELLED',
                completed_at = v_now
            WHERE id = p_submission_id;
        END IF;

        INSERT INTO public.audit_logs (
            id, actor_user_id, action, entity_type, entity_id, details, ip_address, created_at
        ) VALUES (
            gen_random_uuid(),
            security_internal.fn_current_verified_actor_id(),
            'CODING_SUBMISSION_CANCELLED',
            'CODING_SUBMISSION',
            p_submission_id::TEXT,
            JSONB_BUILD_OBJECT('job_id', v_job.id, 'mode', 'PENDING_IMMEDIATE')::TEXT,
            NULL,
            v_now
        );
        RETURN TRUE;
    END IF;

    -- LEASED: signal worker via cancel_requested ONLY; do NOT overwrite LEASED status before worker ack
    UPDATE public.execution_jobs
    SET cancel_requested = TRUE,
        updated_at = v_now
    WHERE id = v_job.id;

    INSERT INTO public.audit_logs (
        id, actor_user_id, action, entity_type, entity_id, details, ip_address, created_at
    ) VALUES (
        gen_random_uuid(),
        security_internal.fn_current_verified_actor_id(),
        'CODING_SUBMISSION_CANCEL_REQUESTED',
        'CODING_SUBMISSION',
        p_submission_id::TEXT,
        JSONB_BUILD_OBJECT('job_id', v_job.id, 'mode', 'LEASED_SIGNALLED')::TEXT,
        NULL,
        v_now
    );

    RETURN TRUE;
END;
$$;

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
    security_internal.fn_evaluate_chapter_unlock(UUID, UUID)
FROM PUBLIC;

-- -----------------------------------------------------------------------------
-- 8. STUDENT VIEWS (3 security_invoker = false redaction views + 7 invoker views)
-- -----------------------------------------------------------------------------

-- 8A. Redaction Views (security_invoker = false, security_barrier = true; owned by assessment_migrator)
CREATE OR REPLACE VIEW public.v_student_public_coding_test_cases
WITH (security_invoker = false, security_barrier = true) AS
SELECT tc.id,
       tc.problem_id,
       tc.case_order,
       tc.input_data,
       tc.expected_output,
       tc.weight
FROM public.coding_test_cases tc
WHERE tc.is_public = TRUE;

CREATE OR REPLACE VIEW public.v_student_public_coding_test_case_results
WITH (security_invoker = false, security_barrier = true) AS
SELECT cr.id,
       cr.submission_id,
       cr.test_case_id,
       cr.case_order,
       cr.outcome,
       cr.passed,
       cr.execution_time_ms,
       cr.actual_output_excerpt,
       cr.error_excerpt
FROM public.coding_test_case_results cr
WHERE cr.is_public = TRUE;

CREATE OR REPLACE VIEW public.v_student_quiz_options
WITH (security_invoker = false, security_barrier = true) AS
SELECT qo.id,
       qo.question_id,
       qo.option_order,
       qo.option_text
FROM public.question_options qo
WHERE qo.is_active = TRUE;

-- 8B. Security-Invoker Student Views (security_invoker = true, security_barrier = true)
CREATE OR REPLACE VIEW public.v_student_active_offerings
WITH (security_invoker = true, security_barrier = true) AS
SELECT co.id AS offering_id,
       co.course_id,
       c.code AS course_code,
       c.title AS course_title,
       co.title AS offering_title,
       co.academic_term,
       co.status AS offering_status,
       co.current_offering_version_id AS offering_version_id,
       cov.course_version_id,
       e.id AS enrollment_id,
       e.status AS enrollment_status,
       e.enrolled_at
FROM public.course_offerings co
JOIN public.courses c ON c.id = co.course_id
JOIN public.course_offering_versions cov ON cov.id = co.current_offering_version_id
JOIN public.course_offering_enrollments e ON e.offering_id = co.id
WHERE e.status = 'ACTIVE'
  AND co.status = 'ACTIVE';

CREATE OR REPLACE VIEW public.v_student_chapters
WITH (security_invoker = true, security_barrier = true) AS
SELECT c.id,
       c.course_version_id,
       c.lineage_id,
       c.chapter_order,
       c.title,
       c.summary
FROM public.chapters c;

CREATE OR REPLACE VIEW public.v_student_lessons
WITH (security_invoker = true, security_barrier = true) AS
SELECT l.id,
       l.chapter_id,
       l.lesson_order,
       l.title,
       l.content_markdown
FROM public.lessons l;

CREATE OR REPLACE VIEW public.v_student_materials
WITH (security_invoker = true, security_barrier = true) AS
SELECT lm.id,
       lm.lesson_id,
       lm.material_order,
       lm.material_type,
       lm.title,
       lm.content_url,
       lm.content_text
FROM public.learning_materials lm;

CREATE OR REPLACE VIEW public.v_student_assessments
WITH (security_invoker = true, security_barrier = true) AS
SELECT a.id,
       a.course_version_id,
       a.chapter_id,
       a.assessment_type,
       a.title,
       a.instructions_markdown,
       a.passing_score_percent,
       a.is_required,
       a.is_active,
       a.coding_problem_id
FROM public.assessments a;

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
       cs.completed_at
FROM public.coding_submissions cs;

CREATE OR REPLACE VIEW public.v_student_attempt_answer_results
WITH (security_invoker = true, security_barrier = true) AS
SELECT ans.id,
       ans.attempt_id,
       ans.question_id,
       ans.selected_option_ids,
       ans.question_points,
       ans.earned_points,
       ans.is_fully_correct,
       ans.answered_at
FROM public.attempt_answers ans;

REVOKE ALL ON
    public.v_student_public_coding_test_cases,
    public.v_student_public_coding_test_case_results,
    public.v_student_quiz_options,
    public.v_student_active_offerings,
    public.v_student_chapters,
    public.v_student_lessons,
    public.v_student_materials,
    public.v_student_assessments,
    public.v_student_coding_submission_summaries,
    public.v_student_attempt_answer_results
FROM PUBLIC;

-- -----------------------------------------------------------------------------
-- 9. LEAST-PRIVILEGE GRANTS (Tables, Columns, Views, Functions)
-- -----------------------------------------------------------------------------
REVOKE ALL ON TABLE
    public.courses,
    public.course_edit_permissions,
    public.course_versions,
    public.chapters,
    public.lessons,
    public.learning_materials,
    public.assessments,
    public.assessment_questions,
    public.question_options,
    public.course_offerings,
    public.course_offering_versions,
    public.course_offering_faculty,
    public.student_groups,
    public.student_group_members,
    public.course_offering_group_mappings,
    public.course_offering_enrollments,
    public.course_offering_enrollment_sources,
    public.course_offering_transfers,
    public.chapter_deadlines,
    public.chapter_deadline_history,
    public.student_chapter_unlocks,
    public.assessment_attempts,
    public.attempt_answers,
    public.assessment_attempt_adjustments,
    public.course_import_jobs,
    public.course_import_errors,
    public.ai_generation_jobs,
    public.ai_generation_proposals,
    public.ai_proposal_review_history
FROM PUBLIC;

-- 9A. security_internal function EXECUTE matrix (also re-verified by post-V3 DBA step)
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

GRANT EXECUTE ON FUNCTION security_internal.fn_purge_expired_identity_nonces(INT) TO assessment_app;

-- 9B. assessment_proc_owner strict narrow privileges (0 DELETE on public.*, 0 access to hidden tests/results/materials)
GRANT SELECT (key_version, key_secret, status, expires_at)
    ON security_internal.signing_keys TO assessment_proc_owner;
GRANT SELECT, INSERT, DELETE
    ON security_internal.used_identity_nonces TO assessment_proc_owner;

GRANT SELECT (id, status, role) ON public.users TO assessment_proc_owner;
GRANT SELECT, UPDATE (id) ON
    public.course_offering_enrollments
TO assessment_proc_owner;

GRANT SELECT ON
    public.courses,
    public.course_versions,
    public.chapters,
    public.assessments,
    public.assessment_questions,
    public.chapter_deadlines
TO assessment_proc_owner;

GRANT SELECT (id, question_id, is_correct, is_active) ON public.question_options TO assessment_proc_owner;
GRANT SELECT (id, chapter_id, passing_score_percent, time_limit_ms, memory_limit_mb) ON public.coding_problems TO assessment_proc_owner;
GRANT SELECT, INSERT ON public.course_offerings, public.course_offering_versions TO assessment_proc_owner;
GRANT INSERT (id, offering_id, faculty_user_id, assignment_role, assignment_source, status, assigned_by_user_id, created_at)
    ON public.course_offering_faculty TO assessment_proc_owner;
GRANT SELECT, INSERT ON public.student_chapter_unlocks, public.attempt_answers TO assessment_proc_owner;
GRANT SELECT, INSERT ON public.assessment_attempts TO assessment_proc_owner;
GRANT UPDATE (status, raw_score, max_score, score_percent, passed, submitted_at) ON public.assessment_attempts TO assessment_proc_owner;
GRANT SELECT, INSERT ON public.coding_submissions TO assessment_proc_owner;
GRANT UPDATE (status, completed_at) ON public.coding_submissions TO assessment_proc_owner;
GRANT SELECT, INSERT ON public.execution_jobs TO assessment_proc_owner;
GRANT UPDATE (status, cancel_requested, last_error_code, updated_at) ON public.execution_jobs TO assessment_proc_owner;
GRANT INSERT ON public.audit_logs TO assessment_proc_owner;

-- 9C. assessment_app (Admin control plane; V1 grants already active, zero security_internal table grants)
GRANT SELECT ON
    public.coding_problems,
    public.coding_test_cases,
    public.coding_submissions,
    public.execution_jobs,
    public.coding_test_case_results,
    public.courses,
    public.course_edit_permissions,
    public.course_versions,
    public.chapters,
    public.lessons,
    public.learning_materials,
    public.assessments,
    public.assessment_questions,
    public.question_options,
    public.course_offerings,
    public.course_offering_versions,
    public.course_offering_faculty,
    public.student_groups,
    public.student_group_members,
    public.course_offering_group_mappings,
    public.course_offering_enrollments,
    public.course_offering_enrollment_sources,
    public.course_offering_transfers,
    public.chapter_deadlines,
    public.chapter_deadline_history,
    public.student_chapter_unlocks,
    public.assessment_attempts,
    public.attempt_answers,
    public.assessment_attempt_adjustments,
    public.course_import_jobs,
    public.course_import_errors,
    public.ai_generation_jobs,
    public.ai_generation_proposals,
    public.ai_proposal_review_history
TO assessment_app;

GRANT INSERT ON
    public.courses,
    public.course_edit_permissions,
    public.course_versions,
    public.chapters,
    public.lessons,
    public.learning_materials,
    public.coding_problems,
    public.coding_test_cases,
    public.assessments,
    public.assessment_questions,
    public.question_options,
    public.course_offerings,
    public.course_offering_versions,
    public.course_offering_faculty,
    public.student_groups,
    public.student_group_members,
    public.course_offering_group_mappings,
    public.course_offering_enrollments,
    public.course_offering_enrollment_sources,
    public.course_offering_transfers,
    public.chapter_deadlines,
    public.chapter_deadline_history,
    public.assessment_attempt_adjustments,
    public.course_import_jobs,
    public.course_import_errors,
    public.ai_generation_jobs,
    public.ai_generation_proposals,
    public.ai_proposal_review_history
TO assessment_app;

GRANT UPDATE ON
    public.courses,
    public.course_edit_permissions,
    public.course_versions,
    public.chapters,
    public.lessons,
    public.learning_materials,
    public.coding_problems,
    public.coding_test_cases,
    public.assessments,
    public.assessment_questions,
    public.question_options,
    public.course_offerings,
    public.course_offering_versions,
    public.course_offering_faculty,
    public.student_groups,
    public.student_group_members,
    public.course_offering_group_mappings,
    public.course_offering_enrollments,
    public.course_offering_enrollment_sources,
    public.chapter_deadlines,
    public.coding_submissions,
    public.execution_jobs,
    public.course_import_jobs,
    public.ai_generation_jobs,
    public.ai_generation_proposals
TO assessment_app;

GRANT DELETE ON
    public.chapters,
    public.lessons,
    public.learning_materials,
    public.coding_problems,
    public.coding_test_cases,
    public.assessments,
    public.assessment_questions,
    public.question_options,
    public.course_import_errors,
    public.ai_generation_proposals
TO assessment_app;

-- 9D. assessment_faculty (Scoped RLS read/write pool)
GRANT SELECT ON
    public.courses,
    public.course_edit_permissions,
    public.course_versions,
    public.chapters,
    public.lessons,
    public.learning_materials,
    public.assessments,
    public.assessment_questions,
    public.question_options,
    public.coding_problems,
    public.coding_test_cases,
    public.course_offerings,
    public.course_offering_versions,
    public.course_offering_faculty,
    public.student_groups,
    public.student_group_members,
    public.course_offering_group_mappings,
    public.course_offering_enrollments,
    public.course_offering_enrollment_sources,
    public.course_offering_transfers,
    public.chapter_deadlines,
    public.chapter_deadline_history,
    public.student_chapter_unlocks,
    public.assessment_attempts,
    public.attempt_answers,
    public.assessment_attempt_adjustments,
    public.coding_submissions,
    public.coding_test_case_results,
    public.ai_generation_jobs,
    public.ai_generation_proposals,
    public.ai_proposal_review_history
TO assessment_faculty;

GRANT INSERT ON
    public.chapters,
    public.lessons,
    public.learning_materials,
    public.assessments,
    public.assessment_questions,
    public.question_options,
    public.coding_problems,
    public.coding_test_cases,
    public.course_offering_group_mappings,
    public.course_offering_enrollments,
    public.course_offering_enrollment_sources,
    public.course_offering_transfers,
    public.chapter_deadlines,
    public.chapter_deadline_history,
    public.ai_generation_jobs,
    public.ai_proposal_review_history
TO assessment_faculty;

GRANT UPDATE ON
    public.course_versions,
    public.chapters,
    public.lessons,
    public.learning_materials,
    public.assessments,
    public.assessment_questions,
    public.question_options,
    public.coding_problems,
    public.coding_test_cases,
    public.course_offering_group_mappings,
    public.course_offering_enrollments,
    public.course_offering_enrollment_sources,
    public.chapter_deadlines,
    public.ai_generation_proposals
TO assessment_faculty;

GRANT UPDATE (current_offering_version_id, status, updated_at)
    ON public.course_offerings TO assessment_faculty;

GRANT DELETE ON
    public.chapters,
    public.lessons,
    public.learning_materials,
    public.assessments,
    public.assessment_questions,
    public.question_options,
    public.coding_problems,
    public.coding_test_cases
TO assessment_faculty;

-- 9E. assessment_student (Read-only RLS + Views; zero direct hidden tables/columns)
GRANT SELECT ON
    public.v_student_public_coding_test_cases,
    public.v_student_public_coding_test_case_results,
    public.v_student_quiz_options,
    public.v_student_active_offerings,
    public.v_student_chapters,
    public.v_student_lessons,
    public.v_student_materials,
    public.v_student_assessments,
    public.v_student_coding_submission_summaries,
    public.v_student_attempt_answer_results,
    public.courses,
    public.course_versions,
    public.chapters,
    public.lessons,
    public.learning_materials,
    public.assessments,
    public.assessment_questions,
    public.coding_problems,
    public.course_offerings,
    public.course_offering_versions,
    public.course_offering_enrollments,
    public.course_offering_enrollment_sources,
    public.course_offering_transfers,
    public.chapter_deadlines,
    public.student_chapter_unlocks,
    public.assessment_attempts,
    public.attempt_answers,
    public.assessment_attempt_adjustments
TO assessment_student;

-- Column-restricted SELECT on coding_submissions (omits passed_count, total_count, earned_weight, total_weight, idempotency_key)
GRANT SELECT (
    id, assessment_id, problem_id, offering_id, offering_version_id, enrollment_id,
    student_user_id, file_name, status, score_percent, passed, compiler_output,
    submitted_at, started_at, completed_at
) ON public.coding_submissions TO assessment_student;

-- -----------------------------------------------------------------------------
-- 10. ENABLE + FORCE ROW LEVEL SECURITY ON ALL PROTECTED TABLES
-- -----------------------------------------------------------------------------
ALTER TABLE security_internal.signing_keys ENABLE ROW LEVEL SECURITY;
ALTER TABLE security_internal.signing_keys FORCE ROW LEVEL SECURITY;
ALTER TABLE security_internal.used_identity_nonces ENABLE ROW LEVEL SECURITY;
ALTER TABLE security_internal.used_identity_nonces FORCE ROW LEVEL SECURITY;

DO $$
DECLARE
    v_tbl TEXT;
BEGIN
    FOREACH v_tbl IN ARRAY ARRAY[
        'users', 'auth_tokens', 'account_locks', 'audit_logs', 'spring_session', 'spring_session_attributes',
        'coding_problems', 'coding_test_cases', 'coding_submissions', 'execution_jobs', 'coding_test_case_results',
        'courses', 'course_edit_permissions', 'course_versions', 'chapters', 'lessons', 'learning_materials',
        'assessments', 'assessment_questions', 'question_options', 'course_offerings', 'course_offering_versions',
        'course_offering_faculty', 'student_groups', 'student_group_members', 'course_offering_group_mappings',
        'course_offering_enrollments', 'course_offering_enrollment_sources', 'course_offering_transfers',
        'chapter_deadlines', 'chapter_deadline_history', 'student_chapter_unlocks',
        'assessment_attempts', 'attempt_answers', 'assessment_attempt_adjustments',
        'course_import_jobs', 'course_import_errors',
        'ai_generation_jobs', 'ai_generation_proposals', 'ai_proposal_review_history'
    ] LOOP
        EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY', v_tbl);
        EXECUTE format('ALTER TABLE public.%I FORCE ROW LEVEL SECURITY', v_tbl);
    END LOOP;
END
$$;

-- -----------------------------------------------------------------------------
-- 11. CANONICAL RLS POLICIES (Acyclic DAG + Role-Safe CASE SESSION_USER)
-- -----------------------------------------------------------------------------

-- 11A. security_internal policies (assessment_proc_owner only)
CREATE POLICY p_signing_keys_proc_sel ON security_internal.signing_keys
    FOR SELECT TO assessment_proc_owner USING (TRUE);

CREATE POLICY p_nonces_proc_sel ON security_internal.used_identity_nonces
    FOR SELECT TO assessment_proc_owner USING (TRUE);

CREATE POLICY p_nonces_proc_ins ON security_internal.used_identity_nonces
    FOR INSERT TO assessment_proc_owner WITH CHECK (expires_at > NOW());

CREATE POLICY p_nonces_proc_del ON security_internal.used_identity_nonces
    FOR DELETE TO assessment_proc_owner USING (expires_at < NOW() - INTERVAL '5 seconds');

-- 11B. assessment_app control-plane policies (all 40 public domain tables)
DO $$
DECLARE
    v_tbl TEXT;
BEGIN
    -- SELECT USING (TRUE) on all 40 public domain tables
    FOREACH v_tbl IN ARRAY ARRAY[
        'users', 'auth_tokens', 'account_locks', 'audit_logs', 'spring_session', 'spring_session_attributes',
        'coding_problems', 'coding_test_cases', 'coding_submissions', 'execution_jobs', 'coding_test_case_results',
        'courses', 'course_edit_permissions', 'course_versions', 'chapters', 'lessons', 'learning_materials',
        'assessments', 'assessment_questions', 'question_options', 'course_offerings', 'course_offering_versions',
        'course_offering_faculty', 'student_groups', 'student_group_members', 'course_offering_group_mappings',
        'course_offering_enrollments', 'course_offering_enrollment_sources', 'course_offering_transfers',
        'chapter_deadlines', 'chapter_deadline_history', 'student_chapter_unlocks',
        'assessment_attempts', 'attempt_answers', 'assessment_attempt_adjustments',
        'course_import_jobs', 'course_import_errors',
        'ai_generation_jobs', 'ai_generation_proposals', 'ai_proposal_review_history'
    ] LOOP
        EXECUTE format('CREATE POLICY p_%s_app_sel ON public.%I FOR SELECT TO assessment_app USING (TRUE)', v_tbl, v_tbl);
    END LOOP;

    -- INSERT WITH CHECK (TRUE) on Admin-writable tables
    FOREACH v_tbl IN ARRAY ARRAY[
        'users', 'auth_tokens', 'account_locks', 'audit_logs', 'spring_session', 'spring_session_attributes',
        'coding_problems', 'coding_test_cases',
        'courses', 'course_edit_permissions', 'course_versions', 'chapters', 'lessons', 'learning_materials',
        'assessments', 'assessment_questions', 'question_options', 'course_offerings', 'course_offering_versions',
        'course_offering_faculty', 'student_groups', 'student_group_members', 'course_offering_group_mappings',
        'course_offering_enrollments', 'course_offering_enrollment_sources', 'course_offering_transfers',
        'chapter_deadlines', 'chapter_deadline_history', 'assessment_attempt_adjustments',
        'course_import_jobs', 'course_import_errors',
        'ai_generation_jobs', 'ai_generation_proposals', 'ai_proposal_review_history'
    ] LOOP
        EXECUTE format('CREATE POLICY p_%s_app_ins ON public.%I FOR INSERT TO assessment_app WITH CHECK (TRUE)', v_tbl, v_tbl);
    END LOOP;

    -- UPDATE USING/WITH CHECK (TRUE) on mutable operational/draft tables
    FOREACH v_tbl IN ARRAY ARRAY[
        'users', 'auth_tokens', 'account_locks', 'spring_session', 'spring_session_attributes',
        'coding_problems', 'coding_test_cases', 'coding_submissions', 'execution_jobs',
        'courses', 'course_edit_permissions', 'course_versions', 'chapters', 'lessons', 'learning_materials',
        'assessments', 'assessment_questions', 'question_options', 'course_offerings', 'course_offering_versions',
        'course_offering_faculty', 'student_groups', 'student_group_members', 'course_offering_group_mappings',
        'course_offering_enrollments', 'course_offering_enrollment_sources', 'chapter_deadlines',
        'course_import_jobs', 'ai_generation_jobs', 'ai_generation_proposals'
    ] LOOP
        EXECUTE format('CREATE POLICY p_%s_app_upd ON public.%I FOR UPDATE TO assessment_app USING (TRUE) WITH CHECK (TRUE)', v_tbl, v_tbl);
    END LOOP;

    -- DELETE USING (TRUE) on approved deletable tables
    FOREACH v_tbl IN ARRAY ARRAY[
        'spring_session', 'spring_session_attributes',
        'coding_problems', 'coding_test_cases',
        'chapters', 'lessons', 'learning_materials', 'assessments', 'assessment_questions', 'question_options',
        'course_import_errors', 'ai_generation_proposals'
    ] LOOP
        EXECUTE format('CREATE POLICY p_%s_app_del ON public.%I FOR DELETE TO assessment_app USING (TRUE)', v_tbl, v_tbl);
    END LOOP;
END
$$;

-- 11C. assessment_worker policies (V2 execution isolation preserved under FORCE RLS)
CREATE POLICY p_coding_problems_worker_sel ON public.coding_problems
    FOR SELECT TO assessment_worker USING (TRUE);
CREATE POLICY p_coding_test_cases_worker_sel ON public.coding_test_cases
    FOR SELECT TO assessment_worker USING (TRUE);
CREATE POLICY p_coding_submissions_worker_sel ON public.coding_submissions
    FOR SELECT TO assessment_worker USING (TRUE);
CREATE POLICY p_coding_submissions_worker_upd ON public.coding_submissions
    FOR UPDATE TO assessment_worker USING (TRUE) WITH CHECK (TRUE);
CREATE POLICY p_execution_jobs_worker_sel ON public.execution_jobs
    FOR SELECT TO assessment_worker USING (TRUE);
CREATE POLICY p_execution_jobs_worker_upd ON public.execution_jobs
    FOR UPDATE TO assessment_worker USING (TRUE) WITH CHECK (TRUE);
CREATE POLICY p_coding_results_worker_sel ON public.coding_test_case_results
    FOR SELECT TO assessment_worker USING (TRUE);
CREATE POLICY p_coding_results_worker_ins ON public.coding_test_case_results
    FOR INSERT TO assessment_worker WITH CHECK (TRUE);
CREATE POLICY p_coding_results_worker_del ON public.coding_test_case_results
    FOR DELETE TO assessment_worker USING (TRUE);
CREATE POLICY p_audit_logs_worker_ins ON public.audit_logs
    FOR INSERT TO assessment_worker WITH CHECK (TRUE);

-- 11D. Phase 1 users policy (assessment_proc_owner role-safe actor check)
CREATE POLICY p_users_proc_sel ON public.users
    FOR SELECT TO assessment_proc_owner
    USING (id = security_internal.fn_current_verified_actor_id());

CREATE POLICY p_audit_logs_proc_ins ON public.audit_logs
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (actor_user_id IS NULL OR actor_user_id = security_internal.fn_current_verified_actor_id());

-- 11E. Tier 0 Leaves (zero cross-table joins in student/faculty/proc/migrator policies)
CREATE POLICY p_cep_faculty_sel ON public.course_edit_permissions
    FOR SELECT TO assessment_faculty
    USING (faculty_user_id = security_internal.fn_current_verified_faculty_id());

CREATE POLICY p_cof_faculty_sel ON public.course_offering_faculty
    FOR SELECT TO assessment_faculty
    USING (faculty_user_id = security_internal.fn_current_verified_faculty_id());

CREATE POLICY p_sg_faculty_sel ON public.student_groups
    FOR SELECT TO assessment_faculty
    USING (status = 'ACTIVE');

CREATE POLICY p_coe_student_sel ON public.course_offering_enrollments
    FOR SELECT TO assessment_student
    USING (student_user_id = security_internal.fn_current_verified_student_id());

CREATE POLICY p_coe_proc_sel ON public.course_offering_enrollments
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id() AND status = 'ACTIVE')
            ELSE FALSE
        END
    );

-- Option A reconciled lock-only RLS policy: enables PG 16 SELECT FOR SHARE row locking at lock order [1]
-- while blocking any actual UPDATE via WITH CHECK (FALSE) + trigger id immutability
CREATE POLICY p_coe_proc_upd ON public.course_offering_enrollments
    FOR UPDATE TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id() AND status = 'ACTIVE')
            ELSE FALSE
        END
    )
    WITH CHECK (FALSE);

CREATE POLICY p_coe_mig_sel ON public.course_offering_enrollments
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id() AND status = 'ACTIVE')
            ELSE FALSE
        END
    );

CREATE POLICY p_scu_student_sel ON public.student_chapter_unlocks
    FOR SELECT TO assessment_student
    USING (student_user_id = security_internal.fn_current_verified_student_id());

CREATE POLICY p_scu_mig_sel ON public.student_chapter_unlocks
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id())
            ELSE FALSE
        END
    );

CREATE POLICY p_scu_proc_sel ON public.student_chapter_unlocks
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id())
            ELSE FALSE
        END
    );

CREATE POLICY p_scu_proc_ins ON public.student_chapter_unlocks
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                student_user_id = security_internal.fn_current_verified_student_id()
                AND EXISTS (
                    SELECT 1
                    FROM public.course_offering_enrollments e
                    JOIN public.course_offerings co ON co.id = e.offering_id
                    JOIN public.course_offering_versions cov ON cov.id = co.current_offering_version_id
                    WHERE e.id = student_chapter_unlocks.enrollment_id
                      AND e.student_user_id = student_chapter_unlocks.student_user_id
                      AND e.status = 'ACTIVE'
                      AND co.status = 'ACTIVE'
                      AND cov.id = student_chapter_unlocks.offering_version_id
                      AND cov.status = 'ACTIVE'
                )
            )
            ELSE FALSE
        END
    );

CREATE POLICY p_aa_student_sel ON public.assessment_attempts
    FOR SELECT TO assessment_student
    USING (student_user_id = security_internal.fn_current_verified_student_id());

CREATE POLICY p_aa_mig_sel ON public.assessment_attempts
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id())
            ELSE FALSE
        END
    );

CREATE POLICY p_aa_proc_sel ON public.assessment_attempts
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id())
            ELSE FALSE
        END
    );

CREATE POLICY p_aa_proc_ins ON public.assessment_attempts
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                student_user_id = security_internal.fn_current_verified_student_id()
                AND status = 'IN_PROGRESS'
                AND EXISTS (
                    SELECT 1
                    FROM public.course_offering_enrollments e
                    JOIN public.course_offerings co ON co.id = e.offering_id
                    JOIN public.course_offering_versions cov ON cov.id = co.current_offering_version_id
                    WHERE e.id = assessment_attempts.enrollment_id
                      AND e.student_user_id = assessment_attempts.student_user_id
                      AND e.status = 'ACTIVE'
                      AND co.status = 'ACTIVE'
                      AND cov.id = assessment_attempts.offering_version_id
                      AND cov.status = 'ACTIVE'
                )
            )
            ELSE FALSE
        END
    );

CREATE POLICY p_aa_proc_upd ON public.assessment_attempts
    FOR UPDATE TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id() AND status = 'IN_PROGRESS')
            ELSE FALSE
        END
    )
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id() AND status = 'SUBMITTED')
            ELSE FALSE
        END
    );

CREATE POLICY p_cs_student_sel ON public.coding_submissions
    FOR SELECT TO assessment_student
    USING (student_user_id = security_internal.fn_current_verified_student_id());

CREATE POLICY p_cs_mig_sel ON public.coding_submissions
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id())
            ELSE FALSE
        END
    );

CREATE POLICY p_cs_proc_sel ON public.coding_submissions
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (student_user_id = security_internal.fn_current_verified_student_id())
            ELSE FALSE
        END
    );

CREATE POLICY p_cs_proc_ins ON public.coding_submissions
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                student_user_id = security_internal.fn_current_verified_student_id()
                AND status = 'QUEUED'
                AND offering_id IS NOT NULL
                AND offering_version_id IS NOT NULL
                AND enrollment_id IS NOT NULL
                AND assessment_id IS NOT NULL
                AND EXISTS (
                    SELECT 1
                    FROM public.course_offering_enrollments e
                    JOIN public.course_offerings co ON co.id = e.offering_id
                    JOIN public.course_offering_versions cov ON cov.id = co.current_offering_version_id
                    WHERE e.id = coding_submissions.enrollment_id
                      AND e.student_user_id = coding_submissions.student_user_id
                      AND e.status = 'ACTIVE'
                      AND co.status = 'ACTIVE'
                      AND cov.id = coding_submissions.offering_version_id
                      AND cov.status = 'ACTIVE'
                )
            )
            ELSE FALSE
        END
    );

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

CREATE POLICY p_cot_student_sel ON public.course_offering_transfers
    FOR SELECT TO assessment_student
    USING (student_user_id = security_internal.fn_current_verified_student_id());

-- 11F. Tier 1 & Tier 1B Policies (Offering, Group, Enrollment, Transfer, Attempt/Submission Children)
CREATE POLICY p_coe_faculty_sel ON public.course_offering_enrollments
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offering_enrollments.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_coe_faculty_ins ON public.course_offering_enrollments
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offering_enrollments.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_coe_faculty_upd ON public.course_offering_enrollments
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offering_enrollments.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offering_enrollments.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_co_student_sel ON public.course_offerings
    FOR SELECT TO assessment_student
    USING (EXISTS (SELECT 1 FROM public.course_offering_enrollments e WHERE e.offering_id = course_offerings.id AND e.student_user_id = security_internal.fn_current_verified_student_id()));

CREATE POLICY p_co_mig_sel ON public.course_offerings
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.course_offering_enrollments e WHERE e.offering_id = course_offerings.id AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
            ELSE FALSE
        END
    );

CREATE POLICY p_co_faculty_sel ON public.course_offerings
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offerings.id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_co_faculty_upd ON public.course_offerings
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offerings.id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offerings.id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_co_proc_sel ON public.course_offerings
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.course_offering_enrollments e WHERE e.offering_id = course_offerings.id AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
            WHEN 'assessment_faculty' THEN (course_offerings.created_by_user_id = security_internal.fn_current_verified_faculty_id() AND course_offerings.created_by_role = 'FACULTY')
            ELSE FALSE
        END
    );

CREATE POLICY p_co_proc_ins ON public.course_offerings
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_faculty' THEN (course_offerings.created_by_user_id = security_internal.fn_current_verified_faculty_id() AND course_offerings.created_by_role = 'FACULTY')
            ELSE FALSE
        END
    );

-- Non-recursive Tier 1B INSERT policy for fn_create_faculty_offering (zero self-query on course_offering_faculty!)
CREATE POLICY p_cof_proc_ins ON public.course_offering_faculty
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_faculty' THEN (
                faculty_user_id = security_internal.fn_current_verified_faculty_id()
                AND assignment_source = 'CREATOR_INITIAL'
                AND assignment_role = 'PRIMARY_INSTRUCTOR'
                AND status = 'ACTIVE'
                AND EXISTS (
                    SELECT 1 FROM public.course_offerings co
                    WHERE co.id = course_offering_faculty.offering_id
                      AND co.created_by_user_id = security_internal.fn_current_verified_faculty_id()
                      AND co.created_by_role = 'FACULTY'
                )
            )
            ELSE FALSE
        END
    );

CREATE POLICY p_cov_student_sel ON public.course_offering_versions
    FOR SELECT TO assessment_student
    USING (EXISTS (SELECT 1 FROM public.course_offering_enrollments e WHERE e.offering_id = course_offering_versions.offering_id AND e.student_user_id = security_internal.fn_current_verified_student_id()));

CREATE POLICY p_cov_mig_sel ON public.course_offering_versions
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.course_offering_enrollments e WHERE e.offering_id = course_offering_versions.offering_id AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
            ELSE FALSE
        END
    );

CREATE POLICY p_cov_faculty_sel ON public.course_offering_versions
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offering_versions.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_cov_proc_sel ON public.course_offering_versions
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.course_offering_enrollments e WHERE e.offering_id = course_offering_versions.offering_id AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
            ELSE FALSE
        END
    );

CREATE POLICY p_cov_proc_ins ON public.course_offering_versions
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_faculty' THEN (
                assignment_sequence = 1
                AND EXISTS (
                    SELECT 1 FROM public.course_offerings co
                    WHERE co.id = course_offering_versions.offering_id
                      AND co.created_by_user_id = security_internal.fn_current_verified_faculty_id()
                      AND co.created_by_role = 'FACULTY'
                )
            )
            ELSE FALSE
        END
    );

CREATE POLICY p_cogm_faculty_sel ON public.course_offering_group_mappings
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offering_group_mappings.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));
CREATE POLICY p_cogm_faculty_ins ON public.course_offering_group_mappings
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offering_group_mappings.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));
CREATE POLICY p_cogm_faculty_upd ON public.course_offering_group_mappings
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offering_group_mappings.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = course_offering_group_mappings.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_sgm_faculty_sel ON public.student_group_members
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_group_mappings cogm JOIN public.course_offering_faculty cof ON cof.offering_id = cogm.offering_id WHERE cogm.group_id = student_group_members.group_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_coes_student_sel ON public.course_offering_enrollment_sources
    FOR SELECT TO assessment_student
    USING (EXISTS (SELECT 1 FROM public.course_offering_enrollments e WHERE e.id = course_offering_enrollment_sources.enrollment_id AND e.student_user_id = security_internal.fn_current_verified_student_id()));
CREATE POLICY p_coes_faculty_sel ON public.course_offering_enrollment_sources
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_enrollments e JOIN public.course_offering_faculty cof ON cof.offering_id = e.offering_id WHERE e.id = course_offering_enrollment_sources.enrollment_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));
CREATE POLICY p_coes_faculty_ins ON public.course_offering_enrollment_sources
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_offering_enrollments e JOIN public.course_offering_faculty cof ON cof.offering_id = e.offering_id WHERE e.id = course_offering_enrollment_sources.enrollment_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));
CREATE POLICY p_coes_faculty_upd ON public.course_offering_enrollment_sources
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_enrollments e JOIN public.course_offering_faculty cof ON cof.offering_id = e.offering_id WHERE e.id = course_offering_enrollment_sources.enrollment_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_offering_enrollments e JOIN public.course_offering_faculty cof ON cof.offering_id = e.offering_id WHERE e.id = course_offering_enrollment_sources.enrollment_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

-- Joint source+destination Faculty transfer isolation
CREATE POLICY p_cot_faculty_sel ON public.course_offering_transfers
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (SELECT 1 FROM public.course_offering_faculty cof_src WHERE cof_src.offering_id = course_offering_transfers.from_offering_id AND cof_src.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof_src.status = 'ACTIVE')
        AND EXISTS (SELECT 1 FROM public.course_offering_faculty cof_dst WHERE cof_dst.offering_id = course_offering_transfers.to_offering_id AND cof_dst.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof_dst.status = 'ACTIVE')
    );

CREATE POLICY p_cot_faculty_ins ON public.course_offering_transfers
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        initiated_by_user_id = security_internal.fn_current_verified_faculty_id()
        AND EXISTS (SELECT 1 FROM public.course_offering_faculty cof_src WHERE cof_src.offering_id = course_offering_transfers.from_offering_id AND cof_src.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof_src.status = 'ACTIVE')
        AND EXISTS (SELECT 1 FROM public.course_offering_faculty cof_dst WHERE cof_dst.offering_id = course_offering_transfers.to_offering_id AND cof_dst.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof_dst.status = 'ACTIVE')
    );

CREATE POLICY p_cd_student_sel ON public.chapter_deadlines
    FOR SELECT TO assessment_student
    USING (EXISTS (SELECT 1 FROM public.course_offering_enrollments e WHERE e.offering_id = chapter_deadlines.offering_id AND e.student_user_id = security_internal.fn_current_verified_student_id()));
CREATE POLICY p_cd_proc_sel ON public.chapter_deadlines
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.course_offering_enrollments e WHERE e.offering_id = chapter_deadlines.offering_id AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
            ELSE FALSE
        END
    );
CREATE POLICY p_cd_faculty_sel ON public.chapter_deadlines
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = chapter_deadlines.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));
CREATE POLICY p_cd_faculty_ins ON public.chapter_deadlines
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = chapter_deadlines.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));
CREATE POLICY p_cd_faculty_upd ON public.chapter_deadlines
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = chapter_deadlines.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = chapter_deadlines.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_cdh_faculty_sel ON public.chapter_deadline_history
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.chapter_deadlines cd JOIN public.course_offering_faculty cof ON cof.offering_id = cd.offering_id WHERE cd.id = chapter_deadline_history.chapter_deadline_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));
CREATE POLICY p_cdh_faculty_ins ON public.chapter_deadline_history
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.chapter_deadlines cd JOIN public.course_offering_faculty cof ON cof.offering_id = cd.offering_id WHERE cd.id = chapter_deadline_history.chapter_deadline_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_scu_faculty_sel ON public.student_chapter_unlocks
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = student_chapter_unlocks.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_aa_faculty_sel ON public.assessment_attempts
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = assessment_attempts.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_ans_student_sel ON public.attempt_answers
    FOR SELECT TO assessment_student
    USING (EXISTS (SELECT 1 FROM public.assessment_attempts aa WHERE aa.id = attempt_answers.attempt_id AND aa.student_user_id = security_internal.fn_current_verified_student_id()));
CREATE POLICY p_ans_mig_sel ON public.attempt_answers
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.assessment_attempts aa WHERE aa.id = attempt_answers.attempt_id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
            ELSE FALSE
        END
    );
CREATE POLICY p_ans_proc_sel ON public.attempt_answers
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.assessment_attempts aa WHERE aa.id = attempt_answers.attempt_id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
            ELSE FALSE
        END
    );
CREATE POLICY p_ans_proc_ins ON public.attempt_answers
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.assessment_attempts aa WHERE aa.id = attempt_answers.attempt_id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
            ELSE FALSE
        END
    );
CREATE POLICY p_ans_faculty_sel ON public.attempt_answers
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.assessment_attempts aa JOIN public.course_offering_faculty cof ON cof.offering_id = aa.offering_id WHERE aa.id = attempt_answers.attempt_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_aaa_student_sel ON public.assessment_attempt_adjustments
    FOR SELECT TO assessment_student
    USING (EXISTS (SELECT 1 FROM public.assessment_attempts aa WHERE aa.id = assessment_attempt_adjustments.attempt_id AND aa.student_user_id = security_internal.fn_current_verified_student_id()));
CREATE POLICY p_aaa_faculty_sel ON public.assessment_attempt_adjustments
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.assessment_attempts aa JOIN public.course_offering_faculty cof ON cof.offering_id = aa.offering_id WHERE aa.id = assessment_attempt_adjustments.attempt_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_cs_faculty_sel ON public.coding_submissions
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_offering_faculty cof WHERE cof.offering_id = coding_submissions.offering_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_cr_mig_sel ON public.coding_test_case_results
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (is_public = TRUE AND EXISTS (SELECT 1 FROM public.coding_submissions cs WHERE cs.id = coding_test_case_results.submission_id AND cs.student_user_id = security_internal.fn_current_verified_student_id()))
            ELSE FALSE
        END
    );
CREATE POLICY p_cr_faculty_sel ON public.coding_test_case_results
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.coding_submissions cs JOIN public.course_offering_faculty cof ON cof.offering_id = cs.offering_id WHERE cs.id = coding_test_case_results.submission_id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'));

CREATE POLICY p_ej_proc_sel ON public.execution_jobs
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.coding_submissions cs WHERE cs.id = execution_jobs.submission_id AND cs.student_user_id = security_internal.fn_current_verified_student_id())
            ELSE FALSE
        END
    );
CREATE POLICY p_ej_proc_ins ON public.execution_jobs
    FOR INSERT TO assessment_proc_owner
    WITH CHECK (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                status = 'PENDING'
                AND cancel_requested = FALSE
                AND EXISTS (SELECT 1 FROM public.coding_submissions cs WHERE cs.id = execution_jobs.submission_id AND cs.student_user_id = security_internal.fn_current_verified_student_id())
            )
            ELSE FALSE
        END
    );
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

-- 11G. Tier 2A..2E Master Curriculum & AI Policies (Acyclic DAG)
-- course_versions (Tier 2A)
CREATE POLICY p_cv_student_sel ON public.course_versions
    FOR SELECT TO assessment_student
    USING (
        status = 'PUBLISHED' AND (
            EXISTS (SELECT 1 FROM public.course_offerings o JOIN public.course_offering_versions cov ON cov.id = o.current_offering_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE cov.course_version_id = course_versions.id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
            OR EXISTS (SELECT 1 FROM public.assessment_attempts aa WHERE aa.course_version_id = course_versions.id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
        )
    );
CREATE POLICY p_cv_mig_sel ON public.course_versions
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (status = 'PUBLISHED' AND EXISTS (SELECT 1 FROM public.course_offerings o JOIN public.course_offering_versions cov ON cov.id = o.current_offering_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE cov.course_version_id = course_versions.id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE'))
            ELSE FALSE
        END
    );
CREATE POLICY p_cv_faculty_sel ON public.course_versions
    FOR SELECT TO assessment_faculty
    USING (status = 'PUBLISHED' OR EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = course_versions.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_cv_faculty_upd ON public.course_versions
    FOR UPDATE TO assessment_faculty
    USING (status = 'DRAFT' AND EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = course_versions.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))
    WITH CHECK (status = 'DRAFT' AND EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = course_versions.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_cv_proc_sel ON public.course_versions
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (status = 'PUBLISHED' AND EXISTS (SELECT 1 FROM public.course_offerings o JOIN public.course_offering_versions cov ON cov.id = o.current_offering_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE cov.course_version_id = course_versions.id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE'))
            WHEN 'assessment_faculty' THEN (status = 'PUBLISHED' AND EXISTS (SELECT 1 FROM public.users u WHERE u.id = security_internal.fn_current_verified_faculty_id() AND u.role = 'FACULTY' AND u.status = 'ACTIVE'))
            ELSE FALSE
        END
    );

-- courses (Tier 2B)
CREATE POLICY p_courses_student_sel ON public.courses
    FOR SELECT TO assessment_student
    USING (
        EXISTS (SELECT 1 FROM public.course_offerings o JOIN public.course_offering_versions cov ON cov.id = o.current_offering_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id JOIN public.course_versions cv ON cv.id = cov.course_version_id WHERE o.course_id = courses.id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
        OR EXISTS (SELECT 1 FROM public.assessment_attempts aa JOIN public.course_versions cv ON cv.id = aa.course_version_id WHERE cv.course_id = courses.id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
    );
CREATE POLICY p_courses_mig_sel ON public.courses
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.course_offerings o JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE o.course_id = courses.id AND o.status = 'ACTIVE' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
            ELSE FALSE
        END
    );
CREATE POLICY p_courses_faculty_sel ON public.courses
    FOR SELECT TO assessment_faculty
    USING (
        EXISTS (SELECT 1 FROM public.course_versions cv WHERE cv.course_id = courses.id AND cv.status = 'PUBLISHED')
        OR EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = courses.id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE')
    );
CREATE POLICY p_courses_proc_sel ON public.courses
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.course_offerings o JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE o.course_id = courses.id AND o.status = 'ACTIVE' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
            WHEN 'assessment_faculty' THEN EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.users u ON u.id = security_internal.fn_current_verified_faculty_id() WHERE cv.course_id = courses.id AND cv.status = 'PUBLISHED' AND u.role = 'FACULTY' AND u.status = 'ACTIVE')
            ELSE FALSE
        END
    );

-- chapters (Tier 2B — uses aa.chapter_id so chapters never queries assessments)
CREATE POLICY p_chapters_student_sel ON public.chapters
    FOR SELECT TO assessment_student
    USING (
        EXISTS (SELECT 1 FROM public.course_offerings o JOIN public.course_offering_versions cov ON cov.id = o.current_offering_version_id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE cov.course_version_id = chapters.course_version_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
        OR EXISTS (SELECT 1 FROM public.assessment_attempts aa WHERE aa.chapter_id = chapters.id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
    );
CREATE POLICY p_chapters_mig_sel ON public.chapters
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.course_offerings o JOIN public.course_offering_versions cov ON cov.id = o.current_offering_version_id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE cov.course_version_id = chapters.course_version_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (chapters.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = chapters.id OR scu.chapter_lineage_id = chapters.lineage_id))))
            ELSE FALSE
        END
    );
CREATE POLICY p_chapters_proc_sel ON public.chapters
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.course_offerings o JOIN public.course_offering_versions cov ON cov.id = o.current_offering_version_id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE cov.course_version_id = chapters.course_version_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE')
            ELSE FALSE
        END
    );
CREATE POLICY p_chapters_faculty_sel ON public.chapters
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_versions cv WHERE cv.id = chapters.course_version_id AND (cv.status = 'PUBLISHED' OR EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = cv.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))));
CREATE POLICY p_chapters_faculty_ins ON public.chapters
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cv.id = chapters.course_version_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_chapters_faculty_upd ON public.chapters
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cv.id = chapters.course_version_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cv.id = chapters.course_version_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_chapters_faculty_del ON public.chapters
    FOR DELETE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cv.id = chapters.course_version_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));

-- lessons & learning_materials (Tier 2C / 2D)
CREATE POLICY p_lessons_student_sel ON public.lessons
    FOR SELECT TO assessment_student
    USING (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_offering_versions cov ON cov.course_version_id = cv.id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE c.id = lessons.chapter_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id)))));
CREATE POLICY p_lessons_faculty_sel ON public.lessons
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id WHERE c.id = lessons.chapter_id AND (cv.status = 'PUBLISHED' OR EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = cv.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))));
CREATE POLICY p_lessons_faculty_ins ON public.lessons
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE c.id = lessons.chapter_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_lessons_faculty_upd ON public.lessons
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE c.id = lessons.chapter_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE c.id = lessons.chapter_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_lessons_faculty_del ON public.lessons
    FOR DELETE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE c.id = lessons.chapter_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));

CREATE POLICY p_lm_student_sel ON public.learning_materials
    FOR SELECT TO assessment_student
    USING (EXISTS (SELECT 1 FROM public.lessons l JOIN public.chapters c ON c.id = l.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_offering_versions cov ON cov.course_version_id = cv.id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE l.id = learning_materials.lesson_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id)))));
CREATE POLICY p_lm_faculty_sel ON public.learning_materials
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.lessons l JOIN public.chapters c ON c.id = l.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id WHERE l.id = learning_materials.lesson_id AND (cv.status = 'PUBLISHED' OR EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = cv.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))));
CREATE POLICY p_lm_faculty_ins ON public.learning_materials
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.lessons l JOIN public.chapters c ON c.id = l.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE l.id = learning_materials.lesson_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_lm_faculty_upd ON public.learning_materials
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.lessons l JOIN public.chapters c ON c.id = l.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE l.id = learning_materials.lesson_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.lessons l JOIN public.chapters c ON c.id = l.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE l.id = learning_materials.lesson_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_lm_faculty_del ON public.learning_materials
    FOR DELETE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.lessons l JOIN public.chapters c ON c.id = l.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE l.id = learning_materials.lesson_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));

-- assessments & assessment_questions (Tier 2C / 2D)
CREATE POLICY p_assessments_student_sel ON public.assessments
    FOR SELECT TO assessment_student
    USING (
        EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_offering_versions cov ON cov.course_version_id = cv.id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE c.id = assessments.chapter_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
        OR EXISTS (SELECT 1 FROM public.assessment_attempts aa WHERE aa.assessment_id = assessments.id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
    );
CREATE POLICY p_assessments_mig_sel ON public.assessments
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_offering_versions cov ON cov.course_version_id = c.course_version_id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE c.id = assessments.chapter_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
                OR EXISTS (SELECT 1 FROM public.assessment_attempts aa WHERE aa.assessment_id = assessments.id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
            )
            ELSE FALSE
        END
    );
CREATE POLICY p_assessments_proc_sel ON public.assessments
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_offering_versions cov ON cov.course_version_id = c.course_version_id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE c.id = assessments.chapter_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
            ELSE FALSE
        END
    );
CREATE POLICY p_assessments_faculty_sel ON public.assessments
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_versions cv WHERE cv.id = assessments.course_version_id AND (cv.status = 'PUBLISHED' OR EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = cv.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))));
CREATE POLICY p_assessments_faculty_ins ON public.assessments
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cv.id = assessments.course_version_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_assessments_faculty_upd ON public.assessments
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cv.id = assessments.course_version_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cv.id = assessments.course_version_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_assessments_faculty_del ON public.assessments
    FOR DELETE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cv.id = assessments.course_version_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));

CREATE POLICY p_aq_student_sel ON public.assessment_questions
    FOR SELECT TO assessment_student
    USING (
        EXISTS (SELECT 1 FROM public.assessments a JOIN public.chapters c ON c.id = a.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_offering_versions cov ON cov.course_version_id = cv.id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE a.id = assessment_questions.assessment_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
        OR EXISTS (SELECT 1 FROM public.attempt_answers ans JOIN public.assessment_attempts aa ON aa.id = ans.attempt_id WHERE ans.question_id = assessment_questions.id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
    );
CREATE POLICY p_aq_mig_sel ON public.assessment_questions
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                EXISTS (SELECT 1 FROM public.assessments a JOIN public.chapters c ON c.id = a.chapter_id JOIN public.course_offering_versions cov ON cov.course_version_id = c.course_version_id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE a.id = assessment_questions.assessment_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
                OR EXISTS (SELECT 1 FROM public.attempt_answers ans JOIN public.assessment_attempts aa ON aa.id = ans.attempt_id WHERE ans.question_id = assessment_questions.id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
            )
            ELSE FALSE
        END
    );
CREATE POLICY p_aq_proc_sel ON public.assessment_questions
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.assessments a JOIN public.chapters c ON c.id = a.chapter_id JOIN public.course_offering_versions cov ON cov.course_version_id = c.course_version_id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE a.id = assessment_questions.assessment_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
            ELSE FALSE
        END
    );
CREATE POLICY p_aq_faculty_sel ON public.assessment_questions
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.assessments a JOIN public.course_versions cv ON cv.id = a.course_version_id WHERE a.id = assessment_questions.assessment_id AND (cv.status = 'PUBLISHED' OR EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = cv.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))));
CREATE POLICY p_aq_faculty_ins ON public.assessment_questions
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.assessments a JOIN public.course_versions cv ON cv.id = a.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE a.id = assessment_questions.assessment_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_aq_faculty_upd ON public.assessment_questions
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.assessments a JOIN public.course_versions cv ON cv.id = a.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE a.id = assessment_questions.assessment_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.assessments a JOIN public.course_versions cv ON cv.id = a.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE a.id = assessment_questions.assessment_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_aq_faculty_del ON public.assessment_questions
    FOR DELETE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.assessments a JOIN public.course_versions cv ON cv.id = a.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE a.id = assessment_questions.assessment_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));

-- question_options (Tier 2E)
CREATE POLICY p_qo_mig_sel ON public.question_options
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (
                is_active = TRUE AND (
                    EXISTS (SELECT 1 FROM public.assessment_questions aq JOIN public.assessments a ON a.id = aq.assessment_id JOIN public.chapters c ON c.id = a.chapter_id JOIN public.course_offering_versions cov ON cov.course_version_id = c.course_version_id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE aq.id = question_options.question_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
                    OR EXISTS (SELECT 1 FROM public.attempt_answers ans JOIN public.assessment_attempts aa ON aa.id = ans.attempt_id WHERE ans.question_id = question_options.question_id AND aa.student_user_id = security_internal.fn_current_verified_student_id())
                )
            )
            ELSE FALSE
        END
    );
CREATE POLICY p_qo_proc_sel ON public.question_options
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.assessment_questions aq JOIN public.assessments a ON a.id = aq.assessment_id JOIN public.chapters c ON c.id = a.chapter_id JOIN public.course_offering_versions cov ON cov.course_version_id = c.course_version_id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE aq.id = question_options.question_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
            ELSE FALSE
        END
    );
CREATE POLICY p_qo_faculty_sel ON public.question_options
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.assessment_questions aq JOIN public.assessments a ON a.id = aq.assessment_id JOIN public.course_versions cv ON cv.id = a.course_version_id WHERE aq.id = question_options.question_id AND (cv.status = 'PUBLISHED' OR EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = cv.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))));
CREATE POLICY p_qo_faculty_ins ON public.question_options
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.assessment_questions aq JOIN public.assessments a ON a.id = aq.assessment_id JOIN public.course_versions cv ON cv.id = a.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE aq.id = question_options.question_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_qo_faculty_upd ON public.question_options
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.assessment_questions aq JOIN public.assessments a ON a.id = aq.assessment_id JOIN public.course_versions cv ON cv.id = a.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE aq.id = question_options.question_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.assessment_questions aq JOIN public.assessments a ON a.id = aq.assessment_id JOIN public.course_versions cv ON cv.id = a.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE aq.id = question_options.question_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_qo_faculty_del ON public.question_options
    FOR DELETE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.assessment_questions aq JOIN public.assessments a ON a.id = aq.assessment_id JOIN public.course_versions cv ON cv.id = a.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE aq.id = question_options.question_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));

-- coding_problems & coding_test_cases (Tier 2D / 2E)
CREATE POLICY p_cp_student_sel ON public.coding_problems
    FOR SELECT TO assessment_student
    USING (
        EXISTS (SELECT 1 FROM public.assessments a JOIN public.chapters c ON c.id = a.chapter_id JOIN public.course_offering_versions cov ON cov.course_version_id = c.course_version_id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE a.coding_problem_id = coding_problems.id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
        OR EXISTS (SELECT 1 FROM public.coding_submissions cs WHERE cs.problem_id = coding_problems.id AND cs.student_user_id = security_internal.fn_current_verified_student_id())
    );
CREATE POLICY p_cp_mig_sel ON public.coding_problems
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.assessments a JOIN public.chapters c ON c.id = a.chapter_id JOIN public.course_offering_versions cov ON cov.course_version_id = c.course_version_id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE a.coding_problem_id = coding_problems.id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
            ELSE FALSE
        END
    );
CREATE POLICY p_cp_proc_sel ON public.coding_problems
    FOR SELECT TO assessment_proc_owner
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN EXISTS (SELECT 1 FROM public.assessments a JOIN public.chapters c ON c.id = a.chapter_id JOIN public.course_offering_versions cov ON cov.course_version_id = c.course_version_id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE a.coding_problem_id = coding_problems.id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id))))
            ELSE FALSE
        END
    );
CREATE POLICY p_cp_faculty_sel ON public.coding_problems
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id WHERE c.id = coding_problems.chapter_id AND (cv.status = 'PUBLISHED' OR EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = cv.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))));
CREATE POLICY p_cp_faculty_ins ON public.coding_problems
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE c.id = coding_problems.chapter_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_cp_faculty_upd ON public.coding_problems
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE c.id = coding_problems.chapter_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE c.id = coding_problems.chapter_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_cp_faculty_del ON public.coding_problems
    FOR DELETE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.chapters c JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE c.id = coding_problems.chapter_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));

CREATE POLICY p_tc_mig_sel ON public.coding_test_cases
    FOR SELECT TO assessment_migrator
    USING (
        CASE SESSION_USER::TEXT
            WHEN 'assessment_student' THEN (is_public = TRUE AND EXISTS (SELECT 1 FROM public.coding_problems cp JOIN public.assessments a ON a.coding_problem_id = cp.id JOIN public.chapters c ON c.id = a.chapter_id JOIN public.course_offering_versions cov ON cov.course_version_id = c.course_version_id JOIN public.course_offerings o ON o.current_offering_version_id = cov.id JOIN public.course_versions cv ON cv.id = cov.course_version_id JOIN public.course_offering_enrollments e ON e.offering_id = o.id WHERE cp.id = coding_test_cases.problem_id AND o.status = 'ACTIVE' AND cov.status = 'ACTIVE' AND cv.status = 'PUBLISHED' AND e.student_user_id = security_internal.fn_current_verified_student_id() AND e.status = 'ACTIVE' AND (c.chapter_order = 1 OR EXISTS (SELECT 1 FROM public.student_chapter_unlocks scu WHERE scu.enrollment_id = e.id AND (scu.chapter_id = c.id OR scu.chapter_lineage_id = c.lineage_id)))))
            ELSE FALSE
        END
    );
CREATE POLICY p_tc_faculty_sel ON public.coding_test_cases
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.coding_problems cp JOIN public.chapters c ON c.id = cp.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id WHERE cp.id = coding_test_cases.problem_id AND (cv.status = 'PUBLISHED' OR EXISTS (SELECT 1 FROM public.course_edit_permissions cep WHERE cep.course_id = cv.course_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE') OR EXISTS (SELECT 1 FROM public.assessments a JOIN public.course_offering_versions cov ON cov.course_version_id = a.course_version_id JOIN public.course_offering_faculty cof ON cof.offering_id = cov.offering_id WHERE a.coding_problem_id = cp.id AND cof.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cof.status = 'ACTIVE'))));
CREATE POLICY p_tc_faculty_ins ON public.coding_test_cases
    FOR INSERT TO assessment_faculty
    WITH CHECK (EXISTS (SELECT 1 FROM public.coding_problems cp JOIN public.chapters c ON c.id = cp.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cp.id = coding_test_cases.problem_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_tc_faculty_upd ON public.coding_test_cases
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.coding_problems cp JOIN public.chapters c ON c.id = cp.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cp.id = coding_test_cases.problem_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.coding_problems cp JOIN public.chapters c ON c.id = cp.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cp.id = coding_test_cases.problem_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_tc_faculty_del ON public.coding_test_cases
    FOR DELETE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.coding_problems cp JOIN public.chapters c ON c.id = cp.chapter_id JOIN public.course_versions cv ON cv.id = c.course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cp.id = coding_test_cases.problem_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));

-- AI Generation Faculty Policies (Tier 2C / 2D / 2E)
CREATE POLICY p_aigj_faculty_sel ON public.ai_generation_jobs
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cv.id = ai_generation_jobs.target_course_version_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_aigj_faculty_ins ON public.ai_generation_jobs
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        requested_by_user_id = security_internal.fn_current_verified_faculty_id()
        AND EXISTS (SELECT 1 FROM public.course_versions cv JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE cv.id = ai_generation_jobs.target_course_version_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE')
    );

CREATE POLICY p_aigp_faculty_sel ON public.ai_generation_proposals
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.ai_generation_jobs aj JOIN public.course_versions cv ON cv.id = aj.target_course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE aj.id = ai_generation_proposals.job_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_aigp_faculty_upd ON public.ai_generation_proposals
    FOR UPDATE TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.ai_generation_jobs aj JOIN public.course_versions cv ON cv.id = aj.target_course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE aj.id = ai_generation_proposals.job_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'))
    WITH CHECK (EXISTS (SELECT 1 FROM public.ai_generation_jobs aj JOIN public.course_versions cv ON cv.id = aj.target_course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE aj.id = ai_generation_proposals.job_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));

CREATE POLICY p_aprh_faculty_sel ON public.ai_proposal_review_history
    FOR SELECT TO assessment_faculty
    USING (EXISTS (SELECT 1 FROM public.ai_generation_proposals ap JOIN public.ai_generation_jobs aj ON aj.id = ap.job_id JOIN public.course_versions cv ON cv.id = aj.target_course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE ap.id = ai_proposal_review_history.proposal_id AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE'));
CREATE POLICY p_aprh_faculty_ins ON public.ai_proposal_review_history
    FOR INSERT TO assessment_faculty
    WITH CHECK (
        reviewer_user_id = security_internal.fn_current_verified_faculty_id()
        AND EXISTS (SELECT 1 FROM public.ai_generation_proposals ap JOIN public.ai_generation_jobs aj ON aj.id = ap.job_id JOIN public.course_versions cv ON cv.id = aj.target_course_version_id JOIN public.course_edit_permissions cep ON cep.course_id = cv.course_id WHERE ap.id = ai_proposal_review_history.proposal_id AND cv.status = 'DRAFT' AND cep.faculty_user_id = security_internal.fn_current_verified_faculty_id() AND cep.status = 'ACTIVE')
    );
