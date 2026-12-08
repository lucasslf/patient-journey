"use client";

import Link from "next/link";
import type { PatientSummary } from "../lib/api";
import { formatDateTime, SEX_LABELS } from "../lib/clinical";
import { doctorRoutes } from "../lib/routes";
import { LabAlertBadge } from "./LabAlerts";

export function PatientCards({ patients }: { patients: PatientSummary[] }) {
  if (patients.length === 0) {
    return (
      <div className="empty-state">
        <h2>Nenhum paciente encontrado</h2>
        <p>Gere um convite para vincular um paciente ou ajuste a busca.</p>
      </div>
    );
  }
  return (
    <div className="patient-grid">
      {patients.map((patient) => (
        <article className="card patient-card" key={patient.id}>
          <div className="card-heading">
            <div>
              <h2>
                <Link href={doctorRoutes.patient(patient.id)}>{patient.name}</Link>{" "}
                <LabAlertBadge activeAlertCount={patient.activeAlertCount} />
              </h2>
              <p className="muted">
                {patient.ageYears} anos · {SEX_LABELS[patient.sex]} · {patient.city}
              </p>
            </div>
            {patient.awaitingOptionalCheckCount > 0 ? (
              <span className="badge badge-attention">
                {patient.awaitingOptionalCheckCount} para conferência opcional
              </span>
            ) : null}
          </div>
          <dl className="detail-list compact">
            <div>
              <dt>Diagnóstico validado</dt>
              <dd>{patient.validatedDiagnosis || "Não registrado"}</dd>
            </div>
            <div>
              <dt>Diagnóstico informado</dt>
              <dd>{patient.informedDiagnosis || "Não informado"}</dd>
            </div>
            <div>
              <dt>Tratamento atual</dt>
              <dd>{patient.currentTreatment || "Não registrado"}</dd>
            </div>
          </dl>
          <p className="muted small">
            {patient.documentCount} documento(s) · {patient.eventCount} evento(s)
            {patient.eventsWithoutComplementCount > 0
              ? ` · ${patient.eventsWithoutComplementCount} evento(s) sem complemento`
              : ""}
          </p>
          <p className="muted small">
            Última atividade: {formatDateTime(patient.lastActivityAt)}
          </p>
          <Link className="button button-secondary" href={doctorRoutes.patient(patient.id)}>
            Abrir perfil clínico
          </Link>
        </article>
      ))}
    </div>
  );
}
