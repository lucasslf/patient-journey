# Decisões — log das Fases 0, 1, 2, 3 e 4

Decisões fechadas pelo usuário (não reabrir) estão no plano de
implementação (§1). Este arquivo registra as decisões **técnicas** tomadas
ao construir a fundação, com o motivo e o que ficou aberto.

## Nome do produto (2026-12-10)

O nome do produto é **Patient Journey**. "OncoTimeline" nunca foi o nome
acordado e não deve aparecer em nenhuma superfície visível ao usuário
(UI, manifest, consentimento vigente, relatórios, docs do produto).
`oncotimeline` permanece apenas como codinome interno em identificadores
cuja troca quebraria deploy/dados/sessões: recursos AWS
(`oncotimeline-*`), pacote Java `br.com.oncotimeline`, nome do banco,
cookies de refresh, chaves legadas de sessão/locks e comentários de
migrações já aplicadas (checksum do Flyway). É codinome interno, não
marca nem nome do produto.

## Fechadas nesta fase

| Decisão | Escolha | Motivo |
|---|---|---|
| IaC | **Terraform (HCL)** | A fundação é independente de linguagem; o CDK exigiria escolher uma linguagem antes da decisão do usuário. Uma só ferramenta para toda a infra. |
| Banco — modelagem de usuários | `users` (login + papel) + `doctors` / `patients` (perfis) | O plano técnico §3 lista `doctors` e `patients` separados; a tarefa pedia `users` com papéis. Reconciliação: identidade de login em `users`, dados do perfil nas tabelas do plano. E-mail e senha vivem em `users`. |
| Banco — senha | Gerada pelo Terraform, no Secrets Manager | Nada de senha em tfvars, env ou repo (plano técnico §7). |
| Banco — 5 vagas | Trigger no banco + enforcement na API | O trigger é rede de segurança; a API checa dentro da transação (o trigger sozinho tem condição de corrida sob concorrência). |
| App do paciente | **Export estático (Next.js) no S3 + CloudFront** | PWA sem servidor: mais barato, cabe no desenho "CloudFront (web estática) + ALB" do plano. Se o app precisar de SSR no futuro, migra para Fargate como a web do médico. |
| Web do médico | Next.js SSR no Fargate, `basePath /medico` | Uma só origem pública (CloudFront): `/` paciente, `/medico/*` médico, `/api/*` API. |
| NAT Gateway | **1 (não 1 por AZ)** | Custo: ~$32/mês em sa-east-1 é o maior item fixo do piloto. Trade-off: se a AZ do NAT cair, as tasks privadas perdem saída. Pós-piloto: 1 por AZ. |
| CloudFront | `PriceClass_200` | Inclui edge na América do Sul; `PriceClass_100` (EUA/Europa) excluiria o edge mais próximo do piloto. |
| RDS | single-AZ, `db.t4g.micro`, 7 dias de backup | Decisão do plano técnico §2. Multi-AZ pós-piloto. |
| CI de banco | Migração aplicada + testes comportamentais em PostgreSQL 16 real | Verificação de verdade (triggers, constraints), não só parse de SQL. |
| i18n | next-intl, só `pt-BR` | Item de day-one do plano. No app estático, `setRequestLocale` é obrigatório em cada página (não só no layout) para o export funcionar. |
| API | **Java 21 + Spring Boot 4.1.3, Maven, Flyway** | Decisão do usuário (2026-11-30), mesma stack da modernização do robocode. Flyway é dono do schema (`ddl-auto: none`); migrações em `apps/api/src/main/resources/db/migration/`. |
| API — Jackson | **Jackson 2 fixado em 2.18.3** | Boot 4.1.3 empacota Jackson 3 e não põe Jackson 2 no classpath; o BOM não gerencia `com.fasterxml.jackson`. Sem o pin, as anotações Jackson 2 do código não compilariam. |
| API — enums | Labels do ENUM Postgres em MAIÚSCULAS; API serializa em minúsculas | Mapeamento JPA 1:1 via `@Enumerated(EnumType.STRING)` + `@JsonValue`/`@JsonCreator` nos enums. |
| API — convite | Token em claro só na resposta de criação (campo `@Transient`) | O banco guarda só o hash SHA-256; o link nunca é reexibido. |
| Idioma do código/UI | **Código em inglês; UI em pt-BR como tradução principal** | Decisão do usuário (2026-11-30). Vale para código novo da Fase 1 em diante; a Fase 0 foi mergeada como estava, em português. |
| API — seed de médicos | Operador cria no banco com hash BCrypt (`BCryptHashGenerator`) | Sem endpoint de cadastro de médico no MVP; o onboarding vira processo quando o piloto existir. |

## Abertas (não decidir silenciosamente)

