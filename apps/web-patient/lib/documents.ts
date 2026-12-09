import type {
  ConfirmExtractionRequest,
  DocumentCategory,
  DocumentStatus,
  LabResult,
  LabResultInput,
  PatientDocument,
} from "./api";

export const MAX_UPLOAD_BYTES = 26_214_400;

export const CATEGORY_LABELS: Record<DocumentCategory, string> = {
  laboratory: "Laboratório",
  imaging: "Imagem",
  pathology: "Anatomopatológico",
  immunohistochemistry: "Imuno-histoquímica",
  molecular_test: "Teste molecular",
};

export const STATUS_LABELS: Record<DocumentStatus, string> = {
  pending_upload: "Aguardando envio",
  received: "Recebido",
  queued: "Na fila de leitura",
  processing: "Lendo o documento",
  extracted: "Pronto para conferir",
  confirmed: "Confirmado por você",
  failed: "Não foi possível ler",
  upload_expired: "Envio expirado",
};

const CONTENT_TYPE_BY_EXTENSION: Record<string, string> = {
  pdf: "application/pdf",
  jpg: "image/jpeg",
  jpeg: "image/jpeg",
  png: "image/png",
  webp: "image/webp",
};

export interface UploadFileInfo {
  filename: string;
  contentType: string;
  sizeBytes: number;
}

export function validateUploadFile(file: {
  name: string;
  type: string;
  size: number;
}): { ok: true; info: UploadFileInfo } | { ok: false; message: string } {
  if (file.size <= 0) {
    return { ok: false, message: "Escolha um arquivo válido para enviar." };
  }
  if (file.size > MAX_UPLOAD_BYTES) {
    return { ok: false, message: "O arquivo deve ter no máximo 25 MB." };
  }
  const filename = file.name.split(/[\\/]/).pop()?.trim() ?? "";
  const extension = filename.includes(".")
    ? filename.slice(filename.lastIndexOf(".") + 1).toLowerCase()
    : "";
  const expectedType = CONTENT_TYPE_BY_EXTENSION[extension];
  const declaredType = file.type.split(";")[0].trim().toLowerCase();
  if (!filename || !expectedType || (declaredType && declaredType !== expectedType)) {
    return {
      ok: false,
      message: "Envie um arquivo PDF ou uma imagem JPG, PNG ou WebP.",
    };
  }
  return {
    ok: true,
    info: { filename, contentType: expectedType, sizeBytes: file.size },
  };
}

export function isProcessingStatus(status: DocumentStatus): boolean {
  return status === "received" || status === "queued" || status === "processing";
}

export function pollingDelayMs(attempt: number): number {
  return Math.min(15_000, 2_000 * 2 ** Math.max(0, attempt));
}

// Bounded auto-refresh (M23): ~12 minutes at the capped delay, then the UI
// stops promising automatic updates and offers a manual retry instead.
export const MAX_POLL_ATTEMPTS = 48;

export function shouldStopPolling(attempt: number): boolean {
  return attempt >= MAX_POLL_ATTEMPTS;
}

