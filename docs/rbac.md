# RBAC — regras de acesso e matriz de testes (Fases 0 e 1)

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
| `POST /auth/login` | público | Credenciais válidas; conta inativa → 401 genérico; origem exata (CSRF); refresh só em cookie HttpOnly; limitador compartilhado por identificador/IP (hash) → 429, fail-closed 503 |
| `POST /auth/refresh` | público (cookie de refresh) | Cookie do papel em `X-Session-App` válido e não revogado; rotaciona; origem exata (CSRF) |
| `POST /auth/logout` | público (cookie de refresh) | Idempotente; revoga o refresh do cookie e limpa o cookie; origem exata (CSRF) |
| `POST /auth/password` | `medico`, `paciente` | Senha atual + nova 12–72 com confirmação; revoga todas as sessões e emite uma nova só para este navegador; limitador compartilhado por usuário/IP (hash) → 429, fail-closed 503 |
| `POST /invites` | `medico` | Cria na conta do médico autenticado; 5 vagas → 409 |
| `GET /invites` | `medico` | Só os convites do médico autenticado |
| `GET /invites/{id}` | `medico` | 403 se o convite é de outro médico |
| `POST /invites/{id}/revogar` | `medico` | 403 se o convite é de outro médico; 409 se não pendente |
| `POST /invites/{id}/reemitir` | `medico` | Idem; revoga o antigo e cria um novo |
| `GET /convites/{token}/validar` | público | Devolve só nome do médico + expiração; 410 se inválido |
| `GET /termos/consentimento/atual` | público | Termo vigente + hash |
| `POST /cadastro?token=...` | público (com token) | Token válido + consentimento com hash do termo vigente |
| `GET /me` | `medico`, `paciente` | Perfil conforme o papel; paciente nunca recebe campos clínicos |

## Regras por endpoint (Fase 1, fatia 1 — documentos)

| Endpoint | Papéis | Regra |
|---|---|---|
| `POST /documents/uploads` | `paciente` | Cria upload pendente só para o próprio paciente; valida tipo/extensão e tamanho; devolve URL pré-assinada curta de PUT |
| `POST /documents/{id}/upload-url` | `paciente` | Só documento próprio ainda pendente; emite nova URL curta |
| `POST /documents/{id}/complete-upload` | `paciente` | Só documento próprio; verifica objeto no S3, marca recebido e enfileira `document_id`; idempotente/repetível |
| `GET /documents` | `paciente` | Só documentos próprios; busca/filtros por categoria, status e período |
| `GET /documents/{id}` | `paciente` | Só documento próprio; DTO sem campos só do médico |
| `POST /documents/{id}/download-url` | `paciente` | Só documento próprio já enviado; URL curta; audita emissão |
| `PATCH /documents/{id}` | `paciente` | Só documento próprio; corrige título, categoria e data |
| `POST /documents/{id}/confirm-extraction` | `paciente` | Só documento próprio extraído; confirma/corrige dados objetivos e resultados laboratoriais (validação leve) |
| `GET /doctor/patients/{patientId}/documents` | `medico` | Só paciente vinculado ao médico autenticado |
| `GET /doctor/documents/{id}` | `medico` | Só documento de paciente vinculado; inclui dados só do médico |
| `POST /doctor/documents/{id}/download-url` | `medico` | Só documento de paciente vinculado já enviado; URL curta; audita emissão |
| `POST /doctor/documents/{id}/validate` | `medico` | Só documento extraído de paciente vinculado; valida/corrige dados objetivos e só do médico |

Auditoria de documentos: criação do upload, emissão de URL de upload,
conclusão do upload, enfileiramento, leitura clínica, emissão de URL de
download, edição de metadados, confirmação do paciente e validação do médico.
Metadados de auditoria não carregam valores clínicos nem nomes de arquivo.

## Regras transversais

1. **Acesso cruzado → 403, nunca 404.** Um médico pedindo o convite de
   outro médico recebe 403 (não revela se o recurso existe).
2. **Sem token ou token expirado → 401.**
3. **Cegueira do paciente:** interpretação, conclusão extraída, insight,
   alerta, comentário médico e relatório não existem no serializer do
   papel paciente — em nenhum endpoint, presente ou futuro.
4. **Auditoria:** login, falha de login, logout, convite criado/revogado/
   aceito, consentimento concedido e os eventos de documentos acima geram
   eventos em `audit_log`.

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

## Regras por endpoint (Fase 6, fatia 1 — direitos LGPD)

| Endpoint | Papéis | Regra |
|---|---|---|
| `GET /me/privacy` | `paciente` | Só estado de privacidade do próprio paciente; contato só se configurado |
| `GET /me/dados` | `paciente` | Exportação JSON do próprio paciente, sem dados só do médico/alertas/relatórios/flags |
| `POST /me/revogar-consentimento` | `paciente` | Idempotente; bloqueia novos uploads/extração e acesso clínico do médico |
| `POST /me/consentimento` | `paciente` | Reconsentimento explícito ao termo vigente; restaura acesso/processamento |
| `DELETE /me/conta` | `paciente` | Senha + confirmação; bloqueia sessões/acesso do médico e agenda purga em 30 dias |

Regras transversais da Fase 6:

- Consentimento revogado ou exclusão solicitada bloqueia perfil clínico,
  documentos, eventos, timeline, busca, relatórios e alertas do médico. A
  lista do médico mostra só placeholder mínimo e a vaga segue ocupada até a
  purga.
- Worker não reivindica, conclui nem falha extração sem consentimento ativo e
  sem pedido de exclusão. Reconsentimento reenfileira documentos pendentes.
- Conta com exclusão solicitada é inativa: login, refresh e access token já
  emitido deixam de autenticar.
- Exportação não inclui segredos, chaves S3, auditoria, alertas, relatórios,
  flags, complemento/comentário do médico, diagnóstico validado ou tratamento
  atual.

## Regras por endpoint (Fase 6, fatia 4 — arquivamento e limitador)

| Endpoint | Papéis | Regra |
|---|---|---|
| `POST /doctor/patients/{patientId}/discharge` | `medico` | Só paciente do próprio médico, confirmação explícita; libera vaga e encerra acesso clínico; idempotente; 409 se consentimento revogado/exclusão pedida antes (vaga segue até purga) |
| `POST /doctor/patients/{patientId}/relink` | `medico` | Só o médico original, confirmação, vaga livre, consentimento ativo e sem exclusão; outro médico → 403 |

- Paciente arquivado: placeholder mínimo na lista (sem contagens/alertas),
  fora de busca/relatórios recentes/totais; perfil/documentos/eventos/
  timeline/busca/relatórios/alertas do médico retornam 403.
- Paciente arquivado mantém login, dados factuais, upload/extração sob
  consentimento, exportação, revogação/reconsentimento e exclusão.
- Limitador de auth é compartilhado no banco entre tasks da API, com
  chaves hash de identificador/IP, limpeza limitada e fail-closed.
