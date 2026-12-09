# Backup, restore e drill — Patient Journey

> Prontidão operacional do piloto (Fase 6, fatia 5). Valores abaixo são os
> codificados no Terraform; restaurar de verdade exige decisão da
> coordenação e registro no runbook de incidentes. Não inventar contatos.

## O que existe (verificado no Terraform)

| Recurso | Proteção codificada | Limite conhecido |
|---|---|---|
| RDS PostgreSQL 16 (`sa-east-1`) | Snapshots automáticos, retenção padrão **14 dias** (`db_backup_retention_days`, validado 7–35), janela 03:00–04:00 UTC, storage criptografado, `copy_tags_to_snapshot`, `delete_automated_backups = false`, snapshot final ao excluir, `deletion_protection` ligado em production, Multi-AZ opt-in (`db_multi_az`, default `false` por custo) | Com Multi-AZ desligado, falha de AZ derruba o banco até restore manual. PITR só dentro da retenção configurada |
| S3 documentos/relatórios/PWA | Versionamento ligado nos 3 buckets, SSE-S3, acesso público bloqueado, lifecycle só aborta multipart incompleto (7 dias) | Sem Object Lock nem replicação cross-region (decisão abaixo); exclusão de versões é definitiva (purga LGPD depende disso) |
| State do Terraform | Bucket S3 com versionamento + lock DynamoDB, `encrypt = true` no backend | Bucket/lock são bootstrap manual (docs/deploy.md §2): conferir versionamento, bloqueio de acesso público e criptografia na conta antes do piloto |
| Segredos | Senha do RDS e segredo JWT no Secrets Manager, `recovery_window_in_days = 30` | Sem rotação automática; procedimento manual abaixo. Nunca copiar segredo para documento/chat |
| Alarmes | Billing, CPU/memória ECS (api/web), RDS espaço livre, ALB 5xx, erros da Lambda do worker, profundidade da DLQ de extração | Alarme só avisa se `alert_email` estiver assinado no SNS; confirmar assinatura |

## RPO/RTO assumidos para o piloto

- **RPO (banco):** até ~5 minutos dentro da janela de PITR de 14 dias
  (logs de transação do RDS), desde que os snapshots automáticos estejam
  ativos. Fora da retenção, sem restore pontual.
- **RPO (documentos):** versões S3 preservam sobrescritas/exclusões
  acidentais até a purga definitiva; não há cópia em outra região.
- **RTO:** não prometido até o drill cronometrado abaixo ser executado e
  registrado. Restore de RDS + reaplicar Terraform + redeploy é operação
  manual; compromisso com médicos/pacientes exige número medido.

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
canais: **OWNER DECISION REQUIRED** no runbook de incidentes até existirem
contatos reais.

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

## Decisões de custo/risco (M20) — o que não foi ligado automaticamente

- **Multi-AZ:** variável `db_multi_az` criada (default `false`). Ligar em
  production aproximadamente dobra o custo da instância RDS e muda a
  disponibilidade; é **OWNER DECISION REQUIRED** antes do piloto. Passo
  exato após decisão: definir `db_multi_az = true` no módulo do ambiente
  production, revisar `terraform plan` (esperado: modificação in-place do
  RDS, sem substituição), aplicar só com aprovação de production e
  registrar janela/custo. Não ligar em staging sem necessidade.
- **Object Lock:** não habilitado nos buckets existentes. Habilitar via
  Terraform em bucket existente pode forçar recriação/migração e retenção
  imutável conflita com a purga LGPD definitiva. Se o dono/jurídico
  exigirem, criar bucket novo com Object Lock + retenção curta e legal
  hold desenhado com jurídico, migrar objetos/versões, validar purga em
  staging e só então trocar o nome no Terraform. Não improvisar em apply.
- **Replicação cross-region:** não habilitada. Dados em repouso estão
  restritos a `sa-east-1`; replicar para outra região é decisão jurídica
  de transferência/armazenamento + custo de storage/requests. Sem essa
  decisão, backup é PITR/versionamento na mesma região.
- **Retenção maior que 14 dias:** variável validada até 35. Aumentar é
  mudança de custo pequena no piloto, mas registrar decisão e plan.

## Verificação somente-leitura (state, backup, alarmes)

