-- =============================================================================
-- V6__doctor_document_review_flags.sql -- Doctor review flags (Phase 3, slice 1)
--
-- RF-24 lets the linked doctor mark a document as relevant and select it for
-- the future timeline report (Phase 5). These are doctor-only workflow flags:
-- they must never be serialized in patient document/timeline payloads.
-- =============================================================================

ALTER TABLE documents
    ADD COLUMN doctor_relevant BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN include_in_report BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX documents_patient_doctor_relevant_idx
    ON documents (patient_id, document_date DESC NULLS LAST, created_at DESC)
    WHERE doctor_relevant;

CREATE INDEX documents_patient_include_in_report_idx
    ON documents (patient_id, document_date DESC NULLS LAST, created_at DESC)
    WHERE include_in_report;
