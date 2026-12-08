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

-- The FK SET NULL above is an UPDATE, so the append-only trigger must allow
-- exactly that minimization and nothing else: patient_id old -> NULL, every
-- other column unchanged, and only after the patient row is gone (the FK
-- referential action). Direct updates while the patient exists still fail.
CREATE OR REPLACE FUNCTION prevent_audit_log_mutation()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'UPDATE'
        AND OLD.patient_id IS NOT NULL
        AND NEW.patient_id IS NULL
        AND NEW.id = OLD.id
        AND NEW.criado_em = OLD.criado_em
        AND NEW.ator_tipo IS NOT DISTINCT FROM OLD.ator_tipo
        AND NEW.ator_id IS NOT DISTINCT FROM OLD.ator_id
        AND NEW.acao = OLD.acao
        AND NEW.resource_tipo = OLD.resource_tipo
        AND NEW.resource_id IS NOT DISTINCT FROM OLD.resource_id
        AND NEW.metadados = OLD.metadados
        AND NEW.resultado = OLD.resultado
        AND NOT EXISTS (SELECT 1 FROM patients p WHERE p.id = OLD.patient_id) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'audit_log é append-only: % não é permitido (registre um novo evento)', TG_OP;
END;
$$ LANGUAGE plpgsql;
