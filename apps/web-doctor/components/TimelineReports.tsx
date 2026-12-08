"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import {
  doctorApi,
  type TimelineReport,
  type TimelineReportSummary,
} from "../lib/api";
import { formatDate, formatDateTime } from "../lib/clinical";
import { ErrorNotice, LoadingNotice } from "./AppShell";

export function reportPeriodLabel(report: TimelineReportSummary): string {
  if (!report.periodStart && !report.periodEnd) return "Todo o período registrado";
  if (report.periodStart && report.periodEnd) {
    return `${formatDate(report.periodStart)} a ${formatDate(report.periodEnd)}`;
  }
  return report.periodStart
    ? `A partir de ${formatDate(report.periodStart)}`
    : `Até ${formatDate(report.periodEnd)}`;
}

function downloadBlob(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement("a");
  anchor.href = url;
  anchor.download = filename;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function TimelineReports({ patientId }: { patientId: string }) {
  const [reports, setReports] = useState<TimelineReportSummary[]>([]);
  const [total, setTotal] = useState(0);
  const [selected, setSelected] = useState<TimelineReport | null>(null);
  const [draft, setDraft] = useState("");
  const [periodStart, setPeriodStart] = useState("");
  const [periodEnd, setPeriodEnd] = useState("");
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const loadList = useCallback(async () => {
    const result = await doctorApi().listPatientReports(patientId);
    setReports(result.reports);
    setTotal(result.total);
    return result;
  }, [patientId]);

  useEffect(() => {
    let cancelled = false;
    queueMicrotask(async () => {
      setLoading(true);
      try {
        await loadList();
      } catch (caught) {
        if (!cancelled) setError(caught);
      } finally {
        if (!cancelled) setLoading(false);
      }
    });
    return () => {
      cancelled = true;
    };
  }, [loadList]);

  const dirty = Boolean(selected && draft !== selected.editedContent);

  function showReport(report: TimelineReport) {
    setSelected(report);
    setDraft(report.editedContent);
  }

  async function handleCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (dirty && !window.confirm("Há alterações não salvas. Gerar outro rascunho mesmo assim?")) {
      return;
    }
    setBusy("create");
    setError(null);
    setNotice(null);
    try {
      const report = await doctorApi().createReport(patientId, {
        periodStart: periodStart || null,
        periodEnd: periodEnd || null,
      });
      showReport(report);
      await loadList();
      setNotice("Rascunho gerado a partir dos registros. Confira e edite antes de exportar.");
    } catch (caught) {
      setError(caught);
    } finally {
      setBusy(null);
    }
  }

  async function handleOpen(reportId: string) {
    if (dirty && !window.confirm("Há alterações não salvas. Abrir outro rascunho mesmo assim?")) {
      return;
    }
    setBusy(`open-${reportId}`);
    setError(null);
    setNotice(null);
    try {
      showReport(await doctorApi().getReport(reportId));
    } catch (caught) {
      setError(caught);
    } finally {
      setBusy(null);
    }
  }

  async function handleSave() {
    if (!selected) return;
    setBusy("save");
    setError(null);
    setNotice(null);
    try {
      const saved = await doctorApi().updateReport(selected.id, {
        editedContent: draft,
        version: selected.version,
      });
      showReport(saved);
      await loadList();
      setNotice("Rascunho salvo.");
    } catch (caught) {
      setError(caught);
    } finally {
      setBusy(null);
    }
  }

  async function handleRegenerate() {
    if (!selected) return;
    const message = dirty || selected.edited
      ? "Regenerar cria um novo rascunho e não sobrescreve suas edições. Continuar?"
      : "Regenerar cria um novo rascunho com os registros atuais. Continuar?";
    if (!window.confirm(message)) return;
    setBusy("regenerate");
    setError(null);
    setNotice(null);
    try {
      const regenerated = await doctorApi().regenerateReport(selected.id);
      showReport(regenerated);
      await loadList();
      setNotice("Novo rascunho gerado. O rascunho anterior foi preservado.");
    } catch (caught) {
      setError(caught);
    } finally {
      setBusy(null);
    }
  }

  async function handleExport(kind: "pdf" | "png") {
    if (!selected) return;
    if (dirty) {
      setError(new Error("Salve o rascunho antes de exportar para incluir suas alterações."));
      return;
    }
    setBusy(kind);
    setError(null);
    setNotice(null);
    try {
      const blob = kind === "pdf"
        ? await doctorApi().exportReportPdf(selected.id)
        : await doctorApi().exportReportPng(selected.id);
      downloadBlob(blob, kind === "pdf" ? "relatorio-linha-do-tempo.pdf" : "linha-do-tempo.png");
      setNotice(kind === "pdf" ? "PDF exportado com anexo visual." : "Imagem da linha do tempo exportada.");
    } catch (caught) {
      setError(caught);
    } finally {
      setBusy(null);
    }
  }

  return (
    <section className="card" aria-labelledby="timeline-report-title">
      <h2 id="timeline-report-title">Relatório da linha do tempo</h2>
      <p className="muted">
        Somente para você; o paciente não vê relatório, interpretação ou conclusão.
        O rascunho é montado só com registros existentes, sem interpretação clínica
        automática. Todos os documentos datados do período entram em “Documentos
        analisados”; exames de imagem/laboratório detalhados são os marcados como
        relevantes ou para o relatório. Documentos sem data ficam fora até a data
        ser informada.
      </p>
      <ErrorNotice error={error} />
      {notice ? <p className="notice notice-success" role="status">{notice}</p> : null}

      <form onSubmit={handleCreate}>
        <div className="filter-grid two">
          <div className="field">
            <label htmlFor="report-period-start">Período — de (opcional)</label>
            <input id="report-period-start" type="date" value={periodStart}
              onChange={(event) => setPeriodStart(event.target.value)} />
          </div>
          <div className="field">
            <label htmlFor="report-period-end">Período — até (opcional)</label>
            <input id="report-period-end" type="date" value={periodEnd}
              onChange={(event) => setPeriodEnd(event.target.value)} />
          </div>
        </div>
        <button className="button button-primary" type="submit" disabled={busy !== null}>
          {busy === "create" ? "Gerando…" : "Gerar rascunho"}
        </button>
      </form>

      <h3>Relatórios gerados ({total})</h3>
      {loading ? (
        <LoadingNotice label="Carregando relatórios…" />
      ) : reports.length === 0 ? (
        <p className="muted">Nenhum relatório gerado para este paciente.</p>
      ) : (
        <ul className="result-list">
          {reports.map((report) => (
            <li key={report.id}>
              <div>
                <strong>{report.title}</strong>
                <div className="muted small">
                  {reportPeriodLabel(report)} · atualizado {formatDateTime(report.updatedAt)}
                  {report.edited ? " · editado" : ""}
                </div>
              </div>
              <button className="button button-secondary button-small" type="button"
                disabled={busy !== null} onClick={() => void handleOpen(report.id)}>
                {busy === `open-${report.id}` ? "Abrindo…" : "Abrir"}
              </button>
            </li>
          ))}
        </ul>
      )}

      {reports.length < total ? (
        <p className="muted small">Mostrando os {reports.length} relatórios mais recentes.</p>
      ) : null}

      {selected ? (
        <div className="report-editor">
          <h3>{selected.title}</h3>
          <p className="muted small">
            {reportPeriodLabel(selected)} · {selected.documentCount} documento(s) ·{" "}
            {selected.eventCount} evento(s) · {selected.includedDocumentCount} para
            relatório · {selected.relevantDocumentCount} relevante(s)
            {dirty ? " · alterações não salvas" : " · salvo"}
          </p>
          <div className="field">
            <label htmlFor="report-edited-content">Texto editável do relatório</label>
            <textarea id="report-edited-content" rows={28} maxLength={200000}
              value={draft} onChange={(event) => setDraft(event.target.value)} />
          </div>
          <div className="inline-actions">
            <button className="button button-primary" type="button"
              disabled={busy !== null || !dirty || !draft.trim()}
              onClick={() => void handleSave()}>
              {busy === "save" ? "Salvando…" : "Salvar rascunho"}
            </button>
            <button className="button button-secondary" type="button"
              disabled={busy !== null} onClick={() => void handleRegenerate()}>
              {busy === "regenerate" ? "Regenerando…" : "Regenerar como novo rascunho"}
            </button>
            <button className="button button-secondary" type="button"
              disabled={busy !== null} onClick={() => void handleExport("pdf")}>
              {busy === "pdf" ? "Exportando…" : "Exportar PDF"}
            </button>
            <button className="button button-secondary" type="button"
              disabled={busy !== null} onClick={() => void handleExport("png")}>
              {busy === "png" ? "Exportando…" : "Baixar imagem da timeline"}
            </button>
          </div>
          <p className="muted small">
            O PDF inclui o anexo visual gerado dos registros usados na geração.
            Regenerar nunca sobrescreve edições: cria outro rascunho.
          </p>
        </div>
      ) : null}
    </section>
  );
}
