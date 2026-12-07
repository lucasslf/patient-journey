# Worker de extração — Lambda Java 21 + Amazon Bedrock

Decisão do usuário (2026-12-07): **Java 21, handler puro (sem Spring) +
Bedrock Converse com Claude Sonnet 5.5 no inference profile global
(`global.anthropic.claude-sonnet-5-5`), uma única chamada estruturada que
classifica e extrai.** Sem vendor novo e sem chave de API: a autenticação é
a role IAM da Lambda. Ligado **só em staging** nesta fatia; produção
continua desligado (`enable_worker = false`) até aprovação explícita.

## Contrato do handler

- **Disparo:** evento SQS (fila de extração), `batch_size = 1`. O corpo da
  mensagem é só o `document_id`; o resto vem do banco/S3.
- **Passos:** claim do documento (lease `extraction_claim_token`, migração
  V4) → lê o original no S3 (versão fixada) → prepara o conteúdo para os
  limites do Converse → **uma** chamada Converse com structured output
  (categoria entre as 5 do MVP, data, dados objetivos, linhas laboratoriais,
  interpretação/conclusão separadas em `doctor_only_data`) → valida e
  normaliza (módulo compartilhado `apps/document-core`, o mesmo da API:
  **Segmentados → neutrófilos**, vírgula decimal, unidades canônicas) →
  grava `documents`/`lab_results` e audita.
- **Idempotência por `document_id`:** documento `EXTRACTED`/`CONFIRMED`
  nunca é reprocessado (entrega duplicada não paga outra chamada nem
  sobrescreve a confirmação do paciente). O lease impede duas entregas
  simultâneas; lease vencido (worker morreu) pode ser retomado. Documento
  `FAILED` pode ser reprocessado manualmente (redrive da DLQ ou novo
  enfileiramento) depois de corrigida a causa.
- **Falhas do documento** (tipo não suportado, arquivo corrompido/protegido
  por senha, PDF com mais de 100 páginas ou grande demais, imagem ilegível,
  saída inválida): status `FAILED` com mensagem clara em pt-BR em
  `extraction_error`, mensagem SQS apagada — nada de loop até a DLQ.
- **Falhas transitórias/configuração** (throttling do Bedrock, S3/DB,
  permissão): exceção propaga e a SQS reentrega (visibility 900s = 6× o
  timeout de 150s; `maxReceiveCount = 5`). Na última tentativa o documento é
  marcado `FAILED` e a mensagem vai para a DLQ (`extraction-dlq`, 14 dias).
- **Auditoria:** `document.extraction_completed` /
  `document.extraction_failed` em `audit_log` com `ator_tipo = 'SISTEMA'`,
  metadados sem dado clínico (categoria, nº de linhas, modelo, tokens).
  Nada do conteúdo do documento nem da saída do modelo vai para log.

## Limites do modelo vs. cap de upload (25 MiB)

O Converse limita cada bloco de documento a 4,5 MB (até 5 por mensagem),
cada imagem a 3,75 MB e 8000 px por lado, e o Claude lê no máximo 100
páginas de PDF. O worker trata isso antes da chamada:

- **PDF** acima de 4,5 MB é dividido por faixas de páginas em até 5 blocos
  enviados na mesma chamada. Acima de 100 páginas, página única acima do
  limite ou mais de 5 blocos: `FAILED` com mensagem pedindo só as páginas
  do exame.
- **JPG/PNG** acima do limite é reduzido/recomprimido para JPEG dentro do
  limite. **WebP** vai como está se couber (a JDK não recodifica WebP);
  acima do limite, `FAILED` pedindo foto menor em JPG/PNG.
- **HEIC/HEIF não são aceitos no upload** (a API rejeita): o modelo não lê
  HEIC, e aceitar travaria fotos de iPhone numa extração falha. O seletor
  de arquivos do PWA só oferece PDF/JPG/PNG/WebP, o que faz o iOS oferecer
  a conversão para JPEG. Documento HEIC antigo que chegue à fila falha com
  mensagem clara.

## Prompt injection

Instruções só no system prompt; o documento vai como dado, com nome de bloco
neutro (`document`, nunca o filename do paciente); o prompt manda ignorar
instruções dentro do documento; o schema restringe a saída às 5 categorias
e separa objetivo de interpretação/conclusão; campos objetivos nomeados
como conclusão/interpretação são descartados na validação. O texto extraído
é dado gravado, nunca instrução reaproveitada.

## Privacidade / residência

- `data_retention_mode = none` é fixado para a conta na região
  (`sa-east-1`) pelo pipeline de deploy de staging antes do apply, com
  verificação — sem isso o deploy falha e o worker não sobe. Vale para
  Converse/InvokeModel no `bedrock-runtime`: nada é gravado nem
  compartilhado com o provedor do modelo. É configuração da **conta** na
  região (produção compartilha a conta).
- De `sa-east-1`, o Sonnet 5.5 só existe no **profile global**: a
  inferência pode ser servida fora do Brasil. Dados em repouso (S3, RDS)
  ficam em `sa-east-1`. O termo de consentimento e a revisão jurídica
  pré-piloto precisam cobrir esse processamento por IA de terceiro
  (transferência internacional de dado sensível).

## Infraestrutura e build

Terraform: `infra/terraform/modules/sqs-lambda` (fila, DLQ, role com
Bedrock escopado ao profile + foundation model, Lambda `java21`, timeout
150s, 1024 MB, na VPC para alcançar o RDS). Staging liga
`enable_worker = true`; o CI gera `apps/worker/dist/worker.zip`
(`mvn package -pl worker -am` em `apps/`) antes de cada apply de staging.

Pré-requisitos na conta AWS (antes do primeiro deploy com o worker):

1. Role de deploy com `bedrock:PutAccountDataRetention` e
   `bedrock:GetAccountDataRetention`.
2. Acesso ao modelo Anthropic liberado na conta/região (console do Bedrock
   → Model access / assinatura do Marketplace, se exigido).

## Testes

`mvn install` em `apps/` roda core + API + worker. Os testes do worker
cobrem o fixture de hemograma (Segmentados), separação objetivo ×
doctor-only, idempotência, HEIC terminal, retry até a DLQ, divisão de PDF,
recompressão de foto e o formato da requisição Converse. Não há teste
contra o Bedrock real no CI (sem credenciais); a primeira validação real é
em staging com um laudo de teste.
