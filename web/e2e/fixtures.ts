import { test as base, expect } from "@playwright/test";

export const test = base.extend({
  page: async ({ page }, use) => {
    const exceptions: string[] = [];
    const backendRequests: string[] = [];
    page.on("pageerror", (error) => exceptions.push(error.message));
    page.on("request", (request) => {
      const path = new URL(request.url()).pathname;
      if (path.startsWith("/api/") || path.startsWith("/actuator/")) {
        backendRequests.push(request.url());
      }
    });
    await use(page);
    expect(exceptions, "Unexpected browser exceptions").toEqual([]);
    expect(backendRequests, "Demo Mode must not call a backend").toEqual([]);
  },
});

export { expect };
