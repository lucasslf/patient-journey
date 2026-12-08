"use client";

import { useEffect, useState, type FormEvent } from "react";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingNotice, ProtectedPatient } from "../AppShell";
import { useAuth } from "../AuthProvider";
import {
  patientApi,
  type ConsentTerm,
  type DeletionRequested,
  type PrivacyStatus,
} from "../../lib/api";
import { navigateTo, patientRoutes } from "../../lib/routes";

function formatDate(value: string | null): string {
  if (!value) return "";
  return new Intl.DateTimeFormat("pt-BR", {
    dateStyle: "medium",
    timeStyle: "short",
  }).format(new Date(value));
}

export function PrivacyScreen() {
  const t = useTranslations("privacidade");
  const { logout } = useAuth();
  const [status, setStatus] = useState<PrivacyStatus | null>(null);
  const [term, setTerm] = useState<ConsentTerm | null>(null);
  const [accepted, setAccepted] = useState(false);
  const [password, setPassword] = useState("");
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [newPasswordConfirmation, setNewPasswordConfirmation] = useState("");
  const [passwordChanged, setPasswordChanged] = useState(false);
  const [confirmation, setConfirmation] = useState("");
  const [deletion, setDeletion] = useState<DeletionRequested | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    let cancelled = false;
    patientApi()
      .privacyStatus()
      .then((loaded) => {
        if (!cancelled) setStatus(loaded);
      })
      .catch((caught: unknown) => {
        if (!cancelled) setError(caught);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    if (!status || status.consentActive || status.deletionRequestedAt || term) return;
    let cancelled = false;
    patientApi()
      .consentTerm()
      .then((loaded) => {
        if (!cancelled) setTerm(loaded);
      })
      .catch((caught: unknown) => {
        if (!cancelled) setError(caught);
      });
    return () => {
      cancelled = true;
    };
  }, [status, term]);

  async function run(action: string, operation: () => Promise<void>) {
    setBusy(action);
    setError(null);
    try {
      await operation();
    } catch (caught) {
      setError(caught);
    } finally {
      setBusy(null);
    }
  }

  async function exportData() {
    await run("export", async () => {
      const blob = await patientApi().exportData();
      const url = URL.createObjectURL(blob);
      try {
        const anchor = document.createElement("a");
        anchor.href = url;
        anchor.download = "patient-journey-dados.json";
        anchor.click();
      } finally {
        URL.revokeObjectURL(url);
      }
    });
  }

  async function revoke() {
    if (!window.confirm(t("revogarConfirmacao"))) return;
    await run("revoke", async () => {
      setStatus(await patientApi().revokeConsent());
      setTerm(null);
      setAccepted(false);
    });
  }

  async function reconsent() {
    if (!term || !accepted) return;
    await run("reconsent", async () => {
      setStatus(await patientApi().reconsent(term));
      setAccepted(false);
    });
  }

  async function changePassword(event: FormEvent) {
    event.preventDefault();
    setPasswordChanged(false);
    if (
      newPassword.length < 12 ||
      newPassword.length > 72 ||
      newPassword === currentPassword ||
      newPassword !== newPasswordConfirmation
    ) {
      setError(new Error(t("senhaInvalida")));
      return;
    }
    await run("password", async () => {
      await patientApi().changePassword(
        currentPassword,
        newPassword,
        newPasswordConfirmation,
      );
      setCurrentPassword("");
      setNewPassword("");
      setNewPasswordConfirmation("");
      setPasswordChanged(true);
    });
  }

  async function deleteAccount(event: FormEvent) {
    event.preventDefault();
    await run("delete", async () => {
      const result = await patientApi().deleteAccount(password, confirmation);
      setDeletion(result);
      setPassword("");
      setConfirmation("");
    });
  }

  async function finishLogout() {
    await logout().catch(() => undefined);
    navigateTo(patientRoutes.login);
  }

  return (
    <ProtectedPatient>
      <section className="card">
        <h1>{t("titulo")}</h1>
        <p>{t("descricao")}</p>
        <p className="notice">{t("aviso")}</p>
        {status?.dischargedAt ? (
          <p className="notice" role="status">
            {t("vinculoEncerrado")}
          </p>
        ) : null}
      </section>
      <ErrorNotice error={error} />
      {!status && !error ? <LoadingNotice /> : null}
      {deletion ? (
        <section className="card">
          <p role="status">
            {t("exclusaoSolicitada", { data: formatDate(deletion.purgeAfter) })}
          </p>
          <button className="button button-primary" type="button" onClick={finishLogout}>
            {t("sair")}
          </button>
        </section>
      ) : status ? (
        <>
          <section className="card">
            <h2>{t("consentimentoTitulo")}</h2>
            {status.consentActive ? (
              <>
                <p>
                  {t("consentimentoAtivo", {
                    data: formatDate(status.consentGrantedAt),
                    versao: status.consentTermVersion ?? "",
                  })}
                </p>
                <button
                  className="button"
                  type="button"
                  disabled={busy !== null}
                  onClick={revoke}
                >
                  {busy === "revoke" ? t("revogando") : t("revogar")}
                </button>
              </>
            ) : (
              <>
                <p>
                  {t("consentimentoRevogado", {
                    data: formatDate(status.consentRevokedAt),
                  })}
                </p>
                <h3>{t("reconsentirTitulo")}</h3>
                <p>{t("reconsentirDescricao")}</p>
                {term ? (
                  <>
                    <p>{t("versaoTermo", { versao: term.versao })}</p>
                    <div className="consent-text" tabIndex={0}>{term.texto}</div>
                    <label>
                      <input
                        type="checkbox"
                        checked={accepted}
                        onChange={(event) => setAccepted(event.target.checked)}
                      />{" "}
                      {t("aceitoTermo")}
                    </label>
                    <div className="actions">
                      <button
                        className="button button-primary"
                        type="button"
                        disabled={!accepted || busy !== null}
                        onClick={reconsent}
                      >
                        {busy === "reconsent" ? t("reconsentindo") : t("reconsentir")}
                      </button>
                    </div>
                  </>
                ) : (
                  <LoadingNotice />
                )}
              </>
            )}
          </section>

          <section className="card">
            <h2>{t("exportarTitulo")}</h2>
            <p>{t("exportarDescricao")}</p>
            <button
              className="button button-primary"
              type="button"
              disabled={busy !== null}
              onClick={exportData}
            >
              {busy === "export" ? t("exportando") : t("exportar")}
            </button>
          </section>

          <section className="card">
            <h2>{t("contatoTitulo")}</h2>
            {status.privacyContactConfigured && status.privacyContactEmail ? (
              <p>
                {t("contato", { email: status.privacyContactEmail })}
              </p>
            ) : (
              <p>{t("contatoNaoPublicado")}</p>
            )}
          </section>

          <section className="card">
            <h2>{t("senhaTitulo")}</h2>
            <p>{t("senhaDescricao")}</p>
            {passwordChanged ? (
              <p className="notice" role="status">{t("senhaAlterada")}</p>
            ) : null}
            <form onSubmit={changePassword}>
              <label>
                {t("senhaAtual")}
                <input
                  type="password"
                  autoComplete="current-password"
                  value={currentPassword}
                  onChange={(event) => setCurrentPassword(event.target.value)}
                  required
                />
              </label>
              <label>
                {t("senhaNova")}
                <input
                  type="password"
                  autoComplete="new-password"
                  minLength={12}
                  maxLength={72}
                  value={newPassword}
                  onChange={(event) => setNewPassword(event.target.value)}
                  required
                />
              </label>
              <label>
                {t("senhaConfirmacao")}
                <input
                  type="password"
                  autoComplete="new-password"
                  minLength={12}
                  maxLength={72}
                  value={newPasswordConfirmation}
                  onChange={(event) => setNewPasswordConfirmation(event.target.value)}
                  required
                />
              </label>
              <button
                className="button button-primary"
                type="submit"
                disabled={
                  busy !== null ||
                  !currentPassword ||
                  newPassword.length < 12 ||
                  newPassword !== newPasswordConfirmation
                }
              >
                {busy === "password" ? t("senhaAlterando") : t("senhaAlterar")}
              </button>
            </form>
          </section>

          <section className="card">
            <h2>{t("excluirTitulo")}</h2>
            <p>{t("excluirDescricao")}</p>
            <form onSubmit={deleteAccount}>
              <label>
                {t("senha")}
                <input
                  type="password"
                  autoComplete="current-password"
                  value={password}
                  onChange={(event) => setPassword(event.target.value)}
                  required
                />
              </label>
              <label>
                {t("confirmacao")}
                <input
                  type="text"
                  autoComplete="off"
                  value={confirmation}
                  onChange={(event) => setConfirmation(event.target.value)}
                  required
                />
              </label>
              <button
                className="button"
                type="submit"
                disabled={
                  busy !== null ||
                  !password ||
                  confirmation.trim() !== "EXCLUIR MINHA CONTA"
                }
              >
                {busy === "delete" ? t("excluindo") : t("excluir")}
              </button>
            </form>
          </section>
        </>
      ) : null}
    </ProtectedPatient>
  );
}
