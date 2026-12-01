import { getTranslations, setRequestLocale } from "next-intl/server";
import Link from "next/link";

// Início do paciente (PRD §8, tela 1). Shell da Fase 0: os contadores e
// botões dependem da API (documentos e eventos chegam nas Fases 1 e 2).
export default async function InicioPage({
  params,
}: {
  params: Promise<{ locale: string }>;
}) {
  const { locale } = await params;
  setRequestLocale(locale);
  const t = await getTranslations("inicio");
  const tNav = await getTranslations("navegacao");
  const tComum = await getTranslations("comum");

  return (
    <main>
      <nav>
        <Link href="/">{tNav("inicio")}</Link>
        <Link href="/timeline">{tNav("linhaDoTempo")}</Link>
        <Link href="/jornada">{tNav("jornada")}</Link>
        <Link href="/biblioteca">{tNav("biblioteca")}</Link>
      </nav>
      <h1>{t("titulo")}</h1>
      <p>{t("descricao")}</p>
      <p>
        <Link href="/documentos/novo">{t("adicionarDocumento")}</Link>
        {" · "}
        <Link href="/eventos/novo">{t("adicionarEvento")}</Link>
        {" · "}
        <Link href="/timeline">{t("verLinhaDoTempo")}</Link>
      </p>
      <p className="aviso">{tComum("avisoSemDados")}</p>
    </main>
  );
}
