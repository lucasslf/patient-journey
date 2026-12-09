-- =============================================================================
-- V11__slot_consumption_patient_version.sql -- Adversarial batch 1 (H1/H2)
--
-- H1: registration consumes a pending invite, but the patient row is inserted
-- before the invite can become ACEITO (an accepted invite requires
-- patient_id). CadastroService therefore marks the invite being consumed in
-- the transaction-local app.consuming_invite_id setting; the slot trigger
-- excludes exactly that pending invite for that patient insert. Direct
-- patient inserts without the marker still count every pending invite, and
-- the five-patient cap remains enforced.
--
-- H2: patients.version backs JPA optimistic locking so a stale full-row
-- update cannot silently undo discharge/deletion state.
-- =============================================================================

ALTER TABLE patients
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT patients_version_non_negative CHECK (version >= 0);

CREATE OR REPLACE FUNCTION check_doctor_slots()
RETURNS TRIGGER AS $$
DECLARE
    vagas_ocupadas INT;
    consuming_invite_id TEXT;
BEGIN
    -- A discharged patient does not occupy a slot. Read via to_jsonb:
    -- NEW.discharged_at would error on invite_tokens rows, which have no
    -- such field, even behind the TG_TABLE_NAME check.
    IF TG_TABLE_NAME = 'patients'
       AND (to_jsonb(NEW) ->> 'discharged_at') IS NOT NULL THEN
        RETURN NEW;
    END IF;

    consuming_invite_id := NULL;
    IF TG_TABLE_NAME = 'patients' AND TG_OP = 'INSERT' THEN
        consuming_invite_id :=
            nullif(current_setting('app.consuming_invite_id', true), '');
    END IF;

    SELECT
        (SELECT count(*) FROM patients p
          WHERE p.doctor_id = NEW.doctor_id
            AND p.discharged_at IS NULL)
        +
        (SELECT count(*) FROM invite_tokens i
          WHERE i.doctor_id = NEW.doctor_id
            AND i.status = 'PENDENTE'
            AND i.expira_em > now()
            AND (consuming_invite_id IS NULL
                 OR i.id::text <> consuming_invite_id))
    INTO vagas_ocupadas;

    IF vagas_ocupadas >= 5 THEN
        RAISE EXCEPTION 'médico % já ocupa as 5 vagas do MVP', NEW.doctor_id
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
