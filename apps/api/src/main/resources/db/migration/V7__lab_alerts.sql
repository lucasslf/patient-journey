-- =============================================================================
-- V7__lab_alerts.sql -- Critical lab alerts, badge only (Phase 4, slice 1)
--
-- PRD RF-27..RF-29 / US-21..US-22. The doctors have not answered the
-- badge-vs-push question, so the provisional default is a red badge on the
-- doctor dashboard only: no push plumbing in this slice.
--
-- Alerts are doctor-only records. They must never be serialized in patient
-- document, timeline, or search payloads. One open (ACTIVE or ACKNOWLEDGED)
-- alert may exist per document + fixed rule; corrections reconcile that row
-- instead of duplicating it, and a correction to a non-critical value
-- auto-resolves it while preserving history.
-- =============================================================================

CREATE TYPE lab_alert_status AS ENUM (
    'ACTIVE',
    'ACKNOWLEDGED',
    'RESOLVED'
);

CREATE TYPE lab_alert_source_state AS ENUM (
    'EXTRACTED',
    'PATIENT_CONFIRMED',
    'DOCTOR_VALIDATED'
);

CREATE TYPE lab_alert_resolution_reason AS ENUM (
    'CORRECTED_VALUE',
    'RESULT_REMOVED',
    'EXTRACTION_FAILED',
    'DOCTOR_RESOLVED'
);

-- Referenced by lab_alerts so an alert cannot point at a doctor who is not
-- the patient's linked doctor, even if application code is bypassed.
ALTER TABLE patients
    ADD CONSTRAINT patients_id_doctor_unique UNIQUE (id, doctor_id);

CREATE TABLE lab_alerts (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id          UUID NOT NULL,
    doctor_id           UUID NOT NULL,
    document_id         UUID NOT NULL,
    lab_result_id       UUID REFERENCES lab_results (id) ON DELETE SET NULL,
    rule_code           TEXT NOT NULL,
    parameter_code      TEXT NOT NULL,
    parameter_name      TEXT NOT NULL,
    value_numeric       NUMERIC(20, 6) NOT NULL,
    comparator          TEXT NOT NULL DEFAULT '=',
    unit                TEXT NOT NULL,
    threshold_numeric   NUMERIC(20, 6) NOT NULL,
    status              lab_alert_status NOT NULL DEFAULT 'ACTIVE',
    source_state        lab_alert_source_state NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    acknowledged_at     TIMESTAMPTZ,
    acknowledged_by     UUID REFERENCES doctors (id) ON DELETE RESTRICT,
    resolved_at         TIMESTAMPTZ,
    resolved_by         UUID REFERENCES doctors (id) ON DELETE RESTRICT,
    resolution_reason   lab_alert_resolution_reason,

    CONSTRAINT lab_alerts_patient_doctor_fk
        FOREIGN KEY (patient_id, doctor_id)
        REFERENCES patients (id, doctor_id) ON DELETE RESTRICT,
    CONSTRAINT lab_alerts_document_patient_fk
        FOREIGN KEY (document_id, patient_id)
        REFERENCES documents (id, patient_id) ON DELETE CASCADE,
    CONSTRAINT lab_alerts_rule_valid CHECK (
        (rule_code = 'neutrophils_low'
            AND parameter_code = 'neutrophils'
            AND threshold_numeric = 1000
            AND unit = '/µL')
        OR (rule_code = 'hemoglobin_low'
            AND parameter_code = 'hemoglobin'
            AND threshold_numeric = 7.0
            AND unit = 'g/dL')
        OR (rule_code = 'platelets_low'
            AND parameter_code = 'platelets'
            AND threshold_numeric = 20000
            AND unit = '/µL')
    ),
    CONSTRAINT lab_alerts_parameter_name_not_blank
        CHECK (btrim(parameter_name) <> ''),
    CONSTRAINT lab_alerts_comparator_valid
        CHECK (comparator IN ('<', '<=', '=', '>=', '>')),
    CONSTRAINT lab_alerts_acknowledged_pair
        CHECK ((acknowledged_at IS NULL) = (acknowledged_by IS NULL)),
    CONSTRAINT lab_alerts_resolved_pair
        CHECK ((resolved_at IS NULL) = (resolution_reason IS NULL)),
    CONSTRAINT lab_alerts_status_lifecycle CHECK (
        (status = 'ACTIVE'
            AND acknowledged_at IS NULL
            AND resolved_at IS NULL)
        OR (status = 'ACKNOWLEDGED'
            AND acknowledged_at IS NOT NULL
            AND resolved_at IS NULL)
        OR (status = 'RESOLVED'
            AND resolved_at IS NOT NULL)
    ),
    CONSTRAINT lab_alerts_doctor_resolved_has_actor CHECK (
        resolution_reason IS DISTINCT FROM 'DOCTOR_RESOLVED'
        OR resolved_by IS NOT NULL
    )
);

