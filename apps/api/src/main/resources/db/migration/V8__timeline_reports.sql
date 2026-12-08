-- V8__timeline_reports.sql -- Doctor-only editable timeline report (Phase 5)
-- Drafts are clinical records for the linked doctor only. The composite
-- patient/doctor FK makes an unlinked-doctor report impossible in the DB.
-- generated_content is the deterministic template snapshot; edited_content
-- is the doctor's text. Regeneration creates a new row instead of replacing
-- edits. source_snapshot holds the timeline items used for the visual annex.

CREATE TABLE timeline_reports (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id        UUID NOT NULL,
    doctor_id         UUID NOT NULL,
    period_start      DATE,
    period_end        DATE,
    title             TEXT NOT NULL,
    generated_content TEXT NOT NULL,
    edited_content    TEXT NOT NULL,
    source_snapshot   JSONB NOT NULL DEFAULT '{}'::jsonb,
    version           BIGINT NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT timeline_reports_patient_doctor_fk
        FOREIGN KEY (patient_id, doctor_id)
        REFERENCES patients (id, doctor_id) ON DELETE RESTRICT,
    CONSTRAINT timeline_reports_period_valid CHECK (
        period_start IS NULL OR period_end IS NULL OR period_start <= period_end
    ),
    CONSTRAINT timeline_reports_title_not_blank CHECK (btrim(title) <> ''),
    CONSTRAINT timeline_reports_generated_not_blank CHECK (btrim(generated_content) <> ''),
    CONSTRAINT timeline_reports_edited_not_blank CHECK (btrim(edited_content) <> ''),
    CONSTRAINT timeline_reports_content_size CHECK (
        char_length(generated_content) <= 200000
        AND char_length(edited_content) <= 200000
    ),
    CONSTRAINT timeline_reports_version_non_negative CHECK (version >= 0)
);

CREATE INDEX timeline_reports_doctor_created_idx
    ON timeline_reports (doctor_id, created_at DESC, id DESC);
CREATE INDEX timeline_reports_patient_created_idx
    ON timeline_reports (patient_id, created_at DESC, id DESC);

CREATE TRIGGER timeline_reports_set_updated_at
    BEFORE UPDATE ON timeline_reports
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
