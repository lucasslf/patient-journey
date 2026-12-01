# App do paciente (OncoTimeline)

PWA em Next.js + TypeScript, export estático, em pt-BR. Servido pelo
CloudFront a partir do S3 (sem servidor); em desenvolvimento, em
http://localhost:3000/pt-BR.

## Estado (Fase 0 — shell)

Rotas, i18n (next-intl), manifesto PWA e service worker mínimo existem;
**nenhuma tela está pronta**, porque todas dependem da API (linguagem ainda
a decidir). As páginas são shells com o texto em pt-BR e o aviso de que
aguardam a API:

- `/` — início (PRD §8, tela 1)
- `/cadastro` — cadastro via convite + consentimento LGPD (Fase 0, US-02/US-03)
- `/documentos/novo` — adicionar documento (Fase 1)
- `/eventos/novo` — adicionar evento manual (Fase 2)
- `/timeline` — linha do tempo (Fase 2)
- `/jornada` — mapa da jornada (Fase 2)
- `/biblioteca` — biblioteca de documentos (Fase 1)

## Desenvolvimento

```bash
npm install
npm run dev        # http://localhost:3000/pt-BR
npm run typecheck
npm run lint
npm run build      # gera ./out (export estático)
```

## Deploy

O CI publica o conteúdo de `./out` no bucket do PWA (módulo S3) e invalida
o CloudFront. Antes do piloto, gerar os ícones PNG 192×192 e 512×512 para o
prompt de instalação (hoje só há um SVG provisório) e definir a estratégia
de cache offline do service worker (Fase 1).