| Item | Estado | Próximo passo |
|---|---|---|
| Linguagem do backend | **Decidida: Java 21 + Spring Boot 4.1.3** | API implementada na Fase 0; worker Lambda também Java 21 (handler puro, sem Spring), decisão de 2026-12-07. |
| Domínio | Não escolhido | Trocar os placeholders `patient-journey.local` em `docs/openapi.yaml` e configurar ACM + HTTPS (ALB e CloudFront hoje são HTTP). |
| Engine do PDF | **Decidida na Fase 5 (2026-12-08): OpenPDF programático** | Sem Chromium sidecar; ver seção da Fase 5. |
| Push de alertas | Provisório (2026-12-07) | **Só selo vermelho no painel, sem push por enquanto** (implementado na Fase 4, fatia 1). Os médicos ainda não responderam; corrigir depois se necessário. Nenhuma plumbing de push nesta fatia. |
| Validação da extração por IA | Provisório (2026-12-07) | **Validação leve, sem fila obrigatória de revisão.** O paciente confirma/corrige os dados objetivos; o médico pode validar/corrigir depois. Pendente da resposta dos médicos. |
| Runtime do worker / provedor de LLM | **Decidido (2026-12-07): Java 21 Lambda (handler puro) + Bedrock Converse, Claude Sonnet 5.5 no profile global, uma chamada estruturada** | Ver seção "Fase 1, fatia 2" abaixo. Ligado só em staging; produção desligado até aprovação. |
| Busca por medicamento (US-17/RF-15) | **Adiada na Fase 3 (2026-12-07)** | O MVP não coleta nome de medicamento em nenhum campo. O usuário foi informado de que a Fase 3 deixaria essa busca de fora por enquanto e mandou começar nessa base. Não inventar coleta/busca; reabrir com ponto de coleta e decisão dos médicos. |
| E-mail de alertas | A fornecer no primeiro deploy | `alert_email` no tfvars (ver `docs/deploy.md`). |
| Conta AWS + credenciais de deploy | A fornecer | Role OIDC + secrets do GitHub (ver `docs/deploy.md`). |
| Ícones PNG do PWA (192/512) | Antes do piloto | Gerar a partir de `apps/web-patient/public/icons/icon.svg`. |
| Estratégia de cache offline do service worker | Fase 1 | Hoje o `sw.js` só repassa requisições. |
| Retenção do `audit_log` | Proposta: vigência do vínculo + 5 anos | **Confirmar com advogado** (plano técnico §7.1). |

## Fase 1, fatia 1 — fundação de documentos (2026-12-07)

- Os médicos ainda não responderam às duas perguntas restantes do piloto.
  Por direção do usuário, o trabalho segue com os padrões mais fáceis e será
  corrigido se as respostas pedirem outra coisa:
  - **Alertas:** só selo vermelho no painel do médico; sem notificações push
    por enquanto.
  - **Validação da IA:** modelo leve; o paciente confirma/corrige e os dados
    ficam utilizáveis, sem fila obrigatória de revisão do médico.
- Upload direto ao S3 com URL pré-assinada curta (PUT vinculado a tipo e
  tamanho), conclusão idempotente que verifica o objeto e enfileira somente o
  `document_id` na SQS. Download também só por URL pré-assinada curta.
- Dados objetivos extraídos (`objective_data`, `lab_results`) ficam separados
  dos dados só do médico (`doctor_only_data`); o DTO do paciente não tem os
  campos de interpretação/conclusão.
- Normalização laboratorial obrigatória já na confirmação/validação:
  **Segmentados → neutrófilos**, vírgula decimal brasileira e unidades
  canônicas para os alertas futuros.
- Runtime do worker e provedor de LLM continuam abertos; nenhuma extração
  falsa foi implementada nesta fatia. (Decididos na fatia 2, abaixo.)

## Fase 1, fatia 2 — worker de extração (2026-12-07)

- **Runtime/provedor (decisão do usuário):** Java 21 Lambda com handler puro
  (sem Spring) + Amazon Bedrock Converse, Claude Sonnet 5.5 via inference
  profile global (`global.anthropic.claude-sonnet-5-5`), **uma** chamada
  estruturada que classifica e extrai. Sem vendor novo nem chave de API
  (auth pela role IAM). Detalhes em `apps/worker/README.md`.
- **Residência:** de `sa-east-1` o modelo só existe no profile global — a
  inferência pode sair do Brasil; dados em repouso ficam em `sa-east-1`.
  `data_retention_mode = none` é fixado para a conta na região pelo deploy
  de staging (com verificação; sem recurso Terraform no provider atual) e
  cobre o caminho Converse. Consentimento e revisão jurídica pré-piloto
  ainda precisam cobrir o processamento por IA de terceiro.
- **Staging apenas:** `enable_worker = true` só em staging; produção fica
  desligado até aprovação explícita. Pré-requisitos da conta: role de
  deploy com `bedrock:Put/GetAccountDataRetention` e acesso ao modelo
  Anthropic liberado.
- **Nós resolvidos nesta fatia:**
  - SQS: visibility 900s (6× o timeout de 150s da Lambda),
    `maxReceiveCount` 3 → 5; na última tentativa o documento vira `FAILED`
    e a mensagem vai para a DLQ.
  - HEIC/HEIF saem da allowlist de upload (o modelo não lê HEIC); o PWA só
    oferece PDF/JPG/PNG/WebP, o que faz o iOS oferecer conversão para JPEG.
  - Cap de 25 MiB vs. limites do Converse (documento 4,5 MB/bloco, até 5
    blocos; imagem 3,75 MB/8000px; PDF até 100 páginas): o worker divide o
    PDF por páginas na mesma chamada e recomprime fotos; o que não cabe
    falha com mensagem clara, sem ir para a DLQ.
  - Normalização compartilhada: `LabResultNormalizer`, categorias e status
    foram para o módulo `apps/document-core`, usado pela API e pelo worker
    (build Maven virou reactor em `apps/`; contexto Docker da API idem).
  - Prompt injection: instruções só no system prompt, bloco com nome
    neutro (nunca o filename), schema restrito às 5 categorias, objetivo e
    doctor-only separados estruturalmente e revalidados na escrita.
  - Idempotência: lease de claim no documento (migração V4);
    `EXTRACTED`/`CONFIRMED` nunca reprocessam; `FAILED` é o caminho de
    reprocesso manual (redrive da DLQ).

## Fase 1, fatia 3 — PWA do paciente de ponta a ponta (2026-12-07)

