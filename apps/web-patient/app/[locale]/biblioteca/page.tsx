import { getTranslations, setRequestLocale } from "next-intl/server";

// Biblioteca de documentos (Fase 1, US-08). Shell da Fase 0.
export default async function BibliotecaPage({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  const t = await getTranslations("biblioteca");
  const tComum = await getTranslations("comum");

  return (
    <main>
      <h1>{t("titulo")}</h1>
      <p>{t("descricao")}</p>
      <p className="aviso">{tComum("emConstrucao")}</p>
    </main>
  );
}
