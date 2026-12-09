# Runbook de incidentes — Patient Journey

> **Rascunho operacional pendente de revisão jurídica.** Este documento não
> substitui orientação de advogado/encarregado. Prazos e deveres abaixo vêm
> do plano técnico do projeto e precisam ser confirmados antes do piloto.
> Não inventar contatos: itens marcados **OWNER DECISION REQUIRED** são bloqueadores pré-piloto até o dono fornecer canais reais.

## Escopo e fronteiras

- **Staging** é ambiente de teste, sem pacientes reais do piloto. Incidente em
  staging ainda é registrado se houver credencial, dado real acidental ou
  risco de propagação para produção.
- **Produção** permanece bloqueada até os médicos verem o produto e o
  responsável aprovar explicitamente o ambiente no GitHub. Nunca aprovar
  produção como parte de resposta a incidente sem decisão separada.
- Dados em repouso ficam em AWS `sa-east-1`. A extração usa Amazon Bedrock
  com perfil global; inferência pode ocorrer fora do Brasil. Em incidente
  envolvendo extração, registrar horário, documento/ID interno, região/perfil
  e resposta do provedor, sem copiar conteúdo clínico para o registro.

## Papéis e escalação — OWNER DECISION REQUIRED antes do piloto

| Papel | Responsável | Canal |
|---|---|---|
| Coordenação do incidente | **OWNER DECISION REQUIRED** — nomear pessoa | **OWNER DECISION REQUIRED** — canal monitorado |
| Responsável técnico/AWS | **OWNER DECISION REQUIRED** — nomear pessoa | **OWNER DECISION REQUIRED** — canal monitorado |
| Encarregado/canal de privacidade | **OWNER DECISION REQUIRED** — domínio/caixa ainda não escolhidos | **OWNER DECISION REQUIRED** — não publicar e-mail fictício |
| Assessoria jurídica | **OWNER DECISION REQUIRED** — nomear escritório/pessoa | **OWNER DECISION REQUIRED** — canal |
| Médicos parceiros | Dr. Emilia Carol e Dra. Lais (parceiras do projeto) | **OWNER DECISION REQUIRED** — canal acordado, sem PHI |

Bloqueador pré-piloto: domínio real, canal de privacidade publicado e
`PRIVACY_CONTACT_EMAIL` configurado. Não publicar e-mail fictício.

## Detecção

Fontes mínimas:

- alarmes CloudWatch de CPU, memória/ECS, ALB 5xx, RDS, SQS/DLQ e Lambda;
- `/api/health` após deploy e monitoramento externo, quando existir;
- relatos de paciente/médico pelo canal de privacidade/suporte;
- auditoria (`audit_log`) para acessos/mutações incomuns;
- picos de 429/503 de auth e crescimento de `auth_attempt_failures`
  (só hashes de identificador/IP; nunca tentar reverter para e-mail/IP);
- GitHub Actions/deploy e eventos AWS CloudTrail;
- falhas de extração, fila parada ou alertas laboratoriais inconsistentes.

Ao detectar, abrir registro com: data/hora com fuso, quem detectou, ambiente,
sintoma, impacto conhecido, IDs internos necessários e primeira ação. Não
colar documento, diagnóstico, resultado laboratorial, token ou senha.

## Severidade

| Nível | Exemplo | Resposta inicial |
|---|---|---|
| SEV-1 | vazamento/acesso cruzado a dado clínico; credencial comprometida; produção indisponível com risco ao cuidado | conter imediatamente, coordenação + jurídico, preservar evidências |
| SEV-2 | staging/produção degradado, extração parada, alerta incorreto/ausente, purga falhando | mitigar no mesmo dia, comunicar médicos se afetar uso |
| SEV-3 | erro isolado sem exposição de dados e sem impacto clínico | registrar, corrigir por PR normal |

Na dúvida entre SEV-1 e SEV-2 em privacidade, tratar como SEV-1 até triagem.

## Contenção