- O paciente agora consegue: abrir o convite, ler o termo LGPD vigente e
  criar a conta; entrar; enviar PDF/JPG/PNG/WebP (até 25 MiB) direto ao S3
  por URL pré-assinada com progresso; acompanhar a leitura; conferir e
  corrigir título/categoria/data, dados objetivos e resultados
  laboratoriais; confirmar a extração no modelo leve; buscar/filtrar a
  biblioteca e baixar o original por URL curta. Linha do tempo, mapa da
  jornada e eventos manuais continuam Fase 2, sem dados falsos.
- **Roteamento `/api` corrigido:** CloudFront e ALB sempre encaminharam
  `/api/*` sem reescrever, mas os controllers Spring estavam mapeados sem
  o prefixo — em staging, `/api/health`, o termo de consentimento e a
  validação de convite respondiam 401. A API agora usa
  `server.servlet.context-path: /api`; health check do ALB e smoke test do
  CI apontam para `/api/health`. O link de convite também apontava para
  `/cadastro`, rota inexistente no export estático; agora é
  `/pt-BR/cadastro.html?token=...`, e o detalhe do documento usa
  `/pt-BR/documentos/detalhe.html?id=...`. O OpenAPI foi alinhado à
  serialização real (camelCase dos DTOs Java).
- **Tokens no PWA estático (trade-off explícito):** sem servidor próprio,
  não há sessão em cookie HttpOnly sem redesenhar a autenticação (BFF).
  O access token curto fica só em memória; o refresh token rotativo e um
  resumo mínimo do usuário ficam em `sessionStorage` (escopo da aba/sessão
  do PWA), limpos no logout e em falha de refresh. Conta de médico é
  recusada no app do paciente e o refresh recém-emitido é revogado.
  Risco residual: um XSS futuro poderia ler o refresh token da sessão —
  mitigado por nunca renderizar HTML de consentimento/dados objetivos,
  mas a solução estrutural (cookie HttpOnly via BFF) fica como decisão
  pré-piloto, não desta fatia.
- **Nós que continuam abertos:** limpeza de uploads pendentes/expirados;
  apertar o CORS do bucket de documentos quando o domínio existir (hoje
  `*`); ícones PNG e estratégia offline do service worker; alertas (selo) e
  relatório nas fases seguintes. UI do médico e timeline foram entregues
  depois, nas Fases 2–3.

## Fase 2, fatia 1 — eventos manuais e linha do tempo compartilhada (2026-12-07)

- **Evento manual mínimo (RF-16/RF-17):** tipo entre os 15 do MVP + data,
  título curto opcional (máx. 120). Data futura é permitida porque consulta ou
  tratamento agendado também é item da jornada; só anos implausíveis de
  digitação são barrados (1900–2100). Paciente cria, lista, corrige e exclui
  os próprios eventos; médico vinculado lista e complementa pela API. A UI do
  médico continua Fase 3.
- **Complemento do médico é compartilhado:** como a timeline é única e
  idêntica (RF-19), o complemento (máx. 500) é detalhe factual visível ao
  paciente — nunca interpretação, comentário clínico, orientação, alerta ou
  texto de relatório. Se o paciente muda tipo/data do evento, o complemento
  antigo é removido para não descrever outro evento. Metadados de auditoria
  guardam só ação/campos alterados/contagens, nunca título ou complemento.
- **Quais documentos entram:** documentos datados já enviados
  (`received`, `queued`, `processing`, `extracted`, `confirmed` ou `failed`).
  `pending_upload`/`upload_expired` ainda não são itens da jornada e documento
  sem data fica na biblioteca até a data ser informada ou lida — a timeline
  não inventa data clínica a partir do upload. O item compartilhado não tem
  `doctorOnlyData`, erro interno de extração, alerta nem flag de relatório.
- **Ordem e filtros:** cronológica crescente; empate por `createdAt`, origem e
  ID, para paciente e médico verem a mesma sequência. Filtro por tipo aceita
  tipo de evento manual, categoria de documento ou `document` (sem categoria);
  período é inclusivo nas duas pontas e usa datas locais `LocalDate`, sem
  conversão de fuso. Paginação limitada (`page` até 1000, `size` até 100).
- **Mapa da jornada sem inferência clínica:** o bloco vem só do tipo/categoria
  registrado — laboratório→investigação; biópsia/anatomopatológico/
  imuno-histoquímica/molecular→diagnóstico; imagem→estadiamento;
  cirurgia/radioterapia→tratamento local; quimioterapia/imunoterapia/terapia
  alvo/hormonioterapia/transplante→tratamento sistêmico; consulta→seguimento.
  Internação, alta, transfusão, procedimento genérico e documento sem
  categoria ficam em “Outros registros”. O mapa organiza registros; não afirma
  que o paciente entrou, concluiu ou permanece numa fase clínica. Fases vazias
  aparecem vazias.
- **PWA:** adicionar/editar/excluir evento, timeline horizontal com lista
  legível e filtros tipo/período, mapa por fases e contagens reais na home.
  Sem dados falsos, insights ou orientação ao paciente.
- **Nós que continuam abertos:** alertas com selo (Fase 4, padrão provisório
  sem push), relatório (Fase 5), limpeza de uploads pendentes, CORS do
  bucket com domínio real, ícones PNG/offline e decisão pré-piloto de
  cookie HttpOnly/BFF. UI do médico/perfil clínico entrou na Fase 3 abaixo.

## Fase 3, fatia 1 — web do médico de ponta a ponta (2026-12-07)

- **Painel/perfil/busca reais:** login só para papel médico (conta de
  paciente é recusada e o refresh recém-emitido é revogado), painel com
  pacientes vinculados, busca, uso das 5 vagas e convites; perfil clínico
  com dados demográficos, diagnóstico informado vs. validado, tratamento
  atual editável, documentos, busca no paciente, linha do tempo
  compartilhada e complemento factual de eventos; busca global de
  documentos/eventos restrita aos pacientes vinculados; revisão de
  documento lado a lado com original por URL pré-assinada curta,
  dados objetivos/laboratoriais editáveis e seção somente médico.
