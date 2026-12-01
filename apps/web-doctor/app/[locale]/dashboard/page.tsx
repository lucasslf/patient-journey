import { getTranslations } from "next-intl/server";
import Link from "next/link";

// Shell do dashboard do médico (Fase 3). Em construção: lista de pacientes
// vinculados, selo de alerta, busca, itens aguardando conferência e
// relatórios gerados (PRD RF-22).
export default async function DashboardPage() {
  const t = await getTranslations("dashboard");
  const tComum = await getTranslations("comum");
  const tNav = await getTranslations("navegacao");

  return (
    <main>
      <nav>
        <Link href="/dashboard">{tNav("dashboard")}</Link>
        <Link href="/pacientes">{tNav("pacientes")}</Link>
      </nav>
      <h1>{t("titulo")}</h1>
      <p>{t("descricao")}</p>
      <ul>
        <li>{t("buscarPaciente")}</li>
        <li>{t("aguardandoConferencia")}</li>
        <li>{t("relatoriosGerados")}</li>
      </ul>
      <p className="aviso">{tComum("emConstrucao")}</p>
    </main>
  );
}
