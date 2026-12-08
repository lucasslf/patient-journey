"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import {
  doctorApi,
  type DocumentCategory,
  type DocumentStatus,
  type DoctorSearchResult,
  type ManualEventType,
} from "../../lib/api";
import {
  CATEGORY_LABELS,
  EVENT_TYPE_LABELS,
  formatDate,
  STATUS_LABELS,
} from "../../lib/clinical";
import { doctorRoutes } from "../../lib/routes";
import { ErrorNotice, LoadingNotice, ProtectedDoctor } from "../AppShell";

interface SearchFilters {
  query: string;
  category: DocumentCategory | "";
  status: DocumentStatus | "";
  eventType: ManualEventType | "";
  fromDate: string;
  toDate: string;
}

const EMPTY_FILTERS: SearchFilters = {
  query: "",
  category: "",
  status: "",
  eventType: "",
  fromDate: "",
  toDate: "",
};

export function SearchScreen() {
  const [filters, setFilters] = useState<SearchFilters>(EMPTY_FILTERS);
  const [applied, setApplied] = useState<SearchFilters>(EMPTY_FILTERS);
  const [result, setResult] = useState<DoctorSearchResult | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [loading, setLoading] = useState(true);

  const load = useCallback(async (current: SearchFilters) => {
    setLoading(true);
    setError(null);
    try {
      setResult(
        await doctorApi().search({
          query: current.query,
          category: current.category,
          status: current.status,
          eventType: current.eventType,
          fromDate: current.fromDate || undefined,
          toDate: current.toDate || undefined,
          page: 0,
          size: 50,
        }),
      );
    } catch (caught) {
      setError(caught);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    queueMicrotask(() => void load(applied));
  }, [applied, load]);

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setApplied({ ...filters, query: filters.query.trim() });
  }

  return (
    <ProtectedDoctor>
      <div className="page-heading">
        <div>
          <p className="eyebrow">Busca</p>
          <h1>Documentos e eventos</h1>
          <p className="muted">
            Busque por nome/tipo/data do documento, tratamento registrado, diagnóstico ou
            evento clínico nos seus pacientes vinculados. Medicamento não é coletado no MVP,
            por isso não entra na busca.
          </p>
        </div>
      </div>

      <section className="card">
        <form onSubmit={handleSubmit}>
          <div className="filter-grid">
            <div className="field span-2">
              <label htmlFor="search-query">Texto</label>
              <input
                id="search-query"
                type="search"
                maxLength={120}
                placeholder="Ex.: hemograma, carcinoma, quimioterapia"
                value={filters.query}
                onChange={(event) => setFilters({ ...filters, query: event.target.value })}
              />
            </div>
            <div className="field">
              <label htmlFor="search-category">Categoria do documento</label>
              <select
                id="search-category"
                value={filters.category}
                onChange={(event) =>
                  setFilters({ ...filters, category: event.target.value as DocumentCategory | "" })
                }
              >
                <option value="">Todas</option>
                {Object.entries(CATEGORY_LABELS).map(([value, label]) => (
                  <option key={value} value={value}>
                    {label}
                  </option>
                ))}
              </select>
            </div>
            <div className="field">
              <label htmlFor="search-status">Status do documento</label>
              <select
                id="search-status"
                value={filters.status}
                onChange={(event) =>
                  setFilters({ ...filters, status: event.target.value as DocumentStatus | "" })
                }
              >
                <option value="">Todos</option>
                {Object.entries(STATUS_LABELS).map(([value, label]) => (
                  <option key={value} value={value}>
                    {label}
                  </option>
                ))}
              </select>
            </div>
            <div className="field">
              <label htmlFor="search-event-type">Tipo de evento clínico</label>
              <select
                id="search-event-type"
                value={filters.eventType}
                onChange={(event) =>
                  setFilters({
                    ...filters,
                    eventType: event.target.value as ManualEventType | "",
                  })
                }
              >
                <option value="">Todos</option>
                {Object.entries(EVENT_TYPE_LABELS).map(([value, label]) => (
                  <option key={value} value={value}>
                    {label}
                  </option>
                ))}
              </select>
            </div>
            <div className="field">
              <label htmlFor="search-from">De</label>
              <input
                id="search-from"
                type="date"
                value={filters.fromDate}
                onChange={(event) => setFilters({ ...filters, fromDate: event.target.value })}
              />
            </div>
            <div className="field">
              <label htmlFor="search-to">Até</label>
              <input
                id="search-to"
                type="date"
                value={filters.toDate}
                onChange={(event) => setFilters({ ...filters, toDate: event.target.value })}
              />
            </div>
          </div>
          <div className="inline-actions">
            <button className="button button-primary" type="submit" disabled={loading}>
              Buscar
            </button>
            <button
              className="button button-ghost"
              type="button"
              onClick={() => {
                setFilters(EMPTY_FILTERS);
                setApplied(EMPTY_FILTERS);
              }}
            >
              Limpar filtros
            </button>
          </div>
        </form>
      </section>

      <ErrorNotice error={error} />
      {loading && !result ? <LoadingNotice label="Buscando…" /> : null}

      {result ? (
        <>
          <section className="card" aria-labelledby="search-documents-title">
            <h2 id="search-documents-title">Documentos ({result.documents.total})</h2>
            {result.documents.documents.length === 0 ? (
              <p className="muted">Nenhum documento encontrado.</p>
            ) : (
              <div className="table-wrap">
                <table>
                  <thead>
                    <tr>
                      <th>Documento</th>
                      <th>Paciente</th>
                      <th>Data</th>
                      <th>Categoria</th>
                      <th>Status</th>
                      <th>Marcas</th>
                    </tr>
                  </thead>
                  <tbody>
                    {result.documents.documents.map((document) => (
                      <tr key={document.id}>
                        <td>
                          <Link href={doctorRoutes.document(document.id)}>
                            {document.title}
                          </Link>
                          <div className="muted small">{document.originalFilename}</div>
                        </td>
                        <td>
                          <Link href={doctorRoutes.patient(document.patientId)}>
                            {document.patientName}
                          </Link>
                        </td>
                        <td>{formatDate(document.documentDate)}</td>
                        <td>
                          {document.category ? CATEGORY_LABELS[document.category] : "Sem categoria"}
                        </td>
                        <td>{STATUS_LABELS[document.status]}</td>
                        <td>
                          {document.relevant ? <span className="badge">Relevante</span> : null}{" "}
                          {document.includeInReport ? (
                            <span className="badge">Relatório</span>
                          ) : null}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>

          <section className="card" aria-labelledby="search-events-title">
            <h2 id="search-events-title">Eventos ({result.events.total})</h2>
            {result.events.events.length === 0 ? (
              <p className="muted">Nenhum evento encontrado.</p>
            ) : (
              <ul className="result-list">
                {result.events.events.map((event) => (
                  <li key={event.id}>
                    <div>
                      <strong>{event.title || EVENT_TYPE_LABELS[event.eventType]}</strong>
                      <div className="muted small">
                        {EVENT_TYPE_LABELS[event.eventType]} · {formatDate(event.eventDate)} ·{" "}
                        <Link href={doctorRoutes.patient(event.patientId)}>
                          {event.patientName}
                        </Link>
                      </div>
                      {event.doctorComplement ? <p>{event.doctorComplement}</p> : null}
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </section>
        </>
      ) : null}
    </ProtectedDoctor>
  );
}
