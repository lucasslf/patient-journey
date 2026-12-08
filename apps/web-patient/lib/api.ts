// Typed client for the patient PWA.
//
// Token-storage tradeoff: this is a static PWA and the existing API uses
// bearer tokens, so there is no server side that could hold an HttpOnly
// cookie session without an auth redesign. To minimize exposure, the short
// access token lives only in memory and only the rotating refresh token plus
// a minimal user summary are kept in sessionStorage (tab/PWA-session scoped,
// cleared on logout or refresh failure). Nothing token-like is logged.

export type UserRole = "medico" | "paciente";
export type Sex = "feminino" | "masculino" | "outro" | "prefiro_nao_informar";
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
}

export interface TokenResponse {
  accessToken: string;
  refreshToken: string;
  tokenType: string;
  expiraEm: string;
  usuario: SessionUser;
}

export interface InviteValidation {
  valido: boolean;
  medicoNome: string;
  expiraEm: string;
}

export interface ConsentTerm {
  versao: string;
  texto: string;
  hash: string;
}

export interface RegistrationRequest {
  nome: string;
  dataNascimento: string;
  sexo: Sex;
  telefone: string;
  email: string;
  cidade: string;
  diagnosticoInformado: string | null;
  medicoAssistente: string | null;
  servicoReferencia: string | null;
  senha: string;
  consentimento: {
    versaoTermo: string;
    textoHash: string;
    aceito: boolean;
  };
}

export interface RegistrationResponse {
  id: string;
  nome: string;
  medico: { id: string; nome: string };
  consentimento: { versaoTermo: string; concedidoEm: string };
}

export interface PatientProfile {
  id: string;
  papel: "paciente";
  nome: string;
  dataNascimento: string;
  sexo: Sex;
  telefone: string;
  email: string;
  cidade: string;
  diagnosticoInformado: string | null;
  medicoAssistente: string | null;
  servicoReferencia: string | null;
  medico: { id: string; nome: string };
}