export function formatDate(value: string | null): string {
  if (!value) return "Data não informada";
  const match = /^(\d{4})-(\d{2})-(\d{2})/.exec(value);
  if (!match) return value;
  return `${match[3]}/${match[2]}/${match[1]}`;
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1).replace(".", ",")} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1).replace(".", ",")} MB`;
}

export function formatBrazilianNumber(value: number | null): string {
  if (value === null || !Number.isFinite(value)) return "";
  return new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 10 }).format(value);
}


// Mirror of document-core ObjectiveFieldPolicy: synonym labels such as
// "Impressão diagnóstica" are doctor-only and must never render patient-side.
const DOCTOR_ONLY_TOKENS = new Set([
  "conclusion", "conclusao", "conclusoes", "interpretation", "interpretacao",
  "interpretacoes", "impressao", "impressoes", "diagnostico", "diagnostica",
  "diagnosticos", "diagnosticas", "conduta", "condutas", "parecer",
  "pareceres", "recomendacao", "recomendacoes", "recommendation",
  "recommendations", "insight", "insights", "alert", "alerts", "alerta",
  "alertas", "report", "relatorio", "relatorios", "hipotese", "hipoteses",
]);
const DOCTOR_ONLY_SQUASHED = new Set([
  "doctorcomment", "comentariomedico", "comentariosmedicos", "doctoronly",
  "doctoronlydata", "relevant", "doctorrelevant", "includeinreport",
  "avaliacaomedica", "observacaomedica", "observacoesmedicas",
  "juizoclinico", "analiseclinica", "orientacaomedica", "orientacoesmedicas",
]);

export function isDoctorOnlyObjectiveName(name: string): boolean {
  const normalized = name
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .toLowerCase();
  if (DOCTOR_ONLY_SQUASHED.has(normalized.replace(/[^a-z]/g, ""))) return true;
  return normalized.split(/[^a-z]+/).some((token) => DOCTOR_ONLY_TOKENS.has(token));
}

export interface ObjectiveFieldDraft {
  name: string;
  value: string;
  preserved?: Record<string, unknown>;
}

export interface ObjectiveDraft {
  examName: string;
  facilityName: string;
  collectionDate: string;
  fields: ObjectiveFieldDraft[];
  preserved: Record<string, unknown>;
}

function textValue(value: unknown): string {
  return typeof value === "string" ? value : "";
}

export function objectiveDraftFromData(
  objectiveData: Record<string, unknown>,
): ObjectiveDraft {
  const { examName, facilityName, collectionDate, fields, ...preserved } = objectiveData;
  const fieldDrafts = Array.isArray(fields)
    ? fields.flatMap((field) => {
        if (typeof field !== "object" || field === null || Array.isArray(field)) return [];
        const record = field as Record<string, unknown>;
        const { name, value, ...preserved } = record;
        if (isDoctorOnlyObjectiveName(textValue(name))) return [];
        return [{ name: textValue(name), value: textValue(value), preserved }];
      })
    : [];
  // If fields had an unexpected shape, preserve it rather than dropping data.
  if (fields !== undefined && !Array.isArray(fields)) {
    preserved.fields = fields;
  }
  for (const key of Object.keys(preserved)) {
    if (key !== "fields" && isDoctorOnlyObjectiveName(key)) delete preserved[key];
  }
  return {
    examName: textValue(examName),
    facilityName: textValue(facilityName),
    collectionDate: textValue(collectionDate),
    fields: fieldDrafts,
    preserved,
  };
}

export function objectiveDataFromDraft(
  draft: ObjectiveDraft,
): Record<string, unknown> {
  const data: Record<string, unknown> = { ...draft.preserved };
  const putOrRemove = (key: string, value: string) => {
    const trimmed = value.trim();
    if (trimmed) data[key] = trimmed;
    else delete data[key];
  };
  putOrRemove("examName", draft.examName);
  putOrRemove("facilityName", draft.facilityName);
  putOrRemove("collectionDate", draft.collectionDate);
  const fields = draft.fields
    .map((field) => ({
      ...(field.preserved ?? {}),
      name: field.name.trim(),
      value: field.value.trim(),
    }))
    .filter((field) => (field.name || field.value) && !isDoctorOnlyObjectiveName(field.name));
  if (fields.length > 0) data.fields = fields;
  else if (Array.isArray(draft.preserved.fields)) data.fields = draft.preserved.fields;
  else delete data.fields;
  return data;
}

export interface LabResultDraft extends LabResultInput {
  id: string;
  parameterName: string;
  value: string;
  valueText: string;
  unit: string;
  referenceLow: string;
  referenceHigh: string;
  referenceText: string;
}

export function labDraftFromResult(result: LabResult): LabResultDraft {
  const numeric =
    result.valueNumeric === null
      ? ""
      : `${result.comparator && result.comparator !== "=" ? result.comparator : ""}${formatBrazilianNumber(result.valueNumeric)}`;
  return {
    id: result.id,
    parameterCode: null,
    parameterName: result.parameterName,
    // Original text preserves Brazilian thousands/decimal notation and the
    // comparator exactly as extracted; fall back to normalized numeric.
    value: result.originalValue ?? numeric,
    valueText: result.valueText ?? "",
    unit: result.originalUnit ?? result.unit ?? "",
    referenceLow: formatBrazilianNumber(result.referenceLow),
    referenceHigh: formatBrazilianNumber(result.referenceHigh),
    referenceText: result.referenceText ?? "",
    resultDate: result.resultDate,
  };
}

function nullableTrimmed(value: string): string | null {
  const trimmed = value.trim();
  return trimmed ? trimmed : null;
}

export function labInputFromDraft(draft: LabResultDraft): LabResultInput {
  return {
    parameterCode: null,
    parameterName: draft.parameterName.trim(),
    value: nullableTrimmed(draft.value),
    valueText: nullableTrimmed(draft.valueText),
    unit: nullableTrimmed(draft.unit),
    referenceLow: nullableTrimmed(draft.referenceLow),
    referenceHigh: nullableTrimmed(draft.referenceHigh),
    referenceText: nullableTrimmed(draft.referenceText),
    resultDate: draft.resultDate,
  };
}

export function buildConfirmRequest(
  document: PatientDocument,
  metadata: {
    title: string;
    category: DocumentCategory | "";
    documentDate: string;
  },
  objective: ObjectiveDraft,
  labs: LabResultDraft[],
): ConfirmExtractionRequest {
  return {
    title: metadata.title.trim() || document.title,
    category: metadata.category || document.category,
    documentDate: metadata.documentDate || document.documentDate,
    objectiveData: objectiveDataFromDraft(objective),
    labResults: labs.map(labInputFromDraft),
  };
}

export function objectiveDisplayEntries(
  objectiveData: Record<string, unknown>,
): Array<{ label: string; value: string }> {
  const draft = objectiveDraftFromData(objectiveData);
  const entries: Array<{ label: string; value: string }> = [];
  if (draft.examName) entries.push({ label: "Exame", value: draft.examName });
  if (draft.facilityName) entries.push({ label: "Local", value: draft.facilityName });
  if (draft.collectionDate) {
    entries.push({ label: "Data da coleta", value: formatDate(draft.collectionDate) });
  }
  for (const field of draft.fields) {
    if (field.name || field.value) entries.push({ label: field.name, value: field.value });
  }
  for (const [key, value] of Object.entries(draft.preserved)) {
    if (key === "fields") continue;
    if (typeof value === "string" || typeof value === "number" || typeof value === "boolean") {
      entries.push({ label: key, value: String(value) });
    }
  }
  return entries;
}

/** Reinsert a removed draft row at its original position (undo, M21). */
export function insertAt<T>(items: T[], index: number, item: T): T[] {
  const at = Math.max(0, Math.min(index, items.length));
  return [...items.slice(0, at), item, ...items.slice(at)];
}
