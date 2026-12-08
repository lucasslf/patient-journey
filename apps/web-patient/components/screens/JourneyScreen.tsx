"use client";

import { useEffect, useMemo, useState } from "react";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingNotice, ProtectedPatient } from "../AppShell";
import { patientApi, type TimelineItem } from "../../lib/api";
import { patientRoutes } from "../../lib/routes";
import {
  groupJourneyItems,
  timelineItemDateLabel,
  timelineItemTitle,
  timelineItemTypeLabel,
} from "../../lib/timeline";

const PAGE_SIZE = 100;
const MAX_PAGES = 20;

export function JourneyScreen() {
  const t = useTranslations("jornada");
  const [items, setItems] = useState<TimelineItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    let cancelled = false;
    async function loadAll() {
      setLoading(true);
      setError(null);
      try {
        const collected: TimelineItem[] = [];
        let expectedTotal = 0;
        for (let page = 0; page < MAX_PAGES; page += 1) {
          const result = await patientApi().listTimeline({
            page,
            size: PAGE_SIZE,
          });
          if (cancelled) return;
          expectedTotal = result.total;
          collected.push(...result.items);
          if (collected.length >= expectedTotal || result.items.length === 0) break;
        }
        if (!cancelled) {
          setItems(collected);
          setTotal(expectedTotal);
        }
      } catch (caught) {
        if (!cancelled) setError(caught);
      } finally {
        if (!cancelled) setLoading(false);
      }
    }
    queueMicrotask(() => void loadAll());
    return () => {
      cancelled = true;
    };
  }, []);

  const groups = useMemo(() => groupJourneyItems(items), [items]);

  return (
    <ProtectedPatient>
      <section className="card">
        <div className="section-heading">
          <div>
            <h1>{t("titulo")}</h1>
            <p>{t("descricao")}</p>
          </div>
          <a className="button" href={patientRoutes.timeline}>
            {t("verLinhaDoTempo")}
          </a>
        </div>
        <p className="notice">{t("agrupamento")}</p>
        <ErrorNotice error={error} />
        {loading ? <LoadingNotice /> : null}
        {!loading && !error && total === 0 ? (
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
        {!loading && items.length < total ? (
          <p className="notice">{t("parcial", { exibidos: items.length, total })}</p>
        ) : null}
        {!loading && total > 0 ? (
          <div className="journey-grid">
            {groups.map((group) => (
              <section className="journey-phase" key={group.value}>
                <h2>{group.label}</h2>
                <p className="muted">{group.description}</p>
                <p className="journey-count">
                  {t("registros", { total: group.items.length })}
                </p>
                {group.items.length === 0 ? (
                  <p className="muted">{t("semRegistros")}</p>
                ) : (
                  <ul className="journey-items">
                    {group.items.map((item) => (
                      <li key={`${item.origin}-${item.id}`}>
                        <time dateTime={item.date}>{timelineItemDateLabel(item)}</time>
                        {item.documentId ? (
                          <a href={patientRoutes.documentDetail(item.documentId)}>
                            {timelineItemTitle(item)}
                          </a>
                        ) : (
                          <a href={patientRoutes.timeline}>{timelineItemTitle(item)}</a>
                        )}
                        <span className="document-meta">
                          {timelineItemTypeLabel(item)}
                        </span>
                      </li>
                    ))}
                  </ul>
                )}
              </section>
            ))}
          </div>
        ) : null}
      </section>
    </ProtectedPatient>
  );
}
