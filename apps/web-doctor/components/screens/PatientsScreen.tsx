"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import { doctorApi, type PatientList } from "../../lib/api";
import { ErrorNotice, LoadingNotice, ProtectedDoctor } from "../AppShell";
import { InviteManager } from "../InviteManager";
import { PatientCards } from "../PatientCards";

export function PatientsScreen() {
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

  return (
    <ProtectedDoctor>
      <div className="page-heading">
        <div>
          <p className="eyebrow">Pacientes</p>
          <h1>Pacientes vinculados</h1>
          <p className="muted">Até 5 vagas no piloto, incluindo convites pendentes.</p>
        </div>
      </div>
      <ErrorNotice error={error} />
      <section className="card">
        <form className="search-form" onSubmit={handleSearch}>
          <div className="field grow">
            <label htmlFor="patients-query">Buscar paciente</label>
            <input
              id="patients-query"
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
          <PatientCards patients={data?.patients ?? []} onChanged={() => void load(appliedQuery)} />
        )}
      </section>
      <InviteManager slots={data?.slots ?? null} onChanged={() => void load(appliedQuery)} />
    </ProtectedDoctor>
  );
}
