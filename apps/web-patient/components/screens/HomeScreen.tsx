"use client";

import { useEffect, useState } from "react";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingNotice, ProtectedPatient } from "../AppShell";
import { useAuth } from "../AuthProvider";
import { patientApi } from "../../lib/api";
import { patientRoutes } from "../../lib/routes";

interface Counts {
  total: number;
  ready: number;
  processing: number;
  failed: number;
  pending: number;
  events: number;
  timeline: number;
}

export function HomeScreen() {
  const t = useTranslations("inicio");
  const tCommon = useTranslations("comum");
  const { user } = useAuth();
  const [counts, setCounts] = useState<Counts | null>(null);
  const [discharged, setDischarged] = useState(false);
  const [consentRevoked, setConsentRevoked] = useState(false);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    let cancelled = false;
    const api = patientApi();
    Promise.allSettled([api.me(), api.privacyStatus()]).then(([profile, privacy]) => {
      if (cancelled) return;
      if (profile.status === "fulfilled") {
        setDischarged(profile.value.doctorLinkStatus === "discharged");
      } else {
        setError(profile.reason);
      }
      if (privacy.status === "fulfilled") {
        setConsentRevoked(!privacy.value.consentActive);
      } else {
        setError(privacy.reason);
      }
    });
    Promise.all([
      api.listDocuments({ page: 0, size: 1 }),
      api.listDocuments({ status: "extracted", page: 0, size: 1 }),
      api.listDocuments({ status: "received", page: 0, size: 1 }),
      api.listDocuments({ status: "queued", page: 0, size: 1 }),
      api.listDocuments({ status: "processing", page: 0, size: 1 }),
      api.listDocuments({ status: "failed", page: 0, size: 1 }),
      api.listDocuments({ status: "pending_upload", page: 0, size: 1 }),
      api.listDocuments({ status: "upload_expired", page: 0, size: 1 }),
      api.listEvents({ page: 0, size: 1 }),
      api.listTimeline({ page: 0, size: 1 }),
    ])
      .then(([all, ready, received, queued, processing, failed, pendingUpload, expired, events, timeline]) => {
        if (cancelled) return;
        setCounts({
          total: all.total,
          ready: ready.total,
          processing: received.total + queued.total + processing.total,
          failed: failed.total,
          pending: pendingUpload.total + expired.total,
          events: events.total,
          timeline: timeline.total,
        });
      })
      .catch((caught: unknown) => {
        if (!cancelled) setError(caught);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  return (
    <ProtectedPatient>
      <section className="hero card">
        <h1>{t("ola", { nome: user?.nome ?? "" })}</h1>
        <p>{t("descricao")}</p>
        <p className="notice" role="note">
          {tCommon("avisoNaoMonitorado")}
        </p>
        {consentRevoked ? (
          <p className="notice notice-error" role="alert">
            {t("consentimentoRevogado")}
          </p>
        ) : discharged ? (
          <p className="notice" role="status">
            {t("vinculoEncerrado")}
          </p>
        ) : null}
        <div className="actions">
          {consentRevoked ? (
            <a className="button button-primary" href={patientRoutes.privacy}>
              {t("reativarConsentimento")}
            </a>
          ) : (
            <a className="button button-primary" href={patientRoutes.upload}>
              {discharged
                ? t("adicionarDocumentoSemMedico")
                : t("adicionarDocumento")}
            </a>
          )}
          <a className="button" href={patientRoutes.event}>
            {t("adicionarEvento")}
          </a>
          <a className="button" href={patientRoutes.timeline}>
            {t("verLinhaDoTempo")}
          </a>
          <a className="button" href={patientRoutes.journey}>
            {t("verJornada")}
          </a>
          <a className="button" href={patientRoutes.library}>
            {t("verBiblioteca")}
          </a>
          <a className="button" href={patientRoutes.privacy}>
            {t("verPrivacidade")}
          </a>
        </div>
      </section>
      <ErrorNotice error={error} />
      {!counts && !error ? <LoadingNotice /> : null}
      {counts ? (
        <section className="stats" aria-label={t("documentos")}>
          <a className="stat card" href={patientRoutes.library}>
            <strong>{counts.total}</strong>
            <span>{t("documentos")}</span>
          </a>
          <a className="stat card" href={`${patientRoutes.library}?status=extracted`}>
            <strong>{counts.ready}</strong>
            <span>{t("prontosParaConferir")}</span>
          </a>
          <a className="stat card" href={patientRoutes.library}>
            <strong>{counts.processing}</strong>
            <span>{t("emLeitura")}</span>
          </a>
          <a className="stat card" href={`${patientRoutes.library}?status=failed`}>
            <strong>{counts.failed}</strong>
            <span>{t("comFalha")}</span>
          </a>
          <a className="stat card" href={`${patientRoutes.library}?status=pending_upload`}>
            <strong>{counts.pending}</strong>
            <span>{t("pendentes")}</span>
          </a>
          <a className="stat card" href={patientRoutes.timeline}>
            <strong>{counts.events}</strong>
            <span>{t("eventos")}</span>
          </a>
          <a className="stat card" href={patientRoutes.timeline}>
            <strong>{counts.timeline}</strong>
            <span>{t("registrosLinhaDoTempo")}</span>
          </a>
        </section>
      ) : null}
    </ProtectedPatient>
  );
}
