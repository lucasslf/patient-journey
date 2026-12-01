import createMiddleware from "next-intl/middleware";
import { routing } from "./i18n/routing";

export default createMiddleware(routing);

export const config = {
  // Não intercepta rotas de API, assets do Next nem arquivos.
  matcher: "/((?!api|_next|_vercel|.*\\..*).*)",
};
