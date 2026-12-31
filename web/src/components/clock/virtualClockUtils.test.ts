import { describe, expect, it } from "vitest";
import {
  buildValidatedAdvanceRequest,
  formatOffsetFromBaseline,
  formatVirtualTimestampCompact,
  parsePositiveIsoDurationMs,
} from "./virtualClockUtils";

describe("virtualClockUtils", () => {
  it("parses positive ISO-8601 durations and rejects zero, negative, or malformed strings", () => {
    expect(parsePositiveIsoDurationMs("PT15M")).toBe(15 * 60_000);
    expect(parsePositiveIsoDurationMs("PT1H")).toBe(3_600_000);
    expect(parsePositiveIsoDurationMs("PT24H")).toBe(86_400_000);
    expect(parsePositiveIsoDurationMs("P2DT30S")).toBe(2 * 86_400_000 + 30_000);

    expect(parsePositiveIsoDurationMs("")).toBeNull();
    expect(parsePositiveIsoDurationMs("PT0S")).toBeNull();
    expect(parsePositiveIsoDurationMs("-PT1H")).toBeNull();
    expect(parsePositiveIsoDurationMs("PT")).toBeNull();
    expect(parsePositiveIsoDurationMs("1h")).toBeNull();
  });

  it("formats compact UTC timestamps and offsets relative to baseline", () => {
    expect(formatVirtualTimestampCompact("2026-01-02T03:04:05Z")).toBe(
      "2026-01-02 03:04:05Z",
    );
    expect(formatVirtualTimestampCompact("2026-01-02T03:04:05.250Z")).toBe("2026-01-02 03:04:05.250Z");
    expect(
      formatOffsetFromBaseline("2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z"),
    ).toBeNull();
    expect(
      formatOffsetFromBaseline("2026-01-01T01:15:00Z", "2026-01-01T00:00:00Z"),
    ).toBe("+1h 15m");
    expect(
      formatOffsetFromBaseline("2026-01-03T04:00:00Z", "2026-01-01T00:00:00Z"),
    ).toBe("+2d 4h");
  });

  it("validates advanceBy and advanceTo inputs before submission", () => {
    expect(buildValidatedAdvanceRequest("advanceBy", "PT24H")).toEqual({
      request: { advanceBy: "PT24H" },
    });
    expect(buildValidatedAdvanceRequest("advanceBy", "PT0S").error).toContain("positive");

    expect(
      buildValidatedAdvanceRequest(
        "advanceTo",
        "2026-01-02T00:00:00Z",
        "2026-01-01T12:00:00Z",
      ),
    ).toEqual({
      request: { advanceTo: "2026-01-02T00:00:00.000Z" },
    });

    expect(
      buildValidatedAdvanceRequest(
        "advanceTo",
        "2026-01-01T00:00:00Z",
        "2026-01-01T12:00:00Z",
      ).error,
    ).toContain("cannot precede");
  });
});
