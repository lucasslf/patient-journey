"use client";

import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingNotice, ProtectedPatient } from "../AppShell";
import {
  patientApi,
  type DocumentCategory,
  type PatientDocument,
} from "../../lib/api";
import {
  CATEGORY_LABELS,
  STATUS_LABELS,
  buildConfirmRequest,
  formatBytes,
  formatDate,
  isProcessingStatus,
  labDraftFromResult,
  objectiveDraftFromData,
  insertAt,
  pollingDelayMs,
  shouldStopPolling,
  type ObjectiveFieldDraft,
  type LabResultDraft,
  type ObjectiveDraft,
} from "../../lib/documents";
import { patientRoutes } from "../../lib/routes";

export function DocumentDetailScreen() {
  const t = useTranslations("documento");
  const tCommon = useTranslations("comum");
  const [documentId, setDocumentId] = useState<string | null>(null);
  const [document, setDocument] = useState<PatientDocument | null>(null);
  const [title, setTitle] = useState("");
  const [category, setCategory] = useState<DocumentCategory | "">("");
  const [documentDate, setDocumentDate] = useState("");
  const [objective, setObjective] = useState<ObjectiveDraft | null>(null);
  const [labs, setLabs] = useState<LabResultDraft[]>([]);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [downloading, setDownloading] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [previewError, setPreviewError] = useState(false);
  const [pollError, setPollError] = useState(false);
  const [pollStopped, setPollStopped] = useState(false);
  const [pollTick, setPollTick] = useState(0);
  const [removed, setRemoved] = useState<
    | { kind: "objective"; index: number; item: ObjectiveFieldDraft }
    | { kind: "lab"; index: number; item: LabResultDraft }
    | null
  >(null);
  const pollAttempt = useRef(0);
  const initializedFor = useRef<string | null>(null);

  const applyDocument = useCallback((next: PatientDocument, forceDrafts = false) => {
    setDocument((previous) => {
      const becameReady =
        previous !== null &&
        isProcessingStatus(previous.status) &&
        (next.status === "extracted" || next.status === "confirmed");
      if (forceDrafts || initializedFor.current !== next.id || becameReady) {
        initializedFor.current = next.id;
        setTitle(next.title);
        setCategory(next.category ?? "");
        setDocumentDate(next.documentDate ?? "");
        setObjective(objectiveDraftFromData(next.objectiveData));
        setLabs(next.labResults.map(labDraftFromResult));
      }
      return next;
    });
  }, []);

  useEffect(() => {
    const id = new URLSearchParams(window.location.search).get("id");
    let cancelled = false;
    queueMicrotask(() => {
      if (cancelled) return;
      setDocumentId(id);
      if (!id) {
        setLoading(false);
        setError(new Error(t("naoEncontrado")));
      }
    });
    if (!id) {
      return () => {
        cancelled = true;
      };
    }
    patientApi()
      .getDocument(id)
      .then((result) => {
        if (!cancelled) applyDocument(result, true);
      })
      .catch((caught: unknown) => {
        if (!cancelled) setError(caught);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [applyDocument, t]);

  const loadPreview = useCallback(async (doc: PatientDocument) => {
    if (doc.status === "pending_upload" || doc.status === "upload_expired") {
      setPreviewUrl(null);
      return;
    }
    try {
      const result = await patientApi().downloadUrl(doc.id);
      setPreviewUrl(result.url);
      setPreviewError(false);
    } catch {
      setPreviewUrl(null);
      setPreviewError(true);
    }
  }, []);

  useEffect(() => {
    if (document) queueMicrotask(() => void loadPreview(document));
    // Reload only when a different document becomes ready/available; the
    // short-lived URL is renewed manually from the preview section.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [document?.id, document?.status, loadPreview]);

  useEffect(() => {
    if (!documentId || !document || !isProcessingStatus(document.status)) return;
    if (shouldStopPolling(pollAttempt.current)) {
      setPollStopped(true);
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(() => {
      patientApi()
        .getDocument(documentId)
        .then((result) => {
          if (cancelled) return;
          setPollError(false);
          pollAttempt.current = isProcessingStatus(result.status)
            ? pollAttempt.current + 1
            : 0;
          if (shouldStopPolling(pollAttempt.current)) setPollStopped(true);
          applyDocument(result);
          setPollTick((tick) => tick + 1);
        })
        .catch(() => {
          if (cancelled) return;
          // Visible, bounded retry: errors count toward the same cap and
          // retrigger the effect instead of stalling silently (M23).
          setPollError(true);
          pollAttempt.current += 1;
          if (shouldStopPolling(pollAttempt.current)) setPollStopped(true);
          setPollTick((tick) => tick + 1);
        });
    }, pollingDelayMs(pollAttempt.current));
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [applyDocument, document, documentId, pollTick]);

  async function retryPolling() {
    if (!documentId) return;
    pollAttempt.current = 0;
    setPollStopped(false);
    setPollError(false);
    try {
      applyDocument(await patientApi().getDocument(documentId));
    } catch {
      setPollError(true);
    }
    setPollTick((tick) => tick + 1);
  }

  async function handleDownload() {
    if (!document) return;
    setDownloading(true);
    setError(null);
    try {
      const result = await patientApi().downloadUrl(document.id);
      window.location.assign(result.url);
    } catch (caught) {
      setError(caught);
    } finally {
      setDownloading(false);
    }
  }

  async function handleMetadataSave(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!document) return;
    setSaving(true);
    setError(null);
    setSuccess(null);
    try {
      const updated = await patientApi().updateDocument(document.id, {
        title: title.trim() || document.title,
        category: category || document.category,
        documentDate: documentDate || document.documentDate,
      });
      applyDocument(updated, true);
      setSuccess(t("metadadosSalvos"));
    } catch (caught) {
      setError(caught);
    } finally {
      setSaving(false);
    }
  }

  async function handleConfirm(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!document || !objective) return;
    setSaving(true);
    setError(null);
    setSuccess(null);
    try {
      const updated = await patientApi().confirmExtraction(
        document.id,
        buildConfirmRequest(
          document,
          { title, category, documentDate },
          objective,
          labs,
        ),
      );
      applyDocument(updated, true);
      setSuccess(t("confirmado"));
    } catch (caught) {
      setError(caught);
    } finally {
      setSaving(false);
    }
  }

  function updateObjectiveField(index: number, key: "name" | "value", value: string) {
    setObjective((current) =>
      current
        ? {
            ...current,
            fields: current.fields.map((field, fieldIndex) =>
              fieldIndex === index ? { ...field, [key]: value } : field,
            ),
          }
        : current,
    );
  }

  function updateLab(index: number, key: keyof LabResultDraft, value: string) {
    setLabs((current) =>
      current.map((lab, labIndex) => (labIndex === index ? { ...lab, [key]: value } : lab)),
    );
  }

  const ready = document?.status === "extracted" || document?.status === "confirmed";
  const today = new Date().toLocaleDateString("en-CA");

  return (
    <ProtectedPatient>
      <p>
        <a href={patientRoutes.library}>← {t("voltarBiblioteca")}</a>
      </p>
      {loading ? <LoadingNotice /> : null}
      <ErrorNotice error={error} />
      {success ? (
        <p className="notice notice-success" role="status">
          {success}
        </p>
      ) : null}
      {document ? (
        <section className="card">
          <div className="section-heading">
            <div>
              <h1>{document.title}</h1>
              <p className="muted">
                {document.category ? CATEGORY_LABELS[document.category] : t("categoria")}
                {" · "}
                {formatDate(document.documentDate)}
                {" · "}
                {formatBytes(document.sizeBytes)}
              </p>
            </div>
            <span className={`status status-${document.status}`}>
              {STATUS_LABELS[document.status]}
            </span>
          </div>
          <dl className="details">
            <div>
              <dt>{t("arquivoOriginal")}</dt>
              <dd>{document.originalFilename}</dd>
            </div>
            <div>
              <dt>{t("situacao")}</dt>
              <dd>{STATUS_LABELS[document.status]}</dd>
            </div>
          </dl>
          <div className="actions">
            {document.status === "pending_upload" ? (
              <a
                className="button button-primary"
                href={`${patientRoutes.upload}?documentId=${encodeURIComponent(document.id)}`}
              >
                {t("continuarEnvio")}
              </a>
            ) : null}
            {document.status !== "pending_upload" && document.status !== "upload_expired" ? (
              <button
                className="button"
                type="button"
                disabled={downloading}
                onClick={() => void handleDownload()}
              >
                {t("baixarOriginal")}
              </button>
            ) : null}
            {document.status === "failed" || document.status === "upload_expired" ? (
              <a className="button button-primary" href={patientRoutes.upload}>
                {t("enviarNovamente")}
              </a>
            ) : null}
          </div>

          {isProcessingStatus(document.status) ? (
            <div className="notice" role="status">
              <p>
                {pollStopped
                  ? t("processandoParado")
                  : pollError
                    ? t("processandoErro")
                    : t("processando")}
              </p>
              {pollStopped ? (
                <button className="button" type="button" onClick={() => void retryPolling()}>
                  {t("verificarNovamente")}
                </button>
              ) : null}
            </div>
          ) : null}
          {document.status === "failed" ? (
            <p className="notice notice-error" role="alert">
              {t("falhou")}
            </p>
          ) : null}
          {document.extractionLegibility &&
          document.extractionLegibility !== "clear" ? (
            <p className="notice" role="status">
              Parte deste documento pode não ter sido lida automaticamente.
              Confira os dados abaixo com o documento original.
            </p>
          ) : null}
          {document.status === "pending_upload" ? (
            <p className="notice" role="status">
              {t("aguardandoEnvio")}
            </p>
          ) : null}
          {document.status === "upload_expired" ? (
            <p className="notice notice-error" role="alert">
              {t("envioExpirado")}
            </p>
          ) : null}

          {document.status !== "pending_upload" &&
          document.status !== "upload_expired" ? (
            <section aria-labelledby="original-title">
              <div className="section-heading">
                <div>
                  <h2 id="original-title">{t("originalTitulo")}</h2>
                  <p className="muted">{t("originalDescricao")}</p>
                </div>
                <button
                  className="button"
                  type="button"
                  onClick={() => void loadPreview(document)}
                >
                  {t("renovarPreview")}
                </button>
              </div>
              {previewUrl && document.contentType === "application/pdf" ? (
                <iframe
                  className="document-preview"
                  src={previewUrl}
                  title={`${t("originalTitulo")}: ${document.title}`}
                />
              ) : previewUrl && document.contentType.startsWith("image/") ? (
                // Presigned patient original; plain img avoids proxying PHI.
                // eslint-disable-next-line @next/next/no-img-element
                <img
                  className="document-image"
                  src={previewUrl}
                  alt={`${t("originalTitulo")}: ${document.title}`}
                />
              ) : (
                <p className="notice" role="status">
                  {previewError ? t("previewIndisponivel") : tCommon("carregando")}
                </p>
              )}
            </section>
          ) : null}

          {removed ? (
            <div className="notice" role="status">
              <p>{t("removido")}</p>
              <button
                className="button"
                type="button"
                onClick={() => {
                  if (removed.kind === "objective" && objective) {
                    setObjective({
                      ...objective,
                      fields: insertAt(objective.fields, removed.index, removed.item),
                    });
                  } else if (removed.kind === "lab") {
                    setLabs((current) => insertAt(current, removed.index, removed.item));
                  }
                  setRemoved(null);
                }}
              >
                {t("desfazerRemocao")}
              </button>
            </div>
          ) : null}

          <form onSubmit={ready ? handleConfirm : handleMetadataSave}>
            <h2>{t("dadosExtraidos")}</h2>
            {ready ? <p>{t("dadosDescricao")}</p> : null}
            {ready && objective ? (
              <p className="muted">
                {t("resumoConferencia", {
                  campos: objective.fields.length,
                  resultados: labs.length,
                })}
              </p>
            ) : null}
            <div className="form-grid">
              <div className="field field-wide">
                <label htmlFor="title">{t("nome")}</label>
                <input
                  id="title"
                  required
                  maxLength={200}
                  value={title}
                  onChange={(event) => setTitle(event.target.value)}
                />
              </div>
              <div className="field">
                <label htmlFor="category">{t("categoria")}</label>
                <select
                  id="category"
                  value={category}
                  onChange={(event) => setCategory(event.target.value as DocumentCategory | "")}
                >
                  <option value="">{t("categoria")}</option>
                  {Object.entries(CATEGORY_LABELS).map(([value, label]) => (
                    <option key={value} value={value}>
                      {label}
                    </option>
                  ))}
                </select>
              </div>
              <div className="field">
                <label htmlFor="documentDate">{t("data")}</label>
                <input
                  id="documentDate"
                  type="date"
                  max={today}
                  value={documentDate}
                  onChange={(event) => setDocumentDate(event.target.value)}
                />
              </div>
            </div>

            {ready && objective ? (
              <>
                <div className="form-grid">
                  <div className="field">
                    <label htmlFor="examName">{t("exame")}</label>
                    <input
                      id="examName"
                      value={objective.examName}
                      onChange={(event) =>
                        setObjective({ ...objective, examName: event.target.value })
                      }
                    />
                  </div>
                  <div className="field">
                    <label htmlFor="facilityName">{t("local")}</label>
                    <input
                      id="facilityName"
                      value={objective.facilityName}
                      onChange={(event) =>
                        setObjective({ ...objective, facilityName: event.target.value })
                      }
                    />
                  </div>
                  <div className="field">
                    <label htmlFor="collectionDate">{t("dataColeta")}</label>
                    <input
                      id="collectionDate"
                      type="date"
                      max={today}
                      value={objective.collectionDate}
                      onChange={(event) =>
                        setObjective({ ...objective, collectionDate: event.target.value })
                      }
                    />
                  </div>
                </div>

                {objective.fields.length > 0 ? (
                  <fieldset>
                    <legend>{t("dadosExtraidos")}</legend>
                    {objective.fields.map((field, index) => (
                      <div className="editable-row" key={`${index}-${field.name}`}>
                        <div className="field">
                          <label htmlFor={`objective-name-${index}`}>{t("campoNome")}</label>
                          <input
                            id={`objective-name-${index}`}
                            value={field.name}
                            onChange={(event) =>
                              updateObjectiveField(index, "name", event.target.value)
                            }
                          />
                        </div>
                        <div className="field">
                          <label htmlFor={`objective-value-${index}`}>{t("campoValor")}</label>
                          <input
                            id={`objective-value-${index}`}
                            value={field.value}
                            onChange={(event) =>
                              updateObjectiveField(index, "value", event.target.value)
                            }
                          />
                        </div>
                        <button
                          className="button button-ghost"
                          type="button"
                          onClick={() => {
                            setRemoved({ kind: "objective", index, item: field });
                            setObjective({
                              ...objective,
                              fields: objective.fields.filter((_, i) => i !== index),
                            });
                          }}
                        >
                          {t("remover")}
                        </button>
                      </div>
                    ))}
                  </fieldset>
                ) : null}
                <button
                  className="button"
                  type="button"
                  onClick={() =>
                    setObjective({
                      ...objective,
                      fields: [...objective.fields, { name: "", value: "" }],
                    })
                  }
                >
                  {t("adicionarCampoObjetivo")}
                </button>

                <h3>{t("resultadosLaboratoriais")}</h3>
                {labs.length === 0 ? <p className="muted">{t("semDados")}</p> : null}
                {labs.map((lab, index) => (
                  <fieldset className="lab-row" key={lab.id}>
                    <legend>{lab.parameterName || t("parametro")}</legend>
                    <div className="form-grid">
                      <div className="field">
                        <label htmlFor={`lab-name-${index}`}>{t("parametro")}</label>
                        <input
                          id={`lab-name-${index}`}
                          required
                          value={lab.parameterName}
                          onChange={(event) => updateLab(index, "parameterName", event.target.value)}
                        />
                      </div>
                      <div className="field">
                        <label htmlFor={`lab-value-${index}`}>{t("valor")}</label>
                        <input
                          id={`lab-value-${index}`}
                          value={lab.value}
                          onChange={(event) => updateLab(index, "value", event.target.value)}
                        />
                      </div>
                      <div className="field">
                        <label htmlFor={`lab-unit-${index}`}>{t("unidade")}</label>
                        <input
                          id={`lab-unit-${index}`}
                          value={lab.unit}
                          onChange={(event) => updateLab(index, "unit", event.target.value)}
                        />
                      </div>
                      <div className="field">
                        <label htmlFor={`lab-value-text-${index}`}>{t("valorTexto")}</label>
                        <input
                          id={`lab-value-text-${index}`}
                          value={lab.valueText}
                          onChange={(event) => updateLab(index, "valueText", event.target.value)}
                        />
                      </div>
                      <details className="field field-wide">
                        <summary>{t("referenciaOpcional")}</summary>
                        <div className="form-grid">
                      <div className="field">
                        <label htmlFor={`lab-reference-low-${index}`}>
                          {t("referenciaMinima")}
                        </label>
                        <input
                          id={`lab-reference-low-${index}`}
                          value={lab.referenceLow}
                          onChange={(event) => updateLab(index, "referenceLow", event.target.value)}
                        />
                      </div>
                      <div className="field">
                        <label htmlFor={`lab-reference-high-${index}`}>
                          {t("referenciaMaxima")}
                        </label>
                        <input
                          id={`lab-reference-high-${index}`}
                          value={lab.referenceHigh}
                          onChange={(event) => updateLab(index, "referenceHigh", event.target.value)}
                        />
                      </div>
                      <div className="field field-wide">
                        <label htmlFor={`lab-reference-text-${index}`}>
                          {t("referenciaTexto")}
                        </label>
                        <input
                          id={`lab-reference-text-${index}`}
                          value={lab.referenceText}
                          onChange={(event) => updateLab(index, "referenceText", event.target.value)}
                        />
                      </div>
                        </div>
                      </details>
                    </div>
                    <button
                      className="button button-ghost"
                      type="button"
                      onClick={() => {
                        setRemoved({ kind: "lab", index, item: lab });
                        setLabs(labs.filter((_, i) => i !== index));
                      }}
                    >
                      {t("remover")}
                    </button>
                  </fieldset>
                ))}
                <button
                  className="button"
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
                  {t("adicionarResultado")}
                </button>
              </>
            ) : null}

            <div className="actions form-actions">
              <button className="button button-primary" type="submit" disabled={saving}>
                {saving
                  ? t("confirmando")
                  : ready
                    ? document.status === "confirmed"
                      ? t("salvarCorrecoes")
                      : t("confirmar")
                    : tCommon("salvar")}
              </button>
            </div>
          </form>
        </section>
      ) : null}
    </ProtectedPatient>
  );
}
