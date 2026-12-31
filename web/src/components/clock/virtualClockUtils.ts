import type { AdvanceClockRequest } from "@/api/types";

const ISO_DURATION_PATTERN =
  /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d{1,9})?)S)?)?$/;

/**
 * Parses a strictly positive ISO-8601 day/time duration (e.g. `PT15M`, `PT1H`, `P1DT12H`)
 * into whole milliseconds, or returns `null` when malformed or `<= 0`.
 */
export function parsePositiveIsoDurationMs(raw: string): number | null {
  const trimmed = raw.trim();
  if (!trimmed || trimmed === "P" || trimmed === "PT" || trimmed.endsWith("T")) {
    return null;
  }
  const match = ISO_DURATION_PATTERN.exec(trimmed);
  if (!match) {
    return null;
  }
  const days = match[1] ? Number(match[1]) : 0;
  const hours = match[2] ? Number(match[2]) : 0;
  const minutes = match[3] ? Number(match[3]) : 0;
  const seconds = match[4] ? Number(match[4]) : 0;

  if (
    !Number.isFinite(days) ||
    !Number.isFinite(hours) ||
    !Number.isFinite(minutes) ||
    !Number.isFinite(seconds)
  ) {
    return null;
  }
  const totalMs = Math.round(
    days * 86_400_000 + hours * 3_600_000 + minutes * 60_000 + seconds * 1_000,
  );
  return Number.isSafeInteger(totalMs) && totalMs > 0 ? totalMs : null;
}

/** Formats an instant compactly in UTC (`2026-01-01 00:00:00Z`), with its milliseconds if it has any. */
export function formatVirtualTimestampCompact(iso: string): string {
  const ms = Date.parse(iso);
  if (Number.isNaN(ms)) {
    return iso;
  }
  return new Date(ms).toISOString().replace("T", " ").replace(".000Z", "Z");
}

/** Formats elapsed virtual offset relative to `baseline` (e.g. `+1h 15m`, `+2d`). */
export function formatOffsetFromBaseline(
  virtualNowIso: string,
  baselineIso: string,
): string | null {
  const nowMs = Date.parse(virtualNowIso);
  const baseMs = Date.parse(baselineIso);
  if (Number.isNaN(nowMs) || Number.isNaN(baseMs)) {
    return null;
  }
  const diffMs = nowMs - baseMs;
  if (diffMs <= 0) {
    return null;
  }
  const elapsed = formatElapsed(diffMs);
  return elapsed ? `+${elapsed}` : null;
}

/** Formats a duration in its two largest units (`1h 15m`, `45s`), or `null` below one second. */
export function formatElapsed(ms: number): string | null {
  const totalSec = Math.floor(ms / 1000);
  const days = Math.floor(totalSec / 86_400);
  const hours = Math.floor((totalSec % 86_400) / 3600);
  const mins = Math.floor((totalSec % 3600) / 60);
  const secs = totalSec % 60;

  const parts: string[] = [];
  if (days > 0) parts.push(`${days}d`);
  if (hours > 0) parts.push(`${hours}h`);
  if (mins > 0) parts.push(`${mins}m`);
  if (secs > 0 && parts.length < 2) parts.push(`${secs}s`);
  return parts.length > 0 ? parts.slice(0, 2).join(" ") : null;
}

/** Validates custom advance input before dispatching to `POST /api/v1/clock/advance`. */
export function buildValidatedAdvanceRequest(
  kind: "advanceBy" | "advanceTo",
  rawValue: string,
  currentVirtualNowIso?: string,
): { request?: AdvanceClockRequest; error?: string } {
  const trimmed = rawValue.trim();
  if (!trimmed) {
    return {
      error:
        kind === "advanceBy"
          ? "Enter a positive ISO-8601 duration (e.g. PT15M, PT1H, P1D)."
          : "Enter a target ISO-8601 UTC timestamp (e.g. 2026-01-02T00:00:00Z).",
    };
  }

  if (kind === "advanceBy") {
    if (parsePositiveIsoDurationMs(trimmed) === null) {
      return {
        error: "Duration must be a strictly positive ISO-8601 string (e.g. PT30M, PT24H).",
      };
    }
    return { request: { advanceBy: trimmed } };
  }

  const targetMs = Date.parse(trimmed);
  if (Number.isNaN(targetMs)) {
    return {
      error: "Target timestamp must be a valid ISO-8601 date-time (e.g. 2026-01-02T00:00:00Z).",
    };
  }
  if (currentVirtualNowIso) {
    const currentMs = Date.parse(currentVirtualNowIso);
    if (!Number.isNaN(currentMs) && targetMs < currentMs) {
      return {
        error: `Target timestamp cannot precede virtualNow (${currentVirtualNowIso}).`,
      };
    }
  }
  return { request: { advanceTo: new Date(targetMs).toISOString() } };
}
