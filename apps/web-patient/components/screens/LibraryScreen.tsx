"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingNotice, ProtectedPatient } from "../AppShell";
import {
  patientApi,
  type DocumentCategory,
  type DocumentStatus,
  type DocumentSummary,
} from "../../lib/api";
import {
  CATEGORY_LABELS,
  STATUS_LABELS,
  formatBytes,
  formatDate,
} from "../../lib/documents";
import { patientRoutes } from "../../lib/routes";

const PAGE_SIZE = 20;

export function LibraryScreen() {
  const t = useTranslations("biblioteca");
  const [query, setQuery] = useState("");
  const [category, setCategory] = useState<DocumentCategory | "">("");
  const [status, setStatus] = useState<DocumentStatus | "">("");
  const [applied, setApplied] = useState<{
    query: string;
    category: DocumentCategory | "";
    status: DocumentStatus | "";
  }>({ query: "", category: "", status: "" });
  const [documents, setDocuments] = useState<DocumentSummary[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const load = useCallback(
    async (
      filters: { query: string; category: DocumentCategory | ""; status: DocumentStatus | "" },
      nextPage: number,
      append: boolean,
    ) => {
      if (append) setLoadingMore(true);
      else setLoading(true);
      setError(null);
      try {
        const result = await patientApi().listDocuments({
          ...filters,
          page: nextPage,
          size: PAGE_SIZE,
        });
        setDocuments((current) =>
          append ? [...current, ...result.documents] : result.documents,
        );
        setTotal(result.total);
        setPage(result.page);
      } catch (caught) {
        setError(caught);
      } finally {
        setLoading(false);
        setLoadingMore(false);
      }
    },
    [],
  );

  useEffect(() => {
    const initialStatus = new URLSearchParams(window.location.search).get("status");
    const validStatus: DocumentStatus | "" =
      initialStatus && initialStatus in STATUS_LABELS
        ? (initialStatus as DocumentStatus)
        : "";
    const filters = { query: "", category: "" as const, status: validStatus };
    queueMicrotask(() => {
      setStatus(validStatus);
      setApplied(filters);
      void load(filters, 0, false);
    });
  }, [load]);

  function handleFilter(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const filters = { query: query.trim(), category, status };
    setApplied(filters);
    void load(filters, 0, false);
  }

  function clearFilters() {
    const filters = { query: "", category: "" as const, status: "" as const };
    setQuery("");
    setCategory("");
    setStatus("");
    setApplied(filters);
    void load(filters, 0, false);
  }

  return (
    <ProtectedPatient>
      <section className="card">
        <div className="section-heading">
          <div>
            <h1>{t("titulo")}</h1>
            <p>{t("descricao")}</p>
          </div>
          <a className="button button-primary" href={patientRoutes.upload}>
            {t("adicionar")}
          </a>
        </div>
        <form className="filter-form" onSubmit={handleFilter}>
          <div className="field">
            <label htmlFor="query">{t("buscar")}</label>
            <input
              id="query"
              type="search"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
            />
          </div>
          <div className="field">
            <label htmlFor="category">{t("categoria")}</label>
            <select
              id="category"
              value={category}
              onChange={(event) => setCategory(event.target.value as DocumentCategory | "")}
            >
              <option value="">{t("todasCategorias")}</option>
              {Object.entries(CATEGORY_LABELS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </div>
          <div className="field">
            <label htmlFor="status">{t("status")}</label>
            <select
              id="status"
              value={status}
              onChange={(event) => setStatus(event.target.value as DocumentStatus | "")}
            >
              <option value="">{t("todosStatus")}</option>
              {Object.entries(STATUS_LABELS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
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
        {!loading && documents.length === 0 && !error ? (
          <div className="empty-state">
            <h2>{t("vazia")}</h2>
            <p>{t("vaziaDescricao")}</p>
            <a className="button button-primary" href={patientRoutes.upload}>
              {t("adicionar")}
            </a>
          </div>
        ) : null}
        {documents.length > 0 ? (
          <>
            <p className="muted" role="status">
              {t("total", { total })}
            </p>
            <ul className="document-list">
              {documents.map((document) => (
                <li key={document.id}>
                  <a className="document-card" href={patientRoutes.documentDetail(document.id)}>
                    <span className="document-title">{document.title}</span>
                    <span className="document-meta">
                      {document.category ? CATEGORY_LABELS[document.category] : t("semCategoria")}
                      {" · "}
                      {formatDate(document.documentDate)}
                      {" · "}
                      {formatBytes(document.sizeBytes)}
                    </span>
                    <span className={`status status-${document.status}`}>
                      {STATUS_LABELS[document.status]}
                    </span>
                  </a>
                </li>
              ))}
            </ul>
            {documents.length < total ? (
              <button
                className="button"
                type="button"
                disabled={loadingMore}
                onClick={() => void load(applied, page + 1, true)}
              >
                {loadingMore ? t("filtrar") : t("carregarMais")}
              </button>
            ) : null}
          </>
        ) : null}
      </section>
    </ProtectedPatient>
  );
}
