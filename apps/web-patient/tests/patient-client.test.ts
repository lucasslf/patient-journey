import assert from "node:assert/strict";
import test from "node:test";
import {
  ApiError,
  PatientApiClient,
  parseApiError,
  safePresignedHeaders,
  type SessionStorageLike,
  type TokenResponse,
} from "../lib/api.ts";
import {
  buildConfirmRequest,
  labDraftFromResult,
  isDoctorOnlyObjectiveName,
  objectiveDisplayEntries,
  objectiveDraftFromData,
  insertAt,
  MAX_POLL_ATTEMPTS,
  pollingDelayMs,
  shouldStopPolling,
  validateUploadFile,
} from "../lib/documents.ts";

class MemoryStorage implements SessionStorageLike {
  values = new Map<string, string>();
  getItem(key: string) {
    return this.values.get(key) ?? null;
  }
  setItem(key: string, value: string) {
    this.values.set(key, value);
  }
  removeItem(key: string) {
    this.values.delete(key);
  }
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

function tokens(role: "paciente" | "medico" = "paciente", suffix = "1"): TokenResponse {
  return {
    accessToken: `access-${suffix}`,
    tokenType: "Bearer",
    expiraEm: new Date(Date.now() + 15 * 60_000).toISOString(),
    usuario: { id: "user-1", papel: role, nome: "Maria", patientId: "patient-1" },
  };
}

test("parseApiError preserves field details", () => {
  const error = parseApiError(422, {
    erro: {
      codigo: "dados_invalidos",
      mensagem: "Verifique os campos.",
      detalhes: [{ campo: "email", mensagem: "E-mail inválido." }],
    },
  });
  assert.equal(error.code, "dados_invalidos");
  assert.deepEqual(error.details, [{ campo: "email", mensagem: "E-mail inválido." }]);
});

test("login keeps access token in memory and stores nothing", async () => {
  const storage = new MemoryStorage();
  storage.setItem("oncotimeline.patient.session.v1", "legacy-refresh-secret");
  const client = new PatientApiClient({
    storage,
    fetchFn: async () => jsonResponse(tokens()),
  });
  // Legacy sessionStorage entry is purged on startup.
  assert.equal(storage.values.size, 0);
  await client.login("maria@example.com", "secret-password");
  assert.equal(storage.values.size, 0);
  assert.equal(client.currentUser?.papel, "paciente");
});

test("refresh uses cookie endpoint with session-app header and no body", async () => {
  const seen: Array<{ url: string; init?: RequestInit }> = [];
  const client = new PatientApiClient({
    storage: new MemoryStorage(),
    fetchFn: async (input, init) => {
      seen.push({ url: String(input), init });
      return jsonResponse(tokens());
    },
  });
  await client.refreshSession();
  assert.equal(seen[0].url, "/api/auth/refresh");
  assert.equal(seen[0].init?.body, undefined);
  assert.equal(
    new Headers(seen[0].init?.headers).get("X-Session-App"),
    "paciente",
  );
  assert.equal(seen[0].init?.credentials, "same-origin");
});

test("logout posts to cookie endpoint without a token body", async () => {
  const seen: Array<{ url: string; init?: RequestInit }> = [];
  const client = new PatientApiClient({
    storage: new MemoryStorage(),
    fetchFn: async (input, init) => {
      seen.push({ url: String(input), init });
      return String(input).endsWith("/auth/login")
        ? jsonResponse(tokens())
        : new Response(null, { status: 204 });
    },
  });
  await client.login("maria@example.com", "secret-password");
  await client.logout();
  const logout = seen.at(-1);
  assert.equal(logout?.url, "/api/auth/logout");
  assert.equal(logout?.init?.body, undefined);
  assert.equal(new Headers(logout?.init?.headers).get("X-Session-App"), "paciente");
  assert.equal(client.currentUser, null);
});

test("changePassword sends current/new/confirmation and adopts fresh session", async () => {
  const seen: Array<{ url: string; body: string | null }> = [];
  const client = new PatientApiClient({
    storage: new MemoryStorage(),
    fetchFn: async (input, init) => {
      seen.push({
        url: String(input),
        body: typeof init?.body === "string" ? init.body : null,
      });
      return jsonResponse(tokens("paciente", "fresh"));
    },
  });
  await client.login("maria@example.com", "secret-password");
  await client.changePassword("secret-password", "nova-senha-forte-456", "nova-senha-forte-456");
  assert.equal(seen.at(-1)?.url, "/api/auth/password");
  assert.deepEqual(JSON.parse(seen.at(-1)?.body ?? "{}"), {
    senhaAtual: "secret-password",
    novaSenha: "nova-senha-forte-456",
    confirmacaoNovaSenha: "nova-senha-forte-456",
  });
});

test("doctor login is rejected, revoked, and not stored", async () => {
  const storage = new MemoryStorage();
  const calls: string[] = [];
  const client = new PatientApiClient({
    storage,
    fetchFn: async (input) => {
      calls.push(String(input));
      return calls.length === 1 ? jsonResponse(tokens("medico")) : jsonResponse({});
    },
  });
  await assert.rejects(
    () => client.login("doctor@example.com", "secret-password"),
    (error: unknown) => error instanceof ApiError && error.code === "doctor_account",
  );
  assert.deepEqual(calls, ["/api/auth/login", "/api/auth/logout"]);
  assert.equal(storage.values.size, 0);
  assert.equal(client.currentUser, null);
});

test("concurrent refreshes are single-flight", async () => {
  const storage = new MemoryStorage();
  let refreshCalls = 0;
  const client = new PatientApiClient({
    storage,
    fetchFn: async (input) => {
      if (String(input).endsWith("/auth/login")) return jsonResponse(tokens("paciente", "old"));
      refreshCalls += 1;
      await new Promise((resolve) => setTimeout(resolve, 10));
      return jsonResponse(tokens("paciente", "new"));
    },
  });
  await client.login("maria@example.com", "secret-password");
  await Promise.all([client.refreshSession(), client.refreshSession(), client.refreshSession()]);
  assert.equal(refreshCalls, 1);
});

test("authenticated 401 rotates once and retries once", async () => {
  const storage = new MemoryStorage();
  const calls: string[] = [];
  const client = new PatientApiClient({
    storage,
    fetchFn: async (input) => {
      const url = String(input);
      calls.push(url);
      if (url.endsWith("/auth/login")) return jsonResponse(tokens("paciente", "old"));
      if (url.endsWith("/auth/refresh")) return jsonResponse(tokens("paciente", "new"));
      if (calls.filter((call) => call.includes("/documents?")).length === 1) {
        return jsonResponse(
          { erro: { codigo: "nao_autenticado", mensagem: "Sessão expirada." } },
          401,
        );
      }
      return jsonResponse({ documents: [], total: 0, page: 0, size: 20 });
    },
  });
  await client.login("maria@example.com", "secret-password");
  const result = await client.listDocuments();
  assert.equal(result.total, 0);
  assert.equal(calls.filter((call) => call.endsWith("/auth/refresh")).length, 1);
  assert.equal(calls.filter((call) => call.includes("/documents?")).length, 2);
});

test("refresh failure clears in-memory session", async () => {
  const storage = new MemoryStorage();
  const client = new PatientApiClient({
    storage,
    fetchFn: async (input) =>
      String(input).endsWith("/auth/login")
        ? jsonResponse(tokens())
        : jsonResponse({ erro: { codigo: "sessao_invalida", mensagem: "Expirou." } }, 401),
  });
  await client.login("maria@example.com", "secret-password");
  await assert.rejects(() => client.refreshSession());
  assert.equal(storage.values.size, 0);
  assert.equal(client.currentUser, null);
});

test("presigned upload headers never include authorization or cookies", () => {
  assert.deepEqual(
    safePresignedHeaders({
      Authorization: "Bearer secret",
      Cookie: "session=secret",
      Host: "example.com",
      "Content-Length": "123",
      "Content-Type": "application/pdf",
      "x-amz-meta-test": "ok",
    }),
    { "Content-Type": "application/pdf", "x-amz-meta-test": "ok" },
  );
});

test("upload validation enforces type and 25 MiB limit", () => {
  assert.equal(
    validateUploadFile({ name: "exam.pdf", type: "application/pdf", size: 100 }).ok,
    true,
  );
  assert.equal(
    validateUploadFile({ name: "exam.exe", type: "application/octet-stream", size: 100 }).ok,
    false,
  );
  assert.equal(
    validateUploadFile({
      name: "exam.pdf",
      type: "application/pdf",
      size: 26_214_401,
    }).ok,
    false,
  );
});

test("confirm payload preserves unknown objective fields and lab originals", () => {
  const objective = objectiveDraftFromData({
    examName: "Hemograma",
    facilityName: "Laboratório",
    collectionDate: "2026-12-01",
    fields: [{ name: "Material", value: "Sangue", source: "page-1" }],
    futureField: { keep: true },
  });
  const lab = labDraftFromResult({
    id: "lab-1",
    parameterCode: "neutrophils",
    parameterName: "Segmentados",
    valueNumeric: 1000,
    valueText: null,
    comparator: "<",
    unit: "/µL",
    originalValue: "<1.000",
    originalUnit: "/mm3",
    referenceLow: 1500,
    referenceHigh: 7000,
    referenceText: "1.500 a 7.000",
    resultDate: "2026-12-01",
  });
  const request = buildConfirmRequest(
    {
      id: "doc-1",
      patientId: "patient-1",
      title: "Hemograma",
      category: "laboratory",
      documentDate: "2026-12-01",
      status: "extracted",
      originalFilename: "hemograma.pdf",
      contentType: "application/pdf",
      sizeBytes: 100,
      patientConfirmedAt: null,
      createdAt: "2026-12-01T00:00:00Z",
      updatedAt: "2026-12-01T00:00:00Z",
      objectiveData: {},
      labResults: [],
      extractionLegibility: "clear",
    },
    { title: "Hemograma", category: "laboratory", documentDate: "2026-12-01" },
    objective,
    [lab],
  );
  assert.deepEqual(request.objectiveData?.futureField, { keep: true });
  assert.deepEqual(request.objectiveData?.fields, [
    { source: "page-1", name: "Material", value: "Sangue" },
  ]);
  assert.equal(request.labResults?.[0].parameterCode, null);
  assert.equal(request.labResults?.[0].value, "<1.000");
  assert.equal(request.labResults?.[0].unit, "/mm3");
  assert.equal(request.labResults?.[0].referenceLow, "1.500");
});

test("polling delay backs off and caps", () => {
  assert.equal(pollingDelayMs(0), 2000);
  assert.equal(pollingDelayMs(2), 8000);
  assert.equal(pollingDelayMs(20), 15000);
  assert.equal(shouldStopPolling(MAX_POLL_ATTEMPTS - 1), false);
  assert.equal(shouldStopPolling(MAX_POLL_ATTEMPTS), true);
});

test("undo reinserts removed draft rows at original position", () => {
  assert.deepEqual(insertAt(["a", "c"], 1, "b"), ["a", "b", "c"]);
  assert.deepEqual(insertAt(["a"], 99, "b"), ["a", "b"]);
});

import {
  buildTimelineQuery,
  groupJourneyItems,
  timelineItemTitle,
  todayInputValue,
  validateEventDraft,
} from "../lib/timeline.ts";
import type { TimelineItem } from "../lib/api.ts";

function timelineItem(overrides: Partial<TimelineItem>): TimelineItem {
  return {
    id: "item-1",
    origin: "manual",
    date: "2026-04-18",
    type: "biopsy",
    title: null,
    detail: null,
    documentId: null,
    documentCategory: null,
    documentStatus: null,
    journeyPhase: "diagnosis",
    createdAt: "2026-04-18T12:00:00Z",
    ...overrides,
  };
}

test("journey grouping keeps empty phases and ungrouped records honest", () => {
  const groups = groupJourneyItems([
    timelineItem({}),
    timelineItem({
      id: "item-2",
      type: "hospitalization",
      title: "Internação",
      journeyPhase: null,
    }),
  ]);
  assert.equal(groups.length, 7);
  assert.equal(groups.find((group) => group.value === "diagnosis")?.items.length, 1);
  assert.equal(groups.find((group) => group.value === "staging")?.items.length, 0);
  assert.equal(groups.at(-1)?.value, "ungrouped");
  assert.equal(timelineItemTitle(timelineItem({})), "Biópsia");
});

test("timeline query includes type, inclusive period, and pagination", () => {
  assert.equal(
    buildTimelineQuery({
      type: "biopsy",
      fromDate: "2026-04-01",
      toDate: "2026-04-30",
      page: 2,
      size: 50,
    }),
    "type=biopsy&fromDate=2026-04-01&toDate=2026-04-30&page=2&size=50",
  );
});

test("event draft validation accepts future dates and rejects impossible dates", () => {
  assert.equal(
    validateEventDraft({
      eventType: "medical_consultation",
      eventDate: "2027-01-15",
      title: "Retorno",
    }),
    null,
  );
  assert.match(
    validateEventDraft({
      eventType: "surgery",
      eventDate: "2026-02-30",
      title: "",
    }) ?? "",
    /data válida/,
  );
  assert.equal(todayInputValue(new Date(2026, 0, 5)), "2026-01-05");
});

test("event API client creates, updates, deletes, and lists timeline", async () => {
  const storage = new MemoryStorage();
  const calls: Array<{ url: string; method: string; body: string | null }> = [];
  const client = new PatientApiClient({
    storage,
    fetchFn: async (input, init) => {
      const url = String(input);
      calls.push({
        url,
        method: init?.method ?? "GET",
        body: typeof init?.body === "string" ? init.body : null,
      });
      if (url.endsWith("/auth/login")) return jsonResponse(tokens());
      if (url.includes("/timeline?")) {
        return jsonResponse({ items: [], total: 0, page: 0, size: 50 });
      }
      if (init?.method === "DELETE") return new Response(null, { status: 204 });
      return jsonResponse({
        id: "event-1",
        patientId: "patient-1",
        eventType: "biopsy",
        eventDate: "2026-04-18",
        title: null,
        doctorComplement: null,
        doctorComplementedAt: null,
        doctorComplementedBy: null,
        createdAt: "2026-04-18T12:00:00Z",
        updatedAt: "2026-04-18T12:00:00Z",
      });
    },
  });
  await client.login("maria@example.com", "secret-password");
  await client.createEvent({ eventType: "biopsy", eventDate: "2026-04-18", title: null });
  await client.updateEvent("event-1", {
    eventType: "biopsy",
    eventDate: "2026-04-19",
    title: "Biópsia",
  });
  await client.deleteEvent("event-1");
  await client.listTimeline({ type: "biopsy", fromDate: "2026-04-01" });
  assert.deepEqual(
    calls.slice(1).map((call) => `${call.method} ${call.url}`),
    [
      "POST /api/events",
      "PATCH /api/events/event-1",
      "DELETE /api/events/event-1",
      "GET /api/timeline?type=biopsy&fromDate=2026-04-01&page=0&size=50",
    ],
  );
});


test("privacy client exports blob, revokes, reconsents, and clears session on delete", async () => {
  const storage = new MemoryStorage();
  const calls: Array<{ url: string; method: string; body: string | null }> = [];
  const status = {
    consentActive: true,
    consentTermVersion: "2026-12-08-v2",
    consentGrantedAt: "2026-12-08T12:00:00Z",
    consentRevokedAt: null,
    deletionRequestedAt: null,
    purgeAfter: null,
    dischargedAt: "2026-12-08T12:00:00Z",
    privacyContactEmail: null,
    privacyContactConfigured: false,
  };
  const client = new PatientApiClient({
    storage,
    fetchFn: async (input, init) => {
      const url = String(input);
      calls.push({
        url,
        method: init?.method ?? "GET",
        body: typeof init?.body === "string" ? init.body : null,
      });
      if (url.endsWith("/auth/login")) return jsonResponse(tokens());
      if (url.endsWith("/me/privacy")) return jsonResponse(status);
      if (url.endsWith("/me/dados")) {
        return new Response('{"documents":[]}', {
          headers: { "Content-Type": "application/json" },
        });
      }
      if (url.endsWith("/me/revogar-consentimento")) {
        return jsonResponse({ ...status, consentActive: false });
      }
      if (url.endsWith("/me/consentimento")) return jsonResponse(status);
      if (url.endsWith("/auth/logout")) return new Response(null, { status: 204 });
      if (url.endsWith("/me/conta")) {
        return jsonResponse({
          deletionRequestedAt: "2026-12-08T12:00:00Z",
          purgeAfter: "2027-01-07T12:00:00Z",
        });
      }
      throw new Error(`unexpected ${url}`);
    },
  });
  await client.login("maria@example.com", "secret-password");
  assert.equal((await client.privacyStatus()).privacyContactConfigured, false);
  assert.equal((await client.privacyStatus()).dischargedAt, "2026-12-08T12:00:00Z");
  assert.equal(await (await client.exportData()).text(), '{"documents":[]}');
  assert.equal((await client.revokeConsent()).consentActive, false);
  await client.reconsent({ versao: "2026-12-08-v2", texto: "termo", hash: "hash-v2" });
  await client.deleteAccount("secret-password", "EXCLUIR MINHA CONTA");
  assert.equal(client.currentUser, null);
  assert.deepEqual(
    calls.slice(1).map((call) => `${call.method} ${call.url}`),
    [
      "GET /api/me/privacy",
      "GET /api/me/privacy",
      "GET /api/me/dados",
      "POST /api/me/revogar-consentimento",
      "POST /api/me/consentimento",
      "DELETE /api/me/conta",
      "POST /api/auth/logout",
    ],
  );
  assert.equal(
    calls.at(-3)?.body,
    JSON.stringify({ versaoTermo: "2026-12-08-v2", textoHash: "hash-v2", aceito: true }),
  );
});

test("doctor-only synonym objective fields never render patient-side", () => {
  assert.equal(isDoctorOnlyObjectiveName("Impressão diagnóstica"), true);
  assert.equal(isDoctorOnlyObjectiveName("Material"), false);
  const entries = objectiveDisplayEntries({
    examName: "Hemograma",
    fields: [
      { name: "Material", value: "Sangue" },
      { name: "Impressão diagnóstica", value: "nao pode vazar" },
      { name: "Conduta sugerida", value: "nao pode vazar" },
    ],
    conclusao: "nao pode vazar",
  });
  assert.deepEqual(entries.map((entry) => entry.label), ["Exame", "Material"]);
});