-- Idempotency guard: reprocessing, confirmation, and validation reconcile
-- the same open row for a document + rule instead of creating duplicates.
CREATE UNIQUE INDEX lab_alerts_open_document_rule_unique
    ON lab_alerts (document_id, rule_code)
    WHERE status IN ('ACTIVE', 'ACKNOWLEDGED');

CREATE INDEX lab_alerts_doctor_status_created_idx
    ON lab_alerts (doctor_id, status, created_at DESC);
CREATE INDEX lab_alerts_patient_status_created_idx
    ON lab_alerts (patient_id, status, created_at DESC);
CREATE INDEX lab_alerts_document_status_idx
    ON lab_alerts (document_id, status, created_at DESC);

CREATE TRIGGER lab_alerts_set_updated_at
    BEFORE UPDATE ON lab_alerts
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Backfill already-extracted/confirmed documents so staging data alerts as
-- soon as this migration deploys. Comparator logic mirrors
-- CriticalLabAlertEvaluator: only values that definitely establish a result
-- strictly below the fixed threshold alert. Percent codes and non-canonical
-- units never match.
WITH candidates AS (
    SELECT
        lr.patient_id,
        p.doctor_id,
        lr.document_id,
        lr.id AS lab_result_id,
        CASE lr.parameter_code
            WHEN 'neutrophils' THEN 'neutrophils_low'
            WHEN 'hemoglobin' THEN 'hemoglobin_low'
            WHEN 'platelets' THEN 'platelets_low'
        END AS rule_code,
        lr.parameter_code,
        lr.parameter_name,
        lr.value_numeric,
        lr.comparator,
        lr.unit,
        CASE lr.parameter_code
            WHEN 'neutrophils' THEN 1000::numeric
            WHEN 'hemoglobin' THEN 7.0::numeric
            WHEN 'platelets' THEN 20000::numeric
        END AS threshold_numeric,
        CASE
            WHEN d.doctor_validated_at IS NOT NULL
                THEN 'DOCTOR_VALIDATED'::lab_alert_source_state
            WHEN d.patient_confirmed_at IS NOT NULL OR d.status = 'CONFIRMED'
                THEN 'PATIENT_CONFIRMED'::lab_alert_source_state
            ELSE 'EXTRACTED'::lab_alert_source_state
        END AS source_state,
        COALESCE(d.extracted_at, d.created_at, now()) AS created_at
    FROM lab_results lr
    JOIN documents d
      ON d.id = lr.document_id
     AND d.patient_id = lr.patient_id
    JOIN patients p
      ON p.id = lr.patient_id
    WHERE d.status IN ('EXTRACTED', 'CONFIRMED')
      AND lr.value_numeric IS NOT NULL
      AND (
          (lr.parameter_code = 'neutrophils' AND lr.unit = '/µL'
              AND ((lr.comparator = '=' AND lr.value_numeric < 1000)
                OR (lr.comparator = '<' AND lr.value_numeric <= 1000)
                OR (lr.comparator = '<=' AND lr.value_numeric < 1000)))
          OR (lr.parameter_code = 'hemoglobin' AND lr.unit = 'g/dL'
              AND ((lr.comparator = '=' AND lr.value_numeric < 7.0)
                OR (lr.comparator = '<' AND lr.value_numeric <= 7.0)
                OR (lr.comparator = '<=' AND lr.value_numeric < 7.0)))
          OR (lr.parameter_code = 'platelets' AND lr.unit = '/µL'
              AND ((lr.comparator = '=' AND lr.value_numeric < 20000)
                OR (lr.comparator = '<' AND lr.value_numeric <= 20000)
                OR (lr.comparator = '<=' AND lr.value_numeric < 20000)))
      )
),
inserted AS (
    INSERT INTO lab_alerts (
        patient_id, doctor_id, document_id, lab_result_id, rule_code,
        parameter_code, parameter_name, value_numeric, comparator, unit,
        threshold_numeric, status, source_state, created_at, updated_at)
    SELECT
        patient_id, doctor_id, document_id, lab_result_id, rule_code,
        parameter_code, parameter_name, value_numeric, comparator, unit,
        threshold_numeric, 'ACTIVE', source_state, created_at, created_at
    FROM candidates
    ON CONFLICT (document_id, rule_code)
        WHERE status IN ('ACTIVE', 'ACKNOWLEDGED')
        DO NOTHING
    RETURNING id, patient_id, rule_code
)
INSERT INTO audit_log (
    ator_tipo, ator_id, acao, resource_tipo, resource_id, patient_id,
    metadados, resultado)
SELECT
    'SISTEMA'::ator_tipo,
    NULL,
    'lab_alert.created',
    'lab_alert',
    id::text,
    patient_id,
    jsonb_build_object('ruleCode', rule_code, 'backfill', true),
    'OK'::audit_resultado
FROM inserted;