- **Conferência opcional, não fila:** sob validação leve,
  `awaitingOptionalCheckCount` conta documentos `extracted`/`confirmed`
  ainda sem `doctorValidatedAt`. A UI chama isso de conferência opcional.
  Eventos sem complemento são contagem separada. Nenhum selo/contagem de
  alerta é exibido antes da Fase 4 e nenhum relatório é gerado antes da
  Fase 5.
- **Marcas RF-24 implementadas agora:** migração V6 adiciona
  `doctor_relevant` e `include_in_report` (ambos `false` por padrão), com
  API/UI do médico e auditoria por nomes de campos alterados. São dados
  só do médico: não entram no DTO do paciente nem no item compartilhado da
  linha do tempo. A geração do relatório continua Fase 5.
- **Busca honesta:** diagnóstico usa só diagnóstico informado/validado de
  pacientes vinculados; tratamento usa texto de tratamento atual e tipos
  de evento de tratamento registrados (com termos pt-BR/inglês mapeados
  para o tipo). Categoria/status filtram só documentos e retornam eventos
  vazios. **Medicamento continua fora:** o MVP não coleta nome de
  medicamento; o usuário aceitou deixar US-17/RF-15 para depois ao mandar
  começar a Fase 3 em 2026-12-07.
- **Convites:** link de uso único aparece só na criação/reemissão, fica
  apenas no estado da tela e pode ser ocultado/copiado; nunca é persistido
  nem registrado. Revogar/reemitir pede confirmação. Convite pendente
  vencido é exibido como expirado.
- **Tokens na web SSR (trade-off explícito):** embora haja servidor Next,
  ainda não há BFF/sessão própria para cookie HttpOnly sem redesenhar a
  autenticação. Espelhando o PWA: access token só em memória; refresh
  rotativo + resumo mínimo do médico em `sessionStorage`; refresh
  single-flight com uma retentativa em 401; logout revoga. Risco residual
  de XSS ler o refresh da sessão continua mitigado por renderizar texto
  clínico como texto (nunca HTML) e pela decisão pré-piloto de BFF/cookie
  HttpOnly.
- **Auditoria/privacidade:** leituras clínicas e mutações auditam ação,
  recurso e contagens/campos alterados — nunca diagnóstico, tratamento,
  texto de busca, título/complemento ou interpretação nos metadados.
  Busca e perfil são escopados por `patient.doctor.id`; marcas e
  `doctorOnlyData` não vazam para paciente/timeline.
- **Nós que continuam abertos:** geração de relatório/PDF (Fase 5), busca por
  medicamento após existir coleta, limpeza de uploads pendentes, CORS do
  bucket com domínio real, ícones PNG/offline, domínio/HTTPS e decisão
  pré-piloto de cookie HttpOnly/BFF.


## Fase 4, fatia 1 — alertas laboratoriais críticos, só selo (2026-12-08)

- **Regras fixas RF-28, sem regras customizadas:** neutrófilos (segmentados)
  `< 1000/µL`, hemoglobina `< 7,0 g/dL`, plaquetas `< 20000/µL`. Só códigos
  absolutos em unidade canônica alertam; variantes percentuais
  (`neutrophils_percent` etc.), unidade errada/ausente e valor não numérico
  nunca alertam.
- **Comparadores conservadores:** alerta só quando o resultado estabelece
  definitivamente valor abaixo do limiar. `Hb < 7` e `Hb <= 6,9` alertam;
  `Hb < 7,5`, `Hb <= 7`, `Hb > 6` e `Hb >= 6` não alertam.
- **Momento de avaliação sob validação leve:** o worker avalia na mesma
  transação em que conclui a extração, para o selo ser oportuno; a API
  reconcilia de novo na confirmação/correção do paciente e na
  validação/correção do médico. `sourceState` registra
  `extracted`/`patient_confirmed`/`doctor_validated`, e a UI do médico
  rotula alerta sobre IA ainda não confirmada pelo paciente.
- **Ciclo de vida:** um alerta aberto (`active`/`acknowledged`) por
  documento + regra, garantido por índice parcial único; reprocessamento e
  correções atualizam o snapshot em vez de duplicar. Reconhecer remove o
  selo; resolver é ação explícita do médico; corrigir para valor não
  crítico ou remover o resultado resolve automaticamente
  (`corrected_value`/`result_removed`), preservando histórico. Exame novo
  normal **não** apaga alerta antigo não reconhecido. Falha de
  reprocessamento resolve com `extraction_failed`.
- **Backfill:** a migração V7 cria alertas ativos para documentos já
  `extracted`/`confirmed` com resultado definitivamente crítico, com
  auditoria de sistema sem valores clínicos nos metadados.
- **Privacidade:** alertas são só do médico vinculado — selo vermelho com
  rótulo textual ao lado do nome no painel/lista, seção no perfil clínico e
  na revisão do documento, com reconhecer/resolver. Nenhum campo de alerta
  entra em DTO, timeline ou busca do paciente. Sem push até os médicos
  responderem.

## Fase 5, fatia 1 — relatório editável da linha do tempo (2026-12-08)

- **Um relatório, só do médico:** rascunhos duráveis em `timeline_reports`
  (V8), com FK composta paciente/médico, período opcional inclusivo,
  concorrência otimista por `version` e lista de relatórios gerados no
  perfil do paciente e no painel. Paciente não tem rota, DTO ou UI de
  relatório.
