"use client";

import { useState, type FormEvent } from "react";
import { doctorApi } from "../lib/api";
import { ErrorNotice } from "./AppShell";

export function PasswordChangeCard({
  forced = false,
  onChanged,
}: {
  forced?: boolean;
  onChanged?: () => void;
}) {
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [busy, setBusy] = useState(false);
  const [changed, setChanged] = useState(false);
  const [error, setError] = useState<unknown>(null);

  async function handleSubmit(event: FormEvent) {
    event.preventDefault();
    setChanged(false);
    setError(null);
    if (
      newPassword.length < 12 ||
      newPassword.length > 72 ||
      newPassword === currentPassword ||
      newPassword !== confirmation
    ) {
      setError(
        new Error(
          "A nova senha deve ter entre 12 e 72 caracteres, ser diferente da atual e conferir com a confirmação.",
        ),
      );
      return;
    }
    setBusy(true);
    try {
      await doctorApi().changePassword(currentPassword, newPassword, confirmation);
      setCurrentPassword("");
      setNewPassword("");
      setConfirmation("");
      setChanged(true);
      onChanged?.();
    } catch (caught) {
      setError(caught);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card" aria-labelledby="password-change-title">
      <h2 id="password-change-title">Alterar senha</h2>
      {forced ? (
        <p className="notice" role="alert">
          Esta conta foi criada com uma senha inicial conhecida pelo operador.
          Troque a senha agora; o acesso clínico fica bloqueado até a troca.
        </p>
      ) : null}
      <p className="muted">
        Use pelo menos 12 caracteres. Ao alterar, outras sessões serão
        encerradas e será preciso entrar novamente nelas com a nova senha.
      </p>
      <ErrorNotice error={error} />
      {changed ? (
        <p className="notice" role="status">
          Senha alterada. Outras sessões foram encerradas.
        </p>
      ) : null}
      <form onSubmit={handleSubmit}>
        <label>
          Senha atual
          <input
            type="password"
            autoComplete="current-password"
            value={currentPassword}
            onChange={(event) => setCurrentPassword(event.target.value)}
            required
          />
        </label>
        <label>
          Nova senha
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
          Confirmar nova senha
          <input
            type="password"
            autoComplete="new-password"
            minLength={12}
            maxLength={72}
            value={confirmation}
            onChange={(event) => setConfirmation(event.target.value)}
            required
          />
        </label>
        <button
          className="button button-primary"
          type="submit"
          disabled={
            busy || !currentPassword || newPassword.length < 12 || newPassword !== confirmation
          }
        >
          {busy ? "Alterando…" : "Alterar senha"}
        </button>
      </form>
    </section>
  );
}
