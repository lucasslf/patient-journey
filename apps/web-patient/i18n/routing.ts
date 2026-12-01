import { defineRouting } from "next-intl/routing";

// MVP: só pt-BR. Outros idiomas entram pós-piloto, se houver demanda.
export const routing = defineRouting({
  locales: ["pt-BR"],
  defaultLocale: "pt-BR",
});
