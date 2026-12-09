# Prontidão do piloto — checklist go/no-go

> Fase 6, fatia 5. Este checklist separa o que a engenharia já entregou do
> que depende de pessoas/decisões externas. **Produção continua em hold**
> até os médicos verem o produto e o responsável aprovar explicitamente.

## Engenharia entregue (staging)

- [x] Fluxo completo: convite → cadastro/consentimento → upload →
      extração → confirmação do paciente → timeline/eventos → revisão do
      médico → alertas críticos (badge) → relatório PDF/PNG.
- [x] Ensaio automatizado sintético no CI
      (`PilotRehearsalE2ETest`, fixture claramente sintética, storage/fila
      falsos): cobre o fluxo acima mais exportação, revogar/reconsentir,
      arquivar/revincular e troca de senha, com asserções de cegueira do
      paciente. Nenhum usuário clínico falso em staging, nenhum PHI real.
- [x] LGPD: exportação, revogação/reconsentimento, exclusão com purga em
      30 dias, cegueira do paciente na API e na UI.
- [x] Sessão: refresh só em cookie HttpOnly/SameSite=Strict, origem exata
      nos endpoints de auth, limitador compartilhado no banco.
- [x] Operação: limpeza de upload pendente, PWA sem cache de PHI,
      onboarding de médicos documentado, CORS de documentos por origem
      exata, alarmes (billing/CPU/memória/RDS/ALB/Lambda/DLQ).
- [x] Backup/restore documentado (`docs/backup-restore.md`) e runbook de
      incidentes (`docs/incident-runbook.md`).
- [x] Acessibilidade: foco visível e alvos de toque ≥44px nos dois apps,
      com guardas estáticas nos testes web. QA manual com teclado/leitor
      de tela continua item abaixo.

## Bloqueadores externos (no-go até resolver)

- [ ] **Respostas dos médicos:** alerta só badge × push; validação leve ×
      fila de revisão. Defaults provisórios vigentes: badge-only e
      validação leve. Se responderem diferente, ajustar antes do piloto.
- [ ] **Revisão jurídica LGPD:** termo de consentimento v2 é rascunho;
      inclui transferência internacional de inferência (Bedrock, perfil
      global), escopo de exportação de material do médico, prazos ANPD e
      fronteira SaMD/ANVISA.
- [ ] **Domínio + caixa de privacidade monitorada:** configurar origens
      exatas de produção (auth/CORS), HTTPS e `PRIVACY_CONTACT_EMAIL`.
      Sem isso, produção falha fechado no login e upload pré-assinado.
- [ ] **Reset de senha por e-mail:** não existe sem domínio/caixa
      verificados; até lá vale o reset assistido do runbook de onboarding.
- [ ] **Contatos do runbook preenchidos** (coordenação, técnico/AWS,
      encarregado, jurídico, médicos) e drill de mesa executado.
- [ ] **Médicos viram o produto** em staging e aprovaram o piloto.
- [ ] **Hold de produção retirado explicitamente** pelo responsável,
      com aprovação no GitHub Environment `production`.

## Critérios go

Todos os bloqueadores acima resolvidos ou aceitos por escrito pelo
responsável, CI verde na `main`, deploy de staging saudável
(`/api/health`, rotas paciente/médico, login, upload/extração sintéticos),
alarmes SNS confirmados e contas dos médicos criadas pelo processo de
onboarding (sem contas falsas).

## Critérios no-go imediato

Qualquer vazamento/cegueira quebrada, consentimento sem revisão jurídica,
canal de privacidade fictício, origem de produção com wildcard, ou
produção aprovada sem os médicos terem visto o produto.

## Auditoria fatia 6 (2026-12-08) — itens baixos/adiados

- [ ] Habilitar Dependabot alerts no GitHub (hoje desabilitados) ou
      aceitar por escrito; `npm audit` não rodou (registry 403).
- [ ] CloudFront response headers policy para o PWA + CSP com nonces.
- [ ] Pin de GitHub Actions por SHA; majors de dependências em PRs
      próprios. Detalhes em `docs/audit-2026-12-08.md`.
