# Web do médico (OncoTimeline)

Next.js + TypeScript, SSR, em pt-BR. Servida pelo CloudFront/ALB em
`/medico/*` (basePath `/medico`); em desenvolvimento, em
http://localhost:3000/medico.

## Estado (Fase 0 — shell)

Rotas, i18n (next-intl) e layout existem; **nenhuma tela está pronta**, porque
todas dependem da API (linguagem ainda a decidir). As páginas são shells com
o texto em pt-BR e o aviso de que aguardam a API:

- `/` — início (área do médico)
- `/login` — login (formulário visual, envio desabilitado)
- `/dashboard` — painel do médico (Fase 3)
- `/pacientes` — pacientes vinculados + convites (Fase 3)
- `/pacientes/[id]` — perfil clínico (Fase 3)
- `/api/health` — health check do ALB (sem autenticação)

## Desenvolvimento

```bash
npm install
npm run dev     # http://localhost:3000/medico
npm run typecheck
npm run lint
npm run build
```

## Deploy

Imagem Docker (standalone) construída pelo CI e publicada no ECR
(`infra/terraform/modules/ecs`). O serviço Fargate só é criado quando
`web_image` é informada no Terraform.
