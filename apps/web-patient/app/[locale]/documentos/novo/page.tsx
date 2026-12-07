import { getTranslations, setRequestLocale } from "next-intl/server";

// Adicionar documento (Fase 1, US-04). Shell da Fase 0.
export default async function NovoDocumentoPage({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  const t = await getTranslations("documentoNovo");
  const tComum = await getTranslations("comum");

  return (
    <main>
      <h1>{t("titulo")}</h1>
      <p>{t("descricao")}</p>
      <p>
        <label htmlFor="arquivo">{t("botao")}</label>
        <br />
        <input id="arquivo" name="arquivo" type="file" accept=".pdf,image/jpeg,image/png,image/webp" disabled />
      </p>
      <p>
        <label htmlFor="categoria">{t("categoria")}</label>
        <br />
        <input id="categoria" name="categoria" type="text" disabled />
      </p>
      <p>
        <label htmlFor="data">{t("data")}</label>
        <br />
        <input id="data" name="data" type="date" disabled />
      </p>
      <p className="aviso">{tComum("emConstrucao")}</p>
    </main>
  );
}
