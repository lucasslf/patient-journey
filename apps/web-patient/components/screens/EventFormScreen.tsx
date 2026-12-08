"use client";

import { useState, type FormEvent } from "react";
import { useTranslations } from "next-intl";
import { ErrorNotice, ProtectedPatient } from "../AppShell";
import {
  patientApi,
  type ManualEventType,
} from "../../lib/api";
import { navigateTo, patientRoutes } from "../../lib/routes";
import {
  EVENT_TYPE_LABELS,
  todayInputValue,
  validateEventDraft,
} from "../../lib/timeline";

export function EventFormScreen() {
  const t = useTranslations("eventoNovo");
  const tCommon = useTranslations("comum");
  const [eventType, setEventType] = useState<ManualEventType>("medical_consultation");
  const [eventDate, setEventDate] = useState(todayInputValue());
  const [title, setTitle] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<unknown>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const validation = validateEventDraft({ eventType, eventDate, title });
    if (validation) {
      setError(new Error(validation));
      return;
    }
    setSaving(true);
    setError(null);
    try {
      await patientApi().createEvent({
        eventType,
        eventDate,
        title: title.trim() || null,
      });
      navigateTo(patientRoutes.timeline);
    } catch (caught) {
      setError(caught);
      setSaving(false);
    }
  }

  return (
    <ProtectedPatient>
      <section className="card narrow-card">
        <h1>{t("titulo")}</h1>
        <p>{t("descricao")}</p>
        <form onSubmit={handleSubmit}>
          <div className="field">
            <label htmlFor="event-type">{t("tipo")}</label>
            <select
              id="event-type"
              value={eventType}
              onChange={(event) => setEventType(event.target.value as ManualEventType)}
              required
            >
              {Object.entries(EVENT_TYPE_LABELS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </div>
          <div className="field">
            <label htmlFor="event-date">{t("data")}</label>
            <input
              id="event-date"
              type="date"
              value={eventDate}
              min="1900-01-01"
              max="2100-12-31"
              onChange={(event) => setEventDate(event.target.value)}
              required
            />
            <small>{t("dataAjuda")}</small>
          </div>
          <div className="field">
            <label htmlFor="event-title">
              {t("nome")} ({tCommon("opcional")})
            </label>
            <input
              id="event-title"
              type="text"
              value={title}
              maxLength={120}
              onChange={(event) => setTitle(event.target.value)}
            />
            <small>{t("nomeAjuda")}</small>
          </div>
          <ErrorNotice error={error} />
          <div className="actions form-actions">
            <button className="button button-primary" type="submit" disabled={saving}>
              {saving ? t("salvando") : t("botao")}
            </button>
            <a className="button" href={patientRoutes.timeline}>
              {tCommon("cancelar")}
            </a>
          </div>
        </form>
      </section>
    </ProtectedPatient>
  );
}