export interface DocumentSummary {
  id: string;
  patientId: string;
  title: string;
  category: DocumentCategory | null;
  documentDate: string | null;
  status: DocumentStatus;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  patientConfirmedAt: string | null;
  createdAt: string;
  updatedAt: string;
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

export interface PatientDocument extends DocumentSummary {
  objectiveData: Record<string, unknown>;
  labResults: LabResult[];
}

export interface DocumentList {
  documents: DocumentSummary[];
  total: number;
  page: number;
  size: number;
}

export interface ManualEventRequest {
  eventType: ManualEventType;
  eventDate: string;
  title: string | null;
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

export interface CreateUploadRequest {
  filename: string;
  contentType: string;
  sizeBytes: number;
  title: string | null;
  category: DocumentCategory | null;
  documentDate: string | null;
}

export interface UploadCreated {
  document: DocumentSummary;
  uploadUrl: string;
  uploadExpiresAt: string;
  requiredHeaders: Record<string, string>;
}

export interface UploadUrl {
  documentId: string;
  uploadUrl: string;
  uploadExpiresAt: string;
  requiredHeaders: Record<string, string>;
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

export interface ConfirmExtractionRequest {
  title: string | null;
  category: DocumentCategory | null;
  documentDate: string | null;
  objectiveData: Record<string, unknown> | null;
  labResults: LabResultInput[] | null;
}

export interface PrivacyStatus {
  consentActive: boolean;
  consentTermVersion: string | null;
  consentGrantedAt: string | null;
  consentRevokedAt: string | null;
  deletionRequestedAt: string | null;
  purgeAfter: string | null;
  privacyContactEmail: string | null;
  privacyContactConfigured: boolean;
}

export interface DeletionRequested {
  deletionRequestedAt: string;
  purgeAfter: string;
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

interface StoredSession {
  refreshToken: string;
  user: SessionUser;
}

export interface PatientApiClientOptions {
  baseUrl?: string;
  fetchFn?: typeof fetch;
  storage?: SessionStorageLike | null;
  now?: () => number;
}

const SESSION_KEY = "oncotimeline.patient.session.v1";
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

function parseStoredSession(raw: string | null): StoredSession | null {
  if (!raw) return null;
  try {
    const value: unknown = JSON.parse(raw);
    if (!isRecord(value) || typeof value.refreshToken !== "string" || !value.refreshToken) {
      return null;
    }
    const user = value.user;
    if (
      !isRecord(user) ||
      typeof user.id !== "string" ||
      user.papel !== "paciente" ||
      typeof user.nome !== "string"
    ) {
      return null;
    }
    return {
      refreshToken: value.refreshToken,
      user: {
        id: user.id,
        papel: "paciente",
        nome: user.nome,
        patientId: typeof user.patientId === "string" ? user.patientId : null,
      },
    };
  } catch {
    return null;
  }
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

export class PatientApiClient {
  private readonly baseUrl: string;
  private readonly fetchFn: typeof fetch;
  private readonly storage: SessionStorageLike | null;
  private readonly now: () => number;
  private accessToken: string | null = null;
  private accessExpiresAt = 0;
  private refreshToken: string | null = null;
  private user: SessionUser | null = null;
  private refreshPromise: Promise<SessionUser> | null = null;

  constructor(options: PatientApiClientOptions = {}) {
    this.baseUrl = (options.baseUrl ?? "/api").replace(/\/$/, "");
    this.fetchFn = options.fetchFn ?? ((input, init) => fetch(input, init));
    this.storage = options.storage === undefined ? browserSessionStorage() : options.storage;
    this.now = options.now ?? Date.now;
    this.restore();
  }

  get currentUser(): SessionUser | null {
    return this.user;
  }

  get hasStoredSession(): boolean {
    return Boolean(this.refreshToken && this.user);
  }

  private restore(): void {
    const stored = parseStoredSession(this.storage?.getItem(SESSION_KEY) ?? null);
    if (!stored) {
      this.storage?.removeItem(SESSION_KEY);
      return;
    }
    this.refreshToken = stored.refreshToken;
    this.user = stored.user;
  }

  clearSession(): void {
    this.accessToken = null;
    this.accessExpiresAt = 0;
    this.refreshToken = null;
    this.user = null;
    this.storage?.removeItem(SESSION_KEY);
  }

  private setSession(tokens: TokenResponse): SessionUser {
    if (tokens.usuario.papel !== "paciente") {
      throw new ApiError(
        403,
        "doctor_account",
        "Esta é a área do paciente. Use a área do médico para entrar com esta conta.",
      );
    }
    this.accessToken = tokens.accessToken;
    this.refreshToken = tokens.refreshToken;
    this.accessExpiresAt = Date.parse(tokens.expiraEm) || this.now() + 15 * 60_000;
    this.user = tokens.usuario;
    this.storage?.setItem(
      SESSION_KEY,
      JSON.stringify({ refreshToken: tokens.refreshToken, user: tokens.usuario }),
    );
    return tokens.usuario;
  }

  async login(email: string, senha: string): Promise<SessionUser> {
    const tokens = await this.request<TokenResponse>(
      "/auth/login",
      { method: "POST", body: JSON.stringify({ email, senha }) },
      false,
    );
    if (tokens.usuario.papel !== "paciente") {
      // Do not keep a doctor session in the patient app. Best-effort revoke
      // the just-issued refresh token, then surface a clear role message.
      await this.revokeTokens(tokens).catch(() => undefined);
      this.clearSession();
      throw new ApiError(
        403,
        "doctor_account",
        "Esta é a área do paciente. Use a área do médico para entrar com esta conta.",
      );
    }
    return this.setSession(tokens);
  }

  async refreshSession(): Promise<SessionUser> {
    if (this.refreshPromise) return this.refreshPromise;
    const refreshToken = this.refreshToken;
    if (!refreshToken) {
      this.clearSession();
      throw new ApiError(401, "sessao_invalida", "Sua sessão expirou. Faça login novamente.");
    }
    this.refreshPromise = (async () => {
      try {
        const tokens = await this.request<TokenResponse>(
          "/auth/refresh",
          { method: "POST", body: JSON.stringify({ refreshToken }) },
          false,
        );
        return this.setSession(tokens);
      } catch (error) {
        this.clearSession();
        throw error;
      } finally {
        this.refreshPromise = null;
      }
    })();
    return this.refreshPromise;
  }

  async ensureSession(): Promise<SessionUser> {
    if (this.user && this.accessToken && this.accessExpiresAt > this.now() + REFRESH_SKEW_MS) {
      return this.user;
    }
    return this.refreshSession();
  }

  private async revokeTokens(tokens: TokenResponse): Promise<void> {
    await this.rawRequest(
      "/auth/logout",
      {
        method: "POST",
        body: JSON.stringify({ refreshToken: tokens.refreshToken }),
      },
      tokens.accessToken,
    );
  }

  async logout(): Promise<void> {
    const refreshToken = this.refreshToken;
    if (!refreshToken) {
      this.clearSession();
      return;
    }
    try {
      if (!this.accessToken || this.accessExpiresAt <= this.now() + REFRESH_SKEW_MS) {
        await this.refreshSession();
      }
      await this.rawRequest(
        "/auth/logout",
        {
          method: "POST",
          body: JSON.stringify({ refreshToken: this.refreshToken }),
        },
        this.accessToken,
      );
    } finally {
      this.clearSession();
    }
  }

  validateInvite(token: string): Promise<InviteValidation> {
    return this.request<InviteValidation>(
      `/convites/${encodeURIComponent(token)}/validar`,
      { method: "GET" },
      false,
    );
  }

  consentTerm(): Promise<ConsentTerm> {
    return this.request<ConsentTerm>("/termos/consentimento/atual", { method: "GET" }, false);
  }

  register(token: string, body: RegistrationRequest): Promise<RegistrationResponse> {
    return this.request<RegistrationResponse>(
      `/cadastro?token=${encodeURIComponent(token)}`,
      { method: "POST", body: JSON.stringify(body) },
      false,
    );
  }

  me(): Promise<PatientProfile> {
    return this.request<PatientProfile>("/me", { method: "GET" });
  }

  createUpload(body: CreateUploadRequest): Promise<UploadCreated> {
    return this.request<UploadCreated>("/documents/uploads", {
      method: "POST",
      body: JSON.stringify(body),
    });
  }

  refreshUploadUrl(documentId: string): Promise<UploadUrl> {
    return this.request<UploadUrl>(
      `/documents/${encodeURIComponent(documentId)}/upload-url`,
      { method: "POST" },
    );
  }

  completeUpload(documentId: string): Promise<DocumentSummary> {
    return this.request<DocumentSummary>(
      `/documents/${encodeURIComponent(documentId)}/complete-upload`,
      { method: "POST" },
    );
  }

  listDocuments(params: {
    query?: string;
    category?: DocumentCategory | "";
    status?: DocumentStatus | "";
    page?: number;
    size?: number;
  } = {}): Promise<DocumentList> {
    const search = new URLSearchParams();
    if (params.query?.trim()) search.set("query", params.query.trim());
    if (params.category) search.set("category", params.category);
    if (params.status) search.set("status", params.status);
    search.set("page", String(params.page ?? 0));
    search.set("size", String(params.size ?? 20));
    return this.request<DocumentList>(`/documents?${search.toString()}`, { method: "GET" });
  }

  getDocument(documentId: string): Promise<PatientDocument> {
    return this.request<PatientDocument>(
      `/documents/${encodeURIComponent(documentId)}`,
      { method: "GET" },
    );
  }

  updateDocument(
    documentId: string,
    body: { title: string | null; category: DocumentCategory | null; documentDate: string | null },
  ): Promise<PatientDocument> {
    return this.request<PatientDocument>(`/documents/${encodeURIComponent(documentId)}`, {
      method: "PATCH",
      body: JSON.stringify(body),
    });
  }

  downloadUrl(documentId: string): Promise<{ url: string; expiresAt: string }> {
    return this.request<{ url: string; expiresAt: string }>(
      `/documents/${encodeURIComponent(documentId)}/download-url`,
      { method: "POST" },
    );
  }

  confirmExtraction(
    documentId: string,
    body: ConfirmExtractionRequest,
  ): Promise<PatientDocument> {
    return this.request<PatientDocument>(
      `/documents/${encodeURIComponent(documentId)}/confirm-extraction`,
      { method: "POST", body: JSON.stringify(body) },
    );
  }

  createEvent(body: ManualEventRequest): Promise<ManualEvent> {
    return this.request<ManualEvent>("/events", {
      method: "POST",
      body: JSON.stringify(body),
    });
  }

  listEvents(params: { page?: number; size?: number } = {}): Promise<ManualEventList> {
    const search = new URLSearchParams();
    search.set("page", String(params.page ?? 0));
    search.set("size", String(params.size ?? 50));
    return this.request<ManualEventList>(`/events?${search.toString()}`, { method: "GET" });
  }

  updateEvent(eventId: string, body: ManualEventRequest): Promise<ManualEvent> {
    return this.request<ManualEvent>(`/events/${encodeURIComponent(eventId)}`, {
      method: "PATCH",
      body: JSON.stringify(body),
    });
  }

  async deleteEvent(eventId: string): Promise<void> {
    await this.request<null>(`/events/${encodeURIComponent(eventId)}`, {
      method: "DELETE",
    });
  }

  listTimeline(params: {
    type?: string;
    fromDate?: string;
    toDate?: string;
    page?: number;
    size?: number;
  } = {}): Promise<TimelineList> {
    return this.request<TimelineList>(`/timeline?${buildTimelineQuery(params)}`, {
      method: "GET",
    });
  }

  privacyStatus(): Promise<PrivacyStatus> {
    return this.request<PrivacyStatus>("/me/privacy", { method: "GET" });
  }

  exportData(): Promise<Blob> {
    return this.requestBlob("/me/dados");
  }

  revokeConsent(): Promise<PrivacyStatus> {
    return this.request<PrivacyStatus>("/me/revogar-consentimento", {
      method: "POST",
    });
  }

  reconsent(term: ConsentTerm): Promise<PrivacyStatus> {
    return this.request<PrivacyStatus>("/me/consentimento", {
      method: "POST",
      body: JSON.stringify({
        versaoTermo: term.versao,
        textoHash: term.hash,
        aceito: true,
      }),
    });
  }

  async deleteAccount(senha: string, confirmacao: string): Promise<DeletionRequested> {
    const result = await this.request<DeletionRequested>("/me/conta", {
      method: "DELETE",
      body: JSON.stringify({ senha, confirmacao }),
    });
    this.clearSession();
    return result;
  }

  private async requestBlob(path: string, retryAfterRefresh = true): Promise<Blob> {
    await this.ensureSession();
    let response: Response;
    try {
      response = await this.fetchFn(`${this.baseUrl}${path}`, {
        method: "GET",
        headers: {
          Accept: "application/json",
          Authorization: `Bearer ${this.accessToken}`,
        },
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
    if (!response.ok) {
      const text = await response.text();
      let body: unknown = null;
      try {
        body = text ? (JSON.parse(text) as unknown) : null;
      } catch {
        body = null;
      }
      const error = parseApiError(response.status, body);
      if (retryAfterRefresh && error.status === 401) {
        this.accessToken = null;
        this.accessExpiresAt = 0;
        await this.refreshSession();
        return this.requestBlob(path, false);
      }
      throw error;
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
        // Access token may have been revoked/expired server-side before its
        // local expiry. Rotate once; refreshSession itself never retries.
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

let sharedClient: PatientApiClient | null = null;

export function patientApi(): PatientApiClient {
  sharedClient ??= new PatientApiClient();
  return sharedClient;
}

const FORBIDDEN_UPLOAD_HEADERS = new Set([
  "authorization",
  "cookie",
  "host",
  "content-length",
]);

export function safePresignedHeaders(
  requiredHeaders: Record<string, string>,
): Record<string, string> {
  return Object.fromEntries(
    Object.entries(requiredHeaders).filter(
      ([name]) => !FORBIDDEN_UPLOAD_HEADERS.has(name.toLowerCase()),
    ),
  );
}

export function uploadToPresignedUrl(
  url: string,
  file: File,
  requiredHeaders: Record<string, string>,
  onProgress: (percent: number) => void,
): Promise<void> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open("PUT", url);
    // Only the headers S3 signed. In particular, never send Authorization.
    // Content-Length is set by the browser from the File body.
    for (const [name, value] of Object.entries(safePresignedHeaders(requiredHeaders))) {
      xhr.setRequestHeader(name, value);
    }
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && event.total > 0) {
        onProgress(Math.min(100, Math.round((event.loaded / event.total) * 100)));
      }
    };
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) {
        onProgress(100);
        resolve();
      } else {
        reject(
          new ApiError(
            xhr.status,
            "upload_failed",
            "Não foi possível enviar o arquivo. Tente novamente.",
          ),
        );
      }
    };
    xhr.onerror = () =>
      reject(
        new ApiError(
          0,
          "upload_network_error",
          "A conexão falhou durante o envio. Tente novamente.",
        ),
      );
    xhr.onabort = () =>
      reject(new ApiError(0, "upload_aborted", "O envio foi interrompido. Tente novamente."));
    xhr.send(file);
  });
}
