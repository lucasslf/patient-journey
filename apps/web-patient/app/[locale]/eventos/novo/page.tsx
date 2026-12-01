import { getTranslations, setRequestLocale } from "next-intl/server";

// Adicionar evento manual (Fase 2, US-10). Shell da Fase 0: tipo + data.
export default async function NovoEventoPage({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  const t = await getTranslations("eventoNovo");
  const tComum = await getTranslations("comum");

  return (
    <main>
      <h1>{t("titulo")}</h1>
      <p>{t("descricao")}</p>
      <p>
        <label htmlFor="tipo">{t("tipo")}</label>
        <br />
        <input id="tipo" name="tipo" type="text" disabled />
      </p>
      <p>
        <label htmlFor="data">{t("data")}</label>
        <br />
        <input id="data" name="data" type="date" disabled />
      </p>
      <p>
        <button type="submit" disabled>
          {t("botao")}
        </button>
      </p>
      <p className="aviso">{tComum("emConstrucao")}</p>
    </main>
  );
}
