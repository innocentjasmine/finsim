import type { Page } from "@playwright/test";
import { expect, test } from "@playwright/test";
import { test as demoTest } from "./fixtures";

const DEMO_LINK = "/?tab=workbench&mode=demo&network=sandbox";
const LIVE_LINK = "/?tab=workbench&mode=live&network=sandbox";
const HEALTH = "**/actuator/health";

const liveControl = (page: Page) => page.getByRole("button", { name: /Configure Live API connection/ });

/** The page a visitor comes from, with one link into the Cockpit. */
async function follow(page: Page, href: string) {
  await page.route("**/from-the-site", (route) =>
    route.fulfill({ contentType: "text/html", body: `<a href="${href.replaceAll("&", "&amp;")}">Open</a>` }),
  );
  await page.goto("/from-the-site");
  await page.getByRole("link", { name: "Open" }).click();
}

async function expectDemo(page: Page) {
  await expect(page.getByRole("button", { name: "Reset", exact: true })).toBeVisible();
  await expect(liveControl(page)).toHaveCount(0);
  const query = new URL(page.url()).searchParams;
  expect([query.get("mode"), query.get("network"), query.get("tab")]).toEqual(["demo", "sandbox", "workbench"]);
}

demoTest("a Demo link stays in Demo after a reload, back and forward", async ({ page }) => {
  await follow(page, DEMO_LINK);
  await expectDemo(page);
  await page.reload();
  await expectDemo(page);
  await page.goBack();
  await expect(page.getByRole("link", { name: "Open" })).toBeVisible();
  await page.goForward();
  await expectDemo(page);
});

for (const width of [390, 1280]) {
  for (const theme of ["light", "dark"]) {
    demoTest(`shows mode and network at ${width}px in the ${theme} theme`, async ({ page }) => {
      await page.addInitScript((value) => localStorage.setItem("finsim-theme", value), theme);
      await page.setViewportSize({ width, height: 844 });
      await page.goto(DEMO_LINK);
      await expect(page.locator("html.dark")).toHaveCount(theme === "dark" ? 1 : 0);
      const header = page.getByRole("banner");
      for (const text of ["Demo Mode", "Live API", "network:", "sandbox"]) {
        await expect(header.getByText(text, { exact: true }).first()).toBeInViewport();
      }
    });
  }
}

test("a Live link says Checking until the first answer and changes nothing on the server", async ({ page }) => {
  const changes: string[] = [];
  page.on("request", (request) => {
    if (request.method() !== "GET") changes.push(`${request.method()} ${request.url()}`);
  });
  await page.route(/\/(api|actuator)\//, (route) => route.fulfill({ status: 503, json: {} }));
  const held: (() => void)[] = [];
  await page.route(HEALTH, async (route) => {
    await new Promise<void>((resolve) => held.push(resolve));
    await route.fulfill({ json: { status: "UP" } });
  });

  const back = async () => {
    await page.goBack();
    await expect(page.getByRole("link", { name: "Open" })).toBeVisible();
    await page.goForward();
  };
  for (const arrive of [() => follow(page, LIVE_LINK), () => page.reload(), back]) {
    await arrive();
    await expect(liveControl(page)).toContainText("Checking");
    await expect.poll(() => held.length).toBe(1);
    held.pop()!();
    await expect(liveControl(page)).toContainText("Connected");
    expect(new URL(page.url()).searchParams.get("mode")).toBe("live");
  }
  expect(changes).toEqual([]);
});

test("a failed health check says Unreachable until a later one succeeds", async ({ page }) => {
  await page.clock.install();
  await page.route(/\/(api|actuator)\//, (route) => route.fulfill({ status: 503, json: {} }));
  await page.goto(LIVE_LINK);
  await expect(liveControl(page)).toContainText("Unreachable");
  await page.route(HEALTH, (route) => route.fulfill({ json: { status: "UP" } }));
  await page.clock.runFor(16_000);
  await expect(liveControl(page)).toContainText("Connected");
});
