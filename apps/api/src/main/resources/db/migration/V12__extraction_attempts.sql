-- =============================================================================
-- V12__extraction_attempts.sql -- Bound extraction requeue loops (H8)
--
-- The worker increments extraction_attempts on every claim. The API reaper
-- requeues stale PROCESSING/QUEUED documents, but a document that keeps
-- killing the worker (timeout/OOM) must eventually land in FAILED instead
-- of looping forever: the reaper fails stale PROCESSING rows whose attempt
-- count reached the cap.
-- =============================================================================

ALTER TABLE documents
    ADD COLUMN extraction_attempts INTEGER NOT NULL DEFAULT 0,
    ADD CONSTRAINT documents_extraction_attempts_nonnegative
        CHECK (extraction_attempts >= 0);
