// Layout regression test for SiteHeader (issue #375).
// Run with: node --test src/components/SiteHeader.layout.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const here = dirname(fileURLToPath(import.meta.url));
const source = readFileSync(join(here, "SiteHeader.tsx"), "utf8");

test("compact menu scrolls internally below the fixed header", () => {
  assert.match(source, /max-h-\[calc\(100dvh-68px\)\].*overflow-y-auto/);
  assert.match(source, /aria-label="Primary navigation"/);
  assert.match(source, /aria-label="Toggle navigation menu"/);
});

test("mobile navigation has its own accessible name", () => {
  assert.match(source, /<nav aria-label="Mobile navigation" className="flex flex-col/);
});