1. Parar a exposição: revogar sessão/credencial, desativar usuário, bloquear
   rota/feature, pausar worker/fila ou retirar serviço do ar, conforme o caso.
2. Não apagar logs, objetos, linhas ou mensagens antes de preservar evidências,
   salvo quando manter o dado expõe titulares a risco maior; registrar a decisão.
3. Rotacionar segredo comprometido e invalidar refresh tokens afetados.
4. Se houver acesso cruzado, identificar janela, atores e pacientes afetados
   por IDs internos/auditoria; não exportar prontuários para planilhas.
5. Se a extração estiver envolvida, pausar consumo SQS/Lambda e verificar
   consentimento/revogação antes de retomar. Documento revogado/excluído não
   deve ser processado.
6. Comunicar internamente fatos confirmados, hipóteses separadas e próximo
   horário de atualização.

## Preservação de evidências

Preservar, com acesso mínimo e registro de custódia:

- `audit_log` da janela (append-only; não editar);
- logs CloudWatch/ECS/Lambda/ALB e CloudTrail;
- IDs de deploy, commit, task definition, imagem e variáveis não secretas;
- mensagens DLQ e metadados SQS, sem baixar originais clínicos sem necessidade;
- snapshots/backup somente se necessários e aprovados;
- linha do tempo de decisões, contenção e comunicações.

Não usar evidência com PHI em issue/PR público, chat comum ou e-mail sem
proteção. Referenciar IDs internos e guardar detalhes no local restrito
definido pela coordenação/jurídico.

## Decisão de notificação ANPD/titulares

O plano técnico registra: **registrar todo incidente por 5 anos** e, havendo
risco relevante, notificar ANPD e titulares em **até 3 dias úteis** (**6 para
pequeno porte**). Confirmar aplicabilidade, contagem e conteúdo com jurídico
antes do piloto e em cada incidente; não tratar este rascunho como parecer.

Perguntas para a decisão:

1. Houve acesso, perda, alteração ou indisponibilidade de dado pessoal/sensível?
2. Quais categorias de dados e quantos titulares, sem listar nomes no registro amplo?
3. O dado estava criptografado e a chave/credencial foi comprometida?
4. Há risco ou dano relevante, inclusive discriminação, fraude ou impacto ao cuidado?
5. A contenção eliminou exposição contínua? Desde quando?
6. Quais medidas foram tomadas e quais orientações os titulares precisam receber?
7. O provedor de IA/AWS também precisa ser acionado contratualmente?

Registrar decisão de notificar ou não, fundamentos, responsáveis e prazos.
Se notificar, usar canal oficial e texto aprovado juridicamente; não prometer
que “nenhum dado foi acessado” sem evidência.

## Recuperação, rollback e deploy

- Corrigir por PR com revisão; não fazer hotfix direto em produção sem registro.
- Antes de merge/deploy: CI verde, migração revisada e plano de rollback.
  Migração destrutiva exige backup/snapshot e decisão explícita.
- Deploy de staging deve aguardar `/api/health` saudável. Verificar também
  raiz do paciente/médico, login de teste, upload/extração em staging e fila.
- Rollback de aplicação não reverte migração automaticamente. Se a migração
  for incompatível, parar e decidir restauração com coordenação/jurídico.
- Produção só com aprovação explícita do responsável no GitHub e após médicos
  verem o produto.

### Lição CloudFront/ECS de staging (2026-12-08)

O deploy do PR #20 falhou no `terraform (staging)`: o CloudFront rejeitou
`CloudFront-Viewer-Address` no `forwarded_values` legado de `/api/*`
(InvalidArgument). Como o apply sem imagens destrói os serviços ECS
api/web antes de recriá-los nos jobs seguintes, e esses jobs foram
pulados após a falha, staging ficou fora do ar (`/api/health` 503) até o
PR de correção. Correção: `/api/*` com CachingDisabled + origin request
policy `allViewerAndWhitelistCloudFront` (única forma aceita de receber
header `CloudFront-*`) e guard no CI contra regressão. Em falha de
terraform no deploy, verificar primeiro se os serviços ECS existem antes
de assumir que é só a mudança que falhou.

