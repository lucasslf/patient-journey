"use client";

import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import {
  doctorApi,
  type ClinicalProfile,
  type DocumentCategory,
  type DocumentStatus,
  type DoctorSearchResult,
  type LabAlert,
  type ManualEvent,
  type ManualEventType,
  type TimelineItem,
} from "../../lib/api";
import {
  CATEGORY_LABELS,
  EVENT_TYPE_LABELS,
  formatDate,
  formatDateTime,
  groupJourneyItems,
  SEX_LABELS,
  STATUS_LABELS,
  TIMELINE_TYPE_OPTIONS,
  timelineItemTitle,
  timelineItemTypeLabel,
} from "../../lib/clinical";
import { doctorRoutes } from "../../lib/routes";
import { ErrorNotice, LoadingNotice, ProtectedDoctor } from "../AppShell";
import { LabAlertBadge, LabAlerts } from "../LabAlerts";
import { TimelineReports } from "../TimelineReports";

interface ProfileSearchFilters {
  query: string;
  category: DocumentCategory | "";
  status: DocumentStatus | "";
  eventType: ManualEventType | "";
  fromDate: string;
  toDate: string;
}

const EMPTY_SEARCH: ProfileSearchFilters = {
  query: "",
  category: "",
  status: "",
  eventType: "",
  fromDate: "",
  toDate: "",
};

