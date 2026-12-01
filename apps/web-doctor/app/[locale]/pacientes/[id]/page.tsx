import { getTranslations } from "next-intl/server";
import Link from "next/link";

// Shell do perfil clínico (Fase 3, US-16/US-18). Em construção: dados do
// paciente, diagnóstico informado/validado, tratamento atual (campo editável
// do médico), linha do tempo e documentos.
export default async function PerfilClinicoPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  const t = await getTranslations("perfilClinico");
  const tComum = await getTranslations("comum");
  const tNav = await getTranslations("navegacao");

  return (
    <main>
      <nav>
        <Link href="/dashboard">{tNav("dashboard")}</Link>
        <Link href="/pacientes">{tNav("pacientes")}</Link>
      </nav>
      <h1>{t("titulo")}</h1>
      <p>Paciente: {id}</p>
      <ul>
        <li>{t("diagnosticoInformado")}</li>
        <li>{t("diagnosticoValidado")}</li>
        <li>{t("tratamentoAtual")}</li>
        <li>{t("linhaDoTempo")}</li>
      </ul>
      <p className="aviso">{tComum("emConstrucao")}</p>
    </main>
  );
}
