-- Permanent platform-wide assessment content revision tracking and 3-way conflict resolution.
-- Not applied automatically to local databases without separate authorization.

ALTER TABLE public.assessments
    ADD COLUMN content_revision BIGINT NOT NULL DEFAULT 1;

ALTER TABLE public.coding_problems
    ADD COLUMN content_revision BIGINT NOT NULL DEFAULT 1;

UPDATE public.coding_problems cp
SET content_revision = GREATEST(
    1,
    COALESCE((SELECT MAX(r.revision_number) FROM public.coding_assessment_revisions r WHERE r.problem_id = cp.id), 1)
);

ALTER TABLE public.coding_assessment_repair_proposals
    ALTER COLUMN status TYPE VARCHAR(30),
    ADD COLUMN base_revision_number BIGINT,
    ADD COLUMN base_snapshot JSONB,
    ADD COLUMN conflict_report JSONB;

DO $$
DECLARE
    con_name TEXT;
BEGIN
    SELECT c.conname INTO con_name
    FROM pg_constraint c
    WHERE c.conrelid = 'public.coding_assessment_repair_proposals'::regclass
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) LIKE '%status%'
      AND c.conname <> 'chk_car_resolution'
    LIMIT 1;
    IF con_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE public.coding_assessment_repair_proposals DROP CONSTRAINT %I', con_name);
    END IF;
END $$;

ALTER TABLE public.coding_assessment_repair_proposals
    DROP CONSTRAINT IF EXISTS chk_car_resolution;

