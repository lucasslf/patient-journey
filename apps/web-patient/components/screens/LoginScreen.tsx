"use client";

import { useEffect, useState, type FormEvent } from "react";
import { useTranslations } from "next-intl";
import { AppShell, ErrorNotice } from "../AppShell";
import { useAuth } from "../AuthProvider";
import { navigateTo, patientRoutes } from "../../lib/routes";

export function LoginScreen() {
  const t = useTranslations("login");
  const { state, login } = useAuth();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<unknown>(null);
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    if (state === "authenticated") navigateTo(patientRoutes.home);
  }, [state]);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      await login(email.trim(), password);
      navigateTo(patientRoutes.home);
    } catch (caught) {
      setError(caught);
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <AppShell>
      <section className="card narrow-card">
        <h1>{t("titulo")}</h1>
        <p>{t("descricao")}</p>
        <ErrorNotice error={error} />
        <form onSubmit={handleSubmit}>
          <div className="field">
            <label htmlFor="email">{t("email")}</label>
            <input
              id="email"
              name="email"
              type="email"
              autoComplete="email"
              required
              value={email}
              onChange={(event) => setEmail(event.target.value)}
            />
          </div>
          <div className="field">
            <label htmlFor="password">{t("senha")}</label>
            <input
              id="password"
              name="password"
              type="password"
              autoComplete="current-password"
              required
              minLength={8}
              value={password}
              onChange={(event) => setPassword(event.target.value)}
            />
          </div>
          <button className="button button-primary" type="submit" disabled={submitting}>
            {submitting ? t("entrando") : t("botao")}
          </button>
        </form>
        <p className="muted">{t("cadastroAjuda")}</p>
      </section>
    </AppShell>
  );
}
