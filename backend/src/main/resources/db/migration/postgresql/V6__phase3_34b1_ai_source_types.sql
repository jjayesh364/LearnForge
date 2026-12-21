-- =============================================================================
-- Phase 3 Stage 3.4B.1 — PowerPoint AI Source-Type Persistence Correction
-- Executed strictly as assessment_migrator via Flyway AFTER V5.
-- Preserves V1-V5 migrations and existing ai_generation_jobs records unchanged.
-- Extends chk_aigj_source_type on public.ai_generation_jobs to permit:
--   SYLLABUS_TEXT, PDF_UPLOAD, PPTX_UPLOAD, PPT_UPLOAD.
-- =============================================================================

ALTER TABLE public.ai_generation_jobs
    DROP CONSTRAINT IF EXISTS chk_aigj_source_type;

ALTER TABLE public.ai_generation_jobs
    ADD CONSTRAINT chk_aigj_source_type
    CHECK (source_type IN ('SYLLABUS_TEXT', 'PDF_UPLOAD', 'PPTX_UPLOAD', 'PPT_UPLOAD'));