ALTER TABLE public.coding_assessment_repair_proposals
    ADD CONSTRAINT chk_car_status CHECK (status IN (
        'PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED',
        'ACCEPTED', 'REJECTED', 'SUPERSEDED'
    )),
    ADD CONSTRAINT chk_car_resolution CHECK (
        (status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED') AND resolved_at IS NULL)
        OR (status IN ('ACCEPTED', 'REJECTED', 'SUPERSEDED') AND resolved_at IS NOT NULL)
    );

DROP INDEX IF EXISTS public.ux_car_one_pending_problem;
CREATE UNIQUE INDEX ux_car_one_pending_problem
    ON public.coding_assessment_repair_proposals(problem_id)
    WHERE status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED');

CREATE OR REPLACE FUNCTION public.fn_trg_protect_coding_repair_proposal()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    IF NEW.id <> OLD.id OR NEW.problem_id <> OLD.problem_id OR NEW.base_updated_at <> OLD.base_updated_at
       OR NEW.base_revision_number IS DISTINCT FROM OLD.base_revision_number
       OR NEW.base_snapshot IS DISTINCT FROM OLD.base_snapshot
       OR NEW.correction_scope <> OLD.correction_scope OR NEW.source <> OLD.source
       OR NEW.proposed_snapshot <> OLD.proposed_snapshot OR NEW.changed_fields <> OLD.changed_fields
       OR NEW.created_by_user_id <> OLD.created_by_user_id OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'Repair proposal snapshot is immutable' USING ERRCODE = '42501';
    END IF;
    IF OLD.status NOT IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED') THEN
        RAISE EXCEPTION 'Repair proposal may only be resolved once' USING ERRCODE = '42501';
    END IF;
    IF NEW.status IN ('ACCEPTED', 'REJECTED', 'SUPERSEDED') AND NEW.resolved_at IS NULL THEN
        RAISE EXCEPTION 'Resolved repair proposal must record resolved_at' USING ERRCODE = '42501';
    END IF;
    IF NEW.status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED') AND NEW.resolved_at IS NOT NULL THEN
        RAISE EXCEPTION 'Active repair proposal must not have resolved_at' USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;

-- Platform-wide assessment revision history and proposals for QUIZ (SINGLE_CHOICE / MULTIPLE_CHOICE) & all assessments.
CREATE TABLE public.assessment_revisions (
    id UUID PRIMARY KEY,
    assessment_id UUID NOT NULL REFERENCES public.assessments(id) ON DELETE RESTRICT,
    course_version_id UUID NOT NULL REFERENCES public.course_versions(id) ON DELETE RESTRICT,
    assessment_type VARCHAR(30) NOT NULL,
    revision_number BIGINT NOT NULL CHECK (revision_number > 0),
    source VARCHAR(30) NOT NULL CHECK (source IN ('AI', 'MANUAL', 'REGENERATION', 'RESTORE', 'IMPORT')),
    changed_fields JSONB NOT NULL,
    snapshot JSONB NOT NULL,
    actor_user_id UUID NOT NULL REFERENCES public.users(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    UNIQUE(assessment_id, revision_number)
);
CREATE INDEX ix_arv_assessment_revision ON public.assessment_revisions(assessment_id, revision_number DESC);

CREATE TABLE public.assessment_repair_proposals (
    id UUID PRIMARY KEY,
    assessment_id UUID NOT NULL REFERENCES public.assessments(id) ON DELETE RESTRICT,
    base_revision_number BIGINT NOT NULL,
    base_updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    source VARCHAR(30) NOT NULL CHECK (source IN ('AI', 'MANUAL', 'REGENERATION')),
    status VARCHAR(30) NOT NULL CHECK (status IN (
        'PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED',
        'ACCEPTED', 'REJECTED', 'SUPERSEDED'
    )),
    base_snapshot JSONB NOT NULL,
    proposed_snapshot JSONB NOT NULL,
    changed_fields JSONB NOT NULL,
    conflict_report JSONB,
    created_by_user_id UUID NOT NULL REFERENCES public.users(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    resolved_by_user_id UUID REFERENCES public.users(id),
    resolved_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT chk_arp_resolution CHECK (
        (status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED') AND resolved_at IS NULL)
        OR (status IN ('ACCEPTED', 'REJECTED', 'SUPERSEDED') AND resolved_at IS NOT NULL)
    )
);
CREATE UNIQUE INDEX ux_arp_one_active_assessment
    ON public.assessment_repair_proposals(assessment_id)
    WHERE status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED');
CREATE INDEX ix_arp_assessment_created ON public.assessment_repair_proposals(assessment_id, created_at DESC);

REVOKE ALL ON public.assessment_revisions, public.assessment_repair_proposals
    FROM PUBLIC, assessment_student, assessment_faculty, assessment_worker, assessment_proc_owner;
GRANT SELECT, INSERT ON public.assessment_revisions TO assessment_app;
GRANT SELECT, INSERT, UPDATE ON public.assessment_repair_proposals TO assessment_app;

ALTER TABLE public.assessment_revisions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.assessment_revisions FORCE ROW LEVEL SECURITY;
ALTER TABLE public.assessment_repair_proposals ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.assessment_repair_proposals FORCE ROW LEVEL SECURITY;

CREATE POLICY p_arv_app_sel ON public.assessment_revisions FOR SELECT TO assessment_app USING (TRUE);
CREATE POLICY p_arv_app_ins ON public.assessment_revisions FOR INSERT TO assessment_app WITH CHECK (TRUE);
CREATE POLICY p_arp_app_sel ON public.assessment_repair_proposals FOR SELECT TO assessment_app USING (TRUE);
CREATE POLICY p_arp_app_ins ON public.assessment_repair_proposals FOR INSERT TO assessment_app WITH CHECK (TRUE);
CREATE POLICY p_arp_app_upd ON public.assessment_repair_proposals FOR UPDATE TO assessment_app USING (TRUE) WITH CHECK (TRUE);

CREATE FUNCTION public.fn_trg_protect_assessment_revision()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    RAISE EXCEPTION 'Assessment revision snapshot is immutable' USING ERRCODE = '42501';
END;
$$;
CREATE TRIGGER trg_protect_assessment_revision BEFORE UPDATE ON public.assessment_revisions
FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_assessment_revision();

CREATE FUNCTION public.fn_trg_protect_assessment_repair_proposal()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    IF NEW.id <> OLD.id OR NEW.assessment_id <> OLD.assessment_id
       OR NEW.base_revision_number <> OLD.base_revision_number
       OR NEW.base_updated_at <> OLD.base_updated_at
       OR NEW.source <> OLD.source
       OR NEW.base_snapshot <> OLD.base_snapshot
       OR NEW.proposed_snapshot <> OLD.proposed_snapshot
       OR NEW.changed_fields <> OLD.changed_fields
       OR NEW.created_by_user_id <> OLD.created_by_user_id
       OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'Assessment repair proposal snapshot is immutable' USING ERRCODE = '42501';
    END IF;
    IF OLD.status NOT IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED') THEN
        RAISE EXCEPTION 'Assessment repair proposal may only be resolved once' USING ERRCODE = '42501';
    END IF;
    IF NEW.status IN ('ACCEPTED', 'REJECTED', 'SUPERSEDED') AND NEW.resolved_at IS NULL THEN
        RAISE EXCEPTION 'Resolved assessment repair proposal must record resolved_at' USING ERRCODE = '42501';
    END IF;
    IF NEW.status IN ('PENDING', 'STALE', 'REBASE_AVAILABLE', 'CONFLICT_REVIEW_REQUIRED') AND NEW.resolved_at IS NOT NULL THEN
        RAISE EXCEPTION 'Active assessment repair proposal must not have resolved_at' USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_protect_assessment_repair_proposal BEFORE UPDATE ON public.assessment_repair_proposals
FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_assessment_repair_proposal();
