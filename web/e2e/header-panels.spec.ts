import { expect, test } from "@playwright/test";

const VIEWPORTS = [
  { width: 320, height: 640 },
  { width: 390, height: 844 },
  { width: 768, height: 1024 },
  { width: 1024, height: 768 },
  { width: 1280, height: 800 },
  { width: 740, height: 360 },
];

const CLOCK = {
  virtualNow: "2026-01-01T00:00:00Z",
  baseline: "2026-01-01T00:00:00Z",
  pendingEvents: 2,
  controlEnabled: true,
};

const LIVE_CLOCK_PANEL = {
  url: "/?mode=live",
  trigger: /Virtual/,
  dialog: "Virtual Clock Controls",
  close: "Close virtual clock popover",
};

const PANELS = [
  {
    url: "/?mode=live",
    trigger: /Configure Live API connection/,
    dialog: "Live API Connection Settings",
    close: "Close Live API settings",
  },
  LIVE_CLOCK_PANEL,
  { ...LIVE_CLOCK_PANEL, url: "/?mode=demo" },
];

for (const viewport of VIEWPORTS) {
  for (const panel of PANELS) {
    const mode = panel.url.split("=")[1];
    test(`${panel.dialog} (${mode}) stays in reach at ${viewport.width}x${viewport.height}`, async ({ page }) => {
      await page.setViewportSize(viewport);
      await page.route(/\/(api|actuator)\//, (route) => route.fulfill({ status: 503, json: {} }));
      await page.route("**/api/v1/clock", (route) => route.fulfill({ json: CLOCK }));
      await page.goto(panel.url);
      const trigger = page.getByRole("button", { name: panel.trigger });
      const dialog = page.getByRole("dialog", { name: panel.dialog });
      await expect(trigger).toBeVisible();
      await expect(page.getByRole("button", { name: /Virtual/ })).toContainText("2026-01-01");

      await trigger.press("Enter");
      await expect(dialog).toBeVisible();
      const box = (await dialog.boundingBox())!;
      expect(box.x).toBeGreaterThanOrEqual(0);
      expect(box.x + box.width).toBeLessThanOrEqual(viewport.width);

      const controls = dialog.locator("button:enabled, input:enabled");
      const count = await controls.count();
      expect(count).toBeGreaterThan(5);
      for (let index = 0; index < count; index++) {
        await page.keyboard.press("Tab");
        await expect(controls.nth(index)).toBeFocused();
        await expect(controls.nth(index)).toBeInViewport({ ratio: 1 });
      }

      await dialog.getByRole("button", { name: panel.close }).press("Enter");
      await expect(dialog).toHaveCount(0);
      await expect(trigger).toBeFocused();

      await trigger.press("Enter");
      await page.keyboard.press("Escape");
      await expect(dialog).toHaveCount(0);
      await expect(trigger).toBeFocused();

      await trigger.press("Enter");
      await page.getByRole("heading", { name: "FinSim Cockpit" }).click();
      await expect(dialog).toHaveCount(0);
    });
  }
}
