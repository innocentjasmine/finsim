import { test, expect } from "./fixtures";

test("starts in Demo Mode and renders the network topology", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByText("Demo Mode", { exact: true })).toBeVisible();
  await expect(page.getByText("Network Topology —", { exact: false })).toBeVisible();

  const flow = page.locator(".react-flow");
  for (const [id, label] of [
    ["bank:bank-a", "bank-a"],
    ["bank:bank-b", "bank-b"],
    ["hub", "FinSim Switch"],
  ]) {
    const node = flow.locator(`.react-flow__node[data-id="${id}"]`);
    await expect(node).toBeInViewport();
    await expect(node.getByText(label, { exact: true })).toBeVisible();
  }
  const edges = flow.locator(".react-flow__edge-path");
  await expect(edges).toHaveCount(2);
  for (const edge of await edges.all()) {
    await expect(edge).toBeVisible();
    await expect(edge).toHaveAttribute("d", /\S/);
    await expect.poll(() => edge.evaluate((path) => getComputedStyle(path).stroke))
      .not.toBe("none");
  }
});

test("draws an institution named finsim-hub beside the switch", async ({ page }) => {
  await page.goto("/?tab=network");
  await page.getByLabel("Institution ID").fill("finsim-hub");
  await page.getByRole("button", { name: "Register Institution" }).click();
  await expect(page.getByText("members: 3")).toBeVisible();
  await page.getByRole("button", { name: "Workbench", exact: true }).last().click();

  const flow = page.locator(".react-flow");
  await expect(flow.locator(".react-flow__node")).toHaveCount(4);
  await expect(flow.locator(".react-flow__edge-path")).toHaveCount(3);
  const namesake = flow.locator('.react-flow__node[data-id="bank:finsim-hub"]');
  await namesake.getByRole("button", { name: "+ Inject TIMEOUT" }).press("Enter");
  await expect(namesake.getByRole("button", { name: "Clear TIMEOUT" })).toBeVisible();
  await expect(flow.getByRole("button", { name: "Clear TIMEOUT" })).toHaveCount(1);
});

test("submits a synthetic transfer and opens its trace", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: "Send Transfer" }).click();
  await expect(page).toHaveURL(/[?&]tx=[^&]+/);
  const transactionId = new URL(page.url()).searchParams.get("tx")!;
  await expect(page.getByText("COMPLETED", { exact: true }).first()).toBeVisible();

  await page.getByRole("button", { name: "Traces", exact: true }).last().click();
  await page.getByRole("button", { name: transactionId }).click();
  await expect(page.getByText(/Execution Trace \(\d+ events\)/)).toBeVisible();
  await expect(page.getByText(transactionId, { exact: true }).last()).toBeVisible();
});

test("toggles a quick fault with the mouse and pans the graph beside the button", async ({ page }) => {
  await page.goto("/?tab=network");
  await page.getByLabel("Institution ID").fill("bank-c");
  await page.getByRole("button", { name: "Register Institution" }).click();
  await expect(page.getByText("members: 3")).toBeVisible();
  await page.getByRole("button", { name: "Workbench", exact: true }).last().click();

  const nodes = page.locator(".react-flow__node");
  await expect(nodes).toHaveCount(4);
  const bank = nodes.filter({ hasText: "bank-a" });
  const quickFault = bank.getByRole("button");
  await quickFault.click();
  await expect(quickFault).toHaveText("Clear TIMEOUT");
  await quickFault.click();
  await expect(quickFault).toHaveText("+ Inject TIMEOUT");

  const positions = () =>
    nodes.evaluateAll((all) =>
      all.map((node) => {
        const { x, y } = node.getBoundingClientRect();
        return { x: Math.round(x), y: Math.round(y) };
      }),
    );
  const before = await positions();
  const corner = (await bank.boundingBox())!;
  await page.mouse.move(corner.x + 15, corner.y + 15);
  await page.mouse.down();
  await page.mouse.move(corner.x + 55, corner.y + 45, { steps: 5 });
  await page.mouse.up();
  await expect.poll(positions).toEqual(before.map(({ x, y }) => ({ x: x + 40, y: y + 30 })));
  await expect(page.locator(".react-flow__node.selected")).toHaveCount(0);
});

