-- =============================================================================
-- V1__init.sql — Fundação (Fase 0 / Épico 1: US-01, US-02, US-03)
-- Patient Journey (OncoTimeline) — MVP 1
-- Flyway migration (aplicada automaticamente pelo Spring Boot no startup).
--
-- Tabelas desta migração (plano técnico §3, escopo da Fase 0):
--   users, doctors, patients, invite_tokens, consent_records,
--   refresh_tokens, audit_log
--
-- Tabelas de fases posteriores (documents, lab_results, events, alert_rules,
-- alerts, reports) chegam nas suas próprias migrações (V2+, Fases 1, 2, 4 e 5).
-- Não as crie aqui. Nunca edite uma migração já aplicada em produção:
-- correção é uma nova migração.
--
-- Convenções:
--   * IDs UUID v4 (gen_random_uuid). Timestamps timestamptz (UTC no banco).
--   * Rótulos dos ENUMs em MAIÚSCULAS para mapear 1:1 com os enums Java
--     via @Enumerated(EnumType.STRING) (sem conversores). A API serializa
--     em minúsculas no JSON (ver @JsonValue nos enums).
--   * Textos de erro/mensagens da API em pt-BR; comentários do schema em pt-BR.
--   * O token do convite NUNCA é armazenado em claro: só o hash SHA-256 hex.
--     O token em claro existe apenas dentro do link entregue ao paciente.
--   * audit_log é append-only: um trigger barra UPDATE e DELETE. Correção se
--     faz com um novo evento, nunca editando o antigo (plano técnico §7.1).
--   * A regra de 5 vagas por médico (PRD RF-01) é reforçada por trigger como
--     rede de segurança; o ponto principal de enforcement é a API, que deve
--     verificar dentro de uma transação antes de gerar o convite.
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- -----------------------------------------------------------------------------
-- Tipos enumerados (rótulos em MAIÚSCULAS — ver o cabeçalho)
-- -----------------------------------------------------------------------------
CREATE TYPE papel_usuario AS ENUM ('MEDICO', 'PACIENTE');
CREATE TYPE invite_status AS ENUM ('PENDENTE', 'ACEITO', 'REVOGADO', 'EXPIRADO');
CREATE TYPE ator_tipo AS ENUM ('MEDICO', 'PACIENTE', 'SISTEMA');
CREATE TYPE audit_resultado AS ENUM ('OK', 'NEGADO', 'ERRO');
CREATE TYPE sexo_paciente AS ENUM ('FEMININO', 'MASCULINO', 'OUTRO', 'PREFIRO_NAO_INFORMAR');

-- -----------------------------------------------------------------------------
-- users — identidade de login de médicos e pacientes (um login por pessoa)
-- O papel decide o que a API entrega (RBAC). Não existe papel de admin no MVP.
-- -----------------------------------------------------------------------------
CREATE TABLE users (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email         TEXT NOT NULL,
    senha_hash    TEXT NOT NULL,
    papel         papel_usuario NOT NULL,
    ativo         BOOLEAN NOT NULL DEFAULT TRUE,
    criado_em     TIMESTAMPTZ NOT NULL DEFAULT now(),
    atualizado_em TIMESTAMPTZ NOT NULL DEFAULT now(),
    ultimo_login_em TIMESTAMPTZ
);

-- E-mail único sem diferenciar maiúsculas/minúsculas.
CREATE UNIQUE INDEX users_email_unique ON users (lower(email));
CREATE INDEX users_papel_idx ON users (papel);

-- -----------------------------------------------------------------------------
-- doctors — perfil do médico (plano técnico §3: id, nome, email, crm)
-- email e senha_hash vivem em users; crm_uf compõe o identificador do CRM
-- (ex.: CRM-SP 123456).
-- -----------------------------------------------------------------------------
CREATE TABLE doctors (
    id        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id   UUID NOT NULL UNIQUE REFERENCES users (id) ON DELETE RESTRICT,
    nome      TEXT NOT NULL,
    crm       TEXT NOT NULL,
    crm_uf    CHAR(2) NOT NULL,
    criado_em TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT doctors_crm_uf_check CHECK (crm_uf ~ '^[A-Z]{2}$')
);

