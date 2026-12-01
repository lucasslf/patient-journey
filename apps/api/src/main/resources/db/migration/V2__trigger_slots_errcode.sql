-- =============================================================================
-- V2__trigger_slots_errcode.sql — Correção do trigger de 5 vagas (Fase 0)
-- Patient Journey (OncoTimeline) — MVP 1
--
-- A V1 levantava a exceção do trigger com o SQLSTATE padrão do RAISE
-- (P0001, raise_exception), que o Spring traduz como JpaSystemException.
-- O teste do limite de 5 vagas espera DataIntegrityViolationException — o
-- tipo certo para uma violação de regra de integridade. O RAISE passa a
-- usar ERRCODE '23514' (check_violation), que o Spring mapeia para
-- DataIntegrityViolationException. Só o código do erro muda; a mensagem e
-- a regra continuam as mesmas. Os triggers (invite_tokens_check_slots e
-- patients_check_slots) chamam a função pelo nome e passam a usar a nova
-- definição automaticamente.
-- =============================================================================

CREATE OR REPLACE FUNCTION check_doctor_slots()
RETURNS TRIGGER AS $$
DECLARE
    vagas_ocupadas INT;
BEGIN
    SELECT
        (SELECT count(*) FROM patients p WHERE p.doctor_id = NEW.doctor_id)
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