- **Template determinístico, sem IA clínica:** identificação, diagnóstico
  informado/validado, linha do tempo, documentos analisados,
  anatomopatológico/biomarcadores, imagem/laboratório relevantes,
  tratamentos, tratamento atual, internações/intercorrências e anexo visual.
  Seção sem dado diz “Sem registro no período”; nenhuma interpretação,
  prognóstico ou sugestão de conduta é gerada. Interpretação/conclusão já
  registrada em documento anatomopatológico pode ser transcrita com esse
  rótulo para o médico conferir/editar.
- **Seleção compreensível:** todos os documentos datados do período entram em
  “Documentos analisados”, com destaque para `include_in_report`/`relevant`.
  Imagem/laboratório detalhados são os marcados como relevantes ou para o
  relatório; sem marcação, a seção diz isso e os exames continuam listados
  em documentos analisados. Documento sem data fica fora até a data ser
  informada. Período com mais de 1000 documentos/eventos pede período menor,
  em vez de truncar silenciosamente.
- **Edição preservada:** `generated_content` é o snapshot do template e
  `edited_content` é o texto do médico. Regenerar cria um novo rascunho;
  nunca sobrescreve edições. Salvar com versão antiga retorna 409.
- **PDF/PNG sob demanda, sem cópia no S3:** OpenPDF 3.0.7 (Java 21,
  dual MPL-2.0/LGPL-2.1, jar ~2,3 MB, dependências opcionais não puxadas)
  gera o PDF programaticamente, sem Chromium sidecar. A imagem PNG é gerada
  no servidor a partir do snapshot da geração, embutida como anexo visual e
  baixável separadamente; acima de 120 itens, a imagem indica quantos itens
  adicionais estão no texto. Exportações são transmitidas com
  `Cache-Control: no-store` e nome de arquivo sem PHI. O bucket de relatórios
  continua sem uso nesta fatia para evitar segunda cópia de PHI e superfície
  de retenção/versionamento; armazenamento futuro precisa decisão própria.
- **Auditoria:** criação/edição/exportação auditam contagens, presença de
  período, flag de edição e formato — nunca texto do relatório nem valores
  clínicos.
- **Incidente de staging codificado:** após a Fase 4, a API crash-loopou por
  OOM de heap Java ao parsear JPQL com 256 CPU/512 MiB. A mitigação direta
  (1024 MiB + `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70.0`, task definition
  revisão 10) foi codificada no Terraform para o próximo deploy não reverter
  staging, e o deploy de staging agora aguarda `/api/health`.

## Fase 6, fatia 1 — hardening LGPD do piloto (2026-12-08)

- **Exportação/portabilidade do paciente:** `GET /me/dados` (papel paciente)
  baixa JSON `no-store`, nome sem PHI, com conta/perfil, consentimentos
  (versão/hash/timestamps), médico vinculado mínimo, metadados e dados
  objetivos de documentos, resultados laboratoriais, eventos manuais,
  timeline factual e links pré-assinados curtos para originais enviados.
  Limites explícitos (1000 documentos, 1000 eventos, 10000 resultados)
  retornam 422 em vez de truncar. Auditoria guarda só contagens.
- **Cegueira do paciente preservada:** exportação/UI/payloads do paciente não
  têm interpretação, conclusão, insight, alerta, comentário/complemento do
  médico, relatório, flags de relevância/relatório, diagnóstico validado nem
  tratamento atual. JSON objetivo é sanitizado recursivamente como defesa em
  profundidade. **Revisão jurídica precisa confirmar o escopo LGPD de
  acesso/exportação de material autorado pelo médico antes do piloto; esta
  fatia não muda silenciosamente a regra de produto.**
- **Revogação provisória:** `POST /me/revogar-consentimento` é idempotente e
  auditado. Revogar bloqueia novos uploads, conclusão/enfileiramento,
  confirmação de extração e processamento no worker, além de todo acesso
  clínico do médico (perfil, documentos, eventos, timeline, busca, relatórios
  e alertas). Registros e auditoria são preservados; paciente mantém
  exportação, seus próprios registros e pedido de exclusão. Na lista do
  médico resta placeholder mínimo (nome, estado de privacidade, data do
  vínculo) e a vaga continua ocupada. Reconsentimento explícito ao termo
  vigente restaura acesso/processamento e reenfileira documentos
  `RECEIVED`/`QUEUED`/`PROCESSING` após o commit.
- **Exclusão e purga:** `DELETE /me/conta` exige senha atual e confirmação
  `EXCLUIR MINHA CONTA`, grava `deletion_requested_at`/`purge_after` (+30
  dias), desativa o usuário, revoga refresh tokens e bloqueia access tokens
  já emitidos pela checagem de usuário ativo. Médico perde acesso clínico;
  vaga continua ocupada até a purga remover a linha do paciente. Job diário
  idempotente com lease apaga todas as versões/delete markers S3 dos
  originais e depois alertas, relatórios, resultados, documentos, eventos,
  consentimentos, convites aceitos, paciente e usuário. `audit_log` permanece
  append-only minimizado, com `patient_id` anulado por FK; evento de purga
  guarda só contagens. Retenção legal/auditoria ainda exige confirmação
  jurídica.
- **Termo e canal de privacidade:** novo rascunho `2026-12-08-v2`, marcado
  pendente de revisão jurídica, cobre leitura por IA/Bedrock, perfil global
  e possível transferência internacional de inferência, revogação e exclusão.
  Não é texto aprovado. Domínio/caixa de privacidade ainda não foram
  escolhidos: `PRIVACY_CONTACT_EMAIL` é configurável, vazio significa “não
  publicado” na UI e continua bloqueador pré-piloto. Nenhum e-mail fictício é
  publicado. Advogado precisa decidir se pacientes antigos devem reconsentir
  à v2 antes do piloto/continuação do processamento.
