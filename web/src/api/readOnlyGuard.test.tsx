import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { LiveApiControl } from "@/components/live/LiveApiControl";
import { MutationAlert } from "@/components/shared/MutationAlert";
import { ApiClientError } from "./client";
import {
  INITIAL_READ_ONLY_GUARD_STATE,
  formatMutationError,
  isOperatorGuardError,
  reduceReadOnlyGuardState,
} from "./readOnlyGuard";

describe("readOnlyGuard & Read-Only UX (#214)", () => {
  it("recognizes 401 and 403 ADMIN_DISABLED as operator guard errors while excluding clock guard", () => {
    expect(isOperatorGuardError(new ApiClientError(403, "ADMIN_DISABLED", "Locked"))).toBe(true);
    expect(isOperatorGuardError(new ApiClientError(401, "HTTP_401", "Unauthorized"))).toBe(true);
    expect(
      isOperatorGuardError(
        new ApiClientError(403, "SIMULATION_CONTROL_DISABLED", "Clock disabled"),
      ),
    ).toBe(false);
    expect(isOperatorGuardError(new ApiClientError(409, "RECONCILIATION_REQUIRED", "Busy"))).toBe(
      false,
    );
  });

  it("reduces guard state cleanly across guard rejection and unlocked mutation success", () => {
    const locked = reduceReadOnlyGuardState(INITIAL_READ_ONLY_GUARD_STATE, {
      type: "guard_rejected",
      status: 403,
      code: "ADMIN_DISABLED",
      message: "Disabled",
      path: "/api/v1/faults",
      hasToken: false,
    });
    expect(locked).toEqual({
      locked: true,
      tokenRejected: false,
      status: 403,
      code: "ADMIN_DISABLED",
      message: "Disabled",
      path: "/api/v1/faults",
    });

    const rejectedToken = reduceReadOnlyGuardState(locked, {
      type: "guard_rejected",
      status: 403,
      code: "ADMIN_DISABLED",
      message: "Disabled",
      path: "/api/v1/faults",
      hasToken: true,
    });
    expect(rejectedToken.tokenRejected).toBe(true);

    const unlocked = reduceReadOnlyGuardState(rejectedToken, {
      type: "mutation_succeeded",
      path: "/api/v1/faults",
      hasToken: true,
    });
    expect(unlocked).toEqual(INITIAL_READ_ONLY_GUARD_STATE);
  });

  it("formats actionable Read-Only guidance differently when token is absent vs rejected", () => {
    const err = new ApiClientError(403, "ADMIN_DISABLED", "Disabled in prod");

    const withoutToken = formatMutationError(err, "Fallback", false);
    expect(withoutToken).toContain("Read-Only Mode (403 ADMIN_DISABLED)");
    expect(withoutToken).toContain("enter an Operator Token");

    const withRejectedToken = formatMutationError(err, "Fallback", true);
    expect(withRejectedToken).toContain("403 ADMIN_DISABLED");
    expect(withRejectedToken).toContain("Operator token was rejected");
  });

  it("renders Read-Only Mode badge and masked Operator Token input in LiveApiControl", () => {
    const html = renderToStaticMarkup(
      <LiveApiControl
        apiBaseUrl="https://finsim.mhnuk2007.tech"
        operatorToken="secret-admin-token"
        health="success"
        guardState={{
          locked: true,
          tokenRejected: true,
          status: 403,
          code: "ADMIN_DISABLED",
        }}
        isOpen={true}
        onOpenChange={vi.fn()}
        onSaveConnection={vi.fn()}
        onClearToken={vi.fn()}
        onDisconnect={vi.fn()}
      />,
    );

    expect(html).toContain("Read-Only Mode");
    expect(html).toContain("Token Rejected");
    expect(html).toContain('type="password"');
    expect(html).toContain('id="live-api-operator-token"');
    expect(html).toContain("Clear");
    expect(html).toContain("Disconnect");
    expect(html).toContain("sessionStorage");
    expect(html).not.toContain("?token=");
  });

  it("renders Enter Operator Token action in MutationAlert for guarded live errors", () => {
    const html = renderToStaticMarkup(
      <MutationAlert
        message="Read-Only Mode (403 ADMIN_DISABLED): Enter an Operator Token."
        isAuthGuard={true}
        mode="live"
        onOpenLiveAuth={vi.fn()}
      />,
    );

    expect(html).toContain("Read-Only Mode (403 ADMIN_DISABLED)");
    expect(html).toContain("Enter Operator Token");
  });
});
