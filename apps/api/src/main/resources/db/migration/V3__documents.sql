-- =============================================================================
-- V3__documents.sql -- Documents foundation (Phase 1, slice 1; Epic 2)
-- Patient Journey (OncoTimeline) -- MVP 1
--
-- New schema is in English (user decision, 2026-11-30). Phase 0 tables keep
-- their Portuguese names. This migration only adds objects; it does not alter
-- or backfill existing clinical data.
--
-- Privacy boundary: objective_data is patient-visible extracted data.
-- doctor_only_data is a separate JSONB column for interpretation/conclusion
-- and must never be serialized to the patient role.
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TYPE document_category AS ENUM (
    'LABORATORY',
    'IMAGING',
    'PATHOLOGY',
    'IMMUNOHISTOCHEMISTRY',
    'MOLECULAR_TEST'
);

CREATE TYPE document_status AS ENUM (
    'PENDING_UPLOAD',
    'RECEIVED',
    'QUEUED',
    'PROCESSING',
    'EXTRACTED',
    'CONFIRMED',
    'FAILED',
    'UPLOAD_EXPIRED'
);

CREATE TABLE documents (
    id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id            UUID NOT NULL REFERENCES patients (id) ON DELETE RESTRICT,
    title                 TEXT NOT NULL,
    category              document_category,
    document_date         DATE,
    original_filename     TEXT NOT NULL,
    content_type          TEXT NOT NULL,
    size_bytes            BIGINT NOT NULL,
    storage_key           TEXT NOT NULL UNIQUE,
    storage_etag          TEXT,
    storage_version_id    TEXT,
    status                document_status NOT NULL DEFAULT 'PENDING_UPLOAD',
    objective_data        JSONB NOT NULL DEFAULT '{}'::jsonb,
    doctor_only_data      JSONB NOT NULL DEFAULT '{}'::jsonb,
    extraction_error      TEXT,
    upload_expires_at     TIMESTAMPTZ NOT NULL,
    uploaded_at           TIMESTAMPTZ,
    queued_at             TIMESTAMPTZ,
    extraction_started_at TIMESTAMPTZ,
    extracted_at          TIMESTAMPTZ,
    patient_confirmed_at  TIMESTAMPTZ,
    doctor_validated_at   TIMESTAMPTZ,
    doctor_validated_by   UUID REFERENCES doctors (id) ON DELETE RESTRICT,
    enqueue_claim_token   UUID,
    enqueue_claimed_at    TIMESTAMPTZ,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT documents_title_not_blank CHECK (btrim(title) <> ''),
    CONSTRAINT documents_filename_not_blank CHECK (btrim(original_filename) <> ''),
    CONSTRAINT documents_content_type_not_blank CHECK (btrim(content_type) <> ''),
    CONSTRAINT documents_storage_key_not_blank CHECK (btrim(storage_key) <> ''),
    CONSTRAINT documents_size_positive CHECK (size_bytes > 0),
    CONSTRAINT documents_size_max_25_mib CHECK (size_bytes <= 26214400),
    CONSTRAINT documents_objective_data_object
        CHECK (jsonb_typeof(objective_data) = 'object'),
    CONSTRAINT documents_doctor_only_data_object
        CHECK (jsonb_typeof(doctor_only_data) = 'object'),
    CONSTRAINT documents_upload_expiry_after_creation
        CHECK (upload_expires_at > created_at),
    CONSTRAINT documents_received_has_upload_time
        CHECK (status IN ('PENDING_UPLOAD', 'UPLOAD_EXPIRED') OR uploaded_at IS NOT NULL),
    CONSTRAINT documents_queued_has_queue_time
        CHECK (status NOT IN ('QUEUED', 'PROCESSING', 'EXTRACTED', 'CONFIRMED')
               OR queued_at IS NOT NULL),
    CONSTRAINT documents_extracted_has_extraction_time
        CHECK (status NOT IN ('EXTRACTED', 'CONFIRMED') OR extracted_at IS NOT NULL),
    CONSTRAINT documents_confirmation_requires_extraction
        CHECK (patient_confirmed_at IS NULL OR extracted_at IS NOT NULL),
    CONSTRAINT documents_validation_requires_extraction
        CHECK (doctor_validated_at IS NULL OR extracted_at IS NOT NULL),
    CONSTRAINT documents_doctor_validation_pair
        CHECK ((doctor_validated_at IS NULL) = (doctor_validated_by IS NULL)),
    CONSTRAINT documents_enqueue_claim_pair
        CHECK ((enqueue_claim_token IS NULL) = (enqueue_claimed_at IS NULL)),
    -- Referenced by lab_results so a result cannot point at another
    -- patient's document even if application code is bypassed.
    CONSTRAINT documents_id_patient_unique UNIQUE (id, patient_id)
);

CREATE INDEX documents_patient_date_idx
    ON documents (patient_id, document_date DESC NULLS LAST, created_at DESC);
CREATE INDEX documents_patient_category_idx
    ON documents (patient_id, category, document_date DESC NULLS LAST);
CREATE INDEX documents_patient_status_idx
    ON documents (patient_id, status, created_at DESC);
CREATE INDEX documents_status_created_idx
    ON documents (status, created_at);
CREATE INDEX documents_pending_upload_expiry_idx
    ON documents (upload_expires_at)
    WHERE status = 'PENDING_UPLOAD';
CREATE INDEX documents_title_trgm_idx
    ON documents USING GIN (lower(title) gin_trgm_ops);
CREATE INDEX documents_filename_trgm_idx
    ON documents USING GIN (lower(original_filename) gin_trgm_ops);

CREATE TABLE lab_results (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id     UUID NOT NULL,
    patient_id      UUID NOT NULL,
    parameter_code  TEXT NOT NULL,
    parameter_name  TEXT NOT NULL,
    value_numeric   NUMERIC(20, 6),
    value_text      TEXT,
    comparator      TEXT NOT NULL DEFAULT '=',
    unit            TEXT,
    original_value  TEXT,
    original_unit   TEXT,
    reference_low   NUMERIC(20, 6),
    reference_high  NUMERIC(20, 6),
    reference_text  TEXT,
    result_date     DATE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT lab_results_document_patient_fk
        FOREIGN KEY (document_id, patient_id)
        REFERENCES documents (id, patient_id) ON DELETE CASCADE,
    CONSTRAINT lab_results_parameter_code_format
        CHECK (parameter_code ~ '^[a-z][a-z0-9_]*$'),
    CONSTRAINT lab_results_parameter_name_not_blank
        CHECK (btrim(parameter_name) <> ''),
    CONSTRAINT lab_results_comparator_valid
        CHECK (comparator IN ('<', '<=', '=', '>=', '>')),
    CONSTRAINT lab_results_has_value
        CHECK (value_numeric IS NOT NULL OR nullif(btrim(value_text), '') IS NOT NULL),
    CONSTRAINT lab_results_reference_range_valid
        CHECK (reference_low IS NULL OR reference_high IS NULL
               OR reference_low <= reference_high),
    CONSTRAINT lab_results_document_parameter_unit_unique
        UNIQUE (document_id, parameter_code, unit)
);

CREATE INDEX lab_results_document_idx ON lab_results (document_id);
CREATE INDEX lab_results_patient_parameter_date_idx
    ON lab_results (patient_id, parameter_code, result_date DESC NULLS LAST);

CREATE OR REPLACE FUNCTION set_updated_at()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at := now();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER documents_set_updated_at
    BEFORE UPDATE ON documents
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER lab_results_set_updated_at
    BEFORE UPDATE ON lab_results
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
