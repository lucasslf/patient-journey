"use client";

import { useEffect, useState, type FormEvent } from "react";
import { useTranslations } from "next-intl";
import { AppShell, ErrorNotice, LoadingNotice } from "../AppShell";
import {
  patientApi,
  type ConsentTerm,
  type InviteValidation,
  type Sex,
} from "../../lib/api";
import { patientRoutes } from "../../lib/routes";

interface RegistrationForm {
  nome: string;
  dataNascimento: string;
  sexo: Sex;
  telefone: string;
  email: string;
  cidade: string;
  diagnosticoInformado: string;
  medicoAssistente: string;
  servicoReferencia: string;
  senha: string;
  aceito: boolean;
}

const initialForm: RegistrationForm = {
  nome: "",
  dataNascimento: "",
  sexo: "prefiro_nao_informar",
  telefone: "",
  email: "",
  cidade: "",
  diagnosticoInformado: "",
  medicoAssistente: "",
  servicoReferencia: "",
  senha: "",
  aceito: false,
};

export function RegisterScreen() {
  const t = useTranslations("cadastro");
  const tCommon = useTranslations("comum");
  const [token, setToken] = useState<string | null>(null);
  const [invite, setInvite] = useState<InviteValidation | null>(null);
  const [term, setTerm] = useState<ConsentTerm | null>(null);
  const [form, setForm] = useState(initialForm);
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState(false);

  useEffect(() => {
    let cancelled = false;
    const params = new URLSearchParams(window.location.search);
    const inviteToken = params.get("token")?.trim() ?? "";
    // Keep the single-use token only in memory after first read so it does
    // not linger in the visible URL/history entry for this page.
    if (inviteToken) {
      window.history.replaceState(null, "", window.location.pathname);
    }
    queueMicrotask(() => {
      if (cancelled) return;
      setToken(inviteToken || null);
      if (!inviteToken) setLoading(false);
    });
    if (!inviteToken) return;
    Promise.all([patientApi().validateInvite(inviteToken), patientApi().consentTerm()])
      .then(([inviteResult, termResult]) => {
        if (cancelled) return;
        setInvite(inviteResult);
        setTerm(termResult);
      })
      .catch((caught: unknown) => {
        if (!cancelled) setError(caught);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  function update<K extends keyof RegistrationForm>(key: K, value: RegistrationForm[K]) {
    setForm((current) => ({ ...current, [key]: value }));
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!token || !term) return;
    setError(null);
    setSubmitting(true);
    try {
      await patientApi().register(token, {
        nome: form.nome.trim(),
        dataNascimento: form.dataNascimento,
        sexo: form.sexo,
        telefone: form.telefone.trim(),
        email: form.email.trim(),
        cidade: form.cidade.trim(),
        diagnosticoInformado: form.diagnosticoInformado.trim() || null,
        medicoAssistente: form.medicoAssistente.trim() || null,
        servicoReferencia: form.servicoReferencia.trim() || null,
        senha: form.senha,
        consentimento: {
          versaoTermo: term.versao,
          textoHash: term.hash,
          aceito: form.aceito,
        },
      });
      setSuccess(true);
      setForm(initialForm);
    } catch (caught) {
      setError(caught);
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <AppShell>
      <section className="card">
        <h1>{t("titulo")}</h1>
        {loading ? <LoadingNotice /> : null}
        {!loading && !token ? <p className="notice notice-error" role="alert">{t("semToken")}</p> : null}
        {invite ? <p className="notice">{t("conviteDe", { medico: invite.medicoNome })}</p> : null}
        <ErrorNotice error={error} />
        {success ? (
          <>
            <p className="notice notice-success" role="status">{t("sucesso")}</p>
            <a className="button button-primary" href={patientRoutes.login}>
              {t("jaTemConta")}
            </a>
          </>
        ) : null}
        {!loading && token && invite && term && !success ? (
          <form onSubmit={handleSubmit}>
            <div className="form-grid">
              <div className="field field-wide">
                <label htmlFor="nome">{t("nome")}</label>
                <input id="nome" autoComplete="name" required minLength={2} value={form.nome} onChange={(e) => update("nome", e.target.value)} />
              </div>
              <div className="field">
                <label htmlFor="dataNascimento">{t("dataNascimento")}</label>
                <input id="dataNascimento" type="date" required value={form.dataNascimento} onChange={(e) => update("dataNascimento", e.target.value)} />
              </div>
              <div className="field">
                <label htmlFor="sexo">{t("sexo")}</label>
                <select id="sexo" required value={form.sexo} onChange={(e) => update("sexo", e.target.value as Sex)}>
                  <option value="feminino">Feminino</option>
                  <option value="masculino">Masculino</option>
                  <option value="outro">Outro</option>
                  <option value="prefiro_nao_informar">Prefiro não informar</option>
                </select>
              </div>
              <div className="field">
                <label htmlFor="telefone">{t("telefone")}</label>
                <input id="telefone" type="tel" autoComplete="tel" required value={form.telefone} onChange={(e) => update("telefone", e.target.value)} />
              </div>
              <div className="field">
                <label htmlFor="email">{t("email")}</label>
                <input id="email" type="email" autoComplete="email" required value={form.email} onChange={(e) => update("email", e.target.value)} />
              </div>
              <div className="field">
                <label htmlFor="cidade">{t("cidade")}</label>
                <input id="cidade" autoComplete="address-level2" required value={form.cidade} onChange={(e) => update("cidade", e.target.value)} />
              </div>
              <div className="field">
                <label htmlFor="diagnosticoInformado">{t("diagnosticoInformado")}</label>
                <input id="diagnosticoInformado" value={form.diagnosticoInformado} onChange={(e) => update("diagnosticoInformado", e.target.value)} />
              </div>
              <div className="field">
                <label htmlFor="medicoAssistente">{t("medicoAssistente")}</label>
                <input id="medicoAssistente" value={form.medicoAssistente} onChange={(e) => update("medicoAssistente", e.target.value)} />
              </div>
              <div className="field">
                <label htmlFor="servicoReferencia">{t("servicoReferencia")}</label>
                <input id="servicoReferencia" value={form.servicoReferencia} onChange={(e) => update("servicoReferencia", e.target.value)} />
              </div>
              <div className="field field-wide">
                <label htmlFor="senha">{t("senha")}</label>
                <input id="senha" type="password" autoComplete="new-password" required minLength={12} maxLength={72} aria-describedby="senha-ajuda" value={form.senha} onChange={(e) => update("senha", e.target.value)} />
                <small id="senha-ajuda">{t("senhaAjuda")}</small>
              </div>
            </div>
            <fieldset className="consent">
              <legend>{t("consentimentoTitulo")}</legend>
              <p className="muted">{t("consentimentoVersao", { versao: term.versao })}</p>
              <div className="consent-text" tabIndex={0}>{term.texto}</div>
              <label className="checkbox-field">
                <input type="checkbox" required checked={form.aceito} onChange={(e) => update("aceito", e.target.checked)} />
                <span>{t("aceitoConsentimento")}</span>
              </label>
            </fieldset>
            <button className="button button-primary" type="submit" disabled={submitting}>
              {submitting ? t("criando") : t("botao")}
            </button>
          </form>
        ) : null}
        {!success ? (
          <p>
            <a href={patientRoutes.login}>{t("jaTemConta")}</a>
            <span className="muted"> · {tCommon("appNome")}</span>
          </p>
        ) : null}
      </section>
    </AppShell>
  );
}