test("navigates the mobile drawer and fits the topology", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/");
  const menu = page.getByRole("button", { name: "Open menu" });
  await expect(menu).toBeVisible();
  await menu.click();
  await expect(menu).toHaveAttribute("aria-expanded", "true");
  const drawer = page.getByRole("complementary", { name: "Mobile navigation" });
  await drawer.getByRole("button", { name: "Network", exact: true }).click();
  await expect(menu).toHaveAttribute("aria-expanded", "false");
  await expect(page).toHaveURL(/[?&]tab=network/);
  await menu.click();
  await drawer.getByRole("button", { name: "Workbench", exact: true }).click();
  await expect(menu).toHaveAttribute("aria-expanded", "false");
  await expect(page.locator(".react-flow__node").first()).toBeInViewport();
  await expect(page.getByRole("button", { name: "Send Transfer" })).toBeVisible();
});

test("works when browser storage is denied", async ({ page }) => {
  await page.addInitScript(() => {
    for (const key of ["localStorage", "sessionStorage"]) {
      Object.defineProperty(window, key, {
        configurable: true,
        get() {
          throw new DOMException("Storage access denied", "SecurityError");
        },
      });
    }
  });
  await page.goto("/");
  await expect(page.getByText("Demo Mode", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Send Transfer" }).click();
  await expect(page).toHaveURL(/[?&]tx=[^&]+/);
  await expect(page.getByText("COMPLETED", { exact: true }).first()).toBeVisible();
  await expect(page.getByText(/Execution Trace \(\d+ events\)/)).toBeVisible();
});

test("Reset drops a payment sent in the same browser task", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByText("bank-a:ACC-1: USD 1,000.00")).toBeVisible();
  await page.evaluate(() => {
    const click = (label: string) =>
      Array.from(document.querySelectorAll("button"))
        .find((button) => button.textContent?.trim() === label)!
        .click();
    click("Send Transfer");
    click("Reset");
  });
  await expect(page.getByText("Demo balances, faults, and history reset")).toBeVisible();
  // Longer than the 90 ms that the Demo adapter holds a request back.
  await page.waitForTimeout(500);

  await expect(page.getByText("bank-a:ACC-1: USD 1,000.00")).toBeVisible();
  await expect(page.getByText(/tx-\d{5}/)).toHaveCount(0);
  await expect(page).not.toHaveURL(/[?&]tx=/);
  await page.getByRole("button", { name: "Traces", exact: true }).last().click();
  await expect(page.getByText("No transfers recorded yet.", { exact: false })).toBeVisible();
});

test("Reset asks before it removes payments and fault rules", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: /Timeout → UNKNOWN/ }).click();
  await page.getByRole("button", { name: "Run Preset" }).click();
  await expect(page).toHaveURL(/[?&]tx=tx-00001/);
  await expect(page.getByText("bank-a:ACC-1: USD 950.00")).toBeVisible();
  await page.getByRole("button", { name: "Fault Rules" }).last().click();
  await page.getByRole("button", { name: "Inject Fault Rule" }).click();
  const noRules = page.getByText("No active faults.", { exact: false });
  await expect(noRules).toHaveCount(0);

  page.once("dialog", (dialog) => dialog.dismiss());
  await page.getByRole("button", { name: "Reset", exact: true }).click();
  await expect(page).toHaveURL(/[?&]tx=tx-00001/);
  await expect(noRules).toHaveCount(0);

  page.once("dialog", (dialog) => dialog.accept());
  await page.getByRole("button", { name: "Reset", exact: true }).click();
  await expect(noRules).toBeVisible();
  await expect(page).not.toHaveURL(/[?&]tx=/);
  await page.getByRole("button", { name: "Workbench", exact: true }).last().click();
  await expect(page.getByText("bank-a:ACC-1: USD 1,000.00")).toBeVisible();
});
