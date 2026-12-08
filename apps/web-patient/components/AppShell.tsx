"use client";

import { useEffect, type ReactNode } from "react";
import { useTranslations } from "next-intl";
import { ApiError } from "../lib/api";
import { navigateTo, patientRoutes } from "../lib/routes";
import { useAuth } from "./AuthProvider";

export function AppShell({ children }: { children: ReactNode }) {
  const t = useTranslations("navegacao");
  const tCommon = useTranslations("comum");
  const { state, user, logout } = useAuth();

  async function handleLogout() {
    await logout().catch(() => undefined);
    navigateTo(patientRoutes.login);
  }

  return (
    <div className="app-shell">
      <header className="app-header">
        <a className="brand" href={patientRoutes.home}>
          {tCommon("appNome")}
        </a>
        {state === "authenticated" && user ? (
          <div className="header-user">
            <span>{user.nome}</span>
            <button className="button button-ghost" type="button" onClick={handleLogout}>
              {t("sair")}
            </button>
          </div>
        ) : null}
      </header>
      {state === "authenticated" ? (
        <nav className="app-nav" aria-label={t("principal")}>
          <a href={patientRoutes.home}>{t("inicio")}</a>
          <a href={patientRoutes.library}>{t("biblioteca")}</a>
          <a href={patientRoutes.upload}>{t("adicionarDocumento")}</a>
          <a href={patientRoutes.timeline}>{t("linhaDoTempo")}</a>
          <a href={patientRoutes.journey}>{t("jornada")}</a>
          <a href={patientRoutes.privacy}>{t("privacidade")}</a>
        </nav>
      ) : null}
      <main className="page">
        {children}
        <footer className="app-footer">
          <p className="muted small">{tCommon("avisoOrganizacao")}</p>
        </footer>
      </main>
    </div>
  );
}

export function ProtectedPatient({ children }: { children: ReactNode }) {
  const t = useTranslations("comum");
  const { state } = useAuth();

  useEffect(() => {
    if (state === "anonymous") navigateTo(patientRoutes.login);
  }, [state]);

  if (state !== "authenticated") {
    return (
      <AppShell>
        <p className="notice" role="status">
          {t("carregando")}
        </p>
      </AppShell>
    );
  }
  return <AppShell>{children}</AppShell>;
}

export function ErrorNotice({ error }: { error: unknown }) {
  if (!error) return null;
  const message =
    error instanceof ApiError
      ? error.message
      : error instanceof Error
        ? error.message
        : "Algo não saiu como esperado. Tente novamente.";
  const details = error instanceof ApiError ? error.details : [];
  return (
    <div className="notice notice-error" role="alert">
      <p>{message}</p>
      {details.length > 0 ? (
        <ul>
          {details.map((detail) => (
            <li key={`${detail.campo}-${detail.mensagem}`}>{detail.mensagem}</li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}

export function LoadingNotice() {
  const t = useTranslations("comum");
  return (
    <p className="notice" role="status">
      {t("carregando")}
    </p>
  );
}
