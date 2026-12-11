import assert from "node:assert/strict";
import test from "node:test";
import {
  ApiError,
  buildDoctorSearchQuery,
  buildTimelineQuery,
  DoctorApiClient,
  type DoctorDocument,
  type TimelineItem,
  type SessionStorageLike,
} from "../lib/api.ts";
import {
  buildValidationRequest,
  doctorOnlyDraftFromData,
  effectiveInviteStatus,
  formatLabAlertThreshold,
  formatLabAlertValue,
  groupJourneyItems,
  labAlertBadgeLabel,
  labDraftFromResult,
  MAX_POLL_ATTEMPTS,
  objectiveDraftFromData,
  pollingDelayMs,
  shouldStopPolling,
} from "../lib/clinical.ts";

class MemoryStorage implements SessionStorageLike {
  private values = new Map<string, string>();

  getItem(key: string): string | null {
    return this.values.get(key) ?? null;
  }

  setItem(key: string, value: string): void {
    this.values.set(key, value);
  }

  removeItem(key: string): void {
    this.values.delete(key);
  }
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

test("patient login is rejected and the issued cookie session is revoked", async () => {
  const calls: Array<{ url: string; init?: RequestInit }> = [];
  const storage = new MemoryStorage();
  const api = new DoctorApiClient({
    storage,
    fetchFn: async (url, init) => {
      calls.push({ url: String(url), init });
      if (String(url).endsWith("/auth/login")) {
        return jsonResponse({
          accessToken: "patient-access",
          tokenType: "Bearer",
          expiraEm: "2999-01-01T00:00:00Z",
          usuario: { id: "patient-1", papel: "paciente", nome: "Paciente", patientId: "patient-1" },
        });
      }
      if (String(url).endsWith("/auth/logout")) {
        assert.equal(new Headers(init?.headers).get("Authorization"), "Bearer patient-access");
        assert.equal(new Headers(init?.headers).get("X-Session-App"), "paciente");
        assert.equal(init?.body, undefined);
        return new Response(null, { status: 204 });
      }
      throw new Error(`unexpected ${url}`);
    },
  });

  await assert.rejects(
    api.login("p@example.com", "secret"),
    (error: unknown) => error instanceof ApiError && /área do médico/.test(error.message),
  );
  assert.equal(api.currentUser, null);
  assert.equal(storage.getItem("oncotimeline.doctor.session.v1"), null);
  assert.equal(calls.length, 2);
});

test("doctor login stores nothing in web storage", async () => {
  const storage = new MemoryStorage();
  storage.setItem("oncotimeline.doctor.session.v1", "legacy-refresh-secret");
  const api = new DoctorApiClient({
    storage,
    fetchFn: async () =>
      jsonResponse({
        accessToken: "doctor-access-secret",
        tokenType: "Bearer",
        expiraEm: "2999-01-01T00:00:00Z",
        usuario: { id: "doctor-1", papel: "medico", nome: "Dra. Exemplo", patientId: null },
      }),
  });
  assert.equal(storage.getItem("oncotimeline.doctor.session.v1"), null);
  await api.login("d@example.com", "secret");
  assert.equal(storage.getItem("oncotimeline.doctor.session.v1"), null);
  assert.equal(api.currentUser?.papel, "medico");
});

test("doctor refresh/logout use cookie endpoints with session-app header", async () => {
  const seen: Array<{ url: string; init?: RequestInit }> = [];
  const api = new DoctorApiClient({
    storage: new MemoryStorage(),
    fetchFn: async (url, init) => {
      seen.push({ url: String(url), init });
      if (String(url).endsWith("/auth/logout")) return new Response(null, { status: 204 });
      return jsonResponse({
        accessToken: "doctor-access",
        tokenType: "Bearer",
        expiraEm: "2999-01-01T00:00:00Z",
        usuario: { id: "doctor-1", papel: "medico", nome: "Dra. Exemplo", patientId: null },
      });
    },
  });
  await api.refreshSession();
  await api.changePassword("secret-atual-123", "nova-senha-forte-456", "nova-senha-forte-456");
  await api.logout();
  assert.deepEqual(seen.map((call) => call.url), [
    "/api/auth/refresh",
    "/api/auth/password",
    "/api/auth/logout",
  ]);
  assert.equal(seen[0].init?.body, undefined);
  assert.equal(new Headers(seen[0].init?.headers).get("X-Session-App"), "medico");
  assert.equal(seen[2].init?.body, undefined);
  assert.equal(api.currentUser, null);
});


test("parallel 401 responses share one refresh rotation", async () => {
  let patientCalls = 0;
  let refreshCalls = 0;
  const storage = new MemoryStorage();
  const api = new DoctorApiClient({
    storage,
    fetchFn: async (url) => {
      const path = String(url);
      if (path.endsWith("/auth/login")) {
        return jsonResponse({
          accessToken: "old-access",
          tokenType: "Bearer",
          expiraEm: "2999-01-01T00:00:00Z",
          usuario: { id: "doctor-1", papel: "medico", nome: "Dra. Exemplo", patientId: null },
        });
      }
      if (path.endsWith("/auth/refresh")) {
        refreshCalls += 1;
        await new Promise((resolve) => setTimeout(resolve, 10));
        return jsonResponse({
          accessToken: "new-access",
          tokenType: "Bearer",
          expiraEm: "2999-01-01T00:00:00Z",
          usuario: { id: "doctor-1", papel: "medico", nome: "Dra. Exemplo", patientId: null },
        });
      }
      if (path.includes("/doctor/patients")) {
        patientCalls += 1;
        if (patientCalls <= 2) {
          return jsonResponse({ code: "nao_autenticado", message: "expired" }, 401);
        }
        return jsonResponse({
          patients: [],
          page: 0,
          size: 50,
          total: 0,
          slots: { limit: 5, linkedPatients: 0, pendingInvites: 0, occupied: 0, available: 5 },
        });
      }
      throw new Error(`unexpected ${path}`);
    },
  });

  await api.login("d@example.com", "secret");
  const [first, second] = await Promise.all([api.listPatients(), api.listPatients()]);
  assert.equal(first.total, 0);
  assert.equal(second.total, 0);
  assert.equal(refreshCalls, 1);
  assert.equal(patientCalls, 4);
});

test("search and timeline query builders omit blanks and encode values", () => {
  assert.equal(
    buildDoctorSearchQuery({
      query: " carcinoma ductal ",
      category: "laboratory",
      eventType: "chemotherapy",
      page: 0,
      size: 50,
    }),
    "query=carcinoma+ductal&category=laboratory&eventType=chemotherapy&page=0&size=50",
  );
  assert.equal(
    buildTimelineQuery({ type: "chemotherapy", fromDate: "2026-01-01", page: 1, size: 50 }),
    "type=chemotherapy&fromDate=2026-01-01&page=1&size=50",
  );
});

test("pending invite past expiry is shown expired", () => {
  assert.equal(
    effectiveInviteStatus(
      { id: "invite-1", status: "pendente", pacienteNome: null, expiraEm: "2026-01-01T00:00:00Z", revogadoEm: null, usadoEm: null, criadoEm: "2025-12-01T00:00:00Z" },
      Date.parse("2026-01-02T00:00:00Z"),
    ),
    "expirado",
  );
  assert.equal(
    effectiveInviteStatus(
      { id: "invite-1", status: "pendente", pacienteNome: null, expiraEm: "2026-01-03T00:00:00Z", revogadoEm: null, usadoEm: null, criadoEm: "2025-12-01T00:00:00Z" },
      Date.parse("2026-01-02T00:00:00Z"),
    ),
    "pendente",
  );
});

test("validation payload preserves unknown objective/doctor-only data and Brazilian lab originals", () => {
  const document = {
    id: "doc-1",
    patientId: "patient-1",
    patientName: "Paciente",
    title: "Hemograma",
    category: "laboratory",
    documentDate: "2026-04-18",
    status: "extracted",
    originalFilename: "hemograma.pdf",
    contentType: "application/pdf",
    sizeBytes: 123,
    uploadedAt: "2026-04-18T12:00:00Z",
    queuedAt: null,
    extractedAt: "2026-04-18T12:01:00Z",
    doctorValidatedBy: null,
    patientConfirmedAt: null,
    doctorValidatedAt: null,
    relevant: false,
    includeInReport: false,
    activeAlertCount: 1,
    alerts: [
      {
        id: "alert-1",
        patientId: "patient-1",
        patientName: "Paciente",
        documentId: "doc-1",
        documentTitle: "Hemograma",
        documentDate: "2026-04-18",
        labResultId: "lab-1",
        ruleCode: "neutrophils_low",
        parameterCode: "neutrophils",
        parameterName: "Segmentados",
        valueNumeric: 900,
        comparator: "<",
        unit: "/µL",
        thresholdNumeric: 1000,
        status: "active",
        sourceState: "extracted",
        createdAt: "2026-04-18T12:01:00Z",
        updatedAt: "2026-04-18T12:01:00Z",
        acknowledgedAt: null,
        acknowledgedBy: null,
        resolvedAt: null,
        resolvedBy: null,
        resolutionReason: null,
    needsDoctorReview: false,
    reviewReason: null,
    extractionLegibility: "clear",
    originalUnit: "/mm3",
    resultDate: "2026-04-18",
      },
    ],
    objectiveData: {
      examName: "Hemograma",
      facilityName: "Lab",
      collectionDate: "2026-04-18",
      fields: [{ name: "Método", value: "Automatizado", source: "page-1" }],
      futureObjective: { keep: true },
    },
    doctorOnlyData: {
      interpretation: "Texto",
      conclusion: "Conclusão",
      futureDoctorOnly: ["keep"],
    },
    extractionError: null,
    labResults: [
      {
        id: "lab-1",
        parameterCode: "neutrophils",
        parameterName: "Segmentados",
        valueNumeric: 900,
        comparator: "<",
        valueText: null,
        unit: "/µL",
        originalValue: null,
        originalUnit: null,
        referenceLow: 1800,
        referenceHigh: 7700,
        referenceText: "1.800 a 7.700",
        resultDate: "2026-04-18",
      },
    ],
    extractionLegibility: "clear",
    createdAt: "2026-04-18T12:00:00Z",
    updatedAt: "2026-04-18T12:00:00Z",
  } satisfies DoctorDocument;

  const objective = objectiveDraftFromData(document.objectiveData);
  objective.fields[0].value = "Automatizado conferido";
  const doctorOnly = doctorOnlyDraftFromData(document.doctorOnlyData);
  const labs = document.labResults.map(labDraftFromResult);
  assert.equal(labs[0].value, "<900");

  const payload = buildValidationRequest(
    document,
    {
      title: "Hemograma conferido",
      category: "laboratory",
      documentDate: "2026-04-18",
      relevant: true,
      includeInReport: true,
    },
    objective,
    doctorOnly,
    labs,
  );

  assert.deepEqual(payload.objectiveData?.futureObjective, { keep: true });
  assert.deepEqual(
    (payload.objectiveData?.fields as Array<Record<string, unknown>>)[0],
    { name: "Método", value: "Automatizado conferido", source: "page-1" },
  );
  assert.deepEqual(payload.doctorOnlyData?.futureDoctorOnly, ["keep"]);
  assert.equal(payload.labResults?.[0].value, "<900");
  assert.equal(payload.labResults?.[0].unit, "/µL");
  assert.equal(payload.relevant, true);
  assert.equal(payload.includeInReport, true);
});


test("lab alert badge and values are labeled in text, not color only", () => {
  assert.equal(labAlertBadgeLabel(1), "1 alerta laboratorial crítico ativo");
  assert.equal(labAlertBadgeLabel(3), "3 alertas laboratoriais críticos ativos");
  const alert = {
    id: "alert-1",
    patientId: "patient-1",
    patientName: "Paciente",
    documentId: "doc-1",
    documentTitle: "Hemograma",
    documentDate: "2026-04-18",
    labResultId: "lab-1",
    ruleCode: "hemoglobin_low",
    parameterCode: "hemoglobin",
    parameterName: "Hemoglobina",
    valueNumeric: 6.8,
    comparator: "=",
    unit: "g/dL",
    thresholdNumeric: 7,
    status: "active" as const,
    sourceState: "extracted" as const,
    createdAt: "2026-04-18T12:01:00Z",
    updatedAt: "2026-04-18T12:01:00Z",
    acknowledgedAt: null,
    acknowledgedBy: null,
    resolvedAt: null,
    resolvedBy: null,
    resolutionReason: null,
    needsDoctorReview: false,
    reviewReason: null,
    extractionLegibility: "clear",
    originalUnit: "/mm3",
    resultDate: "2026-04-18",
  };
  assert.equal(formatLabAlertValue(alert), "6,8 g/dL");
  assert.equal(formatLabAlertThreshold(alert), "< 7 g/dL");
  assert.equal(
    formatLabAlertValue({ ...alert, comparator: "<", valueNumeric: 7 }),
    "< 7 g/dL",
  );
});

test("report create/update/export use doctor endpoints and blob auth", async () => {
  const calls: Array<{ url: string; init?: RequestInit }> = [];
  const api = new DoctorApiClient({
    storage: new MemoryStorage(),
    fetchFn: async (url, init) => {
      const path = String(url);
      calls.push({ url: path, init });
      if (path.endsWith("/auth/login")) {
        return jsonResponse({
          accessToken: "doctor-access",
          tokenType: "Bearer",
          expiraEm: "2999-01-01T00:00:00Z",
          usuario: { id: "doctor-1", papel: "medico", nome: "Dra. Exemplo", patientId: null },
        });
      }
      if (path.endsWith("/doctor/patients/patient-1/reports")) {
        assert.equal(init?.method, "POST");
        assert.equal(init?.body, JSON.stringify({ periodStart: "2026-04-01", periodEnd: null }));
        return jsonResponse({ id: "report-1" }, 201);
      }
      if (path.endsWith("/doctor/reports/report-1")) {
        assert.equal(init?.method, "PATCH");
        assert.equal(init?.body, JSON.stringify({ editedContent: "Editado", version: 2 }));
        return jsonResponse({ id: "report-1", version: 3 });
      }
      if (path.endsWith("/doctor/reports/report-1/export.pdf")) {
        const headers = init?.headers as Record<string, string>;
        assert.equal(headers.Authorization, "Bearer " + "doctor-access");
        assert.equal(headers.Accept, "application/pdf");
        return new Response("%PDF-test", { headers: { "Content-Type": "application/pdf" } });
      }
      throw new Error(`unexpected ${path}`);
    },
  });
  await api.login("d@example.com", "secret");
  await api.createReport("patient-1", { periodStart: "2026-04-01", periodEnd: null });
  await api.updateReport("report-1", { editedContent: "Editado", version: 2 });
  const pdf = await api.exportReportPdf("report-1");
  assert.equal(await pdf.text(), "%PDF-test");
  assert.equal(calls.length, 4);
});

test("discharge and relink send explicit confirmation", async () => {
  const calls: Array<{ url: string; init?: RequestInit }> = [];
  const api = new DoctorApiClient({
    storage: new MemoryStorage(),
    fetchFn: async (url, init) => {
      calls.push({ url: String(url), init });
      if (String(url).endsWith("/auth/login")) {
        return jsonResponse({
          accessToken: "doctor-access",
          tokenType: "Bearer",
          expiraEm: "2999-01-01T00:00:00Z",
          usuario: { id: "doctor-1", papel: "medico", nome: "Dra. Exemplo", patientId: null },
        });
      }
      return jsonResponse({
        id: "patient-1",
        name: "Paciente",
        accessStatus: String(url).endsWith("/discharge") ? "discharged" : "active",
        dischargedAt: String(url).endsWith("/discharge") ? "2026-12-08T12:00:00Z" : null,
      });
    },
  });
  await api.login("d@example.com", "secret");
  assert.equal((await api.dischargePatient("patient-1")).accessStatus, "discharged");
  assert.equal((await api.relinkPatient("patient-1")).accessStatus, "active");
  assert.deepEqual(calls.slice(1).map((call) => call.url), [
    "/api/doctor/patients/patient-1/discharge",
    "/api/doctor/patients/patient-1/relink",
  ]);
  assert.equal(calls[1].init?.body, JSON.stringify({ confirm: true }));
  assert.equal(calls[2].init?.body, JSON.stringify({ confirm: true }));
});

test("doctor polling is bounded with backoff", () => {
  assert.equal(pollingDelayMs(0), 2000);
  assert.equal(pollingDelayMs(20), 15000);
  assert.equal(shouldStopPolling(MAX_POLL_ATTEMPTS), true);
});

test("journey grouping keeps empty phases and ungrouped records honest", () => {
  const item = (overrides: Partial<TimelineItem>): TimelineItem => ({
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
  });
  const groups = groupJourneyItems([
    item({}),
    item({ id: "item-2", type: "hospitalization", title: "Internação", journeyPhase: null }),
  ]);
  assert.equal(groups.length, 7);
  assert.equal(groups.find((group) => group.value === "diagnosis")?.items.length, 1);
  assert.equal(groups.find((group) => group.value === "staging")?.items.length, 0);
  assert.equal(groups.at(-1)?.value, "ungrouped");
});
