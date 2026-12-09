"use client";

import Link from "next/link";
import type { LabAlert } from "../lib/api";
import {
  formatDate,
  formatDateTime,
  formatLabAlertThreshold,
  formatLabAlertValue,
  LAB_ALERT_RESOLUTION_LABELS,
  LAB_ALERT_SOURCE_LABELS,
  LAB_ALERT_STATUS_LABELS,
} from "../lib/clinical";
import { doctorRoutes } from "../lib/routes";

export function LabAlertBadge({ activeAlertCount }: { activeAlertCount: number }) {
  if (activeAlertCount <= 0) return null;
  const label =
    activeAlertCount === 1
      ? "1 alerta laboratorial crítico ativo"
      : `${activeAlertCount} alertas laboratoriais críticos ativos`;
  return (
    <span className="badge badge-alert" aria-label={label} title={label}>
      <span aria-hidden="true">●</span> {activeAlertCount} alerta
      {activeAlertCount === 1 ? "" : "s"} crítico{activeAlertCount === 1 ? "" : "s"}
    </span>
  );
}

export function LabAlerts({
  alerts,
  showDocumentLink = true,
  busyAlertId = null,
  onAcknowledge,
  onResolve,
}: {
  alerts: LabAlert[];
  showDocumentLink?: boolean;
  busyAlertId?: string | null;
  onAcknowledge?: (alert: LabAlert) => void;
  onResolve?: (alert: LabAlert) => void;
}) {
  if (alerts.length === 0) {
    return <p className="muted">Nenhum alerta laboratorial crítico registrado.</p>;
  }
  return (
    <ul className="alert-list">
      {alerts.map((alert) => (
        <li
          className={`alert-item alert-item-${alert.status}`}
          key={alert.id}
          aria-label={`${LAB_ALERT_STATUS_LABELS[alert.status]}: ${alert.parameterName} ${formatLabAlertValue(alert)}`}
        >
          <div className="alert-item-main">
            <p className="alert-item-title">
              <span className={`badge badge-alert-${alert.status}`}>
                {LAB_ALERT_STATUS_LABELS[alert.status]}
              </span>{" "}
              <strong>{alert.parameterName}</strong>: {formatLabAlertValue(alert)}{" "}
              <span className="muted">
                (limiar crítico {formatLabAlertThreshold(alert)})
              </span>
            </p>
            <p className="muted small">
              {showDocumentLink ? (
                <>
                  <Link href={doctorRoutes.document(alert.documentId)}>
                    {alert.documentTitle}
                  </Link>{" "}
                  · {formatDate(alert.documentDate)} ·{" "}
                </>
              ) : null}
              {LAB_ALERT_SOURCE_LABELS[alert.sourceState]}
              {alert.needsDoctorReview
                ? " · paciente corrigiu valor antes de você ver — confira"
                : ""}
              {alert.extractionLegibility && alert.extractionLegibility !== "clear"
                ? " · leitura parcial/difícil do documento"
                : ""}
              {alert.resultDate ? ` · exame de ${formatDate(alert.resultDate)}` : ""}
              {alert.originalUnit && alert.originalUnit !== alert.unit
                ? ` · unidade original ${alert.originalUnit}`
                : ""}{" "}
              · alerta criado em{" "}
              {formatDateTime(alert.createdAt)}
              {alert.acknowledgedAt
                ? ` · reconhecido em ${formatDateTime(alert.acknowledgedAt)}`
                : ""}
              {alert.resolvedAt
                ? ` · resolvido em ${formatDateTime(alert.resolvedAt)}`
                : ""}
              {alert.resolutionReason
                ? ` · ${LAB_ALERT_RESOLUTION_LABELS[alert.resolutionReason]}`
                : ""}
            </p>
          </div>
          {alert.status !== "resolved" && (onAcknowledge || onResolve) ? (
            <div className="inline-actions">
              {alert.status === "active" && onAcknowledge ? (
                <button
                  className="button button-secondary button-small"
                  type="button"
                  disabled={busyAlertId === alert.id}
                  onClick={() => onAcknowledge(alert)}
                >
                  Reconhecer
                </button>
              ) : null}
              {onResolve ? (
                <button
                  className="button button-ghost button-small"
                  type="button"
                  disabled={busyAlertId === alert.id}
                  onClick={() => onResolve(alert)}
                >
                  Resolver
                </button>
              ) : null}
            </div>
          ) : null}
        </li>
      ))}
    </ul>
  );
}