export function PatientProfileScreen({ patientId }: { patientId: string }) {
  const router = useRouter();
  const [profile, setProfile] = useState<ClinicalProfile | null>(null);
  const [validatedDiagnosis, setValidatedDiagnosis] = useState("");
  const [currentTreatment, setCurrentTreatment] = useState("");
  const [searchFilters, setSearchFilters] = useState<ProfileSearchFilters>(EMPTY_SEARCH);
  const [appliedSearch, setAppliedSearch] = useState<ProfileSearchFilters>(EMPTY_SEARCH);
  const [searchResult, setSearchResult] = useState<DoctorSearchResult | null>(null);
  const [timelineItems, setTimelineItems] = useState<TimelineItem[]>([]);
  const [journeyItems, setJourneyItems] = useState<TimelineItem[]>([]);
  const [journeyTotal, setJourneyTotal] = useState(0);
  const [timelineTotal, setTimelineTotal] = useState(0);
  const [timelinePage, setTimelinePage] = useState(0);
  const [timelineType, setTimelineType] = useState("");
  const [timelineFrom, setTimelineFrom] = useState("");
  const [timelineTo, setTimelineTo] = useState("");
  const [appliedTimeline, setAppliedTimeline] = useState({ type: "", fromDate: "", toDate: "" });
  const [events, setEvents] = useState<ManualEvent[]>([]);
  const [alerts, setAlerts] = useState<LabAlert[]>([]);
  const [complementDrafts, setComplementDrafts] = useState<Record<string, string>>({});
  const [error, setError] = useState<unknown>(null);
  const [sectionErrors, setSectionErrors] = useState<Record<string, unknown>>({});
  const [alertsLoaded, setAlertsLoaded] = useState(false);
  const profileDirtyRef = useRef(false);
  const complementServerRef = useRef<Record<string, string>>({});
  const [notice, setNotice] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [savingProfile, setSavingProfile] = useState(false);
  const [savingEventId, setSavingEventId] = useState<string | null>(null);
  const [savingAlertId, setSavingAlertId] = useState<string | null>(null);
  const [confirmDischarge, setConfirmDischarge] = useState(false);
  const [discharging, setDischarging] = useState(false);

  const loadProfile = useCallback(async () => {
    const loaded = await doctorApi().clinicalProfile(patientId);
    setProfile(loaded);
    // Reloads (alert ack, complement save) must not wipe unsaved profile edits.
    if (!profileDirtyRef.current) {
      setValidatedDiagnosis(loaded.validatedDiagnosis ?? "");
      setCurrentTreatment(loaded.currentTreatment ?? "");
    }
    return loaded;
  }, [patientId]);

  const loadAlerts = useCallback(async () => {
    const result = await doctorApi().listPatientAlerts(patientId);
    setAlerts(result.alerts);
    setAlertsLoaded(true);
    return result;
  }, [patientId]);

  const loadSearch = useCallback(
    async (filters: ProfileSearchFilters) => {
      const result = await doctorApi().search({
        patientId,
        query: filters.query,
        category: filters.category,
        status: filters.status,
        eventType: filters.eventType,
        fromDate: filters.fromDate || undefined,
        toDate: filters.toDate || undefined,
        page: 0,
        size: 50,
      });
      setSearchResult(result);
      return result;
    },
    [patientId],
  );

  const loadTimeline = useCallback(
    async (
      filters: { type: string; fromDate: string; toDate: string },
      page: number,
      append: boolean,
    ) => {
      const result = await doctorApi().patientTimeline(patientId, {
        type: filters.type || undefined,
        fromDate: filters.fromDate || undefined,
        toDate: filters.toDate || undefined,
        page,
        size: 50,
      });
      setTimelineTotal(result.total);
      setTimelinePage(page);
      setTimelineItems((current) => (append ? [...current, ...result.items] : result.items));
      return result;
    },
    [patientId],
  );

  const loadJourney = useCallback(async () => {
    const collected: TimelineItem[] = [];
    let total = 0;
    for (let page = 0; page < 20; page += 1) {
      const result = await doctorApi().patientTimeline(patientId, { page, size: 100 });
      total = result.total;
      collected.push(...result.items);
      if (collected.length >= total || result.items.length === 0) break;
    }
    setJourneyItems(collected);
    setJourneyTotal(total);
    return collected;
  }, [patientId]);

  const loadEvents = useCallback(async () => {
    const allEvents: ManualEvent[] = [];
    let page = 0;
    let total = 0;
    do {
      const result = await doctorApi().listPatientEvents(patientId, { page, size: 100 });
      allEvents.push(...result.events);
      total = result.total;
      page += 1;
    } while (allEvents.length < total && page < 10);
    setEvents(allEvents);
    setComplementDrafts((previous) =>
      Object.fromEntries(
        allEvents.map((event) => {
          const serverValue = event.doctorComplement ?? "";
          const draft = previous[event.id];
          const dirty =
            draft !== undefined && draft !== (complementServerRef.current[event.id] ?? "");
          return [event.id, dirty ? draft : serverValue];
        }),
      ),
    );
    complementServerRef.current = Object.fromEntries(
      allEvents.map((event) => [event.id, event.doctorComplement ?? ""]),
    );
    return allEvents;
  }, [patientId]);

  useEffect(() => {
    let cancelled = false;
    queueMicrotask(async () => {
      setLoading(true);
      setError(null);
      const sections: Array<[string, Promise<unknown>]> = [
        ["profile", loadProfile()],
        ["search", loadSearch(EMPTY_SEARCH)],
        ["timeline", loadTimeline({ type: "", fromDate: "", toDate: "" }, 0, false)],
        ["journey", loadJourney()],
        ["events", loadEvents()],
        ["alerts", loadAlerts()],
      ];
      const results = await Promise.allSettled(sections.map(([, promise]) => promise));
      if (!cancelled) {
        const errors: Record<string, unknown> = {};
        results.forEach((result, index) => {
          if (result.status === "rejected") errors[sections[index][0]] = result.reason;
        });
        setSectionErrors(errors);
        // Profile failure is page-level; other sections render their own
        // error state instead of a falsely reassuring empty state.
        if (errors.profile) setError(errors.profile);
      }
      if (!cancelled) setLoading(false);
    });
    return () => {
      cancelled = true;
    };
  }, [loadAlerts, loadEvents, loadJourney, loadProfile, loadSearch, loadTimeline]);

  async function handleProfileSave(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setSavingProfile(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await doctorApi().updateClinicalProfile(patientId, {
        validatedDiagnosis: validatedDiagnosis.trim() || null,
        currentTreatment: currentTreatment.trim() || null,
      });
      profileDirtyRef.current = false;
      setProfile(updated);
      setValidatedDiagnosis(updated.validatedDiagnosis ?? "");
      setCurrentTreatment(updated.currentTreatment ?? "");
      setNotice("Perfil clínico atualizado.");
    } catch (caught) {
      setError(caught);
    } finally {
      setSavingProfile(false);
    }
  }

  async function handleSearch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const next = { ...searchFilters, query: searchFilters.query.trim() };
    setAppliedSearch(next);
    setError(null);
    try {
      await loadSearch(next);
    } catch (caught) {
      setError(caught);
    }
  }

  async function handleTimelineFilter(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const next = { type: timelineType, fromDate: timelineFrom, toDate: timelineTo };
    setAppliedTimeline(next);
    setError(null);
    try {
      await loadTimeline(next, 0, false);
    } catch (caught) {
      setError(caught);
    }
  }

  async function handleComplement(eventId: string) {
    setSavingEventId(eventId);
    setError(null);
    setNotice(null);
    try {
      const detail = complementDrafts[eventId]?.trim() || null;
      await doctorApi().complementEvent(eventId, detail);
      await Promise.all([loadEvents(), loadTimeline(appliedTimeline, 0, false), loadProfile()]);
      setNotice("Complemento do evento atualizado. Ele é visível ao paciente na linha do tempo.");
    } catch (caught) {
      setError(caught);
    } finally {
      setSavingEventId(null);
    }
  }

  async function handleAlertAction(alert: LabAlert, action: "acknowledge" | "resolve") {
    setSavingAlertId(alert.id);
    setError(null);
    setNotice(null);
    try {
      if (action === "acknowledge") {
        await doctorApi().acknowledgeAlert(alert.id);
        setNotice("Alerta reconhecido. O alerta crítico foi removido deste paciente.");
      } else {
        await doctorApi().resolveAlert(alert.id);
        setNotice("Alerta resolvido.");
      }
      await Promise.all([loadAlerts(), loadProfile()]);
    } catch (caught) {
      setError(caught);
    } finally {
      setSavingAlertId(null);
    }
  }

  async function handleDischarge() {
    if (!confirmDischarge) return;
    setDischarging(true);
    setError(null);
    try {
      await doctorApi().dischargePatient(patientId);
      router.push(doctorRoutes.patients);
    } catch (caught) {
      setError(caught);
      setDischarging(false);
    }
  }

  const eventById = new Map(events.map((event) => [event.id, event]));
  const journeyGroups = useMemo(() => groupJourneyItems(journeyItems), [journeyItems]);

  return (
    <ProtectedDoctor>
      <p>
        <Link href={doctorRoutes.patients}>← Pacientes</Link>
      </p>
      <ErrorNotice error={error} />
      {notice ? (
        <p className="notice notice-success" role="status">
          {notice}
        </p>
      ) : null}
      {loading && !profile ? <LoadingNotice label="Carregando perfil clínico…" /> : null}

      {profile ? (
        <>
          <div className="page-heading">
            <div>
              <p className="eyebrow">Perfil clínico</p>
              <h1>
                {profile.name}{" "}
                <LabAlertBadge activeAlertCount={profile.activeAlertCount} />
              </h1>
              <p className="muted">
                {profile.ageYears} anos · {SEX_LABELS[profile.sex]} · {profile.city} ·
                nascimento {formatDate(profile.dateOfBirth)}
              </p>
            </div>
            {profile.awaitingOptionalCheckCount > 0 ? (
              <span className="badge badge-attention">
                {profile.awaitingOptionalCheckCount} documento(s) para conferência opcional
              </span>
            ) : null}
          </div>

          <section className="stats" aria-label="Resumo do paciente">
            <div className="stat card">
              <span>Documentos</span>
              <strong>{profile.documentCount}</strong>
              <small>{profile.relevantDocumentCount} relevante(s)</small>
            </div>
            <div className="stat card">
              <span>Eventos</span>
              <strong>{profile.eventCount}</strong>
              <small>{profile.eventsWithoutComplementCount} sem complemento</small>
            </div>
            <div className="stat card">
              <span>Para relatório</span>
              <strong>{profile.reportDocumentCount}</strong>
              <small>selecionados para o relatório</small>
            </div>
            <div className="stat card">
              <span>Última atividade</span>
              <strong className="stat-date">{formatDateTime(profile.lastActivityAt)}</strong>
              <small>último documento {formatDateTime(profile.lastDocumentAt)}</small>
            </div>
          </section>

          <section className="card" aria-labelledby="patient-alerts-title">
            <h2 id="patient-alerts-title">Alertas laboratoriais críticos</h2>
            <p className="muted">
              Visíveis só para você. Reconhecer remove o alerta crítico; corrigir o
              valor para fora do limiar resolve automaticamente. Um exame novo normal
              não apaga um alerta antigo não reconhecido.
            </p>
            {sectionErrors.alerts ? (
              <p className="notice notice-error" role="alert">
                Não foi possível carregar os alertas deste paciente. Isso não
                significa que não há alertas críticos.
              </p>
            ) : !alertsLoaded ? (
              <LoadingNotice label="Carregando alertas…" />
            ) : (
            <LabAlerts
              alerts={alerts}
              busyAlertId={savingAlertId}
              onAcknowledge={(alert) => void handleAlertAction(alert, "acknowledge")}
              onResolve={(alert) => void handleAlertAction(alert, "resolve")}
            />
            )}
          </section>

          <TimelineReports patientId={patientId} />

          <section className="card" aria-labelledby="discharge-title">
            <h2 id="discharge-title">Arquivar paciente</h2>
            <p className="muted">
              Arquivar encerra seu acesso clínico imediatamente e libera uma das
              5 vagas. Nenhum dado é apagado: a conta e os registros do paciente
              permanecem, e você pode revincular depois se houver vaga e o
              consentimento estiver ativo.
            </p>
            <div className="field">
              <label>
                <input
                  type="checkbox"
                  checked={confirmDischarge}
                  onChange={(event) => setConfirmDischarge(event.target.checked)}
                />{" "}
                Confirmo que quero arquivar este paciente e encerrar meu acesso
                clínico.
              </label>
            </div>
            <button
              className="button button-secondary"
              type="button"
              disabled={!confirmDischarge || discharging}
              onClick={() => void handleDischarge()}
            >
              {discharging ? "Arquivando…" : "Arquivar paciente"}
            </button>
          </section>

          <div className="two-column">
            <section className="card" aria-labelledby="profile-data-title">
              <h2 id="profile-data-title">Dados do paciente</h2>
              <dl className="detail-list">
                <div>
                  <dt>Telefone</dt>
                  <dd>{profile.phone}</dd>
                </div>
                <div>
                  <dt>E-mail</dt>
                  <dd>{profile.email || "Não informado"}</dd>
                </div>
                <div>
                  <dt>Cidade</dt>
                  <dd>{profile.city}</dd>
                </div>
                <div>
                  <dt>Diagnóstico informado</dt>
                  <dd>{profile.informedDiagnosis || "Não informado"}</dd>
                </div>
                <div>
                  <dt>Médico assistente</dt>
                  <dd>{profile.attendingDoctor || "Não informado"}</dd>
                </div>
                <div>
                  <dt>Serviço de referência</dt>
                  <dd>{profile.referenceService || "Não informado"}</dd>
                </div>
              </dl>
            </section>

            <section className="card" aria-labelledby="clinical-edit-title">
              <h2 id="clinical-edit-title">Diagnóstico e tratamento</h2>
              <form onSubmit={handleProfileSave}>
                <div className="field">
                  <label htmlFor="validated-diagnosis">Diagnóstico validado</label>
                  <textarea
                    id="validated-diagnosis"
                    rows={3}
                    maxLength={1000}
                    value={validatedDiagnosis}
                    onChange={(event) => { profileDirtyRef.current = true; setValidatedDiagnosis(event.target.value); }}
                  />
                </div>
                <div className="field">
                  <label htmlFor="current-treatment">Tratamento atual</label>
                  <textarea
                    id="current-treatment"
                    rows={3}
                    maxLength={1000}
                    value={currentTreatment}
                    onChange={(event) => { profileDirtyRef.current = true; setCurrentTreatment(event.target.value); }}
                  />
                  <p className="muted small">
                    Campo editável do médico; não é derivado dos eventos.
                  </p>
                </div>
                <button
                  className="button button-primary"
                  type="submit"
                  disabled={savingProfile}
                >
                  {savingProfile ? "Salvando…" : "Salvar perfil clínico"}
                </button>
              </form>
            </section>
          </div>

          <section className="card" aria-labelledby="patient-search-title">
            <h2 id="patient-search-title">Documentos e busca neste paciente</h2>
            <p className="muted">
              A busca cobre documento, tratamento registrado, diagnóstico e evento clínico.
              Medicamento não é coletado no MVP.
            </p>
            <form onSubmit={handleSearch}>
              <div className="filter-grid">
                <div className="field span-2">
                  <label htmlFor="profile-search-query">Texto</label>
                  <input
                    id="profile-search-query"
                    type="search"
                    maxLength={120}
                    placeholder="Ex.: hemograma, carcinoma, quimioterapia"
                    value={searchFilters.query}
                    onChange={(event) =>
                      setSearchFilters({ ...searchFilters, query: event.target.value })
                    }
                  />
                </div>
                <div className="field">
                  <label htmlFor="profile-search-category">Categoria</label>
                  <select
                    id="profile-search-category"
                    value={searchFilters.category}
                    onChange={(event) =>
                      setSearchFilters({
                        ...searchFilters,
                        category: event.target.value as DocumentCategory | "",
                      })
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
                  <label htmlFor="profile-search-status">Status</label>
                  <select
                    id="profile-search-status"
                    value={searchFilters.status}
                    onChange={(event) =>
                      setSearchFilters({
                        ...searchFilters,
                        status: event.target.value as DocumentStatus | "",
                      })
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
                  <label htmlFor="profile-search-event-type">Evento clínico</label>
                  <select
                    id="profile-search-event-type"
                    value={searchFilters.eventType}
                    onChange={(event) =>
                      setSearchFilters({
                        ...searchFilters,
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
                  <label htmlFor="profile-search-from">De</label>
                  <input
                    id="profile-search-from"
                    type="date"
                    value={searchFilters.fromDate}
                    onChange={(event) =>
                      setSearchFilters({ ...searchFilters, fromDate: event.target.value })
                    }
                  />
                </div>
                <div className="field">
                  <label htmlFor="profile-search-to">Até</label>
                  <input
                    id="profile-search-to"
                    type="date"
                    value={searchFilters.toDate}
                    onChange={(event) =>
                      setSearchFilters({ ...searchFilters, toDate: event.target.value })
                    }
                  />
                </div>
              </div>
              <div className="inline-actions">
                <button className="button button-primary" type="submit">
                  Buscar
                </button>
                <button
                  className="button button-ghost"
                  type="button"
                  onClick={() => {
                    setSearchFilters(EMPTY_SEARCH);
                    setAppliedSearch(EMPTY_SEARCH);
                    void loadSearch(EMPTY_SEARCH).catch(setError);
                  }}
                >
                  Limpar
                </button>
              </div>
            </form>

            {searchResult ? (
              <>
                <h3>Documentos ({searchResult.documents.total})</h3>
                {searchResult.documents.documents.length === 0 ? (
                  <p className="muted">Nenhum documento encontrado.</p>
                ) : (
                  <div className="table-wrap">
                    <table>
                      <thead>
                        <tr>
                          <th>Documento</th>
                          <th>Data</th>
                          <th>Categoria</th>
                          <th>Status</th>
                          <th>Validação</th>
                          <th>Marcas</th>
                        </tr>
                      </thead>
                      <tbody>
                        {searchResult.documents.documents.map((document) => (
                          <tr key={document.id}>
                            <td>
                              <Link href={doctorRoutes.document(document.id)}>
                                {document.title}
                              </Link>
                              <div className="muted small">{document.originalFilename}</div>
                            </td>
                            <td>{formatDate(document.documentDate)}</td>
                            <td>
                              {document.category
                                ? CATEGORY_LABELS[document.category]
                                : "Sem categoria"}
                            </td>
                            <td>{STATUS_LABELS[document.status]}</td>
                            <td>
                              {document.doctorValidatedAt
                                ? `Validado ${formatDateTime(document.doctorValidatedAt)}`
                                : document.patientConfirmedAt
                                  ? "Confirmado pelo paciente"
                                  : "—"}
                            </td>
                            <td>
                              {document.relevant ? (
                                <span className="badge">Relevante</span>
                              ) : null}{" "}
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
                <h3>Eventos encontrados ({searchResult.events.total})</h3>
                {searchResult.events.events.length === 0 ? (
                  <p className="muted">Nenhum evento encontrado.</p>
                ) : (
                  <ul className="result-list">
                    {searchResult.events.events.map((event) => (
                      <li key={event.id}>
                        <div>
                          <strong>{event.title || EVENT_TYPE_LABELS[event.eventType]}</strong>
                          <div className="muted small">
                            {EVENT_TYPE_LABELS[event.eventType]} · {formatDate(event.eventDate)}
                          </div>
                          {event.doctorComplement ? <p>{event.doctorComplement}</p> : null}
                        </div>
                      </li>
                    ))}
                  </ul>
                )}
                <p className="muted small">
                  Busca aplicada: {appliedSearch.query || "sem texto"}.
                </p>
              </>
            ) : sectionErrors.search ? (
              <p className="notice notice-error" role="alert">
                Não foi possível carregar os documentos deste paciente.
              </p>
            ) : (
              <LoadingNotice label="Carregando documentos…" />
            )}
          </section>

          <section className="card" aria-labelledby="journey-title">
            <h2 id="journey-title">Jornada visual</h2>
            <p className="muted">
              Registros agrupados em investigação, diagnóstico, estadiamento,
              tratamento e seguimento. Os blocos agrupam pelo tipo de evento ou
              categoria do documento; eles organizam a jornada e não indicam
              uma conclusão médica.
            </p>
            {sectionErrors.journey ? (
              <p className="notice notice-error" role="alert">
                Não foi possível carregar a jornada deste paciente.
              </p>
            ) : journeyTotal === 0 ? (
              <p className="muted">Nenhum registro na jornada ainda.</p>
            ) : (
              <>
                {journeyItems.length < journeyTotal ? (
                  <p className="notice">
                    Mostrando {journeyItems.length} de {journeyTotal} registros.
                    Use a linha do tempo para ver todos.
                  </p>
                ) : null}
                <div className="journey-grid">
                  {journeyGroups.map((group) => (
                    <section className="journey-phase" key={group.value}>
                      <h3>{group.label}</h3>
                      <p className="muted">{group.description}</p>
                      <p className="journey-count">{group.items.length} registro(s)</p>
                      {group.items.length === 0 ? (
                        <p className="muted">Nenhum registro neste bloco ainda.</p>
                      ) : (
                        <ul className="journey-items">
                          {group.items.map((item) => (
                            <li key={`${item.origin}-${item.id}`}>
                              <time dateTime={item.date}>{formatDate(item.date)}</time>
                              {item.documentId ? (
                                <Link href={doctorRoutes.document(item.documentId)}>
                                  {timelineItemTitle(item)}
                                </Link>
                              ) : (
                                <span>{timelineItemTitle(item)}</span>
                              )}
                              <span className="muted small">
                                {timelineItemTypeLabel(item)}
                              </span>
                            </li>
                          ))}
                        </ul>
                      )}
                    </section>
                  ))}
                </div>
              </>
            )}
          </section>

          <section className="card" aria-labelledby="timeline-title">
            <h2 id="timeline-title">Linha do tempo compartilhada</h2>
            <p className="muted">
              A mesma linha do tempo do paciente. Complementos de eventos são detalhes
              factuais visíveis ao paciente.
            </p>
            <form onSubmit={handleTimelineFilter}>
              <div className="filter-grid">
                <div className="field span-2">
                  <label htmlFor="timeline-type">Tipo</label>
                  <select
                    id="timeline-type"
                    value={timelineType}
                    onChange={(event) => setTimelineType(event.target.value)}
                  >
                    <option value="">Todos</option>
                    {TIMELINE_TYPE_OPTIONS.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}
                      </option>
                    ))}
                  </select>
                </div>
                <div className="field">
                  <label htmlFor="timeline-from">De</label>
                  <input
                    id="timeline-from"
                    type="date"
                    value={timelineFrom}
                    onChange={(event) => setTimelineFrom(event.target.value)}
                  />
                </div>
                <div className="field">
                  <label htmlFor="timeline-to">Até</label>
                  <input
                    id="timeline-to"
                    type="date"
                    value={timelineTo}
                    onChange={(event) => setTimelineTo(event.target.value)}
                  />
                </div>
              </div>
              <div className="inline-actions">
                <button className="button button-primary" type="submit">
                  Filtrar linha do tempo
                </button>
                <button
                  className="button button-ghost"
                  type="button"
                  onClick={() => {
                    setTimelineType("");
                    setTimelineFrom("");
                    setTimelineTo("");
                    const next = { type: "", fromDate: "", toDate: "" };
                    setAppliedTimeline(next);
                    void loadTimeline(next, 0, false).catch(setError);
                  }}
                >
                  Limpar
                </button>
              </div>
            </form>

            {timelineItems.length === 0 ? (
              <p className="muted">Nenhum item na linha do tempo para este filtro.</p>
            ) : (
              <ol className="timeline-list">
                {timelineItems.map((item) => {
                  const manualEvent = item.origin === "manual" ? eventById.get(item.id) : undefined;
                  return (
                    <li key={`${item.origin}-${item.id}`}>
                      <div className="timeline-date">{formatDate(item.date)}</div>
                      <div className="timeline-body">
                        <p className="eyebrow">{timelineItemTypeLabel(item)}</p>
                        <h3>
                          {item.documentId ? (
                            <Link href={doctorRoutes.document(item.documentId)}>
                              {timelineItemTitle(item)}
                            </Link>
                          ) : (
                            timelineItemTitle(item)
                          )}
                        </h3>
                        {item.documentStatus ? (
                          <p className="muted small">{STATUS_LABELS[item.documentStatus]}</p>
                        ) : null}
                        {item.detail ? <p>{item.detail}</p> : null}
                        {manualEvent ? (
                          <div className="complement-editor">
                            <label htmlFor={`complement-${manualEvent.id}`}>
                              Complemento factual do médico
                            </label>
                            <textarea
                              id={`complement-${manualEvent.id}`}
                              rows={2}
                              maxLength={500}
                              placeholder="Ex.: ciclo 1, esquema registrado"
                              value={complementDrafts[manualEvent.id] ?? ""}
                              onChange={(event) =>
                                setComplementDrafts({
                                  ...complementDrafts,
                                  [manualEvent.id]: event.target.value,
                                })
                              }
                            />
                            <button
                              className="button button-secondary button-small"
                              type="button"
                              disabled={savingEventId === manualEvent.id}
                              onClick={() => void handleComplement(manualEvent.id)}
                            >
                              {savingEventId === manualEvent.id
                                ? "Salvando…"
                                : "Salvar complemento"}
                            </button>
                          </div>
                        ) : null}
                      </div>
                    </li>
                  );
                })}
              </ol>
            )}
            {timelineItems.length < timelineTotal ? (
              <button
                className="button button-secondary"
                type="button"
                onClick={() =>
                  void loadTimeline(appliedTimeline, timelinePage + 1, true).catch(setError)
                }
              >
                Carregar mais ({timelineItems.length} de {timelineTotal})
              </button>
            ) : null}
          </section>
        </>
      ) : null}
    </ProtectedDoctor>
  );
}
