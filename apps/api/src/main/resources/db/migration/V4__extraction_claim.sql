-- =============================================================================
-- V4__extraction_claim.sql -- Extraction worker claim lease (Phase 1, slice 2)
--
-- The worker Lambda claims a document before calling the model so a
-- duplicate SQS delivery does not pay for a second extraction. The claim is
-- a lease: if the worker dies mid-flight, the claim goes stale and a later
-- delivery may reclaim the document. Only the claim holder may write the
-- extraction result (or the terminal failure) for the document.
-- =============================================================================

ALTER TABLE documents
    ADD COLUMN extraction_claim_token UUID,
    ADD COLUMN extraction_claimed_at TIMESTAMPTZ,
    ADD CONSTRAINT documents_extraction_claim_pair
        CHECK ((extraction_claim_token IS NULL) = (extraction_claimed_at IS NULL));