- **Operação/métricas:** `docs/incident-runbook.md` cobre detecção,
  contenção, evidências, severidade, decisão ANPD/titulares, registro de
  incidentes por 5 anos, fronteira staging/produção, rollback/health check e
  lição OOM/CPU. `docs/pilot-metrics.md` define consultas agregadas sem PHI
  para PRD §10; alerta verdadeiro positivo exige adjudicação médica e tempo
  até timeline útil é proxy explícito, não prova de utilidade.

## Fase 6, fatia 2 — prontidão operacional do piloto (2026-12-08)

- **Limpeza de uploads pendentes:** URL pré-assinada vive 10 minutos e pode
  ser renovada enquanto o documento está `pending_upload`. Job horário na
  API expira em lote limitado (100) documentos cuja última URL venceu há
  pelo menos 24 horas (`pending-upload-cleanup-grace-hours`), reivindicando
  cada linha atomicamente antes de apagar todas as versões/delete markers
  do objeto parcial/órfão no S3 e marcar `upload_expired`. Falha no S3
  libera a reivindicação e tenta de novo; conclusão/renovação concorrente
  perde com `upload_expired` em vez de enfileirar um objeto em exclusão.
  Auditoria guarda só contagens expiradas/falhas. Revogação/exclusão não
  bloqueiam essa limpeza porque ela não processa dado clínico, só remove
  original abandonado; purga de conta continua idempotente.
- **PWA do paciente:** ícones PNG 192/512 e maskable 512 gerados da marca
  SVG por script versionado. Service worker cacheia só shell/ativos
  estáticos versionados, com navegação network-first; nunca cacheia API,
  documentos, URLs pré-assinadas, autenticação, área do médico, requisições
  cross-origin/não-GET ou com `Authorization`. Query strings de navegação
  não são armazenadas. Offline mostra o shell e erro de carregamento, não
  dado clínico antigo. Atualização ativa sem forçar reload de tarefa em
  andamento.
- **Onboarding de médicos:** `docs/doctor-onboarding.md` é o processo do
  operador (sem cadastro público/admin, sem usuários falsos). Hash BCrypt
  é gerado lendo a senha do console/stdin, nunca argv. Runbook cobre
  verificação, convite de uso único, vagas, limitação de reset/rotação,
  separação staging/produção e hold de produção até os médicos verem o
  produto.
- **Revisão de strings/disclaimer:** paciente, médico e relatório PDF/PNG
  dizem que é ferramenta de organização e não substitui avaliação médica.
  Paciente não recebe linguagem de interpretação/alerta/relatório; médico
  vê explicitamente selo sem push e conferência opcional sem fila
  obrigatória. Termo LGPD continua rascunho e canal de privacidade não
  publicado continua bloqueador pré-piloto.
- **CORS de documentos:** wildcard removido. Staging permite só a origem
  CloudFront exata; produção fica sem regra CORS até a origem real ser
  configurada em `documents_cors_allowed_origins`, com validação que
  rejeita wildcard/path. API continua same-origin via CloudFront, sem CORS
  Spring.
- **Maven Central 429:** Docker da API usa cache mount do BuildKit e CI não
  repete automaticamente o build da API para não martelar rate limit.

## Fase 6, fatia 3 — sessão e senha (2026-12-08)

- **Refresh só em cookie HttpOnly:** login/refresh/alteração de senha
  devolvem só o access token curto no JSON (memória do navegador). O
  refresh rotativo (30 dias, hash no banco) vai apenas em cookie
  `oncotimeline_refresh_<papel>`, HttpOnly, SameSite=Strict, `Path=/api/auth`,
  Secure em ambiente implantado. Um cookie por papel porque paciente e
  médico compartilham a origem CloudFront: sessões coexistem e login com
  papel errado revoga/limpa só o cookie daquele papel. Clientes selecionam
  o cookie com `X-Session-App`; o servidor valida token e papel.
- **Nada em web storage:** `sessionStorage` não guarda mais refresh nem
  resumo do usuário; a entrada legada é apagada na inicialização dos dois
  apps. Recarregar restaura a sessão via `POST /auth/refresh` (cookie).
  Refresh é single-flight por aba e serializado entre abas com Web Locks
  quando disponível, porque o cookie rotaciona a cada uso. Service worker
  continua sem cachear API/auth.
- **CSRF:** endpoints de auth (login/refresh/logout/senha) exigem
  Origin/Referer da allowlist exata `AUTH_ALLOWED_ORIGINS` (sem wildcard),
  além de SameSite=Strict e corpo JSON. Terraform alimenta a allowlist com
  as mesmas origens exatas do CORS de documentos (staging CloudFront;
  produção vazia falha fechado até domínio/origem real) e fixa
  `AUTH_COOKIE_SECURE=true` no ECS. CloudFront encaminha Origin/Referer e
  cookies em `/api/*`. Local HTTP exige opt-in explícito
  (`AUTH_COOKIE_SECURE=false` + origens locais). Sem CORS Spring: API é
  same-origin.
- **Logout sem access válido:** idempotente pelo cookie (revoga e limpa),
  protegido pela checagem de origem; não exige refresh-first.
- **Alteração de senha:** paciente (Privacidade) e médico (painel) com
  senha atual + nova de 12–72 caracteres e confirmação. Revoga todas as
  sessões de refresh e emite uma nova só para o navegador atual; access
  tokens de outros aparelhos vivem no máximo o TTL curto do JWT. Audita
  `senha_alterada`/`falha_alteracao_senha` sem segredos. Senha atual errada
  retorna 422 (clientes não fazem rotate+retry) e há limite em memória de
  5 falhas/15 min por usuário na instância da API — limitador compartilhado
  é item pré-escala. Sem reset por e-mail até existir domínio/caixa
  verificados; runbook de onboarding mantém reset assistido pelo operador.
