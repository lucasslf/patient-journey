"use client";

import { useCallback, useEffect, useState } from "react";
import {
  doctorApi,
  type CreatedInvite,
  type Invite,
  type SlotUsage,
} from "../lib/api";
import {
  effectiveInviteStatus,
  formatDateTime,
  INVITE_STATUS_LABELS,
} from "../lib/clinical";
import { ErrorNotice, LoadingNotice } from "./AppShell";

export function InviteManager({
  slots,
  onChanged,
}: {
  slots: SlotUsage | null;
  onChanged?: () => void;
}) {
  const [invites, setInvites] = useState<Invite[] | null>(null);
  const [created, setCreated] = useState<CreatedInvite | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const [copyFailed, setCopyFailed] = useState(false);

  const load = useCallback(async () => {
    setError(null);
    try {
      setInvites(await doctorApi().listInvites());
    } catch (caught) {
      setError(caught);
    }
  }, []);

  useEffect(() => {
    queueMicrotask(() => void load());
  }, [load]);

  async function run(action: () => Promise<CreatedInvite | Invite>, id: string) {
    setBusyId(id);
    setError(null);
    setCopied(false);
    try {
      const result = await action();
      if ("link" in result) setCreated(result);
      await load();
      onChanged?.();
    } catch (caught) {
      setError(caught);
    } finally {
      setBusyId(null);
    }
  }

  async function copyLink() {
    if (!created) return;
    try {
      await navigator.clipboard.writeText(created.link);
      setCopied(true);
      setCopyFailed(false);
    } catch {
      setCopied(false);
      setCopyFailed(true);
    }
  }

  return (
    <section className="card" aria-labelledby="invites-title">
      <div className="section-heading">
        <div>
          <h2 id="invites-title">Convites e vagas</h2>
          <p className="muted">
            {slots
              ? `${slots.occupied} de ${slots.limit} vagas ocupadas · ${slots.linkedPatients} paciente(s) vinculado(s) · ${slots.pendingInvites} convite(s) pendente(s) · ${slots.available} disponível(is).`
              : "Carregando vagas…"}
          </p>
        </div>
        <button
          className="button button-primary"
          type="button"
          disabled={busyId !== null || (slots !== null && slots.available <= 0)}
          onClick={() => void run(() => doctorApi().createInvite(), "create")}
        >
          {busyId === "create" ? "Gerando…" : "Gerar convite"}
        </button>
      </div>

      <ErrorNotice error={error} />

      {created ? (
        <div className="notice notice-success" role="status">
          <p>
            <strong>Link de convite criado.</strong> Ele é de uso único e só aparece agora.
            Envie ao paciente pelo canal combinado.
          </p>
          <div className="copy-row">
            <input
              aria-label="Link de convite"
              readOnly
              value={created.link}
              onFocus={(event) => event.currentTarget.select()}
            />
            <button className="button button-secondary" type="button" onClick={copyLink}>
              {copied ? "Copiado" : copyFailed ? "Copiar falhou — copie manualmente" : "Copiar"}
            </button>
            <button
              className="button button-ghost"
              type="button"
              onClick={() => setCreated(null)}
            >
              Ocultar
            </button>
          </div>
        </div>
      ) : null}

      {invites === null ? (
        <LoadingNotice label="Carregando convites…" />
      ) : invites.length === 0 ? (
        <p className="muted">Nenhum convite gerado ainda.</p>
      ) : (
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Status</th>
                <th>Paciente</th>
                <th>Criado em</th>
                <th>Expira em</th>
                <th>Ações</th>
              </tr>
            </thead>
            <tbody>
              {invites.map((invite) => {
                const status = effectiveInviteStatus(invite);
                const canManage = status === "pendente";
                return (
                  <tr key={invite.id}>
                    <td>
                      <span className={`badge badge-${status}`}>
                        {INVITE_STATUS_LABELS[status]}
                      </span>
                    </td>
                    <td>{invite.pacienteNome || "—"}</td>
                    <td>{formatDateTime(invite.criadoEm)}</td>
                    <td>{formatDateTime(invite.expiraEm)}</td>
                    <td>
                      {canManage ? (
                        <div className="inline-actions">
                          <button
                            className="button button-secondary button-small"
                            type="button"
                            disabled={busyId !== null}
                            onClick={() => {
                              if (
                                window.confirm(
                                  "Reemitir revoga o link atual e gera um novo. Continuar?",
                                )
                              ) {
                                void run(
                                  () => doctorApi().reissueInvite(invite.id),
                                  invite.id,
                                );
                              }
                            }}
                          >
                            Reemitir
                          </button>
                          <button
                            className="button button-ghost button-small"
                            type="button"
                            disabled={busyId !== null}
                            onClick={() => {
                              if (window.confirm("Revogar este convite?")) {
                                void run(
                                  () => doctorApi().revokeInvite(invite.id),
                                  invite.id,
                                );
                              }
                            }}
                          >
                            Revogar
                          </button>
                        </div>
                      ) : (
                        <span className="muted">—</span>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
