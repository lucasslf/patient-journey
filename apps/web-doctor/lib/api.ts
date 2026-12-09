// Typed client for the doctor web app.
//
// Session storage: the short access token lives only in memory. The
// rotating refresh token lives only in an HttpOnly, SameSite=Strict cookie
// scoped to /api/auth (role-scoped, so patient and doctor sessions can
// coexist on the shared origin); JavaScript cannot read it. Nothing
// token-like is persisted or logged. The legacy sessionStorage entry from
// the pre-cookie design is purged on startup.

export type UserRole = "medico" | "paciente";
export type Sex = "feminino" | "masculino" | "outro" | "prefiro_nao_informar";
export type InviteStatus = "pendente" | "aceito" | "revogado" | "expirado";
export type DocumentCategory =
  | "laboratory"
  | "imaging"
  | "pathology"
  | "immunohistochemistry"
  | "molecular_test";
export type DocumentStatus =
  | "pending_upload"
  | "received"
  | "queued"
  | "processing"
  | "extracted"
  | "confirmed"
  | "failed"
  | "upload_expired";
export type ManualEventType =
  | "medical_consultation"
  | "lab_exam"
  | "imaging_exam"
  | "biopsy"
  | "surgery"
  | "chemotherapy"
  | "radiotherapy"
  | "immunotherapy"
  | "targeted_therapy"
  | "hormone_therapy"
  | "bone_marrow_transplant"
  | "hospitalization"
  | "hospital_discharge"
  | "transfusion"
  | "procedure";
export type JourneyPhase =
  | "investigation"
  | "diagnosis"
  | "staging"
  | "local_treatment"
  | "systemic_treatment"
  | "follow_up";

export interface SessionUser {
  id: string;
  papel: UserRole;
  nome: string;
  patientId?: string | null;
  mustChangePassword?: boolean;
}

export interface TokenResponse {
  accessToken: string;
  tokenType: string;
  expiraEm: string;
  usuario: SessionUser;
}

export interface DoctorProfile {
  id: string;
  papel: "medico";
  nome: string;
  crm: string;
  crmUf: string;
  email: string;
}

export interface Invite {
  id: string;
  status: InviteStatus;
  pacienteNome: string | null;
  expiraEm: string;
  revogadoEm: string | null;
  usadoEm: string | null;
  criadoEm: string;
}

export interface CreatedInvite extends Invite {
  link: string;
}

export interface SlotUsage {
  limit: number;
  linkedPatients: number;
  pendingInvites: number;
  occupied: number;
  available: number;
}

export type PatientAccessStatus =
  | "active"
  | "discharged"
  | "consent_revoked"
  | "deletion_requested";

export interface PatientSummary {
  id: string;
  name: string;
  accessStatus: PatientAccessStatus;
  ageYears: number | null;
  sex: Sex | null;
  city: string | null;
  informedDiagnosis: string | null;
  validatedDiagnosis: string | null;
  currentTreatment: string | null;
  documentCount: number;
  eventCount: number;
  awaitingOptionalCheckCount: number;
  eventsWithoutComplementCount: number;
  activeAlertCount: number;
  lastDocumentAt: string | null;
  lastActivityAt: string | null;
  createdAt: string;
  dischargedAt: string | null;
}

export interface PatientList {
  patients: PatientSummary[];
  total: number;
  page: number;
  size: number;
  slots: SlotUsage;
}

