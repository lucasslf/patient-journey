-- =============================================================================
-- V15__audit_anonymization.sql -- M14: purge leaves linkable audit trail.
--
-- V9 allowed only the FK SET NULL of patient_id. Actor/resource UUIDs and
-- rule-identifying metadata remained, so retained rows were pseudonymous,
-- not anonymous. This extends the append-only trigger to also allow the
-- purge anonymization shape: on a row whose patient_id is already NULL
-- (patient deleted), ator_id and resource_id may be nulled and metadados
-- may only LOSE keys (never gain/change values). Action, timestamp, result
-- and count metadata are preserved. No other UPDATE/DELETE is allowed.
-- =============================================================================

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
    -- M14 anonymization: only minimization, only after patient is gone.
    IF TG_OP = 'UPDATE'
        AND OLD.patient_id IS NULL
        AND NEW.patient_id IS NULL
        AND NEW.id = OLD.id
        AND NEW.criado_em = OLD.criado_em
        AND NEW.ator_tipo IS NOT DISTINCT FROM OLD.ator_tipo
        AND NEW.ator_id IS NULL
        AND NEW.acao = OLD.acao
        AND NEW.resource_tipo = OLD.resource_tipo
        AND NEW.resource_id IS NULL
        AND NEW.resultado = OLD.resultado
        AND NEW.metadados <@ OLD.metadados
        AND NOT EXISTS (
            SELECT 1 FROM jsonb_each(NEW.metadados) AS n(k, v)
            WHERE OLD.metadados -> n.k IS DISTINCT FROM n.v) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'audit_log é append-only: % não é permitido (registre um novo evento)', TG_OP;
END;
$$ LANGUAGE plpgsql;
