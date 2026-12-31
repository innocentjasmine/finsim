import { expect, test, type Page } from "@playwright/test";

/** The texts a screen reader reads out by itself. */
const announcements = (page: Page, text: RegExp) =>
  page.locator('[role="alert"], [aria-live="polite"]').filter({ hasText: text });

test("a payment is sent, lost and resolved by keyboard, and told in words", async ({ page }) => {
  await page.goto("/?mode=demo&tab=workbench");
  await expect(page.getByRole("group", { name: "Connection mode" })).toMatchAriaSnapshot(`
    - group "Connection mode":
      - button "Demo Mode" [pressed]
      - button "Live API"
  `);

  const graph = page.getByRole("application", { name: "Network graph" });
  await expect(graph).toHaveAccessibleDescription(
    "The FinSim Switch connects bank-a, bank-b. No transfer is shown.",
  );
  await expect(graph.getByRole("button", { name: "+ Inject TIMEOUT for bank-a" })).toBeVisible();
  await expect(graph.locator(".react-flow__node[tabindex], .react-flow__edge[tabindex]")).toHaveCount(0);

  await page.getByRole("button", { name: "Lost Ack After Processing ($50)" }).press("Enter");
  await page.getByRole("button", { name: "Run Preset" }).press("Enter");
  await expect(graph).toHaveAccessibleDescription(
    /is for USD 50\.00 from bank-a ACC-1 to bank-b ACC-2\. State: UNKNOWN\. bank-a: DEBIT OK\. bank-b: CREDIT TIMEOUT\. Recovery is pending: the credit at bank-b must be confirmed\.$/,
  );
  await expect(announcements(page, /UNKNOWN/)).toHaveCount(1);

  await page.getByRole("button", { name: "Resolve Transfer" }).press("Enter");
  await expect(graph).toHaveAccessibleDescription(/State: COMPLETED\. bank-a: DEBIT OK\. bank-b: RESOLVED\.$/);
  await expect(announcements(page, /resolved \(COMPLETED\)/)).toHaveCount(1);
});

test("a failed action is shown twice and announced once", async ({ page }) => {
  await page.goto("/?mode=demo&tab=workbench");
  await page.getByLabel("Amount").fill("-1");
  await page.getByRole("button", { name: "Send Transfer" }).press("Enter");
  const alert = page.getByRole("alert");
  await expect(alert).toBeVisible();
  const message = (await alert.innerText()).trim();
  await expect(page.getByText(message, { exact: true })).toHaveCount(2);
  await expect(page.locator('[aria-live="polite"]').filter({ hasText: message })).toHaveCount(0);
});

// 683px is a 1366px window at 200% zoom.
for (const width of [320, 683, 1366]) {
  for (const theme of ["light", "dark"]) {
    test(`Tab shows each control of the Workbench whole at ${width}px, ${theme}`, async ({ page }) => {
      await page.addInitScript((value) => window.localStorage.setItem("finsim-theme", value), theme);
      await page.setViewportSize({ width, height: 700 });
      await page.goto("/?mode=demo&tab=workbench");
      await expect(page.locator("html.dark")).toHaveCount(theme === "dark" ? 1 : 0);
      await expect(page.getByRole("button", { name: /Inject TIMEOUT/ })).toHaveCount(2);

      const seen: string[] = [];
      for (;;) {
        await page.keyboard.press("Tab");
        const focused = page.locator(":focus");
        if ((await focused.count()) === 0) break;
        const name = await focused.evaluate((element) => element.outerHTML.slice(0, 160));
        if (name === seen[0]) break;
        await expect(focused, name).toBeInViewport({ ratio: 0.99 });
        const outline = await focused.evaluate((element) => getComputedStyle(element).outlineStyle);
        expect(outline, name).not.toBe("none");
        seen.push(name);
      }
      expect(seen.length).toBeGreaterThan(20);
    });
  }
}
