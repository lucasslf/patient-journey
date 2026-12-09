"use client";

import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import Link from "next/link";
import {
  doctorApi,
  type DocumentCategory,
  type DoctorDocument,
  type LabAlert,
} from "../../lib/api";
import {
  buildValidationRequest,
  CATEGORY_LABELS,
  doctorOnlyDisplayEntries,
  doctorOnlyDraftFromData,
  formatBytes,
  formatDate,
  formatDateTime,
  isProcessingStatus,
  labDraftFromResult,
  objectiveDraftFromData,
  pollingDelayMs,
  shouldStopPolling,
  STATUS_LABELS,
  type DoctorOnlyDraft,
  type LabResultDraft,
  type ObjectiveDraft,
} from "../../lib/clinical";
import { doctorRoutes } from "../../lib/routes";
import { ErrorNotice, LoadingNotice, ProtectedDoctor } from "../AppShell";
import { LabAlertBadge, LabAlerts } from "../LabAlerts";

export function DocumentReviewScreen({ documentId }: { documentId: string }) {
  const [document, setDocument] = useState<DoctorDocument | null>(null);
  const [downloadUrl, setDownloadUrl] = useState<string | null>(null);
  const [downloadExpiresAt, setDownloadExpiresAt] = useState<string | null>(null);
  const [title, setTitle] = useState("");
  const [category, setCategory] = useState<DocumentCategory | "">("");
  const [documentDate, setDocumentDate] = useState("");
  const [objective, setObjective] = useState<ObjectiveDraft | null>(null);
  const [doctorOnly, setDoctorOnly] = useState<DoctorOnlyDraft | null>(null);
  const [labs, setLabs] = useState<LabResultDraft[]>([]);
  const [relevant, setRelevant] = useState(false);
  const [includeInReport, setIncludeInReport] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [savingFlags, setSavingFlags] = useState(false);
  const [savingAlertId, setSavingAlertId] = useState<string | null>(null);
  const [preservedEdits, setPreservedEdits] = useState(false);
  const [pollError, setPollError] = useState(false);
  const [pollStopped, setPollStopped] = useState(false);
  const [pollCycle, setPollCycle] = useState(0);
  const pollAttemptRef = useRef(0);
  const baselineRef = useRef<string | null>(null);
  const draftRef = useRef<string | null>(null);

  useEffect(() => {
    draftRef.current = JSON.stringify({
      title, category, documentDate, objective, doctorOnly, labs,
      relevant, includeInReport,
    });
  }, [title, category, documentDate, objective, doctorOnly, labs, relevant, includeInReport]);

  const applyDocument = useCallback(
    (loaded: DoctorDocument, preserveDirtyEdits = false) => {
      const nextObjective = objectiveDraftFromData(loaded.objectiveData);
      const nextDoctorOnly = doctorOnlyDraftFromData(loaded.doctorOnlyData);
      const nextLabs = loaded.labResults.map(labDraftFromResult);
      const dirty =
        baselineRef.current !== null &&
        draftRef.current !== null &&
        draftRef.current !== baselineRef.current;
      setDocument(loaded);
      if (preserveDirtyEdits && dirty) {
        // Save-flags / alert ack / polling must not silently wipe unsaved
        // edits; only the review flags reflect the server response.
        setRelevant(loaded.relevant);
        setIncludeInReport(loaded.includeInReport);
        setPreservedEdits(true);
        return;
      }
      setPreservedEdits(false);
      setTitle(loaded.title);
      setCategory(loaded.category ?? "");
      setDocumentDate(loaded.documentDate ?? "");
      setObjective(nextObjective);
      setDoctorOnly(nextDoctorOnly);
      setLabs(nextLabs);
      setRelevant(loaded.relevant);
      setIncludeInReport(loaded.includeInReport);
      baselineRef.current = JSON.stringify({
        title: loaded.title,
        category: loaded.category ?? "",
        documentDate: loaded.documentDate ?? "",
        objective: nextObjective,
        doctorOnly: nextDoctorOnly,
        labs: nextLabs,
        relevant: loaded.relevant,
        includeInReport: loaded.includeInReport,
      });
    },
    [],
  );

  const loadDownload = useCallback(async (loaded: DoctorDocument) => {
    if (!loaded.uploadedAt || loaded.status === "pending_upload" || loaded.status === "upload_expired") {
      setDownloadUrl(null);
      setDownloadExpiresAt(null);
      return;
    }
    const download = await doctorApi().downloadUrl(loaded.id);
    setDownloadUrl(download.url);
    setDownloadExpiresAt(download.expiresAt);
  }, []);

  const load = useCallback(async (preserveDirtyEdits = false) => {
    const loaded = await doctorApi().getDocument(documentId);
    applyDocument(loaded, preserveDirtyEdits);
    await loadDownload(loaded).catch(() => {
      setDownloadUrl(null);
      setDownloadExpiresAt(null);
    });
    return loaded;
  }, [applyDocument, documentId, loadDownload]);

  useEffect(() => {
    let cancelled = false;
    queueMicrotask(async () => {
      setLoading(true);
      setError(null);
      try {
        await load();
      } catch (caught) {
        if (!cancelled) setError(caught);
      } finally {
        if (!cancelled) setLoading(false);
      }
    });
    return () => {
      cancelled = true;
    };
  }, [load]);

  useEffect(() => {
    if (!document || !isProcessingStatus(document.status)) return;
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const poll = async () => {
      try {
        const loaded = await doctorApi().getDocument(documentId);
        if (cancelled) return;
        setPollError(false);
        applyDocument(loaded, true);
        if (isProcessingStatus(loaded.status)) {
          pollAttemptRef.current += 1;
          if (shouldStopPolling(pollAttemptRef.current)) {
            setPollStopped(true);
          } else {
            timer = setTimeout(poll, pollingDelayMs(pollAttemptRef.current));
          }
        } else {
          await loadDownload(loaded).catch(() => undefined);
        }
      } catch {
        if (!cancelled) {
          // Visible bounded retry instead of swallowing poll errors (M23).
          setPollError(true);
          pollAttemptRef.current += 1;
          if (shouldStopPolling(pollAttemptRef.current)) {
            setPollStopped(true);
          } else {
            timer = setTimeout(poll, pollingDelayMs(pollAttemptRef.current));
          }
        }
      }
    };
    timer = setTimeout(poll, pollingDelayMs(pollAttemptRef.current));
    return () => {
      cancelled = true;
      if (timer) clearTimeout(timer);
    };
  }, [applyDocument, document, documentId, loadDownload, pollCycle]);

  async function handleValidate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!document || !objective || !doctorOnly) return;
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await doctorApi().validateDocument(
        document.id,
        buildValidationRequest(
          document,
          { title, category, documentDate, relevant, includeInReport },
          objective,
          doctorOnly,
          labs,
        ),
      );
      applyDocument(updated);
      setNotice("Documento validado pelo médico.");
    } catch (caught) {
      setError(caught);
    } finally {
      setSaving(false);
    }
  }

  async function handleFlags() {
    if (!document) return;
    setSavingFlags(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await doctorApi().updateReviewFlags(document.id, {
        relevant,
        includeInReport,
      });
      applyDocument(updated, true);
      setNotice("Marcas do documento atualizadas.");
    } catch (caught) {
      setError(caught);
    } finally {
      setSavingFlags(false);
    }
  }

  async function handleAlertAction(alert: LabAlert, action: "acknowledge" | "resolve") {
    setSavingAlertId(alert.id);
    setError(null);
    setNotice(null);
    try {
      if (action === "acknowledge") {
        await doctorApi().acknowledgeAlert(alert.id);
        setNotice("Alerta reconhecido.");
      } else {
        await doctorApi().resolveAlert(alert.id);
        setNotice("Alerta resolvido.");
      }
      await load(true);
    } catch (caught) {
      setError(caught);
    } finally {
      setSavingAlertId(null);
    }
  }

  async function refreshPreview() {
    if (!document) return;
    setError(null);
    try {
      await loadDownload(document);
    } catch (caught) {
      setError(caught);
    }
  }

  const canValidate =
    document?.status === "extracted" || document?.status === "confirmed";
  const canFlag = Boolean(
    document?.uploadedAt &&
      document.status !== "pending_upload" &&
      document.status !== "upload_expired",
  );
  const doctorOnlyEntries = document ? doctorOnlyDisplayEntries(document.doctorOnlyData) : [];

  return (
    <ProtectedDoctor>
      {document ? (
        <p>
          <Link href={doctorRoutes.patient(document.patientId)}>
            ← {document.patientName}
          </Link>
        </p>
      ) : null}
      <ErrorNotice error={error} />
      {notice ? (
        <p className="notice notice-success" role="status">
          {notice}
        </p>
      ) : null}
      {preservedEdits ? (
        <p className="notice" role="status">
          Suas edições não salvas foram preservadas; salve a validação para
          aplicá-las.
        </p>
      ) : null}
      {loading && !document ? <LoadingNotice label="Carregando documento…" /> : null}

      {document && objective && doctorOnly ? (
        <>
          <div className="page-heading">
            <div>
              <p className="eyebrow">Revisão de documento</p>
              <h1>{document.title}</h1>
              <p className="muted">
                {document.patientName} · {formatDate(document.documentDate)} ·{" "}
                {document.category ? CATEGORY_LABELS[document.category] : "Sem categoria"} ·{" "}
                {STATUS_LABELS[document.status]}
              </p>
            </div>
            <div className="badge-stack">
              <LabAlertBadge activeAlertCount={document.activeAlertCount} />
              {document.relevant ? <span className="badge">Relevante</span> : null}
              {document.includeInReport ? <span className="badge">Para relatório</span> : null}
              {document.doctorValidatedAt ? (
                <span className="badge badge-success">
                  Validado {formatDateTime(document.doctorValidatedAt)}
                </span>
              ) : null}
            </div>
          </div>

          {document.status === "failed" ? (
            <div className="notice notice-error" role="alert">
              <p>Não foi possível extrair dados deste documento.</p>
              {document.extractionError ? <p>{document.extractionError}</p> : null}
            </div>
          ) : null}
          {document.alerts.length > 0 ? (
            <section className="card" aria-labelledby="document-alerts-title">
              <h2 id="document-alerts-title">Alertas laboratoriais críticos</h2>
              <p className="muted">
                Visíveis só para você; nunca são enviados ao paciente.
              </p>
              <LabAlerts
                alerts={document.alerts}
                showDocumentLink={false}
                busyAlertId={savingAlertId}
                onAcknowledge={(alert) => void handleAlertAction(alert, "acknowledge")}
                onResolve={(alert) => void handleAlertAction(alert, "resolve")}
              />
            </section>
          ) : null}
          {isProcessingStatus(document.status) ? (
            <div className="notice" role="status">
              <p>
                {pollStopped
                  ? "A leitura está demorando mais que o esperado e a atualização automática parou."
                  : pollError
                    ? "Não foi possível atualizar agora. Tentaremos de novo automaticamente por alguns minutos."
                    : "Documento em leitura. Esta tela atualiza automaticamente por alguns minutos."}
              </p>
              {pollStopped ? (
                <button
                  className="button button-secondary button-small"
                  type="button"
                  onClick={() => {
                    pollAttemptRef.current = 0;
                    setPollStopped(false);
                    setPollError(false);
                    setPollCycle((cycle) => cycle + 1);
                  }}
                >
                  Verificar novamente
                </button>
              ) : null}
            </div>
          ) : null}

          <div className="review-grid">
            <section className="card original-card" aria-labelledby="original-title">
              <div className="section-heading">
                <div>
                  <h2 id="original-title">Original</h2>
                  <p className="muted small">
                    {document.originalFilename} · {formatBytes(document.sizeBytes)}
                    {downloadExpiresAt
                      ? ` · link válido até ${formatDateTime(downloadExpiresAt)}`
                      : ""}
                  </p>
                </div>
                <div className="inline-actions">
                  {downloadUrl ? (
                    <a
                      className="button button-secondary button-small"
                      href={downloadUrl}
                      target="_blank"
                      rel="noreferrer"
                    >
                      Abrir/baixar
                    </a>
                  ) : null}
                  {canFlag ? (
                    <button
                      className="button button-ghost button-small"
                      type="button"
                      onClick={() => void refreshPreview()}
                    >
                      Renovar link
                    </button>
                  ) : null}
                </div>
              </div>
              {downloadUrl && document.contentType === "application/pdf" ? (
                <iframe
                  className="document-preview"
                  src={downloadUrl}
                  title={`Original de ${document.title}`}
                />
              ) : downloadUrl && document.contentType.startsWith("image/") ? (
                // Presigned clinical image: plain img avoids Next image optimization/proxying.
                // eslint-disable-next-line @next/next/no-img-element
                <img
                  className="document-image"
                  src={downloadUrl}
                  alt={`Original de ${document.title}`}
                />
              ) : (
                <div className="empty-state">
                  <p>Pré-visualização indisponível para este arquivo ou link expirado.</p>
                  {canFlag ? (
                    <button
                      className="button button-secondary"
                      type="button"
                      onClick={() => void refreshPreview()}
                    >
                      Gerar novo link
                    </button>
                  ) : null}
                </div>
              )}
            </section>

            <section className="card" aria-labelledby="extracted-title">
              <h2 id="extracted-title">Dados extraídos</h2>
              <form onSubmit={handleValidate}>
                <div className="field">
                  <label htmlFor="document-title">Título</label>
                  <input
                    id="document-title"
                    maxLength={200}
                    value={title}
                    onChange={(event) => setTitle(event.target.value)}
                  />
                </div>
                <div className="filter-grid two">
                  <div className="field">
                    <label htmlFor="document-category">Categoria</label>
                    <select
                      id="document-category"
                      value={category}
                      onChange={(event) =>
                        setCategory(event.target.value as DocumentCategory | "")
                      }
                    >
                      <option value="">Sem categoria</option>
                      {Object.entries(CATEGORY_LABELS).map(([value, label]) => (
                        <option key={value} value={value}>
                          {label}
                        </option>
                      ))}
                    </select>
                  </div>
                  <div className="field">
                    <label htmlFor="document-date">Data do documento</label>
                    <input
                      id="document-date"
                      type="date"
                      value={documentDate}
                      onChange={(event) => setDocumentDate(event.target.value)}
                    />
                  </div>
                </div>

                <h3>Dados objetivos</h3>
                <div className="field">
                  <label htmlFor="exam-name">Exame</label>
                  <input
                    id="exam-name"
                    value={objective.examName}
                    onChange={(event) =>
                      setObjective({ ...objective, examName: event.target.value })
                    }
                  />
                </div>
                <div className="filter-grid two">
                  <div className="field">
                    <label htmlFor="facility-name">Local</label>
                    <input
                      id="facility-name"
                      value={objective.facilityName}
                      onChange={(event) =>
                        setObjective({ ...objective, facilityName: event.target.value })
                      }
                    />
                  </div>
                  <div className="field">
                    <label htmlFor="collection-date">Data da coleta</label>
                    <input
                      id="collection-date"
                      type="date"
                      value={objective.collectionDate}
                      onChange={(event) =>
                        setObjective({ ...objective, collectionDate: event.target.value })
                      }
                    />
                  </div>
                </div>

                {objective.fields.map((field, index) => (
                  <div className="field-row" key={`objective-${index}`}>
                    <div className="field grow">
                      <label htmlFor={`objective-name-${index}`}>Campo</label>
                      <input
                        id={`objective-name-${index}`}
                        value={field.name}
                        onChange={(event) => {
                          const fields = [...objective.fields];
                          fields[index] = { ...fields[index], name: event.target.value };
                          setObjective({ ...objective, fields });
                        }}
                      />
                    </div>
                    <div className="field grow">
                      <label htmlFor={`objective-value-${index}`}>Valor</label>
                      <input
                        id={`objective-value-${index}`}
                        value={field.value}
                        onChange={(event) => {
                          const fields = [...objective.fields];
                          fields[index] = { ...fields[index], value: event.target.value };
                          setObjective({ ...objective, fields });
                        }}
                      />
                    </div>
                    <button
                      className="button button-ghost button-small"
                      type="button"
                      onClick={() =>
                        setObjective({
                          ...objective,
                          fields: objective.fields.filter((_, i) => i !== index),
                        })
                      }
                    >
                      Remover
                    </button>
                  </div>
                ))}
                <button
                  className="button button-secondary button-small"
                  type="button"
                  onClick={() =>
                    setObjective({
                      ...objective,
                      fields: [...objective.fields, { name: "", value: "" }],
                    })
                  }
                >
                  Adicionar campo objetivo
                </button>

                <h3>Resultados laboratoriais</h3>
                {labs.length === 0 ? (
                  <p className="muted">Nenhum resultado laboratorial extraído.</p>
                ) : null}
                {labs.map((lab, index) => (
                  <fieldset className="lab-editor" key={lab.id}>
                    <legend>{lab.parameterName || `Resultado ${index + 1}`}</legend>
                    <div className="filter-grid two">
                      <div className="field">
                        <label htmlFor={`lab-name-${index}`}>Parâmetro</label>
                        <input
                          id={`lab-name-${index}`}
                          required
                          value={lab.parameterName}
                          onChange={(event) => {
                            const next = [...labs];
                            next[index] = { ...next[index], parameterName: event.target.value };
                            setLabs(next);
                          }}
                        />
                      </div>
                      <div className="field">
                        <label htmlFor={`lab-value-${index}`}>Valor</label>
                        <input
                          id={`lab-value-${index}`}
                          placeholder="Ex.: 6,8 ou <1.000"
                          value={lab.value}
                          onChange={(event) => {
                            const next = [...labs];
                            next[index] = { ...next[index], value: event.target.value };
                            setLabs(next);
                          }}
                        />
                      </div>
                      <div className="field">
                        <label htmlFor={`lab-value-text-${index}`}>Valor textual</label>
                        <input
                          id={`lab-value-text-${index}`}
                          value={lab.valueText}
                          onChange={(event) => {
                            const next = [...labs];
                            next[index] = { ...next[index], valueText: event.target.value };
                            setLabs(next);
                          }}
                        />
                      </div>
                      <div className="field">
                        <label htmlFor={`lab-unit-${index}`}>Unidade</label>
                        <input
                          id={`lab-unit-${index}`}
                          value={lab.unit}
                          onChange={(event) => {
                            const next = [...labs];
                            next[index] = { ...next[index], unit: event.target.value };
                            setLabs(next);
                          }}
                        />
                      </div>
                      <div className="field">
                        <label htmlFor={`lab-ref-low-${index}`}>Referência mínima</label>
                        <input
                          id={`lab-ref-low-${index}`}
                          value={lab.referenceLow}
                          onChange={(event) => {
                            const next = [...labs];
                            next[index] = { ...next[index], referenceLow: event.target.value };
                            setLabs(next);
                          }}
                        />
                      </div>
                      <div className="field">
                        <label htmlFor={`lab-ref-high-${index}`}>Referência máxima</label>
                        <input
                          id={`lab-ref-high-${index}`}
                          value={lab.referenceHigh}
                          onChange={(event) => {
                            const next = [...labs];
                            next[index] = { ...next[index], referenceHigh: event.target.value };
                            setLabs(next);
                          }}
                        />
                      </div>
                      <div className="field span-2">
                        <label htmlFor={`lab-ref-text-${index}`}>Texto de referência</label>
                        <input
                          id={`lab-ref-text-${index}`}
                          value={lab.referenceText}
                          onChange={(event) => {
                            const next = [...labs];
                            next[index] = { ...next[index], referenceText: event.target.value };
                            setLabs(next);
                          }}
                        />
                      </div>
                    </div>
                    <button
                      className="button button-ghost button-small"
                      type="button"
                      onClick={() => setLabs(labs.filter((_, i) => i !== index))}
                    >
                      Remover resultado
                    </button>
                  </fieldset>
                ))}
                <button
                  className="button button-secondary button-small"
                  type="button"
                  onClick={() =>
                    setLabs([
                      ...labs,
                      {
                        id: `new-${Date.now()}-${labs.length}`,
                        parameterCode: null,
                        parameterName: "",
                        value: "",
                        valueText: "",
                        unit: "",
                        referenceLow: "",
                        referenceHigh: "",
                        referenceText: "",
                        resultDate: document.documentDate,
                      },
                    ])
                  }
                >
                  Adicionar resultado
                </button>

                <section className="doctor-only" aria-labelledby="doctor-only-title">
                  <h3 id="doctor-only-title">Somente médico</h3>
                  <p className="muted small">
                    Interpretação e conclusão nunca são enviadas ao paciente.
                  </p>
                  {doctorOnlyEntries.length > 0 ? (
                    <dl className="detail-list compact">
                      {doctorOnlyEntries.map((entry) => (
                        <div key={`${entry.label}-${entry.value}`}>
                          <dt>{entry.label}</dt>
                          <dd>{entry.value}</dd>
                        </div>
                      ))}
                    </dl>
                  ) : (
                    <p className="muted">Nenhuma interpretação/conclusão extraída.</p>
                  )}
                  <div className="field">
                    <label htmlFor="doctor-interpretation">Interpretação</label>
                    <textarea
                      id="doctor-interpretation"
                      rows={4}
                      value={doctorOnly.interpretation}
                      onChange={(event) =>
                        setDoctorOnly({ ...doctorOnly, interpretation: event.target.value })
                      }
                    />
                  </div>
                  <div className="field">
                    <label htmlFor="doctor-conclusion">Conclusão</label>
                    <textarea
                      id="doctor-conclusion"
                      rows={4}
                      value={doctorOnly.conclusion}
                      onChange={(event) =>
                        setDoctorOnly({ ...doctorOnly, conclusion: event.target.value })
                      }
                    />
                  </div>
                </section>

                <fieldset className="flags-editor">
                  <legend>Marcas do médico</legend>
                  <label className="checkbox-row">
                    <input
                      type="checkbox"
                      checked={relevant}
                      onChange={(event) => setRelevant(event.target.checked)}
                    />
                    Marcar como relevante
                  </label>
                  <label className="checkbox-row">
                    <input
                      type="checkbox"
                      checked={includeInReport}
                      onChange={(event) => setIncludeInReport(event.target.checked)}
                    />
                    Incluir no relatório futuro
                  </label>
                  <button
                    className="button button-secondary button-small"
                    type="button"
                    disabled={!canFlag || savingFlags}
                    onClick={() => void handleFlags()}
                  >
                    {savingFlags ? "Salvando marcas…" : "Salvar marcas"}
                  </button>
                </fieldset>

                <button
                  className="button button-primary"
                  type="submit"
                  disabled={!canValidate || saving}
                >
                  {saving ? "Validando…" : "Validar/corrigir documento"}
                </button>
                {!canValidate ? (
                  <p className="muted small">
                    A validação fica disponível quando a extração estiver pronta. As marcas
                    podem ser salvas separadamente após o upload.
                  </p>
                ) : null}
              </form>
            </section>
          </div>
        </>
      ) : null}
    </ProtectedDoctor>
  );
}
