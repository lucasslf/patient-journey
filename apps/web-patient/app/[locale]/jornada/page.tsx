import { getTranslations, setRequestLocale } from "next-intl/server";

// Jornada visual / mapa da jornada (Fase 2, US-12). Shell da Fase 0.
export default async function JornadaPage({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  const t = await getTranslations("jornada");
  const tComum = await getTranslations("comum");

  return (
    <main>
      <h1>{t("titulo")}</h1>
      <p>{t("descricao")}</p>
      <p className="aviso">{tComum("emConstrucao")}</p>
    </main>
  );
}
