import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

// Static accessibility guards for the doctor web (Phase 6 slice 5).
// Behavioural/screen-reader QA remains a manual pilot checklist item.
const css = readFileSync(new URL("../app/globals.css", import.meta.url), "utf8");

test("focus is visible for links, buttons and form controls", () => {
  for (const selector of [
    "a:focus-visible",
    "button:focus-visible",
    "input:focus-visible",
    "select:focus-visible",
    "textarea:focus-visible",
  ]) {
    assert.ok(css.includes(selector), `missing ${selector}`);
  }
  assert.ok(!/outline:\s*none/.test(css), "focus outline must not be removed");
});

test("primary touch targets are at least 44px", () => {
  assert.match(css, /\.button\s*\{[\s\S]*?min-height:\s*44px/);
  assert.match(css, /\.button-small\s*\{[\s\S]*?min-height:\s*44px/);
  assert.match(css, /\.main-nav a\s*\{[\s\S]*?min-height:\s*44px/);
  assert.match(css, /input,\s*select,\s*textarea\s*\{[\s\S]*?min-height:\s*44px/);
});
