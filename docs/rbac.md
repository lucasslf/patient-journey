# RBAC — regras de acesso e matriz de testes (Fase 0)

Fonte: plano técnico §4 e §7, PRD RF-01/RF-05/RNF-01. O contrato formal está
em `docs/openapi.yaml` (cada operação autenticada declara `x-papeis`).

## Papéis

| Papel | Quem | Vê |
|---|---|---|
| `medico` | Médico com CRM | Só os pacientes vinculados a ele e os convites que ele gerou |
| `paciente` | Paciente cadastrado via convite | Só o próprio perfil e os próprios dados |
| `sistema` | Worker Lambda / jobs | Só o necessário para processar (ator de auditoria, sem login) |

Não existe papel de admin no MVP. Nenhum endpoint lista "todos os
pacientes" ou "todos os médicos".

## Regras por endpoint (Fase 0)

| Endpoint | Papéis | Regra |
|---|---|---|
| `POST /auth/login` | público | Credenciais válidas; conta inativa → 401 |
| `POST /auth/refresh` | público (com refresh token) | Token válido e não revogado; rotaciona |
| `POST /auth/logout` | autenticado | Revoga o refresh token da sessão |
| `POST /invites` | `medico` | Cria na conta do médico autenticado; 5 vagas → 409 |
| `GET /invites` | `medico` | Só os convites do médico autenticado |
| `GET /invites/{id}` | `medico` | 403 se o convite é de outro médico |
| `POST /invites/{id}/revogar` | `medico` | 403 se o convite é de outro médico; 409 se não pendente |
| `POST /invites/{id}/reemitir` | `medico` | Idem; revoga o antigo e cria um novo |
| `GET /convites/{token}/validar` | público | Devolve só nome do médico + expiração; 410 se inválido |
| `GET /termos/consentimento/atual` | público | Termo vigente + hash |
| `POST /cadastro?token=...` | público (com token) | Token válido + consentimento com hash do termo vigente |
| `GET /me` | `medico`, `paciente` | Perfil conforme o papel; paciente nunca recebe campos clínicos |

## Regras transversais

1. **Acesso cruzado → 403, nunca 404.** Um médico pedindo o convite de
   outro médico recebe 403 (não revela se o recurso existe).
2. **Sem token ou token expirado → 401.**
3. **Cegueira do paciente:** interpretação, conclusão extraída, insight,
   alerta, comentário médico e relatório não existem no serializer do
   papel paciente — em nenhum endpoint, presente ou futuro.
4. **Auditoria:** login, falha de login, logout, convite criado/revogado/
   aceito e consentimento concedido geram eventos em `audit_log`.

## Matriz de testes — critério de saída da Fase 0

> Um médico gera um convite, um paciente se cadastra por ele com
> consentimento registrado, e o RBAC bloqueia todo acesso cruzado.

Cada linha é um teste de API (a implementar junto com a API; o CI da
Fase 0 já cobre o que é verificável sem ela — migração e contrato).

| # | Cenário | Esperado |
|---|---|---|
| 1 | Médico A gera convite | 201 com link (token em claro só aqui) |
| 2 | Médico A gera 6º convite com 5 vagas ocupadas | 409 `limite_vagas` |
| 3 | Médico B lista convites | Não vê os de A |
| 4 | Médico B detalha convite de A | 403 |
| 5 | Médico B revoga convite de A | 403 |
| 6 | Paciente cadastra com token válido + consentimento correto | 201, vínculo com A, `consent_records` com versão/hash/timestamp |
| 7 | Paciente cadastra com token revogado/expirado | 410 `convite_invalido` |
| 8 | Paciente cadastra com `aceito: false` ou hash divergente | 400 `consentimento_invalido` |
| 9 | Paciente cadastra com e-mail já usado | 409 `email_ja_cadastrado` |
| 10 | Paciente A chama `GET /me` | Só o próprio perfil |
| 11 | Paciente A tenta dado de paciente B (quando houver endpoint) | 403 |
| 12 | Convite aceito é reutilizado para segundo cadastro | 410 (token de uso único) |
| 13 | Refresh token revogado é reutilizado | 401 `sessao_invalida` |
| 14 | Login com senha errada | 401 + evento `falha_login` em `audit_log` |
| 15 | `audit_log` após o fluxo completo | Eventos `convite.criado`, `convite.aceito`, `consentimento.concedido`, `login` presentes; nenhum UPDATE/DELETE possível |

## O que o banco já garante (verificado, sem API)

- `audit_log` append-only (trigger) — `db/tests/test-0001.sh`.
- Um consentimento ativo por paciente (índice parcial único).
- Limite de 5 vagas (trigger `check_doctor_slots`).
- Convite `aceito` exige `patient_id` (CHECK).
