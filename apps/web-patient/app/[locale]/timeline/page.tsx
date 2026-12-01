import { getTranslations, setRequestLocale } from "next-intl/server";

// Linha do tempo (Fase 2, US-11). Shell da Fase 0.
export default async function TimelinePage({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  const t = await getTranslations("linhaDoTempo");
  const tComum = await getTranslations("comum");

  return (
    <main>
      <h1>{t("titulo")}</h1>
      <p>{t("descricao")}</p>
      <p className="aviso">{tComum("emConstrucao")}</p>
    </main>
  );
}
