import { expect, test } from "@playwright/test";

const INSTANT = "2026-01-02T00:00:00.250Z";
const TRANSFER = {
  transactionId: "tx-times",
  networkId: "sandbox",
  state: "COMPLETED",
  currentStage: "credit_destination",
  reasonCode: null,
  emittedBy: null,
  pendingAction: "NONE",
  needsManualReview: false,
  from: { institutionId: "bank-a", accountReference: "ACC-1" },
  to: { institutionId: "bank-b", accountReference: "ACC-2" },
  money: { amount: "5.00", currency: "USD" },
  reference: "TIMES",
  stageHistory: [],
  provenance: "SYNTHETIC",
};
const NETWORK = { id: "sandbox", name: "Sandbox", currencies: ["USD"], memberIds: [], provenance: "SYNTHETIC" };

for (const timezoneId of ["UTC", "Asia/Karachi"]) {
  test.describe(`in a browser set to ${timezoneId}`, () => {
    test.use({ timezoneId });

    test("the header and the trace show one virtual instant alike", async ({ page }) => {
      const answers: Record<string, unknown> = {
        "/actuator/health": { status: "UP" },
        "/api/v1/clock": { virtualNow: INSTANT, baseline: INSTANT, pendingEvents: 0, controlEnabled: true },
        "/api/v1/faults": [],
        "/api/v1/networks": [NETWORK],
        "/api/v1/transfers": { items: [TRANSFER], total: 1, limit: 25, offset: 0 },
        "/api/v1/transfers/tx-times": TRANSFER,
        "/api/v1/transfers/tx-times/trace": {
          transactionId: "tx-times",
          events: [{ at: "2026-12-30T10:00:00.125Z", virtualAt: INSTANT, kind: "STAGE", stage: "created" }],
        },
      };
      await page.route(/\/(api|actuator)\//, (route) => {
        const json = answers[new URL(route.request().url()).pathname];
        return json ? route.fulfill({ json }) : route.fulfill({ status: 503, json: {} });
      });
      await page.goto("/?mode=live&tab=traces&tx=tx-times");

      await expect(page.getByTitle(`Virtual Clock: ${INSTANT}`)).toHaveText("V 2026-01-02 00:00:00.250Z");
      await expect(page.getByRole("button", { name: /Virtual/ })).toContainText("2026-01-02 00:00:00.250Z");
      await expect(page.getByTitle("Wall Clock: 2026-12-30T10:00:00.125Z")).toHaveText("W 10:00:00.125Z");
    });
  });
}
