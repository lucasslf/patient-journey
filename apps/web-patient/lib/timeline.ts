import type {
  DocumentCategory,
  ManualEventType,
  TimelineItem,
} from "./api.ts";
import { CATEGORY_LABELS, formatDate } from "./documents.ts";

export { buildTimelineQuery } from "./api.ts";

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

export function timelineItemTypeLabel(item: TimelineItem): string {
  if (item.origin === "manual") {
    return EVENT_TYPE_LABELS[item.type as ManualEventType] ?? "Evento";
  }
  if (item.documentCategory) {
    return CATEGORY_LABELS[item.documentCategory as DocumentCategory];
  }
  return "Documento";
}

export function timelineItemTitle(item: TimelineItem): string {
  return item.title?.trim() || timelineItemTypeLabel(item);
}

export function timelineItemDateLabel(item: TimelineItem): string {
  return formatDate(item.date);
}

export function todayInputValue(now = new Date()): string {
  const year = now.getFullYear();
  const month = String(now.getMonth() + 1).padStart(2, "0");
  const day = String(now.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

export function validateEventDraft(draft: {
  eventType: string;
  eventDate: string;
  title: string;
}): string | null {
  if (!(draft.eventType in EVENT_TYPE_LABELS)) return "Escolha o tipo do evento.";
  if (!/^\d{4}-\d{2}-\d{2}$/.test(draft.eventDate)) return "Informe a data do evento.";
  const [year, month, day] = draft.eventDate.split("-").map(Number);
  const date = new Date(Date.UTC(year, month - 1, day));
  if (
    date.getUTCFullYear() !== year ||
    date.getUTCMonth() !== month - 1 ||
    date.getUTCDate() !== day ||
    year < 1900 ||
    year > 2100
  ) {
    return "Informe uma data válida para o evento.";
  }
  if (draft.title.trim().length > 120) {
    return "O título deve ter no máximo 120 caracteres.";
  }
  return null;
}
