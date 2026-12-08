# Runbook de incidentes — Patient Journey

> **Rascunho operacional pendente de revisão jurídica.** Este documento não
> substitui orientação de advogado/encarregado. Prazos e deveres abaixo vêm
> do plano técnico do projeto e precisam ser confirmados antes do piloto.
> Não inventar contatos: preencher os placeholders somente com canais reais.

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

## Papéis e escalação (preencher antes do piloto)

| Papel | Responsável | Canal |
|---|---|---|
| Coordenação do incidente | `[PREENCHER]` | `[PREENCHER]` |
| Responsável técnico/AWS | `[PREENCHER]` | `[PREENCHER]` |
| Encarregado/canal de privacidade | `[PREENCHER — domínio e caixa ainda não escolhidos]` | `[PREENCHER]` |
| Assessoria jurídica | `[PREENCHER]` | `[PREENCHER]` |
| Médicos parceiros | `[PREENCHER]` | `[PREENCHER]` |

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
