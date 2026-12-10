# Web do médico (Patient Journey)

Next.js + TypeScript, SSR, em pt-BR. Servida pelo CloudFront/ALB em
`/medico/*` (basePath `/medico`); em desenvolvimento, em
http://localhost:3000/medico. As chamadas usam a API same-origin em `/api`.

## Estado (Fase 3, fatia 1)

- `/` — início da área do médico
- `/login` — login com papel `MEDICO`; conta de paciente é recusada e a
  sessão recém-emitida é revogada
- `/dashboard` — pacientes vinculados, busca, vagas e convites
- `/pacientes` — pacientes vinculados + convites
- `/pacientes/[id]` — perfil clínico, diagnóstico validado, tratamento
  atual, busca no paciente, linha do tempo e complementos de eventos
- `/busca` — busca de documentos/eventos entre pacientes vinculados
- `/documentos/[id]` — revisão lado a lado do original e dos dados
  extraídos, incluindo seção somente médico e marcas de relevante/relatório
- `/api/health` — health check do ALB (sem autenticação)

Alertas continuam na Fase 4 e geração de relatório na Fase 5. A contagem de
conferência é opcional sob validação leve; não é uma fila obrigatória.
Busca por medicamento não é oferecida porque o MVP não coleta nome de
medicamento.

## Sessão

O access token fica somente em memória. O refresh token rotativo e um resumo
mínimo do médico ficam em `sessionStorage`, espelhando o PWA do paciente,
porque esta fatia não introduz BFF/cookies HttpOnly. Links de convite são
mostrados uma vez e não são persistidos nem registrados.

## Desenvolvimento

```bash
npm ci
npm run dev     # http://localhost:3000/medico
npm test
npm run typecheck
npm run lint
npm run build
```

## Deploy

Imagem Docker (standalone) construída pelo CI e publicada no ECR
(`infra/terraform/modules/ecs`). O serviço Fargate só é criado quando
`web_image` é informada no Terraform.