export interface ClinicalProfile {
  id: string;
  name: string;
  accessStatus: PatientAccessStatus;
  dateOfBirth: string;
  ageYears: number;
  sex: Sex;
  phone: string;
  email: string | null;
  city: string;
  informedDiagnosis: string | null;
  validatedDiagnosis: string | null;
  currentTreatment: string | null;
  attendingDoctor: string | null;
  referenceService: string | null;
  documentCount: number;
  eventCount: number;
  awaitingOptionalCheckCount: number;
  eventsWithoutComplementCount: number;
  activeAlertCount: number;
  relevantDocumentCount: number;
  reportDocumentCount: number;
  lastDocumentAt: string | null;
  lastActivityAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface DoctorDocumentSummary {
  id: string;
  patientId: string;
  patientName: string;
  title: string;
  category: DocumentCategory | null;
  documentDate: string | null;
  status: DocumentStatus;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  patientConfirmedAt: string | null;
  doctorValidatedAt: string | null;
  relevant: boolean;
  includeInReport: boolean;
  activeAlertCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface DoctorDocumentList {
  documents: DoctorDocumentSummary[];
  total: number;
  page: number;
  size: number;
}

export type LabAlertStatus = "active" | "acknowledged" | "resolved";
export type LabAlertSourceState =
  | "extracted"
  | "patient_confirmed"
  | "doctor_validated";
export type LabAlertResolutionReason =
  | "corrected_value"
  | "result_removed"
  | "extraction_failed"
  | "doctor_resolved";

export interface LabAlert {
  id: string;
  patientId: string;
  patientName: string;
  documentId: string;
  documentTitle: string;
  documentDate: string | null;
  labResultId: string | null;
  ruleCode: string;
  parameterCode: string;
  parameterName: string;
  valueNumeric: number;
  comparator: string;
  unit: string;
  thresholdNumeric: number;
  status: LabAlertStatus;
  sourceState: LabAlertSourceState;
  needsDoctorReview: boolean;
  reviewReason: string | null;
  extractionLegibility: string | null;
  originalUnit: string | null;
  resultDate: string | null;
  createdAt: string;
  updatedAt: string;
  acknowledgedAt: string | null;
  acknowledgedBy: string | null;
  resolvedAt: string | null;
  resolvedBy: string | null;
  resolutionReason: LabAlertResolutionReason | null;
}

export interface LabAlertList {
  alerts: LabAlert[];
  activeCount: number;
}

export interface LabResult {
  id: string;
  parameterCode: string;
  parameterName: string;
  valueNumeric: number | null;
  valueText: string | null;
  comparator: string;
  unit: string | null;
  originalValue: string | null;
  originalUnit: string | null;
  referenceLow: number | null;
  referenceHigh: number | null;
  referenceText: string | null;
  resultDate: string | null;
}

export interface DoctorDocument extends DoctorDocumentSummary {
  objectiveData: Record<string, unknown>;
  doctorOnlyData: Record<string, unknown>;
  labResults: LabResult[];
  extractionError: string | null;
  uploadedAt: string | null;
  queuedAt: string | null;
  extractedAt: string | null;
  doctorValidatedBy: string | null;
  alerts: LabAlert[];
  extractionLegibility: string | null;
}

export interface LabResultInput {
  parameterCode: string | null;
  parameterName: string;
  value: string | null;
  valueText: string | null;
  unit: string | null;
  referenceLow: string | null;
  referenceHigh: string | null;
  referenceText: string | null;
  resultDate: string | null;
}

export interface DoctorValidationRequest {
  title: string | null;
  category: DocumentCategory | null;
  documentDate: string | null;
  objectiveData: Record<string, unknown> | null;
  doctorOnlyData: Record<string, unknown> | null;
  labResults: LabResultInput[] | null;
  relevant: boolean | null;
  includeInReport: boolean | null;
}

export interface ManualEvent {
  id: string;
  patientId: string;
  eventType: ManualEventType;
  eventDate: string;
  title: string | null;
  doctorComplement: string | null;
  doctorComplementedAt: string | null;
  doctorComplementedBy: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface ManualEventList {
  events: ManualEvent[];
  total: number;
  page: number;
  size: number;
}

export interface TimelineItem {
  id: string;
  origin: "manual" | "upload";
  date: string;
  type: string;
  title: string | null;
  detail: string | null;
  documentId: string | null;
  documentCategory: DocumentCategory | null;
  documentStatus: DocumentStatus | null;
  journeyPhase: JourneyPhase | null;
  createdAt: string;
}

export interface TimelineList {
  items: TimelineItem[];
  total: number;
  page: number;
  size: number;
}

export interface SearchEventItem {
  id: string;
  patientId: string;
  patientName: string;
  eventType: ManualEventType;
  eventDate: string;
  title: string | null;
  doctorComplement: string | null;
  doctorComplementedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface DoctorSearchResult {
  documents: DoctorDocumentList;
  events: {
    events: SearchEventItem[];
    total: number;
    page: number;
    size: number;
  };
}

export interface DoctorSearchParams {
  patientId?: string;
  query?: string;
  category?: DocumentCategory | "";
  status?: DocumentStatus | "";
  eventType?: ManualEventType | "";
  fromDate?: string;
  toDate?: string;
  page?: number;
  size?: number;
}

export interface TimelineReportSummary {
  id: string;
  patientId: string;
  patientName: string;
  title: string;
  periodStart: string | null;
  periodEnd: string | null;
  edited: boolean;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface TimelineReport extends TimelineReportSummary {
  generatedContent: string;
  editedContent: string;
  documentCount: number;
  eventCount: number;
  includedDocumentCount: number;
  relevantDocumentCount: number;
}

export interface TimelineReportList {
  reports: TimelineReportSummary[];
  total: number;
}

export interface ApiErrorDetail {
  campo: string;
  mensagem: string;
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly details: ApiErrorDetail[];

  constructor(status: number, code: string, message: string, details: ApiErrorDetail[] = []) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.details = details;
  }
}

export interface SessionStorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

export interface DoctorApiClientOptions {
  baseUrl?: string;
  fetchFn?: typeof fetch;
  storage?: SessionStorageLike | null;
  now?: () => number;
}

const LEGACY_SESSION_KEY = "oncotimeline.doctor.session.v1";
const REFRESH_SKEW_MS = 30_000;

function browserSessionStorage(): SessionStorageLike | null {
  try {
    return typeof window === "undefined" ? null : window.sessionStorage;
  } catch {
    return null;
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

export function parseApiError(status: number, body: unknown): ApiError {
  if (isRecord(body) && isRecord(body.erro)) {
    const code = typeof body.erro.codigo === "string" ? body.erro.codigo : "api_error";
    const message =
      typeof body.erro.mensagem === "string"
        ? body.erro.mensagem
        : "Não foi possível concluir a solicitação.";
    const details = Array.isArray(body.erro.detalhes)
      ? body.erro.detalhes.flatMap((detail) =>
          isRecord(detail) &&
          typeof detail.campo === "string" &&
          typeof detail.mensagem === "string"
            ? [{ campo: detail.campo, mensagem: detail.mensagem }]
            : [],
        )
      : [];
    return new ApiError(status, code, message, details);
  }
  return new ApiError(
    status,
    "api_error",
    status >= 500
      ? "O serviço está indisponível no momento. Tente novamente."
      : "Não foi possível concluir a solicitação.",
  );
}

export function buildDoctorSearchQuery(params: DoctorSearchParams): string {
  const search = new URLSearchParams();
  if (params.patientId) search.set("patientId", params.patientId);
  if (params.query?.trim()) search.set("query", params.query.trim());
  if (params.category) search.set("category", params.category);
  if (params.status) search.set("status", params.status);
  if (params.eventType) search.set("eventType", params.eventType);
  if (params.fromDate) search.set("fromDate", params.fromDate);
  if (params.toDate) search.set("toDate", params.toDate);
  search.set("page", String(params.page ?? 0));
  search.set("size", String(params.size ?? 50));
  return search.toString();
}

export function buildTimelineQuery(params: {
  type?: string;
  fromDate?: string;
  toDate?: string;
  page?: number;
  size?: number;
}): string {
  const search = new URLSearchParams();
  if (params.type) search.set("type", params.type);
  if (params.fromDate) search.set("fromDate", params.fromDate);
  if (params.toDate) search.set("toDate", params.toDate);
  search.set("page", String(params.page ?? 0));
  search.set("size", String(params.size ?? 50));
  return search.toString();
}

export class DoctorApiClient {
  private readonly baseUrl: string;
  private readonly fetchFn: typeof fetch;
  private readonly storage: SessionStorageLike | null;
  private readonly now: () => number;
  private accessToken: string | null = null;
  private accessExpiresAt = 0;
  private user: SessionUser | null = null;
  private refreshPromise: Promise<SessionUser> | null = null;

  constructor(options: DoctorApiClientOptions = {}) {
    this.baseUrl = (options.baseUrl ?? "/api").replace(/\/$/, "");
    this.fetchFn = options.fetchFn ?? ((input, init) => fetch(input, init));
    this.storage = options.storage === undefined ? browserSessionStorage() : options.storage;
    this.now = options.now ?? Date.now;
    this.purgeLegacySession();
  }

  get currentUser(): SessionUser | null {
    return this.user;
  }

  private purgeLegacySession(): void {
    // Pre-cookie builds kept the refresh token in sessionStorage. Remove it
    // so an upgraded browser does not retain a readable copy; the cookie
    // session (or a fresh login) is the only path now.
    try {
      this.storage?.removeItem(LEGACY_SESSION_KEY);
    } catch {
      // Storage may be unavailable (private mode); nothing to purge.
    }
  }

  clearSession(): void {
    this.accessToken = null;
    this.accessExpiresAt = 0;
    this.user = null;
    this.purgeLegacySession();
  }

  private setSession(tokens: TokenResponse): SessionUser {
    if (tokens.usuario.papel !== "medico") {
      throw new ApiError(
        403,
        "patient_account",
        "Esta é a área do médico. Use o app do paciente para entrar com esta conta.",
      );
    }
    this.accessToken = tokens.accessToken;
    this.accessExpiresAt = Date.parse(tokens.expiraEm) || this.now() + 15 * 60_000;
    this.user = tokens.usuario;
    return tokens.usuario;
  }

  async login(email: string, senha: string): Promise<SessionUser> {
    const tokens = await this.request<TokenResponse>(
      "/auth/login",
      { method: "POST", body: JSON.stringify({ email, senha }) },
      false,
    );
    if (tokens.usuario.papel !== "medico") {
      await this.revokeSession(tokens.usuario.papel, tokens.accessToken).catch(
        () => undefined,
      );
      this.clearSession();
      throw new ApiError(
        403,
        "patient_account",
        "Esta é a área do médico. Use o app do paciente para entrar com esta conta.",
      );
    }
    return this.setSession(tokens);
  }

  async refreshSession(): Promise<SessionUser> {
    if (this.refreshPromise) return this.refreshPromise;
    this.refreshPromise = (async () => {
      try {
        // Serialize across tabs: the cookie rotates on every refresh, so
        // two tabs refreshing at once would otherwise present the same
        // cookie and one would fail as reuse. Web Locks are best-effort.
        return await this.withRefreshLock(async () => {
          const tokens = await this.request<TokenResponse>(
            "/auth/refresh",
            { method: "POST", headers: { "X-Session-App": "medico" } },
            false,
          );
          return this.setSession(tokens);
        });
      } catch (error) {
        this.clearSession();
        throw error;
      } finally {
        this.refreshPromise = null;
      }
    })();
    return this.refreshPromise;
  }

  private async withRefreshLock<T>(operation: () => Promise<T>): Promise<T> {
    const locks =
      typeof navigator === "undefined"
        ? undefined
        : (navigator as { locks?: { request: <R>(name: string, cb: () => Promise<R>) => Promise<R> } }).locks;
    if (!locks?.request) return operation();
    return locks.request("oncotimeline-refresh-medico", operation);
  }

  async changePassword(
    senhaAtual: string,
    novaSenha: string,
    confirmacaoNovaSenha: string,
  ): Promise<SessionUser> {
    const tokens = await this.request<TokenResponse>("/auth/password", {
      method: "POST",
      body: JSON.stringify({ senhaAtual, novaSenha, confirmacaoNovaSenha }),
    });
    return this.setSession(tokens);
  }

  async ensureSession(): Promise<SessionUser> {
    if (this.user && this.accessToken && this.accessExpiresAt > this.now() + REFRESH_SKEW_MS) {
      return this.user;
    }
    return this.refreshSession();
  }

  private async revokeSession(role: UserRole, accessToken: string | null): Promise<void> {
    await this.rawRequest(
      "/auth/logout",
      { method: "POST", headers: { "X-Session-App": role } },
      accessToken,
    );
  }

  async logout(): Promise<void> {
    try {
      // The server revokes the cookie session and clears the cookie; no
      // refresh-first dance is needed even if the access token expired.
      await this.revokeSession("medico", this.accessToken);
    } finally {
      this.clearSession();
    }
  }

  me(): Promise<DoctorProfile> {
    return this.request<DoctorProfile>("/me", { method: "GET" });
  }

  listPatients(params: { query?: string; page?: number; size?: number } = {}): Promise<PatientList> {
    const search = new URLSearchParams();
    if (params.query?.trim()) search.set("query", params.query.trim());
    search.set("page", String(params.page ?? 0));
    search.set("size", String(params.size ?? 50));
    return this.request<PatientList>(`/doctor/patients?${search.toString()}`, {
      method: "GET",
    });
  }

  dischargePatient(patientId: string): Promise<PatientSummary> {
    return this.request<PatientSummary>(
      `/doctor/patients/${encodeURIComponent(patientId)}/discharge`,
      { method: "POST", body: JSON.stringify({ confirm: true }) },
    );
  }

  relinkPatient(patientId: string): Promise<PatientSummary> {
    return this.request<PatientSummary>(
      `/doctor/patients/${encodeURIComponent(patientId)}/relink`,
      { method: "POST", body: JSON.stringify({ confirm: true }) },
    );
  }

  clinicalProfile(patientId: string): Promise<ClinicalProfile> {
    return this.request<ClinicalProfile>(
      `/doctor/patients/${encodeURIComponent(patientId)}`,
      { method: "GET" },
    );
  }

  listPatientAlerts(
    patientId: string,
    status?: LabAlertStatus,
  ): Promise<LabAlertList> {
    const search = new URLSearchParams();
    if (status) search.set("status", status);
    const suffix = search.toString() ? `?${search.toString()}` : "";
    return this.request<LabAlertList>(
      `/doctor/patients/${encodeURIComponent(patientId)}/alerts${suffix}`,
      { method: "GET" },
    );
  }

  acknowledgeAlert(alertId: string): Promise<LabAlert> {
    return this.request<LabAlert>(
      `/doctor/alerts/${encodeURIComponent(alertId)}/acknowledge`,
      { method: "POST" },
    );
  }

  resolveAlert(alertId: string): Promise<LabAlert> {
    return this.request<LabAlert>(
      `/doctor/alerts/${encodeURIComponent(alertId)}/resolve`,
      { method: "POST" },
    );
  }

  updateClinicalProfile(
    patientId: string,
    body: { validatedDiagnosis: string | null; currentTreatment: string | null },
  ): Promise<ClinicalProfile> {
    return this.request<ClinicalProfile>(
      `/doctor/patients/${encodeURIComponent(patientId)}/clinical-profile`,
      { method: "PATCH", body: JSON.stringify(body) },
    );
  }

  listInvites(status?: InviteStatus): Promise<Invite[]> {
    const search = new URLSearchParams();
    if (status) search.set("status", status);
    const suffix = search.toString() ? `?${search.toString()}` : "";
    return this.request<Invite[]>(`/invites${suffix}`, { method: "GET" });
  }

  createInvite(): Promise<CreatedInvite> {
    return this.request<CreatedInvite>("/invites", { method: "POST" });
  }

  revokeInvite(inviteId: string): Promise<Invite> {
    return this.request<Invite>(`/invites/${encodeURIComponent(inviteId)}/revogar`, {
      method: "POST",
    });
  }

  reissueInvite(inviteId: string): Promise<CreatedInvite> {
    return this.request<CreatedInvite>(`/invites/${encodeURIComponent(inviteId)}/reemitir`, {
      method: "POST",
    });
  }

  listPatientDocuments(
    patientId: string,
    params: {
      query?: string;
      category?: DocumentCategory | "";
      status?: DocumentStatus | "";
      fromDate?: string;
      toDate?: string;
      page?: number;
      size?: number;
    } = {},
  ): Promise<DoctorDocumentList> {
    const search = new URLSearchParams();
    if (params.query?.trim()) search.set("query", params.query.trim());
    if (params.category) search.set("category", params.category);
    if (params.status) search.set("status", params.status);
    if (params.fromDate) search.set("fromDate", params.fromDate);
    if (params.toDate) search.set("toDate", params.toDate);
    search.set("page", String(params.page ?? 0));
    search.set("size", String(params.size ?? 50));
    return this.request<DoctorDocumentList>(
      `/doctor/patients/${encodeURIComponent(patientId)}/documents?${search.toString()}`,
      { method: "GET" },
    );
  }

  getDocument(documentId: string): Promise<DoctorDocument> {
    return this.request<DoctorDocument>(
      `/doctor/documents/${encodeURIComponent(documentId)}`,
      { method: "GET" },
    );
  }

  downloadUrl(documentId: string): Promise<{ url: string; expiresAt: string }> {
    return this.request<{ url: string; expiresAt: string }>(
      `/doctor/documents/${encodeURIComponent(documentId)}/download-url`,
      { method: "POST" },
    );
  }

  validateDocument(
    documentId: string,
    body: DoctorValidationRequest,
  ): Promise<DoctorDocument> {
    return this.request<DoctorDocument>(
      `/doctor/documents/${encodeURIComponent(documentId)}/validate`,
      { method: "POST", body: JSON.stringify(body) },
    );
  }

  updateReviewFlags(
    documentId: string,
    body: { relevant: boolean; includeInReport: boolean },
  ): Promise<DoctorDocument> {
    return this.request<DoctorDocument>(
      `/doctor/documents/${encodeURIComponent(documentId)}/review-flags`,
      { method: "PATCH", body: JSON.stringify(body) },
    );
  }

  listPatientEvents(
    patientId: string,
    params: { page?: number; size?: number } = {},
  ): Promise<ManualEventList> {
    const search = new URLSearchParams();
    search.set("page", String(params.page ?? 0));
    search.set("size", String(params.size ?? 50));
    return this.request<ManualEventList>(
      `/doctor/patients/${encodeURIComponent(patientId)}/events?${search.toString()}`,
      { method: "GET" },
    );
  }

  patientTimeline(
    patientId: string,
    params: {
      type?: string;
      fromDate?: string;
      toDate?: string;
      page?: number;
      size?: number;
    } = {},
  ): Promise<TimelineList> {
    return this.request<TimelineList>(
      `/doctor/patients/${encodeURIComponent(patientId)}/timeline?${buildTimelineQuery(params)}`,
      { method: "GET" },
    );
  }

  complementEvent(eventId: string, detail: string | null): Promise<ManualEvent> {
    return this.request<ManualEvent>(
      `/doctor/events/${encodeURIComponent(eventId)}/complement`,
      { method: "PATCH", body: JSON.stringify({ detail }) },
    );
  }

  search(params: DoctorSearchParams = {}): Promise<DoctorSearchResult> {
    return this.request<DoctorSearchResult>(
      `/doctor/search?${buildDoctorSearchQuery(params)}`,
      { method: "GET" },
    );
  }

  createReport(
    patientId: string,
    body: { periodStart: string | null; periodEnd: string | null },
  ): Promise<TimelineReport> {
    return this.request<TimelineReport>(
      `/doctor/patients/${encodeURIComponent(patientId)}/reports`,
      { method: "POST", body: JSON.stringify(body) },
    );
  }

  listPatientReports(patientId: string): Promise<TimelineReportList> {
    return this.request<TimelineReportList>(
      `/doctor/patients/${encodeURIComponent(patientId)}/reports`,
      { method: "GET" },
    );
  }

  listRecentReports(): Promise<TimelineReportList> {
    return this.request<TimelineReportList>("/doctor/reports", { method: "GET" });
  }

  getReport(reportId: string): Promise<TimelineReport> {
    return this.request<TimelineReport>(
      `/doctor/reports/${encodeURIComponent(reportId)}`,
      { method: "GET" },
    );
  }

  updateReport(
    reportId: string,
    body: { editedContent: string; version: number },
  ): Promise<TimelineReport> {
    return this.request<TimelineReport>(
      `/doctor/reports/${encodeURIComponent(reportId)}`,
      { method: "PATCH", body: JSON.stringify(body) },
    );
  }

  regenerateReport(reportId: string): Promise<TimelineReport> {
    return this.request<TimelineReport>(
      `/doctor/reports/${encodeURIComponent(reportId)}/regenerate`,
      { method: "POST" },
    );
  }

  exportReportPdf(reportId: string): Promise<Blob> {
    return this.requestBlob(
      `/doctor/reports/${encodeURIComponent(reportId)}/export.pdf`,
      "application/pdf",
    );
  }

  exportReportPng(reportId: string): Promise<Blob> {
    return this.requestBlob(
      `/doctor/reports/${encodeURIComponent(reportId)}/timeline.png`,
      "image/png",
    );
  }

  private async requestBlob(path: string, accept: string, retryAfterRefresh = true): Promise<Blob> {
    await this.ensureSession();
    let response: Response;
    try {
      response = await this.fetchFn(`${this.baseUrl}${path}`, {
        method: "GET",
        headers: {
          Accept: accept,
          ...(this.accessToken ? { Authorization: `Bearer ${this.accessToken}` } : {}),
        },
        credentials: "same-origin",
        cache: "no-store",
      });
    } catch {
      throw new ApiError(0, "network_error", "Não foi possível conectar. Verifique sua internet e tente novamente.");
    }
    if (response.status === 401 && retryAfterRefresh) {
      this.accessToken = null;
      this.accessExpiresAt = 0;
      await this.refreshSession();
      return this.requestBlob(path, accept, false);
    }
    if (!response.ok) {
      const text = await response.text();
      let body: unknown = null;
      try { body = text ? JSON.parse(text) as unknown : null; } catch { body = null; }
      throw parseApiError(response.status, body);
    }
    return response.blob();
  }

  private async request<T>(
    path: string,
    init: RequestInit,
    authenticated = true,
    retryAfterRefresh = true,
  ): Promise<T> {
    let accessToken: string | null = null;
    if (authenticated) {
      await this.ensureSession();
      accessToken = this.accessToken;
    }
    try {
      return await this.rawRequest<T>(path, init, accessToken);
    } catch (error) {
      if (
        authenticated &&
        retryAfterRefresh &&
        error instanceof ApiError &&
        error.status === 401
      ) {
        this.accessToken = null;
        this.accessExpiresAt = 0;
        await this.refreshSession();
        return this.request<T>(path, init, authenticated, false);
      }
      throw error;
    }
  }

  private async rawRequest<T>(
    path: string,
    init: RequestInit,
    accessToken: string | null,
  ): Promise<T> {
    const headers = new Headers(init.headers);
    headers.set("Accept", "application/json");
    if (init.body) headers.set("Content-Type", "application/json");
    if (accessToken) headers.set("Authorization", `Bearer ${accessToken}`);

    let response: Response;
    try {
      response = await this.fetchFn(`${this.baseUrl}${path}`, {
        ...init,
        headers,
        credentials: "same-origin",
        cache: "no-store",
      });
    } catch {
      throw new ApiError(
        0,
        "network_error",
        "Não foi possível conectar. Verifique sua internet e tente novamente.",
      );
    }

    const text = await response.text();
    let body: unknown = null;
    if (text) {
      try {
        body = JSON.parse(text) as unknown;
      } catch {
        body = null;
      }
    }
    if (!response.ok) throw parseApiError(response.status, body);
    return body as T;
  }
}

let sharedClient: DoctorApiClient | null = null;

export function doctorApi(): DoctorApiClient {
  sharedClient ??= new DoctorApiClient();
  return sharedClient;
}
