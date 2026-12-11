import type {
  DoctorDocument,
  DoctorValidationRequest,
  DocumentCategory,
  DocumentStatus,
  Invite,
  InviteStatus,
  JourneyPhase,
  LabAlert,
  LabAlertResolutionReason,
  LabAlertSourceState,
  LabAlertStatus,
  LabResult,
  LabResultInput,
  ManualEventType,
  Sex,
  TimelineItem,
} from "./api.ts";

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
  extracted: "Extraído — conferência opcional",
  confirmed: "Confirmado pelo paciente",
  failed: "Não foi possível ler",
  upload_expired: "Envio expirado",
};

export const EVENT_TYPE_LABELS: Record<ManualEventType, string> = {
  medical_consultation: "Consulta médica",
  lab_exam: "Exame laboratorial",
  imaging_exam: "Exame de imagem",
  biopsy: "Biópsia",
  surgery: "Cirurgia",
  chemotherapy: "Quimioterapia",
  radiotherapy: "Radioterapia",
  immunotherapy: "Imunoterapia",
  targeted_therapy: "Terapia alvo",
  hormone_therapy: "Hormonioterapia",
  bone_marrow_transplant: "Transplante de medula óssea",
  hospitalization: "Internação",
  hospital_discharge: "Alta hospitalar",
  transfusion: "Transfusão",
  procedure: "Procedimento",
};

export const TIMELINE_TYPE_OPTIONS: Array<{ value: string; label: string }> = [
  ...Object.entries(EVENT_TYPE_LABELS).map(([value, label]) => ({ value, label })),
  ...Object.entries(CATEGORY_LABELS).map(([value, label]) => ({
    value,
    label: `Documento: ${label}`,
  })),
  { value: "document", label: "Documento sem categoria" },
];

export const JOURNEY_PHASES: Array<{
  value: JourneyPhase;
  label: string;
  description: string;
}> = [
  {
    value: "investigation",
    label: "Investigação",
    description: "Exames laboratoriais registrados.",
  },
  {
    value: "diagnosis",
    label: "Diagnóstico",
    description: "Biópsias e documentos de anatomopatológico, imuno-histoquímica ou teste molecular.",
  },
  {
    value: "staging",
    label: "Estadiamento",
    description: "Exames e documentos de imagem registrados.",
  },
  {
    value: "local_treatment",
    label: "Tratamento local",
    description: "Cirurgias e radioterapias registradas.",
  },
  {
    value: "systemic_treatment",
    label: "Tratamento sistêmico",
    description: "Quimioterapia, imunoterapia, terapia alvo, hormonioterapia e transplante de medula óssea registrados.",
  },
  {
    value: "follow_up",
    label: "Seguimento",
    description: "Consultas médicas registradas.",
  },
];

export interface JourneyGroup {
  value: JourneyPhase | "ungrouped";
  label: string;
  description: string;
  items: TimelineItem[];
}

/**
 * Groups by the API's explicit type/category mapping. This is an
 * organizational view only; it does not infer a clinical phase or progress.
 */
export function groupJourneyItems(items: TimelineItem[]): JourneyGroup[] {
  const groups: JourneyGroup[] = JOURNEY_PHASES.map((phase) => ({
    ...phase,
    items: items.filter((item) => item.journeyPhase === phase.value),
  }));
  const ungrouped = items.filter((item) => item.journeyPhase === null);
  if (ungrouped.length > 0) {
    groups.push({
      value: "ungrouped",
      label: "Outros registros",
      description: "Internações, altas, transfusões, procedimentos e documentos sem categoria.",
      items: ungrouped,
    });
  }
  return groups;
}

export const SEX_LABELS: Record<Sex, string> = {
  feminino: "Feminino",
  masculino: "Masculino",
  outro: "Outro",
  prefiro_nao_informar: "Prefiro não informar",
};

export const INVITE_STATUS_LABELS: Record<InviteStatus, string> = {
  pendente: "Pendente",
  aceito: "Aceito",
  revogado: "Revogado",
  expirado: "Expirado",
};

export function effectiveInviteStatus(invite: Invite, now = Date.now()): InviteStatus {
  if (invite.status === "pendente" && Date.parse(invite.expiraEm) <= now) {
    return "expirado";
  }
  return invite.status;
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

export function formatDateTime(value: string | null): string {
  if (!value) return "—";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return new Intl.DateTimeFormat("pt-BR", {
    dateStyle: "short",
    timeStyle: "short",
    timeZone: "America/Sao_Paulo",
  }).format(date);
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

export function timelineItemTypeLabel(item: TimelineItem): string {
  if (item.origin === "manual") {
    return EVENT_TYPE_LABELS[item.type as ManualEventType] ?? "Evento";
  }
  if (item.documentCategory) return CATEGORY_LABELS[item.documentCategory];
  return "Documento";
}

export function timelineItemTitle(item: TimelineItem): string {
  return item.title?.trim() || timelineItemTypeLabel(item);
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
        const { name, value, ...fieldPreserved } = record;
        return [{ name: textValue(name), value: textValue(value), preserved: fieldPreserved }];
      })
    : [];
  if (fields !== undefined && !Array.isArray(fields)) preserved.fields = fields;
  return {
    examName: textValue(examName),
    facilityName: textValue(facilityName),
    collectionDate: textValue(collectionDate),
    fields: fieldDrafts,
    preserved,
  };
}