### Lição OOM/CPU de staging (2026-12-08)

Após a Fase 4, a API em 256 CPU/512 MiB crash-loopou por OOM de heap Java ao
parsear JPQL; CPU cruzou 80% e `/api/health` retornou 502. Mitigação
codificada: API com 1024 MiB, `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70.0`,
grace period de health check e espera por `/api/health` no deploy. Em novo
alarme de CPU, verificar primeiro reinícios/OOM e logs de startup antes de
assumir carga real; não reduzir memória sem teste de startup.

## Encerramento

- Confirmar contenção, recuperação e ausência de exposição contínua.
- Completar registro do incidente e reter por **5 anos**, conforme plano e
  revisão jurídica.
- Abrir ações corretivas com dono/prazo; atualizar este runbook e
  `docs/decisions.md` quando a lição mudar o desenho.
- Revisar consentimento, canal de privacidade, contratos AWS/Bedrock e
  transferência internacional se o incidente tocar extração.

## Identificadores e comandos de triagem (somente leitura)

Substitua `ENV` por `staging` ou `production` somente após confirmar o
ambiente em voz alta. Região de dados: `sa-east-1`. Nunca cole saída com
PHI, token ou segredo em issue/chat.

| Recurso | Identificador |
|---|---|
| ECS cluster / serviços | `oncotimeline-ENV` / `oncotimeline-ENV-api`, `oncotimeline-ENV-web-doctor` |
| Logs ECS | `/ecs/oncotimeline-ENV-api`, `/ecs/oncotimeline-ENV-web-doctor` |
| RDS | `oncotimeline-ENV-db` |
| Segredos | `oncotimeline-ENV-rds-master`, `oncotimeline-ENV-jwt-secret` |
| Fila / DLQ | `oncotimeline-ENV-extraction`, `oncotimeline-ENV-extraction-dlq` |
| Worker | `oncotimeline-ENV-extraction-worker` |
| Alarmes | `oncotimeline-ENV-{api-cpu-alto,api-memoria-alta,web-cpu-alto,web-memoria-alta,rds-espaco-livre-baixo,alb-5xx,worker-erros,extracao-dlq,custo-mensal}` |
| State/lock | bucket `oncotimeline-terraform-state`, tabela `oncotimeline-terraform-lock`, chave `ENV/terraform.tfstate` |

```bash
ENV=staging
aws ecs describe-services --region sa-east-1 --cluster "oncotimeline-$ENV" \
  --services "oncotimeline-$ENV-api" "oncotimeline-$ENV-web-doctor" \
  --query 'services[].{name:serviceName,desired:desiredCount,running:runningCount,taskDefinition:taskDefinition}'
aws logs tail "/ecs/oncotimeline-$ENV-api" --region sa-east-1 --since 30m
aws rds describe-db-instances --region sa-east-1 \
  --db-instance-identifier "oncotimeline-$ENV-db" \
  --query 'DBInstances[].{status:DBInstanceStatus,multiAz:MultiAZ,backupRetention:BackupRetentionPeriod,latestRestorable:LatestRestorableTime}'
aws sqs get-queue-attributes --region sa-east-1 \
  --queue-url "$(aws sqs get-queue-url --region sa-east-1 --queue-name "oncotimeline-$ENV-extraction" --query QueueUrl --output text)" \
  --attribute-names ApproximateNumberOfMessages ApproximateNumberOfMessagesNotVisible
aws sqs get-queue-attributes --region sa-east-1 \
  --queue-url "$(aws sqs get-queue-url --region sa-east-1 --queue-name "oncotimeline-$ENV-extraction-dlq" --query QueueUrl --output text)" \
  --attribute-names ApproximateNumberOfMessages
aws lambda get-function --region sa-east-1 \
  --function-name "oncotimeline-$ENV-extraction-worker" \
  --query 'Configuration.{state:State,lastUpdateStatus:LastUpdateStatus,timeout:Timeout,memory:MemorySize}'
curl -fsS https://d1r4unb7nk1677.cloudfront.net/api/health # staging only
```

