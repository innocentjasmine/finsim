import { expect, test, type Page } from "@playwright/test";

const SCANS: { name: string; open: (page: Page) => Promise<void> }[] = [
  { name: "Workbench", open: (page) => visit(page, "/?tab=workbench") },
  {
    name: "Workbench with an uncertain payment and a preset to run",
    open: async (page) => {
      await losePayment(page);
      await page.getByRole("button", { name: "Duplicate Delivery ($25)" }).click();
      await expect(page.getByRole("button", { name: "Run Preset" })).toBeVisible();
    },
  },
  {
    name: "Traces with an uncertain payment",
    open: async (page) => {
      await losePayment(page);
      await page.getByRole("button", { name: "Traces", exact: true }).click();
      await expect(page.getByText(/Execution Trace \(\d+ events\)/)).toBeVisible();
    },
  },
  {
    name: "Fault Rules with a rule",
    open: async (page) => {
      await visit(page, "/?tab=workbench");
      await page.getByRole("button", { name: /Inject TIMEOUT/ }).first().press("Enter");
      await page.getByRole("button", { name: "Fault Rules", exact: true }).click();
      await expect(page.getByRole("button", { name: "Remove" })).toBeVisible();
      await toastsGone(page);
    },
  },
  { name: "Network", open: (page) => visit(page, "/?tab=network") },
  {
    name: "Virtual Clock panel",
    open: async (page) => {
      await visit(page, "/?tab=workbench");
      await page.getByRole("button", { name: /Virtual/ }).click();
      await expect(page.getByRole("dialog", { name: "Virtual Clock Controls" })).toBeVisible();
    },
  },
  {
    name: "Live API panel without a connection",
    open: async (page) => {
      await page.route(/\/(api|actuator)\//, (route) => route.fulfill({ status: 503, json: {} }));
      await visit(page, "/?mode=live&tab=workbench");
      await page.getByRole("button", { name: /Configure Live API connection/ }).click();
      await expect(page.getByRole("dialog", { name: "Live API Connection Settings" })).toBeVisible();
    },
  },
  {
    name: "Mobile navigation",
    open: async (page) => {
      await page.setViewportSize({ width: 390, height: 844 });
      await visit(page, "/?tab=workbench");
      await page.getByRole("button", { name: "Open menu" }).click();
      await expect(page.getByRole("complementary", { name: "Mobile navigation" })).toBeInViewport();
    },
  },
];

async function visit(page: Page, url: string) {
  await page.goto(url);
  await expect(page.getByRole("heading", { name: "FinSim Cockpit" })).toBeVisible();
  // A colour read halfway through a transition is neither of the two.
  await page.addStyleTag({ content: "*, *::before, *::after { transition: none !important }" });
  await page.addScriptTag({ path: "node_modules/axe-core/axe.min.js" });
}

async function losePayment(page: Page) {
  await visit(page, "/?tab=workbench");
  await page.getByRole("button", { name: "Lost Ack After Processing ($50)" }).click();
  await page.getByRole("button", { name: "Run Preset" }).click();
  await expect(page.getByText(/Execution Trace \(\d+ events\)/)).toBeVisible();
  await toastsGone(page);
}

/** A toast that leaves in the middle of a scan takes a control with it. */
async function toastsGone(page: Page) {
  await expect(page.getByRole("button", { name: "Dismiss notification" })).toHaveCount(0, { timeout: 10_000 });
}

/** Puts every control into one state, as the pointer or the keyboard would, and reads the colours of the page. */
async function lowContrast(page: Page, state: string[]) {
  const cdp = await page.context().newCDPSession(page);
  await cdp.send("DOM.enable");
  await cdp.send("CSS.enable");
  const { root } = await cdp.send("DOM.getDocument");
  const { nodeIds } = await cdp.send("DOM.querySelectorAll", {
    nodeId: root.nodeId,
    selector: "a[href], button:enabled, input:enabled, select:enabled",
  });
  expect(nodeIds.length).toBeGreaterThan(5);
  for (const nodeId of nodeIds) {
    await cdp.send("CSS.forcePseudoState", { nodeId, forcedPseudoClasses: state });
  }
  const found = await page.evaluate(async () => {
    const { axe } = window as unknown as { axe: typeof import("axe-core") };
    const { violations } = await axe.run(document, { runOnly: ["color-contrast"] });
    return violations.flatMap(({ nodes }) =>
      nodes.map(({ any, html }) => {
        const { fgColor, bgColor, contrastRatio, expectedContrastRatio } = any[0].data;
        return `${fgColor} on ${bgColor} = ${contrastRatio}, not ${expectedContrastRatio}: ${html.slice(0, 260)}`;
      }),
    );
  });
  await cdp.detach();
  return found;
}

for (const theme of ["light", "dark"]) {
  for (const { name, open } of SCANS) {
    test(`${name} has readable text in the ${theme} theme`, async ({ page }) => {
      await page.addInitScript((saved) => window.localStorage.setItem("finsim-theme", saved), theme);
      await open(page);
      const problems: string[] = [];
      for (const state of [[], ["hover"], ["focus", "focus-visible"], ["hover", "active"]]) {
        problems.push(...(await lowContrast(page, state)).map((line) => `[${state}] ${line}`));
      }
      expect(problems).toEqual([]);
    });
  }
}
