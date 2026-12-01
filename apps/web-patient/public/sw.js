// Service worker mínimo do PWA (Fase 0).
// Por enquanto só ativa e repassa as requisições. A estratégia de cache
// offline será definida na Fase 1 (documentos e timeline offline).
self.addEventListener("install", () => {
  self.skipWaiting();
});

self.addEventListener("activate", (event) => {
  event.waitUntil(self.clients.claim());
});

self.addEventListener("fetch", () => {
  // Passthrough: nenhuma interceptação até a Fase 1 definir o cache.
});