## Playbooks

### Extração parada / documento preso

1. Confirmar health, ECS, fila visível/invisível, DLQ e erros da Lambda
   com os comandos acima. Não baixar o documento para diagnosticar.
2. No banco, contar por status/idade sem conteúdo clínico:
   `SELECT status, count(*), min(updated_at) FROM documents GROUP BY status;`
   (ajustar nome da coluna ao schema vigente se divergir; não selecionar
   `objective_data`, nomes ou resultados).
3. O reaper reenfileira `processing` obsoleto e `queued` antigo respeitando
   consentimento e teto de tentativas. Se não avançar, verificar mapping
   SQS→Lambda e permissões Bedrock/S3/DB nos logs por `document_id` interno.
4. Não reenfileirar manualmente documento revogado, excluído ou arquivado
   sem checar consentimento/vínculo. Não apagar mensagem da DLQ como
   “limpeza”: preservar metadados e registrar IDs.

### DLQ crescendo

1. Pausar consumo se houver risco de processar documento revogado ou de
   custo descontrolado: desabilitar o event source mapping da Lambda
   (registrar UUID antes) ou reduzir concorrência reservada a zero, com
   decisão registrada. Não purgar a DLQ.
2. Agrupar erros por código/classe nos logs da Lambda; separar permanente
   (arquivo inválido/consentimento) de transitório (Bedrock/rede/DB).
3. Corrigir causa, reativar mapping e redrive controlado de poucas
   mensagens, observando fila, DLQ, status e alertas. Redrive em massa só
   com coordenação e checagem de consentimento.

### Alerta crítico ausente ou incorreto

1. Tratar como SEV-2 (SEV-1 se houver risco clínico/exposição). Não pedir
   ao paciente que confirme valor por canal comum.
2. Verificar, por IDs internos: status do documento, legibilidade,
   código normalizado, unidade original, regra e estado do alerta.
   Não copiar valor clínico para o registro amplo.
3. Se a extração estiver errada, médico corrige/valida no painel; a
   reconciliação deve atualizar/reabrir conforme M5/M6. Se o alerta sumiu
   após correção do paciente sem ciência do médico, escalar como bug.
4. Registrar janela e documentos afetados; comunicar médicos parceiros
   pelo canal acordado (**OWNER DECISION REQUIRED** até existir).

### Purga LGPD falhando

1. Contar pendências sem identificar titulares no registro amplo:
   pacientes com `purge_after <= now()` e última execução/erro do job nos
   logs da API. Não listar e-mails/nomes.
2. Verificar S3 (todas as versões/delete markers), banco e auditoria
   anonimizada. Purga é irreversível: não “restaurar” dado purgado de
   snapshot para investigar sem decisão jurídica registrada.
3. Se falhar por permissão/objeto, corrigir por PR/deploy; repetir é
   idempotente. Escalar se passar do prazo prometido ao titular.

### Segredo comprometido / rotação

Ver `docs/backup-restore.md` § Rotação de segredos. Resumo: JWT novo
invalida access tokens (refresh continua até revogação explícita);
senha do RDS exige coordenar Terraform/Secrets Manager/ECS/worker e
janela de indisponibilidade. Nunca imprimir segredo em terminal
compartilhado, issue ou chat.

### Deploy quebrou staging

1. `gh run list --branch main --limit 5` e `gh run view <id> --json jobs`
   no repo; confirmar qual job falhou e se ECS ainda existe.
2. Health 503 + serviços ausentes = apply destruiu ECS e job seguinte foi
   pulado/falhou. Corrigir causa por PR; não aprovar production.
3. Lock de state preso: confirmar que nenhum apply roda, registrar lock ID
   e só então remover o item de lock (nunca o item `-md5`) conforme
   `docs/deploy.md`.
