import { getTranslations } from "next-intl/server";
import Link from "next/link";

export default async function HomePage() {
  const t = await getTranslations("inicio");
  const tComum = await getTranslations("comum");

  return (
    <main>
      <h1>{t("titulo")}</h1>
      <p>{t("descricao")}</p>
      <p>
        <Link href="/login">{t("entrar")}</Link>
        {" · "}
        <Link href="/pacientes">{t("verPacientes")}</Link>
      </p>
      <p className="aviso">{tComum("avisoSemApi")}</p>
    </main>
  );
}
