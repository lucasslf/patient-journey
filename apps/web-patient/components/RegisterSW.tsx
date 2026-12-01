"use client";

import { useEffect } from "react";

// Registra o service worker do PWA. A estratégia de cache (o que fica
// disponível offline) será definida na Fase 1, junto com o upload de
// documentos — por enquanto o worker só ativa e repassa as requisições.
export default function RegisterSW() {
  useEffect(() => {
    if ("serviceWorker" in navigator) {
      navigator.serviceWorker.register("/sw.js").catch(() => {
        // Sem service worker, o app continua funcionando online.
      });
    }
  }, []);

  return null;
}
