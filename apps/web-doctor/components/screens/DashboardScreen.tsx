"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { doctorApi, type PatientList, type TimelineReportSummary } from "../../lib/api";
import { formatDateTime } from "../../lib/clinical";
import { reportPeriodLabel } from "../TimelineReports";
import { doctorRoutes } from "../../lib/routes";
import { ErrorNotice, LoadingNotice, ProtectedDoctor } from "../AppShell";
import { InviteManager } from "../InviteManager";
import { PatientCards } from "../PatientCards";
import { PasswordChangeCard } from "../PasswordChangeCard";
import { useAuth } from "../AuthProvider";

export function DashboardScreen() {
  const { user, markPasswordChanged } = useAuth();
  const [data, setData] = useState<PatientList | null>(null);
  const [query, setQuery] = useState("");
  const [appliedQuery, setAppliedQuery] = useState("");
  const [error, setError] = useState<unknown>(null);
  const [loading, setLoading] = useState(true);
  const [reports, setReports] = useState<TimelineReportSummary[]>([]);
  const [reportsError, setReportsError] = useState<unknown>(null);
  const [reportsLoaded, setReportsLoaded] = useState(false);
  // Totals always come from the unfiltered list, never the search subset.
  const [totals, setTotals] = useState<PatientList | null>(null);

  const load = useCallback(async (searchQuery: string) => {
    setLoading(true);
    setError(null);
    setReportsError(null);
    const [patientsResult, totalsResult, reportsResult] = await Promise.allSettled([
      doctorApi().listPatients({ query: searchQuery, page: 0, size: 50 }),
      searchQuery
        ? doctorApi().listPatients({ page: 0, size: 50 })
        : Promise.resolve(null),
      doctorApi().listRecentReports(),
    ]);
    if (patientsResult.status === "fulfilled") {
      setData(patientsResult.value);
      if (!searchQuery) setTotals(patientsResult.value);
    } else {
      setError(patientsResult.reason);
    }
    if (totalsResult.status === "fulfilled" && totalsResult.value) {
      setTotals(totalsResult.value);
    }
    if (reportsResult.status === "fulfilled") {
      setReports(reportsResult.value.reports);
      setReportsLoaded(true);
    } else {
      // A failed reports call must not render as "no reports / no patients".
      setReportsError(reportsResult.reason);
    }
    setLoading(false);
  }, []);

  useEffect(() => {
    if (user?.mustChangePassword) return;
    queueMicrotask(() => void load(appliedQuery));
  }, [appliedQuery, load, user?.mustChangePassword]);

  function handleSearch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setAppliedQuery(query.trim());
  }

  const patients = data?.patients ?? [];
  const totalsPatients = totals?.patients ?? [];
  const activePatients = totalsPatients.filter(
    (patient) => patient.accessStatus === "active",
  );
  const blockedPatients = totalsPatients.length - activePatients.length;
  const documentCount = activePatients.reduce(
    (sum, patient) => sum + patient.documentCount,
    0,
  );
  const eventCount = activePatients.reduce((sum, patient) => sum + patient.eventCount, 0);
  const awaiting = activePatients.reduce(
    (sum, patient) => sum + patient.awaitingOptionalCheckCount,
    0,
  );
  const activeAlerts = activePatients.reduce(
    (sum, patient) => sum + patient.activeAlertCount,
    0,
  );

  if (user?.mustChangePassword) {
    return (
      <ProtectedDoctor>
        <PasswordChangeCard forced onChanged={markPasswordChanged} />
      </ProtectedDoctor>
    );
  }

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
      {blockedPatients > 0 ? (
        <p className="notice" role="status">
          {blockedPatients} paciente(s) listado(s) sem acesso clínico ativo
          (arquivado ou bloqueado por privacidade); os totais clínicos acima não
          incluem esses pacientes.
        </p>
      ) : null}

      <section className="stats" aria-label="Resumo">
        <div className="stat card">
          <span>Pacientes</span>
          <strong>{totals?.slots.linkedPatients ?? "—"}</strong>
          <small>
            {totals ? `${totals.slots.occupied}/${totals.slots.limit} vagas ocupadas` : ""}
          </small>
        </div>
        <div className="stat card">
          <span>Documentos</span>
          <strong>{totals ? documentCount : "—"}</strong>
          <small>todos os pacientes com acesso clínico ativo (busca não altera os totais)</small>
        </div>
        <div className="stat card">
          <span>Eventos</span>
          <strong>{totals ? eventCount : "—"}</strong>
          <small>registrados na jornada</small>
        </div>
        <div className="stat card stat-alert">
          <span>Alertas críticos ativos</span>
          <strong>{totals ? activeAlerts : "—"}</strong>
          <small>todos os pacientes com acesso clínico ativo; alerta crítico ao lado do nome</small>
        </div>
        <div className="stat card">
          <span>Conferência opcional</span>
          <strong>{totals ? awaiting : "—"}</strong>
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
        ) : error && !data ? (
          <p className="notice notice-error" role="alert">
            Não foi possível carregar os pacientes. Isso não significa que não
            há pacientes vinculados.
          </p>
        ) : (
          <PatientCards patients={patients} onChanged={() => void load(appliedQuery)} />
        )}
      </section>

      <section className="card" aria-labelledby="recent-reports-title">
        <h2 id="recent-reports-title">Relatórios gerados</h2>
        {reportsError ? (
          <>
            <p className="notice notice-error" role="alert">
              Não foi possível carregar os relatórios gerados. Isso não significa
              que não há relatórios.
            </p>
            <ErrorNotice error={reportsError} />
          </>
        ) : !reportsLoaded ? (
          <LoadingNotice label="Carregando relatórios…" />
        ) : reports.length === 0 ? (
          <p className="muted">Nenhum relatório gerado. Abra um paciente para gerar o primeiro rascunho.</p>
        ) : (
          <ul className="result-list">
            {reports.map((report) => (
              <li key={report.id}>
                <div>
                  <Link href={doctorRoutes.patient(report.patientId)}>{report.patientName}</Link>
                  <div className="muted small">
                    {report.title} · {reportPeriodLabel(report)} · atualizado {formatDateTime(report.updatedAt)}
                    {report.edited ? " · editado" : ""}
                  </div>
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>

      <InviteManager slots={data?.slots ?? null} onChanged={() => void load(appliedQuery)} />

      <PasswordChangeCard />

      <p className="muted small">
        Alertas críticos e relatórios aparecem só neste painel do médico, em selo
        no painel; não há push neste piloto. Ferramenta de organização; não
        substitui a avaliação médica.
      </p>
    </ProtectedDoctor>
  );
}
