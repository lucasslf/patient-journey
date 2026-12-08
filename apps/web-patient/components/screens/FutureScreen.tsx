"use client";

import { useTranslations } from "next-intl";
import { ProtectedPatient } from "../AppShell";
import { patientRoutes } from "../../lib/routes";

export function FutureScreen({
  titleKey,
  descriptionKey,
}: {
  titleKey: "linhaDoTempo" | "jornada" | "eventoNovo";
  descriptionKey: "linhaDoTempo" | "jornada" | "eventoNovo";
}) {
  const t = useTranslations(titleKey);
  const tDescription = useTranslations(descriptionKey);
  const tCommon = useTranslations("comum");
  const tHome = useTranslations("inicio");
  return (
    <ProtectedPatient>
      <section className="card">
        <h1>{t("titulo")}</h1>
        <p>{tDescription("descricao")}</p>
        <p className="notice">{tCommon("emConstrucao")}</p>
        <p>
          <a className="button" href={patientRoutes.library}>
            {tHome("verBiblioteca")}
          </a>
        </p>
      </section>
    </ProtectedPatient>
  );
}
