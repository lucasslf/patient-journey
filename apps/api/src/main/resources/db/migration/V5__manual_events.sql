-- =============================================================================
-- V5__manual_events.sql -- Manual events (Phase 2, slice 1; Epic 3)
--
-- New schema is in English. A manual event is deliberately small (PRD
-- RF-16/RF-17): type + date, with an optional short patient title. The linked
-- doctor may later add a short factual complement (RF-18/US-14). Because the
-- timeline is identical for patient and doctor (RF-19), that complement is
-- patient-visible by design and must never become interpretation, commentary,
-- an alert, or a report fragment.
-- =============================================================================

CREATE TYPE manual_event_type AS ENUM (
    'MEDICAL_CONSULTATION',
    'LAB_EXAM',
    'IMAGING_EXAM',
    'BIOPSY',
    'SURGERY',
    'CHEMOTHERAPY',
    'RADIOTHERAPY',
    'IMMUNOTHERAPY',
    'TARGETED_THERAPY',
    'HORMONE_THERAPY',
    'BONE_MARROW_TRANSPLANT',
    'HOSPITALIZATION',
    'HOSPITAL_DISCHARGE',
    'TRANSFUSION',
    'PROCEDURE'
);

CREATE TABLE manual_events (
    id                       UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id               UUID NOT NULL REFERENCES patients (id) ON DELETE RESTRICT,
    event_type               manual_event_type NOT NULL,
    event_date               DATE NOT NULL,
    title                    TEXT,
    doctor_complement        TEXT,
    doctor_complemented_at   TIMESTAMPTZ,
    doctor_complemented_by   UUID REFERENCES doctors (id) ON DELETE RESTRICT,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT manual_events_title_length
        CHECK (title IS NULL OR (btrim(title) <> '' AND char_length(title) <= 120)),
    CONSTRAINT manual_events_doctor_complement_length
        CHECK (doctor_complement IS NULL
               OR (btrim(doctor_complement) <> ''
                   AND char_length(doctor_complement) <= 500)),
    -- Future dates are allowed (a scheduled consultation/treatment is a real
    -- journey item); only implausible data-entry years are rejected.
    CONSTRAINT manual_events_event_date_range
        CHECK (event_date >= DATE '1900-01-01' AND event_date <= DATE '2100-12-31'),
    CONSTRAINT manual_events_doctor_complement_pair
        CHECK ((doctor_complement IS NULL)
               = (doctor_complemented_at IS NULL)
               AND (doctor_complement IS NULL)
               = (doctor_complemented_by IS NULL))
);

CREATE INDEX manual_events_patient_date_idx
    ON manual_events (patient_id, event_date ASC, created_at ASC, id ASC);
CREATE INDEX manual_events_patient_type_date_idx
    ON manual_events (patient_id, event_type, event_date ASC, created_at ASC, id ASC);

CREATE TRIGGER manual_events_set_updated_at
    BEFORE UPDATE ON manual_events
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
