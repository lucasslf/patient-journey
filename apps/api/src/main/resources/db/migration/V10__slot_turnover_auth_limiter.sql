-- =============================================================================
-- V10__slot_turnover_auth_limiter.sql -- Phase 6 slice 4
--
-- Discharge/archive: patients.doctor_id keeps the original doctor pair (for
-- same-doctor relink and audit), while discharged_at ends doctor clinical
-- access and frees the pilot slot immediately. Precedence is explicit in
-- the API: a patient who revokes consent or requests deletion BEFORE
-- discharge keeps occupying the slot until purge (discharge is then
-- refused); a patient discharged first never re-occupies the slot if they
-- later revoke/request deletion. No clinical row is deleted by discharge.
--
-- Shared auth limiter: one row per failed login/password-change attempt.
-- attempt_key is a SHA-256 hash of scope + identifier/IP; raw e-mail, IP,
-- password, and PHI are never stored here. Rows are pruned by the API.
-- =============================================================================

ALTER TABLE patients
    ADD COLUMN discharged_at TIMESTAMPTZ,
    ADD COLUMN discharged_by_doctor_id UUID REFERENCES doctors (id),
    ADD CONSTRAINT patients_discharge_pair CHECK (
        (discharged_at IS NULL) = (discharged_by_doctor_id IS NULL)
    ),
    ADD CONSTRAINT patients_discharge_by_linked_doctor CHECK (
        discharged_by_doctor_id IS NULL OR discharged_by_doctor_id = doctor_id
    );

CREATE INDEX patients_doctor_slot_idx
    ON patients (doctor_id)
    WHERE discharged_at IS NULL;

-- Slot rule v3: occupied = non-discharged patients + pending unexpired
-- invites. Revoked/deletion-requested patients are non-discharged, so they
-- keep occupying until purge, exactly as before.
CREATE OR REPLACE FUNCTION check_doctor_slots()
RETURNS TRIGGER AS $$
DECLARE
    vagas_ocupadas INT;
BEGIN
    SELECT
        (SELECT count(*) FROM patients p
          WHERE p.doctor_id = NEW.doctor_id
            AND p.discharged_at IS NULL)
        +
        (SELECT count(*) FROM invite_tokens i
          WHERE i.doctor_id = NEW.doctor_id
            AND i.status = 'PENDENTE'
            AND i.expira_em > now())
    INTO vagas_ocupadas;

    IF vagas_ocupadas >= 5 THEN
        RAISE EXCEPTION 'médico % já ocupa as 5 vagas do MVP', NEW.doctor_id
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- Relink (discharged_at -> NULL) or moving a non-discharged patient to
-- another doctor must re-check the slot. The API also locks the doctor row
-- so concurrent invite/relink/registration decisions serialize; this
-- trigger is the database backstop if application code is bypassed.
CREATE TRIGGER patients_relink_check_slots
    BEFORE UPDATE OF discharged_at, doctor_id ON patients
    FOR EACH ROW
    WHEN (NEW.discharged_at IS NULL
          AND (OLD.discharged_at IS NOT NULL OR OLD.doctor_id <> NEW.doctor_id))
    EXECUTE FUNCTION check_doctor_slots();

CREATE TABLE auth_attempt_failures (
    id UUID PRIMARY KEY,
    scope VARCHAR(40) NOT NULL,
    attempt_key CHAR(64) NOT NULL,
    failed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT auth_attempt_failures_scope_check CHECK (
        scope IN ('login_identifier', 'login_ip',
                  'password_change_user', 'password_change_ip')
    ),
    CONSTRAINT auth_attempt_failures_key_check CHECK (
        attempt_key ~ '^[0-9a-f]{64}$'
    )
);

CREATE INDEX auth_attempt_failures_key_idx
    ON auth_attempt_failures (scope, attempt_key, failed_at DESC);

CREATE INDEX auth_attempt_failures_failed_at_idx
    ON auth_attempt_failures (failed_at);