-- -----------------------------------------------------------------------------
-- patients — perfil do paciente (plano técnico §3 + PRD RF-03)
-- doctor_id é o médico responsável (1 por paciente no MVP, RF-05).
-- tratamento_atual é campo editável do médico (decisão fechada 2026-11-30).
-- diagnostico_validado só o médico preenche (US-18).
-- -----------------------------------------------------------------------------
CREATE TABLE patients (
    id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id               UUID NOT NULL UNIQUE REFERENCES users (id) ON DELETE RESTRICT,
    doctor_id             UUID NOT NULL REFERENCES doctors (id) ON DELETE RESTRICT,
    nome                  TEXT NOT NULL,
    data_nascimento       DATE NOT NULL,
    sexo                  sexo_paciente NOT NULL DEFAULT 'PREFIRO_NAO_INFORMAR',
    telefone              TEXT NOT NULL,
    email                 TEXT,
    cidade                TEXT NOT NULL,
    diagnostico_informado TEXT,
    diagnostico_validado  TEXT,
    tratamento_atual      TEXT,
    medico_assistente     TEXT,
    servico_referencia    TEXT,
    criado_em             TIMESTAMPTZ NOT NULL DEFAULT now(),
    atualizado_em         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX patients_doctor_id_idx ON patients (doctor_id);

-- -----------------------------------------------------------------------------
-- invite_tokens — convites individualizados (PRD RF-01/RF-02, US-01)
-- Um convite por vaga; o link carrega o token em claro, o banco guarda o hash.
-- status 'ACEITO' exige patient_id preenchido.
-- -----------------------------------------------------------------------------
CREATE TABLE invite_tokens (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id   UUID NOT NULL REFERENCES doctors (id) ON DELETE RESTRICT,
    token_hash  TEXT NOT NULL UNIQUE,
    status      invite_status NOT NULL DEFAULT 'PENDENTE',
    patient_id  UUID REFERENCES patients (id) ON DELETE RESTRICT,
    expira_em   TIMESTAMPTZ NOT NULL,
    revogado_em TIMESTAMPTZ,
    usado_em    TIMESTAMPTZ,
    criado_em   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT invite_tokens_aceito_tem_paciente
        CHECK (status <> 'ACEITO' OR patient_id IS NOT NULL),
    CONSTRAINT invite_tokens_expiracao_valida
        CHECK (expira_em > criado_em)
);

CREATE INDEX invite_tokens_doctor_status_idx ON invite_tokens (doctor_id, status);

-- -----------------------------------------------------------------------------
-- consent_records — consentimento LGPD explícito (art. 11, I)
-- Coletado no cadastro (RF-04/US-03): versão do termo + hash do texto + quando.
-- Um único consentimento ativo por paciente (revogação abre espaço para outro).
-- -----------------------------------------------------------------------------
CREATE TABLE consent_records (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id   UUID NOT NULL REFERENCES patients (id) ON DELETE RESTRICT,
    versao_termo TEXT NOT NULL,
    texto_hash   TEXT NOT NULL,
    concedido_em TIMESTAMPTZ NOT NULL DEFAULT now(),
    revogado_em  TIMESTAMPTZ
);

CREATE UNIQUE INDEX consent_records_um_ativo_por_paciente
    ON consent_records (patient_id) WHERE revogado_em IS NULL;
CREATE INDEX consent_records_patient_id_idx ON consent_records (patient_id);

-- -----------------------------------------------------------------------------
-- refresh_tokens — sessões (JWT curto + refresh, plano técnico §4)
-- Só o hash é armazenado. Rotação a cada uso: o refresh antigo é revogado
-- quando um novo é emitido (POST /auth/refresh).
-- -----------------------------------------------------------------------------
CREATE TABLE refresh_tokens (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash  TEXT NOT NULL UNIQUE,
    expira_em   TIMESTAMPTZ NOT NULL,
    revogado_em TIMESTAMPTZ,
    criado_em   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT refresh_tokens_expiracao_valida CHECK (expira_em > criado_em)
);

CREATE INDEX refresh_tokens_user_id_idx ON refresh_tokens (user_id);

-- -----------------------------------------------------------------------------
-- audit_log — trilha de auditoria, append-only (plano técnico §7.1)
-- Escopo: mutações, autenticação, consentimento e leitura de dado clínico.
-- ator_tipo é NULL só em `falha_login` (ator desconhecido);
-- ator_id é NULL quando ator_tipo = 'SISTEMA'.
-- -----------------------------------------------------------------------------
CREATE TABLE audit_log (
    id            BIGSERIAL PRIMARY KEY,
    criado_em     TIMESTAMPTZ NOT NULL DEFAULT now(),
    ator_tipo     ator_tipo,
    ator_id       UUID,
    acao          TEXT NOT NULL,
    resource_tipo TEXT NOT NULL,
    resource_id   TEXT,
    patient_id    UUID REFERENCES patients (id) ON DELETE RESTRICT,
    metadados     JSONB NOT NULL DEFAULT '{}'::jsonb,
    resultado     audit_resultado NOT NULL DEFAULT 'OK'
);

CREATE INDEX audit_log_patient_id_idx ON audit_log (patient_id, criado_em DESC);
CREATE INDEX audit_log_ator_idx ON audit_log (ator_tipo, ator_id, criado_em DESC);
CREATE INDEX audit_log_acao_idx ON audit_log (acao, criado_em DESC);

-- -----------------------------------------------------------------------------
-- Funções e triggers
-- -----------------------------------------------------------------------------

-- Mantém atualizado_em em users e patients.
CREATE OR REPLACE FUNCTION set_atualizado_em()
RETURNS TRIGGER AS $$
BEGIN
    NEW.atualizado_em := now();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER users_set_atualizado_em
    BEFORE UPDATE ON users
    FOR EACH ROW EXECUTE FUNCTION set_atualizado_em();

CREATE TRIGGER patients_set_atualizado_em
    BEFORE UPDATE ON patients
    FOR EACH ROW EXECUTE FUNCTION set_atualizado_em();

-- audit_log não aceita UPDATE nem DELETE. Correção = novo evento.
CREATE OR REPLACE FUNCTION prevent_audit_log_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'audit_log é append-only: % não é permitido (registre um novo evento)', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER audit_log_immutable
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION prevent_audit_log_mutation();

-- Regra das 5 vagas por médico (PRD RF-01): vagas ocupadas = pacientes
-- vinculados + convites pendentes e não expirados.
-- Rede de segurança no banco; o enforcement principal é a API, que deve
-- checar dentro da mesma transação que cria o convite/vínculo.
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
        RAISE EXCEPTION 'médico % já ocupa as 5 vagas do MVP', NEW.doctor_id;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER invite_tokens_check_slots
    BEFORE INSERT ON invite_tokens
    FOR EACH ROW
    WHEN (NEW.status = 'PENDENTE')
    EXECUTE FUNCTION check_doctor_slots();

CREATE TRIGGER patients_check_slots
    BEFORE INSERT ON patients
    FOR EACH ROW
    EXECUTE FUNCTION check_doctor_slots();

-- -----------------------------------------------------------------------------
-- Grants (aplicar no deploy, com o papel da aplicação já criado):
--   REVOKE UPDATE, DELETE ON audit_log FROM <app_role>;
--   GRANT SELECT, INSERT ON audit_log TO <app_role>;
--   GRANT SELECT, INSERT, UPDATE, DELETE ON users, doctors, patients,
--         invite_tokens, consent_records, refresh_tokens TO <app_role>;
--   GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO <app_role>;
-- O trigger audit_log_immutable já barra UPDATE/DELETE mesmo sem o REVOKE;
-- o REVOKE é a segunda camada. Ver db/README.md.
-- -----------------------------------------------------------------------------
