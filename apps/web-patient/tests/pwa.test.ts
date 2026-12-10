import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

const publicDir = new URL("../public/", import.meta.url);

function pngSize(path: string): [number, number] {
  const bytes = readFileSync(new URL(path, publicDir));
  assert.deepEqual([...bytes.subarray(0, 8)], [137, 80, 78, 71, 13, 10, 26, 10]);
  return [bytes.readUInt32BE(16), bytes.readUInt32BE(20)];
}

test("manifest references installable PNG and maskable icons", () => {
  const manifest = JSON.parse(
    readFileSync(new URL("manifest.webmanifest", publicDir), "utf8"),
  );
  assert.equal(manifest.name, "Patient Journey");
  assert.equal(manifest.short_name, "Patient Journey");
  assert.equal(manifest.start_url, "/pt-BR.html");
  assert.deepEqual(pngSize("icons/icon-192.png"), [192, 192]);
  assert.deepEqual(pngSize("icons/icon-512.png"), [512, 512]);
  assert.deepEqual(pngSize("icons/icon-maskable-512.png"), [512, 512]);
  assert.ok(
    manifest.icons.some(
      (icon: { src: string; purpose: string }) =>
        icon.src === "/icons/icon-maskable-512.png" && icon.purpose === "maskable",
    ),
  );
});

type FetchHandler = (event: {
  request: Request;
  respondWith: (response: Promise<Response>) => void;
}) => void;

function loadServiceWorker() {
  const handlers = new Map<string, FetchHandler>();
  const cache = new Map<string, Response>();
  const deleted: string[] = [];
  const self = {
    location: { origin: "https://patient.example" },
    addEventListener: (name: string, handler: FetchHandler) => handlers.set(name, handler),
    skipWaiting: async () => undefined,
    clients: { claim: async () => undefined },
  };
  const caches = {
    open: async () => ({
      addAll: async (urls: string[]) => {
        for (const url of urls) cache.set(url, new Response("shell"));
      },
      put: async (request: Request, response: Response) => {
        cache.set(new URL(request.url).pathname, response);
      },
    }),
    match: async (request: Request | string) =>
      cache.get(typeof request === "string" ? request : new URL(request.url).pathname),
    keys: async () => ["oncotimeline-patient-shell-v1", "patient-journey-patient-shell-v3"],
    delete: async (name: string) => {
      deleted.push(name);
      return true;
    },
  };
  const fetchMock = async () => new Response("network", { status: 200 });
  vm.runInNewContext(readFileSync(new URL("sw.js", publicDir), "utf8"), {
    self,
    caches,
    fetch: fetchMock,
    URL,
    Promise,
  });
  return { handlers, cache, deleted };
}

async function dispatchFetch(
  handlers: Map<string, FetchHandler>,
  request: Request,
): Promise<Response | null> {
  let response: Promise<Response> | null = null;
  handlers.get("fetch")?.({
    request,
    respondWith: (value) => {
      response = value;
    },
  });
  return response ? await response : null;
}

test("service worker bypasses API, auth, doctor, cross-origin, and non-GET", async () => {
  const { handlers } = loadServiceWorker();
  const cases = [
    new Request("https://patient.example/api/documents"),
    new Request("https://patient.example/pt-BR.html", {
      headers: { Authorization: "Bearer secret" },
    }),
    new Request("https://patient.example/medico/pt-BR/dashboard"),
    new Request("https://bucket.example/presigned?signature=secret"),
    new Request("https://patient.example/pt-BR.html", { method: "POST" }),
  ];
  for (const request of cases) {
    assert.equal(await dispatchFetch(handlers, request), null);
  }
});

test("service worker caches static assets and shell navigation only", async () => {
  const { handlers, cache } = loadServiceWorker();
  const asset = await dispatchFetch(
    handlers,
    new Request("https://patient.example/_next/static/chunk.js"),
  );
  assert.equal(await asset?.text(), "network");
  assert.ok(cache.has("/_next/static/chunk.js"));

  const navigation = new Request("https://patient.example/pt-BR/biblioteca.html", {
    headers: { Accept: "text/html" },
  });
  Object.defineProperty(navigation, "mode", { value: "navigate" });
  const page = await dispatchFetch(handlers, navigation);
  assert.equal(await page?.text(), "network");
  assert.ok(cache.has("/pt-BR/biblioteca.html"));

  const withQuery = new Request(
    "https://patient.example/pt-BR/documentos/detalhe.html?id=secret-document",
  );
  Object.defineProperty(withQuery, "mode", { value: "navigate" });
  await dispatchFetch(handlers, withQuery);
  assert.equal(cache.has("/pt-BR/documentos/detalhe.html"), false);
});
