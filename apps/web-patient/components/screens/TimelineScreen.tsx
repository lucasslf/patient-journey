"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingNotice, ProtectedPatient } from "../AppShell";
import {
  patientApi,
  type ManualEventType,
  type TimelineItem,
} from "../../lib/api";
import { STATUS_LABELS } from "../../lib/documents";
import { patientRoutes } from "../../lib/routes";
import {
  EVENT_TYPE_LABELS,
  TIMELINE_TYPE_OPTIONS,
  timelineItemDateLabel,
  timelineItemTitle,
  timelineItemTypeLabel,
  validateEventDraft,
} from "../../lib/timeline";

const PAGE_SIZE = 50;

interface Filters {
  type: string;
  fromDate: string;
  toDate: string;
}

const EMPTY_FILTERS: Filters = { type: "", fromDate: "", toDate: "" };

export function TimelineScreen() {
  const t = useTranslations("linhaDoTempo");
  const tCommon = useTranslations("comum");
  const [type, setType] = useState("");
  const [fromDate, setFromDate] = useState("");
  const [toDate, setToDate] = useState("");
  const [applied, setApplied] = useState<Filters>(EMPTY_FILTERS);
  const [items, setItems] = useState<TimelineItem[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editType, setEditType] = useState<ManualEventType>("medical_consultation");
  const [editDate, setEditDate] = useState("");
  const [editTitle, setEditTitle] = useState("");
  const [savingId, setSavingId] = useState<string | null>(null);

  const load = useCallback(async (filters: Filters, nextPage: number, append: boolean) => {
    if (append) setLoadingMore(true);
    else setLoading(true);
    setError(null);
    try {
      const result = await patientApi().listTimeline({
        ...filters,
        page: nextPage,
        size: PAGE_SIZE,
      });
      setItems((current) => (append ? [...current, ...result.items] : result.items));
      setTotal(result.total);
      setPage(result.page);
    } catch (caught) {
      setError(caught);
    } finally {
      setLoading(false);
      setLoadingMore(false);
    }
  }, []);

  useEffect(() => {
    queueMicrotask(() => void load(EMPTY_FILTERS, 0, false));
  }, [load]);

  function handleFilter(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (fromDate && toDate && fromDate > toDate) {
      setError(new Error(t("periodoInvalido")));
      return;
    }
    const filters = { type, fromDate, toDate };
    setApplied(filters);
    setEditingId(null);
    void load(filters, 0, false);
  }

  function clearFilters() {
    setType("");
    setFromDate("");
    setToDate("");
    setApplied(EMPTY_FILTERS);
    setEditingId(null);
    void load(EMPTY_FILTERS, 0, false);
  }

  function startEditing(item: TimelineItem) {
    setEditingId(item.id);
    setEditType(item.type as ManualEventType);
    setEditDate(item.date);
    setEditTitle(item.title ?? "");
    setError(null);
  }

  async function saveEditing(item: TimelineItem) {
    const validation = validateEventDraft({
      eventType: editType,
      eventDate: editDate,
      title: editTitle,
    });
    if (validation) {
      setError(new Error(validation));
      return;
    }
    setSavingId(item.id);
    setError(null);
    try {
      await patientApi().updateEvent(item.id, {
        eventType: editType,
        eventDate: editDate,
        title: editTitle.trim() || null,
      });
      setEditingId(null);
      await load(applied, 0, false);
    } catch (caught) {
      setError(caught);
    } finally {
      setSavingId(null);
    }
  }

  async function deleteItem(item: TimelineItem) {
    if (!window.confirm(t("confirmarExclusao", { titulo: timelineItemTitle(item) }))) {
      return;
    }
    setSavingId(item.id);
    setError(null);
    try {
      await patientApi().deleteEvent(item.id);
      setEditingId(null);
      await load(applied, 0, false);
    } catch (caught) {
      setError(caught);
    } finally {
      setSavingId(null);
    }
  }

  return (
    <ProtectedPatient>
      <section className="card">
        <div className="section-heading">
          <div>
            <h1>{t("titulo")}</h1>
            <p>{t("descricao")}</p>
          </div>
          <div className="actions">
            <a className="button button-primary" href={patientRoutes.event}>
              {t("adicionarEvento")}
            </a>
            <a className="button" href={patientRoutes.upload}>
              {t("adicionarDocumento")}
            </a>
          </div>
        </div>

        <form className="filter-form" onSubmit={handleFilter}>
          <div className="form-grid">
            <div className="field">
              <label htmlFor="timeline-type">{t("tipo")}</label>
              <select
                id="timeline-type"
                value={type}
                onChange={(event) => setType(event.target.value)}
              >
                <option value="">{t("todosTipos")}</option>
                {TIMELINE_TYPE_OPTIONS.map((option) => (
                  <option key={option.value} value={option.value}>
                    {option.label}
                  </option>
                ))}
              </select>
            </div>
            <div className="field">
              <label htmlFor="timeline-from">{t("de")}</label>
              <input
                id="timeline-from"
                type="date"
                value={fromDate}
                onChange={(event) => setFromDate(event.target.value)}
              />
            </div>
            <div className="field">
              <label htmlFor="timeline-to">{t("ate")}</label>
              <input
                id="timeline-to"
                type="date"
                value={toDate}
                onChange={(event) => setToDate(event.target.value)}
              />
            </div>
          </div>
          <div className="actions">
            <button className="button" type="submit" disabled={loading}>
              {t("filtrar")}
            </button>
            <button className="button button-ghost" type="button" onClick={clearFilters}>
              {t("limpar")}
            </button>
          </div>
        </form>

        <ErrorNotice error={error} />
        {loading ? <LoadingNotice /> : null}
        {!loading && items.length === 0 && !error ? (
          <div className="empty-state">
            <h2>{t("vazia")}</h2>
            <p>{t("vaziaDescricao")}</p>
            <div className="actions empty-actions">
              <a className="button button-primary" href={patientRoutes.event}>
                {t("adicionarEvento")}
              </a>
              <a className="button" href={patientRoutes.upload}>
                {t("adicionarDocumento")}
              </a>
            </div>
          </div>
        ) : null}

        {items.length > 0 ? (
          <>
            <p className="muted" role="status">
              {t("total", { total })}
            </p>
            <ol className="timeline-list" aria-label={t("titulo")}>
              {items.map((item) => (
                <li className="timeline-item" key={`${item.origin}-${item.id}`}>
                  <div className="timeline-marker" aria-hidden="true" />
                  <article className="timeline-card">
                    <time dateTime={item.date}>{timelineItemDateLabel(item)}</time>
                    <h2>{timelineItemTitle(item)}</h2>
                    <p className="document-meta">
                      {timelineItemTypeLabel(item)}
                      {" · "}
                      {item.origin === "manual" ? t("origemManual") : t("origemDocumento")}
                      {item.documentStatus
                        ? ` · ${STATUS_LABELS[item.documentStatus]}`
                        : ""}
                    </p>
                    {item.detail ? (
                      <p className="timeline-detail">
                        <strong>{t("detalheMedico")}:</strong> {item.detail}
                      </p>
                    ) : null}
                    {item.documentId ? (
                      <a href={patientRoutes.documentDetail(item.documentId)}>
                        {t("abrirDocumento")}
                      </a>
                    ) : null}
                    {item.origin === "manual" && editingId !== item.id ? (
                      <div className="actions timeline-actions">
                        <button
                          className="button button-ghost"
                          type="button"
                          onClick={() => startEditing(item)}
                        >
                          {t("editar")}
                        </button>
                        <button
                          className="button button-ghost button-danger"
                          type="button"
                          disabled={savingId === item.id}
                          onClick={() => void deleteItem(item)}
                        >
                          {t("excluir")}
                        </button>
                      </div>
                    ) : null}
                    {item.origin === "manual" && editingId === item.id ? (
                      <form
                        className="timeline-edit"
                        onSubmit={(event) => {
                          event.preventDefault();
                          void saveEditing(item);
                        }}
                      >
                        <div className="field">
                          <label htmlFor={`edit-type-${item.id}`}>{t("tipo")}</label>
                          <select
                            id={`edit-type-${item.id}`}
                            value={editType}
                            onChange={(event) =>
                              setEditType(event.target.value as ManualEventType)
                            }
                          >
                            {Object.entries(EVENT_TYPE_LABELS).map(([value, label]) => (
                              <option key={value} value={value}>
                                {label}
                              </option>
                            ))}
                          </select>
                        </div>
                        <div className="field">
                          <label htmlFor={`edit-date-${item.id}`}>{t("data")}</label>
                          <input
                            id={`edit-date-${item.id}`}
                            type="date"
                            value={editDate}
                            min="1900-01-01"
                            max="2100-12-31"
                            onChange={(event) => setEditDate(event.target.value)}
                            required
                          />
                        </div>
                        <div className="field">
                          <label htmlFor={`edit-title-${item.id}`}>
                            {t("nome")} ({tCommon("opcional")})
                          </label>
                          <input
                            id={`edit-title-${item.id}`}
                            type="text"
                            value={editTitle}
                            maxLength={120}
                            onChange={(event) => setEditTitle(event.target.value)}
                          />
                        </div>
                        {item.detail ? <p className="muted">{t("editarAvisoDetalhe")}</p> : null}
                        <div className="actions">
                          <button
                            className="button button-primary"
                            type="submit"
                            disabled={savingId === item.id}
                          >
                            {savingId === item.id ? t("salvando") : tCommon("salvar")}
                          </button>
                          <button
                            className="button"
                            type="button"
                            onClick={() => setEditingId(null)}
                          >
                            {tCommon("cancelar")}
                          </button>
                        </div>
                      </form>
                    ) : null}
                  </article>
                </li>
              ))}
            </ol>
            {items.length < total ? (
              <button
                className="button"
                type="button"
                disabled={loadingMore}
                onClick={() => void load(applied, page + 1, true)}
              >
                {loadingMore ? tCommon("carregando") : t("carregarMais")}
              </button>
            ) : null}
          </>
        ) : null}
        <p className="muted">{t("semData")}</p>
      </section>
    </ProtectedPatient>
  );
}
