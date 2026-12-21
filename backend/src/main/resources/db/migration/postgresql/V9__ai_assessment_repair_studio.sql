-- Proposal-first repair history.  This migration is intentionally not executed by this change.
CREATE TABLE public.coding_assessment_repair_proposals (
    id UUID PRIMARY KEY,
    problem_id UUID NOT NULL REFERENCES public.coding_problems(id) ON DELETE RESTRICT,
    base_updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    correction_scope VARCHAR(30) NOT NULL CHECK (correction_scope IN ('STARTER_CODE','REFERENCE_SOLUTION','PUBLIC_TEST_CASES','HIDDEN_TEST_CASES','PROBLEM_STATEMENT','ENTIRE_ASSESSMENT')),
    source VARCHAR(20) NOT NULL CHECK (source IN ('AI','MANUAL','REGENERATION')),
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING','ACCEPTED','REJECTED')),
    proposed_snapshot JSONB NOT NULL,
    changed_fields JSONB NOT NULL,
    created_by_user_id UUID NOT NULL REFERENCES public.users(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    resolved_by_user_id UUID REFERENCES public.users(id),
    resolved_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT chk_car_resolution CHECK ((status = 'PENDING' AND resolved_at IS NULL) OR (status <> 'PENDING' AND resolved_at IS NOT NULL))
);
CREATE UNIQUE INDEX ux_car_one_pending_problem ON public.coding_assessment_repair_proposals(problem_id) WHERE status = 'PENDING';
CREATE INDEX ix_car_problem_created ON public.coding_assessment_repair_proposals(problem_id, created_at DESC);

CREATE TABLE public.coding_assessment_revisions (
    id UUID PRIMARY KEY,
    problem_id UUID NOT NULL REFERENCES public.coding_problems(id) ON DELETE RESTRICT,
    course_version_id UUID NOT NULL REFERENCES public.course_versions(id) ON DELETE RESTRICT,
    revision_number INTEGER NOT NULL CHECK (revision_number > 0),
    source VARCHAR(20) NOT NULL CHECK (source IN ('AI','MANUAL','REGENERATION','RESTORE')),
    changed_fields JSONB NOT NULL,
    validation_status VARCHAR(20) NOT NULL CHECK (validation_status IN ('UNVALIDATED','QUEUED','RUNNING','VALID','INVALID')),
    approval_status VARCHAR(20) NOT NULL CHECK (approval_status IN ('PENDING','APPROVED')),
    snapshot JSONB NOT NULL,
    actor_user_id UUID NOT NULL REFERENCES public.users(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    UNIQUE(problem_id, revision_number)
);
CREATE INDEX ix_carv_problem_revision ON public.coding_assessment_revisions(problem_id, revision_number DESC);

-- The active pointer plus immutable submission binding prevents a late worker result from validating a newer revision.
ALTER TABLE public.coding_problems ADD COLUMN active_repair_revision_id UUID;
ALTER TABLE public.coding_problems ADD CONSTRAINT fk_cp_active_repair_revision
    FOREIGN KEY (active_repair_revision_id) REFERENCES public.coding_assessment_revisions(id) ON DELETE SET NULL;
CREATE TABLE public.coding_assessment_revision_validation_runs (
    submission_id UUID PRIMARY KEY REFERENCES public.coding_submissions(id) ON DELETE RESTRICT,
    revision_id UUID NOT NULL REFERENCES public.coding_assessment_revisions(id) ON DELETE RESTRICT,
    problem_id UUID NOT NULL REFERENCES public.coding_problems(id) ON DELETE RESTRICT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

REVOKE ALL ON public.coding_assessment_repair_proposals, public.coding_assessment_revisions, public.coding_assessment_revision_validation_runs
    FROM PUBLIC, assessment_student, assessment_faculty, assessment_worker, assessment_proc_owner;
GRANT SELECT, INSERT, UPDATE ON public.coding_assessment_repair_proposals TO assessment_app;
GRANT SELECT, INSERT, UPDATE ON public.coding_assessment_revisions TO assessment_app;
GRANT SELECT, INSERT ON public.coding_assessment_revision_validation_runs TO assessment_app;
ALTER TABLE public.coding_assessment_repair_proposals ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.coding_assessment_repair_proposals FORCE ROW LEVEL SECURITY;
ALTER TABLE public.coding_assessment_revisions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.coding_assessment_revisions FORCE ROW LEVEL SECURITY;
ALTER TABLE public.coding_assessment_revision_validation_runs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.coding_assessment_revision_validation_runs FORCE ROW LEVEL SECURITY;
CREATE POLICY p_car_app_sel ON public.coding_assessment_repair_proposals FOR SELECT TO assessment_app USING (TRUE);
CREATE POLICY p_car_app_ins ON public.coding_assessment_repair_proposals FOR INSERT TO assessment_app WITH CHECK (TRUE);
CREATE POLICY p_car_app_upd ON public.coding_assessment_repair_proposals FOR UPDATE TO assessment_app USING (TRUE) WITH CHECK (TRUE);
CREATE POLICY p_carv_app_sel ON public.coding_assessment_revisions FOR SELECT TO assessment_app USING (TRUE);
CREATE POLICY p_carv_app_ins ON public.coding_assessment_revisions FOR INSERT TO assessment_app WITH CHECK (TRUE);
CREATE POLICY p_carv_app_upd ON public.coding_assessment_revisions FOR UPDATE TO assessment_app USING (TRUE) WITH CHECK (TRUE);
CREATE POLICY p_carvr_app_sel ON public.coding_assessment_revision_validation_runs FOR SELECT TO assessment_app USING (TRUE);
CREATE POLICY p_carvr_app_ins ON public.coding_assessment_revision_validation_runs FOR INSERT TO assessment_app WITH CHECK (TRUE);

-- Snapshots are append-only evidence.  The app may only resolve a proposal and synchronize revision state.
CREATE FUNCTION public.fn_trg_protect_coding_repair_proposal()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    IF NEW.id <> OLD.id OR NEW.problem_id <> OLD.problem_id OR NEW.base_updated_at <> OLD.base_updated_at
       OR NEW.correction_scope <> OLD.correction_scope OR NEW.source <> OLD.source
       OR NEW.proposed_snapshot <> OLD.proposed_snapshot OR NEW.changed_fields <> OLD.changed_fields
       OR NEW.created_by_user_id <> OLD.created_by_user_id OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'Repair proposal snapshot is immutable' USING ERRCODE = '42501';
    END IF;
    IF OLD.status <> 'PENDING' OR NEW.status NOT IN ('ACCEPTED', 'REJECTED') OR NEW.resolved_at IS NULL THEN
        RAISE EXCEPTION 'Repair proposal may only be resolved once' USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_protect_coding_repair_proposal BEFORE UPDATE ON public.coding_assessment_repair_proposals
FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_coding_repair_proposal();

CREATE FUNCTION public.fn_trg_protect_coding_assessment_revision()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    IF NEW.id <> OLD.id OR NEW.problem_id <> OLD.problem_id OR NEW.course_version_id <> OLD.course_version_id
       OR NEW.revision_number <> OLD.revision_number OR NEW.source <> OLD.source OR NEW.changed_fields <> OLD.changed_fields
       OR NEW.snapshot <> OLD.snapshot OR NEW.actor_user_id <> OLD.actor_user_id OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'Coding assessment revision snapshot is immutable' USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_protect_coding_assessment_revision BEFORE UPDATE ON public.coding_assessment_revisions
FOR EACH ROW EXECUTE FUNCTION public.fn_trg_protect_coding_assessment_revision();