export function objectiveDataFromDraft(draft: ObjectiveDraft): Record<string, unknown> {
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
    .filter((field) => field.name || field.value);
  if (fields.length > 0) data.fields = fields;
  else if (Array.isArray(draft.preserved.fields)) data.fields = draft.preserved.fields;
  else delete data.fields;
  return data;
}

export interface DoctorOnlyDraft {
  interpretation: string;
  conclusion: string;
  preserved: Record<string, unknown>;
}

export function doctorOnlyDraftFromData(
  doctorOnlyData: Record<string, unknown>,
): DoctorOnlyDraft {
  const { interpretation, conclusion, ...preserved } = doctorOnlyData;
  return {
    interpretation: textValue(interpretation),
    conclusion: textValue(conclusion),
    preserved,
  };
}

export function doctorOnlyDataFromDraft(draft: DoctorOnlyDraft): Record<string, unknown> {
  const data: Record<string, unknown> = { ...draft.preserved };
  const putOrRemove = (key: string, value: string) => {
    const trimmed = value.trim();
    if (trimmed) data[key] = trimmed;
    else delete data[key];
  };
  putOrRemove("interpretation", draft.interpretation);
  putOrRemove("conclusion", draft.conclusion);
  return data;
}

export function doctorOnlyDisplayEntries(
  doctorOnlyData: Record<string, unknown>,
): Array<{ label: string; value: string }> {
  const draft = doctorOnlyDraftFromData(doctorOnlyData);
  const entries: Array<{ label: string; value: string }> = [];
  if (draft.interpretation) entries.push({ label: "Interpretação", value: draft.interpretation });
  if (draft.conclusion) entries.push({ label: "Conclusão", value: draft.conclusion });
  for (const [key, value] of Object.entries(draft.preserved)) {
    if (typeof value === "string" || typeof value === "number" || typeof value === "boolean") {
      entries.push({ label: key, value: String(value) });
    }
  }
  return entries;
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

export function buildValidationRequest(
  document: DoctorDocument,
  metadata: {
    title: string;
    category: DocumentCategory | "";
    documentDate: string;
    relevant: boolean;
    includeInReport: boolean;
  },
  objective: ObjectiveDraft,
  doctorOnly: DoctorOnlyDraft,
  labs: LabResultDraft[],
): DoctorValidationRequest {
  return {
    title: metadata.title.trim() || document.title,
    category: metadata.category || document.category,
    documentDate: metadata.documentDate || document.documentDate,
    objectiveData: objectiveDataFromDraft(objective),
    doctorOnlyData: doctorOnlyDataFromDraft(doctorOnly),
    labResults: labs.map(labInputFromDraft),
    relevant: metadata.relevant,
    includeInReport: metadata.includeInReport,
  };
}


export const LAB_ALERT_STATUS_LABELS: Record<LabAlertStatus, string> = {
  active: "Alerta ativo",
  acknowledged: "Alerta reconhecido",
  resolved: "Alerta resolvido",
};

export const LAB_ALERT_SOURCE_LABELS: Record<LabAlertSourceState, string> = {
  extracted: "Extraído por IA — aguardando confirmação do paciente",
  patient_confirmed: "Confirmado pelo paciente",
  doctor_validated: "Validado pelo médico",
};

export const LAB_ALERT_RESOLUTION_LABELS: Record<LabAlertResolutionReason, string> = {
  corrected_value: "Valor corrigido para fora do limiar crítico",
  result_removed: "Resultado removido na correção",
  extraction_failed: "Extração falhou no reprocessamento",
  doctor_resolved: "Resolvido pelo médico",
};

export function labAlertBadgeLabel(activeAlertCount: number): string {
  return activeAlertCount === 1
    ? "1 alerta laboratorial crítico ativo"
    : `${activeAlertCount} alertas laboratoriais críticos ativos`;
}

export function formatLabAlertValue(alert: LabAlert): string {
  const comparator = alert.comparator && alert.comparator !== "=" ? `${alert.comparator} ` : "";
  return `${comparator}${formatBrazilianNumber(alert.valueNumeric)} ${alert.unit}`;
}

export function formatLabAlertThreshold(alert: LabAlert): string {
  return `< ${formatBrazilianNumber(alert.thresholdNumeric)} ${alert.unit}`;
}
