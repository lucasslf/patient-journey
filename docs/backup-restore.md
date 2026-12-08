# Backup, restore e drill — Patient Journey

> Prontidão operacional do piloto (Fase 6, fatia 5). Valores abaixo são os
> codificados no Terraform; restaurar de verdade exige decisão da
> coordenação e registro no runbook de incidentes. Não inventar contatos.

## O que existe (verificado no Terraform)

| Recurso | Proteção codificada | Limite conhecido |
|---|---|---|
| RDS PostgreSQL 16 (`sa-east-1`, single-AZ) | Snapshots automáticos, retenção padrão **7 dias** (`db_backup_retention_days`), janela 03:00–04:00 UTC, storage criptografado, `copy_tags_to_snapshot`, snapshot final ao excluir, `deletion_protection` ligado em production | Single-AZ: falha de AZ derruba o banco até restore/failover manual. PITR só dentro da retenção de 7 dias |
| S3 documentos/relatórios/PWA | Versionamento ligado nos 3 buckets, SSE-S3, acesso público bloqueado, lifecycle só aborta multipart incompleto (7 dias) | Sem replicação cross-region; exclusão de versões é definitiva (purga LGPD depende disso) |
| State do Terraform | Bucket S3 com versionamento + lock DynamoDB, `encrypt = true` no backend | Bucket/lock são bootstrap manual (docs/deploy.md §2): conferir versionamento, bloqueio de acesso público e criptografia na conta antes do piloto |
| Segredos | Senha do RDS e segredo JWT no Secrets Manager | Restore precisa recriar/religar segredos; nunca copiar segredo para documento |
| Alarmes | Billing, CPU/memória ECS (api/web), RDS espaço livre, ALB 5xx, erros da Lambda do worker, profundidade da DLQ de extração | Alarme só avisa se `alert_email` estiver assinado no SNS; confirmar assinatura |

## RPO/RTO assumidos para o piloto

- **RPO (banco):** até ~5 minutos dentro da janela de PITR de 7 dias
  (logs de transação do RDS), desde que os snapshots automáticos estejam
  ativos. Fora da retenção, sem restore pontual.
- **RPO (documentos):** versões S3 preservam sobrescritas/exclusões
  acidentais até a purga definitiva; não há cópia em outra região.
- **RTO:** não prometido. Restore de RDS + reaplicar Terraform + redeploy
  é operação manual de horas, não minutos. Qualquer compromisso com
  médicos/pacientes precisa de número medido em drill, não desta estimativa.

## Ordem de restore (banco perdido/corrompido)

1. Congelar escrita: pausar worker/fila e, se necessário, tirar a API do
   ar. Registrar horário e último estado bom conhecido.
2. Preservar evidências (runbook de incidentes) antes de restaurar.
3. Restaurar o RDS para uma **nova** instância (PITR/snapshot) na mesma
   VPC/subnets privadas e security group; nunca sobrescrever a instância
   atual sem decisão registrada.
4. Validar na instância restaurada: Flyway/schema, contagens agregadas,
   último `audit_log`, integridade de vínculos paciente–médico.
5. Apontar a API (Terraform/ECS) para a instância restaurada, conferir
   segredo no Secrets Manager e subir com health check verde.
6. Reconciliar S3 × banco: documentos no banco sem objeto e objetos sem
   linha no banco viram lista de investigação — não apagar nada no impulso.
7. Retomar fila/worker só depois de confirmar consentimentos/revogações
   restaurados; documento revogado/excluído não pode ser processado.
8. Comunicar médicos/pacientes conforme decisão jurídica e registrar
   janela de perda de dados, se houver.

## Restore de documento S3

- Versão anterior: listar versões do objeto e restaurar a versão correta
  (copiar sobre a atual), conferindo `storage_version_id`/ETag no banco.
- Exclusão acidental com delete marker: remover o delete marker restaura
  a versão anterior. Purga LGPD apaga todas as versões de propósito e
  **não** é reversível — não tentar recuperar dado purgado.

## State do Terraform perdido/corrompido

1. Parar deploys. Não rodar `apply` com state vazio contra a conta.
2. Restaurar versão anterior do objeto de state no bucket versionado.
3. `terraform plan` deve mostrar diff zero (ou só o esperado) antes de
   qualquer apply. Diff grande = parar e investigar.

## Drill de mesa (tabletop) — checklist

Rodar antes do piloto e registrar data/participantes/decisões. Papéis e
canais: preencher no runbook de incidentes (placeholders até existirem
contatos reais).

- [ ] Cenário A: staging fora do ar após deploy (ECS destruído, health 503).
      Quem detecta, quem decide rollback × fix-forward, como comunica?
- [ ] Cenário B: alerta laboratorial crítico ausente/incorreto. Como
      confirmar sem expor dado clínico em canal comum?
- [ ] Cenário C: acesso cruzado suspeito entre pacientes. Contenção,
      evidências, decisão ANPD/titulares com jurídico.
- [ ] Cenário D: banco corrompido; executar a ordem de restore acima em
      ambiente descartável e **medir** o tempo (vira o RTO real).
- [ ] Cenário E: DLQ crescendo / extração parada. Pausar, diagnosticar,
      retomar sem reprocessar documento revogado.
- [ ] Conferir: assinaturas SNS confirmadas, alarmes chegando, acesso AWS
      de emergência, gate de produção intacto, canal de privacidade real.
