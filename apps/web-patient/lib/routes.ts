// Static-export-safe patient routes. CloudFront/S3 serves the exported
// .html objects directly, so internal links use those paths instead of
// extensionless routes that would 403 on refresh/direct entry.
export const patientRoutes = {
  home: "/pt-BR.html",
  login: "/pt-BR/login.html",
  register: "/pt-BR/cadastro.html",
  library: "/pt-BR/biblioteca.html",
  upload: "/pt-BR/documentos/novo.html",
  timeline: "/pt-BR/timeline.html",
  journey: "/pt-BR/jornada.html",
  event: "/pt-BR/eventos/novo.html",
  privacy: "/pt-BR/privacidade.html",
  documentDetail: (documentId: string) =>
    `/pt-BR/documentos/detalhe.html?id=${encodeURIComponent(documentId)}`,
} as const;

export function navigateTo(path: string): void {
  window.location.assign(path);
}
