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
console.log("Static export root check passed: out/index.html -> /pt-BR.html");
