"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { doctorApi, type PatientList } from "../../lib/api";
import { doctorRoutes } from "../../lib/routes";
import { ErrorNotice, LoadingNotice, ProtectedDoctor } from "../AppShell";
import { InviteManager } from "../InviteManager";
import { PatientCards } from "../PatientCards";

export function DashboardScreen() {
  const [data, setData] = useState<PatientList | null>(null);
  const [query, setQuery] = useState("");
  const [appliedQuery, setAppliedQuery] = useState("");
  const [error, setError] = useState<unknown>(null);
  const [loading, setLoading] = useState(true);

  const load = useCallback(async (searchQuery: string) => {
    setLoading(true);
    setError(null);
    try {
      setData(await doctorApi().listPatients({ query: searchQuery, page: 0, size: 50 }));
    } catch (caught) {
      setError(caught);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    queueMicrotask(() => void load(appliedQuery));
  }, [appliedQuery, load]);

  function handleSearch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setAppliedQuery(query.trim());
  }

  const patients = data?.patients ?? [];
  const documentCount = patients.reduce((sum, patient) => sum + patient.documentCount, 0);
  const eventCount = patients.reduce((sum, patient) => sum + patient.eventCount, 0);
  const awaiting = patients.reduce(
    (sum, patient) => sum + patient.awaitingOptionalCheckCount,
    0,
  );
  const activeAlerts = patients.reduce(
    (sum, patient) => sum + patient.activeAlertCount,
    0,
  );

  return (
    <ProtectedDoctor>
      <div className="page-heading">
        <div>
          <p className="eyebrow">Painel</p>
          <h1>Pacientes vinculados</h1>
          <p className="muted">
            Conferência de documentos é opcional no modelo leve; não há fila obrigatória.
          </p>
        </div>
        <Link className="button button-secondary" href={doctorRoutes.search}>
          Buscar documentos e eventos
        </Link>
      </div>

      <ErrorNotice error={error} />

      <section className="stats" aria-label="Resumo">
        <div className="stat card">
          <span>Pacientes</span>
          <strong>{data?.slots.linkedPatients ?? "—"}</strong>
          <small>
            {data ? `${data.slots.occupied}/${data.slots.limit} vagas ocupadas` : ""}
          </small>
        </div>
        <div className="stat card">
          <span>Documentos</span>
          <strong>{data ? documentCount : "—"}</strong>
          <small>nos pacientes listados</small>
        </div>
        <div className="stat card">
          <span>Eventos</span>
          <strong>{data ? eventCount : "—"}</strong>
          <small>registrados na jornada</small>
        </div>
        <div className="stat card stat-alert">
          <span>Alertas críticos ativos</span>
          <strong>{data ? activeAlerts : "—"}</strong>
          <small>nos pacientes listados; selo vermelho ao lado do nome</small>
        </div>
        <div className="stat card">
          <span>Conferência opcional</span>
          <strong>{data ? awaiting : "—"}</strong>
          <small>extraídos e ainda não validados por você</small>
        </div>
      </section>

      <section className="card">
        <form className="search-form" onSubmit={handleSearch}>
          <div className="field grow">
            <label htmlFor="patient-query">Buscar paciente</label>
            <input
              id="patient-query"
              type="search"
              maxLength={120}
              placeholder="Nome, cidade, diagnóstico ou tratamento atual"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
            />
          </div>
          <button className="button button-primary" type="submit" disabled={loading}>
            Buscar
          </button>
          {appliedQuery ? (
            <button
              className="button button-ghost"
              type="button"
              onClick={() => {
                setQuery("");
                setAppliedQuery("");
              }}
            >
              Limpar
            </button>
          ) : null}
        </form>
        {loading && !data ? (
          <LoadingNotice label="Carregando pacientes…" />
        ) : (
          <PatientCards patients={patients} />
        )}
      </section>

      <InviteManager slots={data?.slots ?? null} onChanged={() => void load(appliedQuery)} />

      <p className="muted small">
        Alertas críticos aparecem só neste painel do médico (selo vermelho, sem push
        por enquanto). Relatório entra na Fase 5.
      </p>
    </ProtectedDoctor>
  );
}
