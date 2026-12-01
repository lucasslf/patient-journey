# Worker de extração — Lambda (shell, Fase 0)

## Estado: aguardando a Fase 4 (runtime a decidir)

A linguagem da API já foi decidida (Java 21 + Spring Boot); o runtime do
worker é uma decisão separada, a tomar na Fase 4 — provavelmente Java
também, mas não decidido. Este diretório é o shell: o contrato do handler
está definido abaixo; a implementação chega com o runtime.

## Contrato do handler

- **Disparo:** evento SQS (fila de extração), `batch_size = 1` — um
  documento por vez. O evento carrega `document_id` (e só ele; o handler
  busca o resto no banco/S3).
- **Passos (plano técnico §5):** ler o original no S3 → classificar em uma
  das 5 categorias do MVP → extrair os dados objetivos (schema por
  categoria, PRD RF-09) → normalizar (mapeamento obrigatório
  **Segmentados → neutrófilos**, padronizar unidades) → gravar
  `documents`/`lab_results` com status atualizado.
- **Idempotência por `document_id`:** reprocessar o mesmo documento não
  duplica linhas nem alertas (a SQS entrega ao menos uma vez).
- **Falhas:** erro lança exceção e a mensagem volta para a fila (backoff);
  após 3 tentativas vai para a DLQ (`extraction-dlq`). Status
  `falha_extracao` fica visível para reprocesso manual.
- **LLM:** somente tier pago com zero-retenção; nunca tier gratuito para
  dado de saúde (plano técnico §7). A chave vai no Secrets Manager — nunca
  em código ou variável de ambiente.
- **Auditoria:** registrar `extracao_concluida` / `extracao_falhou` em
  `audit_log` com `ator_tipo = 'sistema'`.

## Infraestrutura

A fila, a DLQ, a role e o trigger já existem no Terraform
(`infra/terraform/modules/sqs-lambda`). A função só é criada com
`enable_worker = true` + `worker_zip_path` + `worker_runtime` +
`worker_handler` (ver `envs/*/terraform.tfvars.example`).

## Quando o runtime for decidido (Fase 4)

1. Implementar o handler aqui e o passo de build que gera
   `apps/worker/dist/worker.zip`.
2. Preencher `worker_runtime` (ex.: `java21`, `python3.12`) e
   `worker_handler` no tfvars do ambiente.
3. Ligar `enable_worker = true` e aplicar o Terraform.
