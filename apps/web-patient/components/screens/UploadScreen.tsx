"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";
import { useTranslations } from "next-intl";
import { ErrorNotice, ProtectedPatient } from "../AppShell";
import {
  ApiError,
  patientApi,
  uploadToPresignedUrl,
  type DocumentCategory,
  type DocumentSummary,
} from "../../lib/api";
import {
  CATEGORY_LABELS,
  validateUploadFile,
  type UploadFileInfo,
} from "../../lib/documents";
import { patientRoutes } from "../../lib/routes";

type Stage = "idle" | "preparing" | "uploading" | "completing" | "done";

interface PendingUpload extends UploadFileInfo {
  documentId: string;
}

export function UploadScreen() {
  const t = useTranslations("documentoNovo");
  const tCommon = useTranslations("comum");
  const fileRef = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [title, setTitle] = useState("");
  const [category, setCategory] = useState<DocumentCategory | "">("");
  const [documentDate, setDocumentDate] = useState("");
  const [stage, setStage] = useState<Stage>("idle");
  const [progress, setProgress] = useState(0);
  const [error, setError] = useState<unknown>(null);
  const [pending, setPending] = useState<PendingUpload | null>(null);
  const [completed, setCompleted] = useState<DocumentSummary | null>(null);
  const [needsCompleteRetry, setNeedsCompleteRetry] = useState(false);
  const [expired, setExpired] = useState(false);

  useEffect(() => {
    const documentId = new URLSearchParams(window.location.search).get("documentId");
    if (!documentId) return;
    let cancelled = false;
    patientApi()
      .getDocument(documentId)
      .then((document) => {
        if (cancelled) return;
        if (document.status === "upload_expired") {
          setExpired(true);
          return;
        }
        if (document.status !== "pending_upload") {
          setCompleted(document);
          setStage("done");
          return;
        }
        setPending({
          documentId: document.id,
          filename: document.originalFilename,
          contentType: document.contentType,
          sizeBytes: document.sizeBytes,
        });
        setTitle(document.title);
        setCategory(document.category ?? "");
        setDocumentDate(document.documentDate ?? "");
      })
      .catch((caught: unknown) => {
        if (!cancelled) setError(caught);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setError(null);
    setCompleted(null);
    setExpired(false);

    if (needsCompleteRetry && pending) {
      setStage("completing");
      try {
        const summary = await patientApi().completeUpload(pending.documentId);
        setCompleted(summary);
        setStage("done");
        setNeedsCompleteRetry(false);
      } catch (caught) {
        if (caught instanceof ApiError && caught.code === "upload_expired") {
          setPending(null);
          setNeedsCompleteRetry(false);
          setExpired(true);
        } else {
          setError(caught);
        }
        setStage("idle");
      }
      return;
    }

    if (!file) {
      setError(new Error(t("arquivoAjuda")));
      fileRef.current?.focus();
      return;
    }
    const validation = validateUploadFile(file);
    if (!validation.ok) {
      setError(new Error(validation.message));
      return;
    }
    if (
      pending &&
      (pending.filename !== validation.info.filename ||
        pending.contentType !== validation.info.contentType ||
        pending.sizeBytes !== validation.info.sizeBytes)
    ) {
      setError(
        new Error(
          `Selecione o mesmo arquivo para continuar este envio: ${pending.filename}.`,
        ),
      );
      return;
    }

    try {
      setStage("preparing");
      setProgress(0);
      let documentId: string;
      let uploadUrl: string;
      let requiredHeaders: Record<string, string>;
      if (pending) {
        const refreshed = await patientApi().refreshUploadUrl(pending.documentId);
        documentId = refreshed.documentId;
        uploadUrl = refreshed.uploadUrl;
        requiredHeaders = refreshed.requiredHeaders;
      } else {
        const created = await patientApi().createUpload({
          ...validation.info,
          title: title.trim() || null,
          category: category || null,
          documentDate: documentDate || null,
        });
        documentId = created.document.id;
        uploadUrl = created.uploadUrl;
        requiredHeaders = created.requiredHeaders;
        setPending({ documentId, ...validation.info });
      }

      setStage("uploading");
      await uploadToPresignedUrl(uploadUrl, file, requiredHeaders, setProgress);

      setStage("completing");
      try {
        const summary = await patientApi().completeUpload(documentId);
        setCompleted(summary);
        setStage("done");
        setNeedsCompleteRetry(false);
      } catch (caught) {
        setNeedsCompleteRetry(true);
        throw caught;
      }
    } catch (caught) {
      if (caught instanceof ApiError && caught.code === "upload_expired") {
        setPending(null);
        setNeedsCompleteRetry(false);
        setExpired(true);
      } else {
        setError(caught);
      }
      setStage("idle");
    }
  }

  const busy = stage === "preparing" || stage === "uploading" || stage === "completing";
  const today = new Date().toLocaleDateString("en-CA");

  return (
    <ProtectedPatient>
      <section className="card">
        <h1>{t("titulo")}</h1>
        <p>{t("descricao")}</p>
        <p className="notice" role="note">
          {tCommon("avisoNaoMonitorado")}
        </p>
        {pending && stage !== "done" ? (
          <p className="notice" role="status">
            {t("continuar")}: {pending.filename}
          </p>
        ) : null}
        {expired ? (
          <p className="notice notice-error" role="alert">
            {t("expirado")}
          </p>
        ) : null}
        <ErrorNotice error={error} />
        {stage === "done" && completed ? (
          <div className="notice notice-success" role="status">
            <p>{t("sucesso")}</p>
            <p>{tCommon("avisoNaoMonitorado")}</p>
            <p>
              <a className="button button-primary" href={patientRoutes.documentDetail(completed.id)}>
                {t("verDocumento")}
              </a>
            </p>
          </div>
        ) : (
          <form onSubmit={handleSubmit}>
            <div className="field">
              <label htmlFor="file">{t("arquivo")}</label>
              <input
                ref={fileRef}
                id="file"
                type="file"
                accept=".pdf,.jpg,.jpeg,.png,.webp,application/pdf,image/jpeg,image/png,image/webp"
                required={!needsCompleteRetry}
                disabled={busy}
                onChange={(event) => setFile(event.target.files?.[0] ?? null)}
                aria-describedby="file-help"
              />
              <small id="file-help">{t("arquivoAjuda")}</small>
            </div>
            <div className="field">
              <label htmlFor="title">
                {t("nome")} <span className="muted">({tCommon("opcional")})</span>
              </label>
              <input
                id="title"
                maxLength={200}
                disabled={busy || Boolean(pending)}
                value={title}
                onChange={(event) => setTitle(event.target.value)}
                aria-describedby="title-help"
              />
              <small id="title-help">{t("nomeAjuda")}</small>
            </div>
            <div className="form-grid">
              <div className="field">
                <label htmlFor="category">{t("categoria")}</label>
                <select
                  id="category"
                  disabled={busy || Boolean(pending)}
                  value={category}
                  onChange={(event) => setCategory(event.target.value as DocumentCategory | "")}
                  aria-describedby="category-help"
                >
                  <option value="">{t("semCategoria")}</option>
                  {Object.entries(CATEGORY_LABELS).map(([value, label]) => (
                    <option key={value} value={value}>
                      {label}
                    </option>
                  ))}
                </select>
                <small id="category-help">{t("categoriaAjuda")}</small>
              </div>
              <div className="field">
                <label htmlFor="documentDate">
                  {t("data")} <span className="muted">({tCommon("opcional")})</span>
                </label>
                <input
                  id="documentDate"
                  type="date"
                  max={today}
                  disabled={busy || Boolean(pending)}
                  value={documentDate}
                  onChange={(event) => setDocumentDate(event.target.value)}
                />
              </div>
            </div>
            {stage === "uploading" ? (
              <div className="field">
                <label htmlFor="upload-progress">{t("enviando", { percent: progress })}</label>
                <progress id="upload-progress" max={100} value={progress}>
                  {progress}%
                </progress>
              </div>
            ) : null}
            {stage === "preparing" ? <p role="status">{t("preparando")}</p> : null}
            {stage === "completing" ? <p role="status">{t("concluindo")}</p> : null}
            <button className="button button-primary" type="submit" disabled={busy}>
              {pending || needsCompleteRetry ? t("tentarNovamente") : t("botao")}
            </button>
          </form>
        )}
      </section>
    </ProtectedPatient>
  );
}
