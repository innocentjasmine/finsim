import type { Page } from "@playwright/test";
import { expect, test } from "./fixtures";

const quickFaults = (page: Page) => page.locator(".react-flow").getByRole("button", { name: /TIMEOUT/ });

async function expectWithinReach(page: Page) {
  const buttons = quickFaults(page);
  await expect(buttons).toHaveCount(2);
  const inside = () =>
    page.locator(".react-flow").evaluate((flow) => {
      const frame = flow.getBoundingClientRect();
      return Array.from(flow.querySelectorAll(".react-flow__node")).every((node) => {
        const { left, right, top, bottom } = node.getBoundingClientRect();
        return left >= frame.left && right <= frame.right && top >= frame.top && bottom <= frame.bottom;
      });
    });
  await expect.poll(inside).toBe(true);
}

async function expectEasyToTouch(page: Page) {
  await expect
    .poll(async () => {
      const [first, second] = await quickFaults(page).evaluateAll((all) =>
        all.map((button) => button.getBoundingClientRect().toJSON()),
      );
      return Math.min(first.height, second.height, first.width, second.width, Math.abs(second.y - first.y) - first.height);
    })
    .toBeGreaterThanOrEqual(24);
}

const zoom = (page: Page) =>
  page.locator(".react-flow__viewport").evaluate((viewport) => new DOMMatrix(getComputedStyle(viewport).transform).a);

test("keeps both quick faults in reach from a desktop to a phone and back", async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto("/");
  await expectWithinReach(page);

  for (const viewport of [
    { width: 390, height: 844 },
    { width: 320, height: 640 },
  ]) {
    await page.setViewportSize(viewport);
    await expectWithinReach(page);
    await expectEasyToTouch(page);
  }
  await quickFaults(page).first().click();
  await expect(page.getByRole("button", { name: "Clear TIMEOUT for bank-a", exact: true })).toBeVisible();
  await page.getByRole("button", { name: "+ Inject TIMEOUT for bank-b", exact: true }).click();
  await expect(page.getByRole("button", { name: "Clear TIMEOUT for bank-b", exact: true })).toBeVisible();

  await page.setViewportSize({ width: 844, height: 390 });
  await expectWithinReach(page);
  await page.setViewportSize({ width: 1440, height: 900 });
  await expectWithinReach(page);
});

test("shows both quick faults on a phone from the start", async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 640 });
  await page.goto("/");
  await expectWithinReach(page);
  await expectEasyToTouch(page);
});

test("keeps a chosen zoom through a resize until Fit view", async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto("/");
  await expectWithinReach(page);
  const settledZoom = async () => {
    let last = -1;
    await expect.poll(async () => {
      const now = await zoom(page);
      const still = now === last;
      last = now;
      return still;
    }).toBe(true);
    return last;
  };
  const fitted = await settledZoom();
  await page.getByRole("button", { name: "Zoom Out" }).click();
  await expect.poll(() => zoom(page)).toBeLessThan(fitted);
  const chosen = await settledZoom();

  await page.setViewportSize({ width: 1200, height: 900 });
  await page.waitForTimeout(500);
  expect(await zoom(page)).toBe(chosen);

  await page.getByRole("button", { name: "Fit View" }).click();
  await expect.poll(() => zoom(page)).not.toBe(chosen);
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect.poll(() => zoom(page)).toBeCloseTo(fitted, 2);
});
