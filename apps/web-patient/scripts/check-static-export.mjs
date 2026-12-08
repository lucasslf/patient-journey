import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

const outDir = join(process.cwd(), "out");
const indexPath = join(outDir, "index.html");
const localePath = join(outDir, "pt-BR.html");

if (!existsSync(localePath)) {
  throw new Error("Static export is missing out/pt-BR.html");
}
if (!existsSync(indexPath)) {
  throw new Error("Static export is missing out/index.html (CloudFront root object)");
}
const index = readFileSync(indexPath, "utf8");
if (!index.includes("/pt-BR.html")) {
  throw new Error("out/index.html does not redirect to /pt-BR.html");
}
for (const route of [
  "pt-BR/login.html",
  "pt-BR/cadastro.html",
  "pt-BR/biblioteca.html",
  "pt-BR/documentos/novo.html",
  "pt-BR/documentos/detalhe.html",
  "pt-BR/eventos/novo.html",
  "pt-BR/timeline.html",
  "pt-BR/jornada.html",
  "pt-BR/privacidade.html",
]) {
  if (!existsSync(join(outDir, route))) {
    throw new Error(`Static export is missing out/${route}`);
  }
}
for (const asset of [
  "manifest.webmanifest",
  "sw.js",
  "icons/icon.svg",
  "icons/icon-192.png",
  "icons/icon-512.png",
  "icons/icon-maskable-512.png",
]) {
  if (!existsSync(join(outDir, asset))) {
    throw new Error(`Static export is missing out/${asset}`);
  }
}
const manifest = JSON.parse(readFileSync(join(outDir, "manifest.webmanifest"), "utf8"));
const iconSources = new Set((manifest.icons ?? []).map((icon) => icon.src));
for (const src of [
  "/icons/icon-192.png",
  "/icons/icon-512.png",
  "/icons/icon-maskable-512.png",
]) {
  if (!iconSources.has(src)) {
    throw new Error(`Manifest does not reference ${src}`);
  }
}
console.log("Static export root check passed: out/index.html -> /pt-BR.html");