```bash
ENV=staging
aws s3api get-bucket-versioning --bucket oncotimeline-terraform-state
aws s3api get-public-access-block --bucket oncotimeline-terraform-state
aws s3api get-bucket-encryption --bucket oncotimeline-terraform-state
aws dynamodb describe-table --table-name oncotimeline-terraform-lock \
  --query 'Table.{status:TableStatus,billing:BillingModeSummary.BillingMode}'
aws rds describe-db-instances --region sa-east-1 \
  --db-instance-identifier "oncotimeline-$ENV-db" \
  --query 'DBInstances[].{status:DBInstanceStatus,multiAz:MultiAZ,backupRetention:BackupRetentionPeriod,latestRestorable:LatestRestorableTime,deletionProtection:DeletionProtection}'
aws rds describe-db-snapshots --region sa-east-1 \
  --db-instance-identifier "oncotimeline-$ENV-db" --snapshot-type automated \
  --query 'reverse(sort_by(DBSnapshots,&SnapshotCreateTime))[:3].{id:DBSnapshotIdentifier,created:SnapshotCreateTime,status:Status}'
aws cloudwatch describe-alarms --region sa-east-1 \
  --alarm-name-prefix "oncotimeline-$ENV-" \
  --query 'MetricAlarms[].{name:AlarmName,state:StateValue,actions:AlarmActions}'
aws sns list-subscriptions --region sa-east-1 \
  --query 'Subscriptions[?contains(TopicArn,`oncotimeline`)].{topic:TopicArn,protocol:Protocol,endpoint:Endpoint}'
```

Bucket de documentos (nome tem sufixo aleatório; obter do output do
Terraform do ambiente, nunca adivinhar):

```bash
cd infra/terraform/envs/staging
terraform output documents_bucket_name
aws s3api get-bucket-versioning --bucket "$(terraform output -raw documents_bucket_name)"
aws s3api get-public-access-block --bucket "$(terraform output -raw documents_bucket_name)"
```

## Drill cronometrado de restore (obrigatório antes do piloto)

Executar em staging/descartável, sem PHI real, e registrar: data,
participantes, snapshot/PITR usado, início/fim de cada etapa, RTO medido,
falhas e ações. Não marcar como feito por leitura deste documento.

- [ ] Escolher ponto de restore e restaurar para instância **nova**
      `oncotimeline-staging-db-drill` (mesma VPC/subnets/SG), sem tocar a
      instância atual.
- [ ] Cronometrar: restore disponível → API apontada (ambiente descartável)
      → `/api/health` 200 → login sintético → documento sintético abre.
- [ ] Validar contagens agregadas, `flyway_schema_history`, último
      `audit_log`, vínculos e consentimentos/revogações restaurados.
- [ ] Reconciliar amostra S3 × banco sem baixar originais reais.
- [ ] Destruir a instância de drill e registrar custo/tempo; atualizar
      RTO acima com o número medido ou manter “não prometido”.

## Rotação de segredos

### JWT (`oncotimeline-ENV-jwt-secret`)

1. Registrar motivo/janela. Rotacionar invalida access tokens atuais;
   refresh tokens continuam válidos salvo revogação explícita no banco.
2. Gerar novo valor no Secrets Manager/Terraform sem imprimir o valor
   (substituir `random_password.jwt_secret` via `terraform apply`
   revisado, ou nova versão do segredo seguida de reconciliação do
   Terraform para não reverter no próximo apply).
3. Forçar novo deployment da API ECS para reler o segredo; verificar
   `/api/health`, login sintético e que token antigo é rejeitado.
4. Se houve comprometimento, revogar refresh tokens afetados e tratar
   como incidente SEV-1.

### Senha master do RDS (`oncotimeline-ENV-rds-master`)

1. Janela de manutenção: API e worker usam a mesma credencial hoje
   (privilégio runtime é M4/#39, ainda parcial).
2. Alterar senha no RDS e no Secrets Manager de forma coordenada via
   Terraform revisado (`random_password.db_master`), sem imprimir valor.
3. Redeploy/forçar tasks ECS e atualizar Lambda; verificar health,
   upload/extração sintéticos e logs sem erro de autenticação.
4. Nunca rotacionar só no console sem reconciliar Terraform/state: o
   próximo apply pode reverter ou quebrar o ambiente.
