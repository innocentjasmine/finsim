// Layout regression test for SiteHeader (issue #375).
// Run with: node --test src/components/SiteHeader.layout.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const here = dirname(fileURLToPath(import.meta.url));
const source = readFileSync(join(here, "SiteHeader.tsx"), "utf8");

test("header menu scrolls internally and switches layout at lg", () => {
  const panel = source.match(/\{mobileOpen && \(\s*<div className="([^"]*)"/);
  assert.ok(panel, "mobile menu panel not found");
  assert.match(
    panel[1],
    /max-h-\[calc\(100dvh-68px\)\][^"]*overflow-y-auto|overflow-y-auto[^"]*max-h-\[calc\(100dvh-68px\)\]/,
    `mobile menu panel lacks dvh max-height and overflow-y-auto: "${panel[1]}"`,
  );
  assert.match(panel[1], /lg:hidden/, `mobile menu panel must hide at lg: "${panel[1]}"`);

  const nav = source.match(/<nav aria-label="Primary navigation" className="([^"]*)"/);
  assert.ok(nav, "primary navigation not found");
  assert.match(nav[1], /hidden lg:flex/, `desktop nav must switch at lg: "${nav[1]}"`);

  const toggle = source.match(/aria-label="Toggle navigation menu"[\s\S]*?className="([^"]*)"/);
  assert.ok(toggle, "mobile toggle button not found");
  assert.match(toggle[1], /lg:hidden/, `mobile toggle must hide at lg: "${toggle[1]}"`);
});
