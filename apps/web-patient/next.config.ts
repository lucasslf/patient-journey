import type { NextConfig } from "next";
import createNextIntlPlugin from "next-intl/plugin";

const withNextIntl = createNextIntlPlugin("./i18n/request.ts");

const nextConfig: NextConfig = {
  // Export estático: o app do paciente é servido pelo CloudFront a partir
  // do S3 (sem servidor). Por isso não há middleware aqui — o roteamento
  // de idioma é feito pelo segmento [locale] + generateStaticParams.
  output: "export",
  images: {
    // next/image com otimização exige servidor; no export estático, sem otimização.
    unoptimized: true,
  },
};

export default withNextIntl(nextConfig);