- **Sem migração:** `refresh_tokens` não muda; sessões antigas em
  `sessionStorage` são descartadas e exigem novo login após o deploy.

## Fase 6, fatia 4 — arquivamento/vagas e limitador compartilhado (2026-12-08)

- **Arquivar (discharge):** médico arquiva paciente vinculado com
  confirmação explícita (`POST /doctor/patients/{id}/discharge`). Acesso
  clínico do médico termina imediatamente em perfil, documentos, eventos,
  timeline, busca, relatórios e alertas; a vaga libera na hora; nada é
  apagado e conta/dados/exportação/consentimento/exclusão do paciente
  permanecem. `patients.doctor_id` mantém o par original e
  `discharged_at`/`discharged_by_doctor_id` registram o arquivamento
  (constraint exige o próprio médico vinculado). Lista mostra só
  placeholder mínimo arquivado, sem contagens/alertas/detalhes clínicos.
- **Precedência vaga × privacidade:** revogar consentimento ou pedir
  exclusão antes de arquivar mantém a vaga ocupada até a purga e o
  arquivamento é recusado (409) — arquivar não contorna a regra. Arquivar
  antes libera a vaga de forma definitiva para esse vínculo, mesmo se o
  paciente revogar/pedir exclusão depois.
- **Revincular:** só o mesmo médico, com confirmação, vaga livre,
  consentimento ativo e sem pedido de exclusão; outro médico recebe 403 e
  nunca "assume" paciente arquivado. Decisões de vaga (convite, cadastro,
  arquivar, revincular) travam a linha do médico; trigger
  `check_doctor_slots` conta só pacientes não arquivados + convites
  pendentes e também barra revinculação sem vaga no banco.
- **Processamento após arquivar:** upload/extração/confirmação são do
  paciente e seguem sob consentimento ativo; extração pendente pode
  terminar. Alertas podem ser reconciliados, mas ficam invisíveis ao
  médico até uma revinculação válida. Paciente vê aviso factual de vínculo
  encerrado, sem linguagem de interpretação/alerta/relatório.
- **Limitador compartilhado:** falhas de login e de senha atual na troca de
  senha são linhas em `auth_attempt_failures` (banco, todas as tasks da
  API), com chave SHA-256 de escopo + identificador/IP — e-mail, IP, senha
  e PHI nunca são gravados/logados; auditoria de falha de login não carrega
  mais o e-mail. Limites/15 min: login 10 por identificador e 30 por IP;
  troca de senha 5 por usuário e 20 por IP. Sucesso limpa o balde do
  identificador/usuário (não o de IP). Check/record/reset usam transação
  `REQUIRES_NEW` (falha persiste apesar do rollback do login) e advisory
  lock por balde serializa concorrência. Limpeza limitada poda expirados
  por balde e em lote horário. **Fail-closed:** se o limitador estiver
  indisponível, login/troca retornam 503 em vez de seguir sem limite.
- **IP do cliente:** atrás de CloudFront+ALB o endereço remoto é interno.
  `/api/*` usa cache policy gerenciada CachingDisabled + origin request
  policy própria (`allViewerAndWhitelistCloudFront`) que encaminha todos
  os headers/cookies/query do viewer e adiciona
  `CloudFront-Viewer-Address`; o ECS fixa
  `AUTH_TRUST_VIEWER_ADDRESS_HEADER=true`; sem esse opt-in o header é
  ignorado. `X-Forwarded-For` nunca é confiável (cliente pode anexar).
  **Nunca** colocar header `CloudFront-*` no `forwarded_values` legado: a
  AWS rejeita no UpdateDistribution (deploy de staging falhou em
  2026-12-08 e o mesmo apply já tinha destruído os serviços ECS, deixando
  staging fora do ar). Guard no CI:
  `infra/terraform/scripts/check-cloudfront-forwarded-headers.py`.

## Fase 6, fatia 5 — ensaio do piloto e codificação da role de deploy (2026-12-08)

- **Ensaio sintético no CI:** `PilotRehearsalE2ETest` roda a API real
  contra PostgreSQL (serviço do CI) com storage/fila falsos e fixture
  claramente sintética: convite → cadastro/consentimento → login por
  cookie → upload → extração stub → confirmação → evento/timeline →
  revisão/alerta do médico → relatório PDF/PNG → exportação →
  revogar/reconsentir → arquivar/revincular → troca de senha, com
  asserções de cegueira do paciente. Sem usuário clínico falso em staging
  e sem PHI real. Playwright ficou fora: o ensaio de API cobre o contrato;
  QA visual/teclado/leitor de tela é checklist manual pré-piloto.
- **Role de deploy codificada:** as permissões adicionadas à mão na IAM
  (retenção zero do Bedrock, event source mappings da Lambda, origin
  request policies do CloudFront) vivem em
  `infra/iam/github-deploy-policy-additions.json`, referenciadas em
  `docs/deploy.md` e protegidas por guard no CI contra remoção/alargamento
  silencioso. Recurso `*` só onde a AWS exige (retenção Bedrock e
  `ListOriginRequestPolicies`).
- **Backup/restore:** `docs/backup-restore.md` registra o que o Terraform
  realmente liga (RDS PITR com retenção de 7 dias, versionamento S3,
  state versionado) e os limites (single-AZ, sem cross-region, RTO não
  medido). Alarmes de memória ECS, erros da Lambda e profundidade da DLQ
  foram adicionados porque o runbook já os listava como fonte de detecção.
