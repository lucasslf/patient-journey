// Patient PWA service worker: static app shell only.
//
// Privacy rule: never cache API responses, documents, presigned URLs, auth
// traffic, doctor-web traffic, cross-origin requests, non-GET requests, or
// requests carrying an Authorization header. Clinical data therefore stays
// online-only; offline navigation can show the shell, which then reports
// that data could not be loaded instead of presenting stale clinical data.
const CACHE_NAME = "patient-journey-patient-shell-v3";
const CORE_ASSETS = [
  "/",
  "/index.html",
  "/pt-BR.html",
  "/manifest.webmanifest",
  "/icons/icon-192.png",
  "/icons/icon-512.png",
  "/icons/icon-maskable-512.png",
  "/icons/icon.svg",
];

function isBypassed(request, url) {
  return (
    request.method !== "GET" ||
    url.origin !== self.location.origin ||
    url.pathname.startsWith("/api/") ||
    url.pathname === "/api" ||
    url.pathname.startsWith("/medico/") ||
    url.pathname === "/medico" ||
    request.headers.has("authorization")
  );
}

function isStaticAsset(url) {
  return (
    url.pathname.startsWith("/_next/static/") ||
    url.pathname.startsWith("/icons/") ||
    url.pathname === "/manifest.webmanifest"
  );
}

function isShellNavigation(request, url) {
  return (
    request.mode === "navigate" &&
    (url.pathname === "/" ||
      url.pathname === "/index.html" ||
      url.pathname === "/pt-BR.html" ||
      (url.pathname.startsWith("/pt-BR/") && url.pathname.endsWith(".html")))
  );
}

async function cacheResponse(request, response) {
  if (!response || !response.ok || response.type === "opaque") return;
  const cache = await caches.open(CACHE_NAME);
  await cache.put(request, response.clone());
}

async function staticAsset(request) {
  const cached = await caches.match(request);
  if (cached) return cached;
  const response = await fetch(request);
  await cacheResponse(request, response);
  return response;
}

async function navigation(request, url) {
  try {
    const response = await fetch(request);
    // Do not store query strings: document/invite identifiers can appear in
    // them. The generic shell for the same path is enough offline.
    if (!url.search) {
      await cacheResponse(request, response);
    }
    return response;
  } catch (error) {
    const cached =
      (await caches.match(url.pathname)) || (await caches.match("/pt-BR.html"));
    if (cached) return cached;
    throw error;
  }
}

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then((cache) => cache.addAll(CORE_ASSETS))
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((names) =>
        Promise.all(
          names
            .filter((name) => name !== CACHE_NAME)
            .map((name) => caches.delete(name)),
        ),
      )
      .then(() => self.clients.claim()),
  );
});

self.addEventListener("fetch", (event) => {
  const url = new URL(event.request.url);
  if (isBypassed(event.request, url)) return;
  if (isStaticAsset(url)) {
    event.respondWith(staticAsset(event.request));
    return;
  }
  if (isShellNavigation(event.request, url)) {
    event.respondWith(navigation(event.request, url));
  }
});
