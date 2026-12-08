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
  objectiveDraftFromData,
  pollingDelayMs,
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
    refreshToken: `refresh-${suffix}`,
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

test("login stores only refresh token and minimal user summary", async () => {
  const storage = new MemoryStorage();
  const client = new PatientApiClient({
    storage,
    fetchFn: async () => jsonResponse(tokens()),
  });
  await client.login("maria@example.com", "secret-password");
  const stored = [...storage.values.values()].join("\n");
  assert.match(stored, /refresh-1/);
  assert.doesNotMatch(stored, /access-1/);
  assert.equal(client.currentUser?.papel, "paciente");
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

test("refresh failure clears stored session", async () => {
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
    },
    { title: "Hemograma", category: "laboratory", documentDate: "2026-12-01" },
    objective,
    [lab],
  );
  assert.deepEqual(request.objectiveData?.futureField, { keep: true });
  assert.deepEqual(request.objectiveData?.fields, [
    { source: "page-1", name: "Material", value: "Sangue" },
  ]);
  assert.equal(request.labResults?.[0].parameterCode, "neutrophils");
  assert.equal(request.labResults?.[0].value, "<1.000");
  assert.equal(request.labResults?.[0].unit, "/mm3");
  assert.equal(request.labResults?.[0].referenceLow, "1.500");
});

test("polling delay backs off and caps", () => {
  assert.equal(pollingDelayMs(0), 2000);
  assert.equal(pollingDelayMs(2), 8000);
  assert.equal(pollingDelayMs(20), 15000);
});
