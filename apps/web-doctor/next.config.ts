import type { NextConfig } from "next";
import createNextIntlPlugin from "next-intl/plugin";

const withNextIntl = createNextIntlPlugin("./i18n/request.ts");

const nextConfig: NextConfig = {
  // Saída standalone: a imagem Docker copia só o necessário.
  output: "standalone",
  // A web do médico é servida pelo CloudFront/ALB em /medico/*.
  // Em desenvolvimento local, continua acessível em http://localhost:3000/medico.
  basePath: "/medico",
};

export default withNextIntl(nextConfig);
