-- =============================================================================
-- V9__lgpd_rights.sql -- Patient LGPD rights (Phase 6, slice 1)
--
-- Consent revocation already had consent_records.revogado_em (V1). This
-- migration adds durable account-deletion state. Deletion is immediate
-- blocking plus purge after 30 days; the patient row (and therefore the
-- doctor's pilot slot) remains occupied until purge actually removes it.
--
-- Audit rows are retained append-only. Changing audit_log.patient_id to
-- ON DELETE SET NULL lets purge remove the patient while keeping a minimized
-- audit trail (action/timestamp/result/count metadata). The append-only
-- trigger still blocks direct UPDATE/DELETE by application code.
-- =============================================================================

ALTER TABLE patients
    ADD COLUMN deletion_requested_at TIMESTAMPTZ,
    ADD COLUMN purge_after TIMESTAMPTZ,
    ADD COLUMN purge_started_at TIMESTAMPTZ,
    ADD CONSTRAINT patients_deletion_pair CHECK (
        (deletion_requested_at IS NULL) = (purge_after IS NULL)
    ),
    ADD CONSTRAINT patients_purge_after_request CHECK (
        purge_after IS NULL OR purge_after > deletion_requested_at
    ),
    ADD CONSTRAINT patients_purge_started_requires_deletion CHECK (
        purge_started_at IS NULL OR deletion_requested_at IS NOT NULL
    );

CREATE INDEX patients_purge_due_idx
    ON patients (purge_after)
    WHERE deletion_requested_at IS NOT NULL;

ALTER TABLE audit_log
    DROP CONSTRAINT audit_log_patient_id_fkey,
    ADD CONSTRAINT audit_log_patient_id_fkey
        FOREIGN KEY (patient_id) REFERENCES patients (id) ON DELETE SET NULL;
