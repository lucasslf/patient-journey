# App do paciente (Patient Journey)

PWA em Next.js + TypeScript, export estático, em pt-BR. Servido pelo
CloudFront a partir do S3 (sem servidor); em desenvolvimento, em
http://localhost:3000/pt-BR. A API é chamada na mesma origem, em `/api`.

## Estado (Fase 1, fatia 3 — paciente de ponta a ponta)

Implementado contra a API real:

- `/pt-BR.html` — início autenticado, com contagens de documentos
- `/pt-BR/login.html` — entrada (somente contas de paciente)
- `/pt-BR/cadastro.html?token=...` — cadastro via convite de uso único,
  com o termo de consentimento LGPD vigente exibido e aceito explicitamente
- `/pt-BR/documentos/novo.html` — envio de PDF/JPG/PNG/WebP (até 25 MiB)
  direto ao S3 por URL pré-assinada, com progresso e retomada de envio
  pendente
- `/pt-BR/biblioteca.html` — busca, filtros por categoria/situação e
  paginação
- `/pt-BR/documentos/detalhe.html?id=...` — metadados, download do
  original por URL curta, acompanhamento da leitura e conferência/correção
  dos dados objetivos e laboratoriais (validação leve)

Ainda não implementado (Fase 2, sem dados falsos): linha do tempo
(`/pt-BR/timeline.html`), mapa da jornada (`/pt-BR/jornada.html`) e
eventos manuais (`/pt-BR/eventos/novo.html`).

Sessão: access token só em memória; refresh token rotativo em
`sessionStorage`, limpo no logout/falha de refresh. Ver o trade-off em
`docs/decisions.md` (fatia 3).

## Desenvolvimento

```bash
npm ci
npm test
npm run dev        # http://localhost:3000/pt-BR
npm run typecheck
npm run lint
npm run build      # gera ./out (export estático) e confere as rotas
```

## Deploy

O CI publica o conteúdo de `./out` no bucket do PWA (módulo S3) e invalida
o CloudFront. Antes do piloto, gerar os ícones PNG 192×192 e 512×512 para o
prompt de instalação (hoje só há um SVG provisório) e definir a estratégia
de cache offline do service worker.