- **Acessibilidade:** alvos de toque do app do médico sobem para ≥44px
  (botões, inputs, navegação), foco visível cobre textarea nos dois apps,
  e testes estáticos guardam essas regras. Contraste/labels já seguiam o
  padrão das fatias anteriores; QA manual continua no checklist.
- **Go/no-go:** `docs/pilot-readiness.md` separa engenharia entregue dos
  bloqueadores externos (respostas dos médicos, revisão jurídica LGPD,
  domínio/caixa de privacidade, reset por e-mail, contatos/drill, médicos
  verem o produto, hold de produção).

## Adversarial mediums 2 — correção de alertas (2026-12-09)

- **M5:** alerta resolvido não ressuscita em revalidação rotineira; só valor
  materialmente pior (≥20% abaixo do snapshot resolvido) reabre. Alerta
  reconhecido que piora na mesma margem volta a selo ativo.
- **M6:** correção do paciente sobre alerta ativo ainda não visto pelo
  médico não resolve em silêncio: selo permanece com
  `needsDoctorReview` até o médico reconhecer/resolver.
- **M7:** legibilidade da extração persistida e visível (paciente e médico);
  DTO do alerta carrega legibilidade, data do exame e unidade original;
  confirmar/validar com `labResults: null` não promove o rótulo de origem.
- **M8:** guardrails de plausibilidade apenas para valores absurdos
  (negativo, zero, percentual >100, ordens de magnitude impossíveis — ex.
  Hb 65 g/dL): não disparam alerta e são sinalizados "Valor a conferir";
  desvio extremo da faixa de referência sinaliza, mas alerta crítico
  continua disparando. Sem cortes clínicos inventados.
- **M9:** mesmo exame enviado duas vezes não duplica selo (contagem por
  impressão digital do exame); crítico antigo superado por resultado normal
  mais novo não gera selo novo; V14 resolve alertas abertos de pacientes
  com consentimento revogado/exclusão pedida (alta médica não resolve:
  selo fica invisível até religação).
- **M13 (mediums 4):** guard re-verificado imediatamente antes de presign
  (médico), antes de devolver bytes de relatório e antes da chamada ao
  modelo no worker. Residual documentado: URL presignada já emitida vale
  até o TTL curto (padrão 2 min, teto 5) — presign S3 não é revogável.
- **M14:** purga anonimiza a trilha de auditoria do paciente (V15):
  `ator_id`/`resource_id` nulos e chaves `ruleCode`/`termVersion` removidas
  dos metadados; ação, timestamp, resultado e contagens permanecem.
- **M15:** exportação inclui o complemento factual visível ao paciente e
  pagina por todos os registros (sem falha dura por volume), com manifesto
  de completude. Material só-do-médico continua fora.
- **M16:** teto de pixels checado no cabeçalho antes de decodificar
  (subamostragem no decode); EXIF/metadados removidos de JPEG/PNG/WebP e
  PDFs re-salvos sem metadados/anotações/camadas ocultas antes do Bedrock.
- **M17:** classificação de erros corrigida — saída inválida/incompleta do
  modelo é transitória (redelivery até o teto); rejeição permanente do
  provedor e original ausente no S3 falham terminalmente de imediato.

## Adversarial mediums 5 (2026-12-09)

- **Backup (M20):** retenção RDS padrão 7→14 dias (validada 7–35),
  `delete_automated_backups = false`, segredos com recovery window de 30
  dias e Multi-AZ como variável opt-in default desligada por custo.
  Object Lock/replicação cross-region não foram ligados: Object Lock em
  bucket existente conflita com purga LGPD e pode exigir migração;
  replicação viola a restrição atual de dados em repouso em `sa-east-1`
  sem decisão jurídica. Drill cronometrado continua obrigatório e não
  foi executado por esta mudança.
- **Paciente (M21/M22/M23):** preview inline do original com renovação,
  desfazer remoção, labels distintos, referência recolhida, estados
  honestos de metadados/revogação/vínculo encerrado, contagens de falha/
  pendente e polling limitado com erro visível e retry manual nos dois apps.
- **Runbooks/senha inicial (M24):** contatos inexistentes viraram
  **OWNER DECISION REQUIRED** (sem inventar canais), playbooks ganharam
  comandos/identificadores e contas semeadas usam
  `must_change_password` (V16) com bloqueio server-side até a troca.

## Extraction provider: Gemini Flash for the pilot (2026-12-11)

- Bedrock extraction is blocked: the account's applied TPM quota for every
  Claude model is 0 (published default 6,000,000), which surfaces as
  `AccessDeniedException: ... is not available for this account`. Agreement,
  authorization, entitlement and region are all AVAILABLE/AUTHORIZED.
- Pilot principle (user, 2026-12-11): concept proof, nobody paying yet,
  cheapest adequate model wins, no SOTA required. The worker therefore
  defaults to `EXTRACTION_PROVIDER=gemini` (Gemini Flash direct API, model
  configurable via `GEMINI_MODEL_ID`); the Bedrock path stays behind
  `EXTRACTION_PROVIDER=bedrock` for later.
- The Gemini API key lives in Secrets Manager
  (`<project>-<environment>-gemini-api-key`); Terraform creates only a
  `REPLACE_ME` placeholder and ignores later value changes. The real key is
  set out of band and never committed. The worker refuses to run with the
  placeholder.
- **Free-tier data caveat:** Google may use free-tier content to improve its
  products. Until the Google project is on the paid tier, only synthetic or
  the team's own test documents may be sent for extraction — never real
  patient documents. Consent/LGPD wording for the Gemini processor must be
  reviewed before real patient data flows through it.
