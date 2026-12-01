import { getTranslations } from "next-intl/server";
import Link from "next/link";

// Shell da lista de pacientes (Fase 3). Em construção: pacientes vinculados
// e geração de convites (US-01) — a lista e os convites dependem da API.
export default async function PacientesPage() {
  const t = await getTranslations("pacientes");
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
      <p>{t("semPacientes")}</p>
      <p>
        <button type="button" disabled>
          {t("convidar")}
        </button>
      </p>
      <p className="aviso">{tComum("emConstrucao")}</p>
    </main>
  );
}
