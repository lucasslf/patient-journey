-- Adversarial mediums 2 (M5-M9): alert correctness context + review flag.
-- needs_doctor_review: a patient correction of an unseen ACTIVE alert no
-- longer silently resolves it; the badge stays until the doctor acks.
-- extraction_legibility/original_unit/result_date snapshot the context the
-- doctor needs to judge an alert (M7) even after lab rows are replaced.
ALTER TABLE documents
    ADD COLUMN extraction_legibility text
        CHECK (extraction_legibility IN ('clear', 'partial', 'illegible'));

ALTER TABLE lab_alerts
    ADD COLUMN needs_doctor_review boolean NOT NULL DEFAULT false,
    ADD COLUMN review_reason text,
    ADD COLUMN extraction_legibility text
        CHECK (extraction_legibility IN ('clear', 'partial', 'illegible')),
    ADD COLUMN original_unit text,
    ADD COLUMN result_date date;

-- Backfill snapshot context from the originating lab row where it survives.
UPDATE lab_alerts a
   SET original_unit = lr.original_unit,
       result_date = lr.result_date
  FROM lab_results lr
 WHERE lr.id = a.lab_result_id;

-- M9 backfill hygiene: the V7 backfill ignored consent/deletion. Resolve
-- still-open alerts whose patient has revoked consent or requested
-- deletion (doctor access is already blocked; the badge must not linger).
-- Discharge is deliberately NOT resolved: alerts stay invisible until a
-- same-doctor relink, matching reconcile semantics.
UPDATE lab_alerts a
   SET status = 'RESOLVED',
       resolved_at = now(),
       resolved_by = NULL,
       resolution_reason = 'CORRECTED_VALUE'
  FROM patients p
 WHERE p.id = a.patient_id
   AND a.status IN ('ACTIVE', 'ACKNOWLEDGED')
   AND (p.deletion_requested_at IS NOT NULL
        OR NOT EXISTS (
            SELECT 1 FROM consent_records c
             WHERE c.patient_id = p.id AND c.revogado_em IS NULL));
