"""Summarize completed payment-load cells. Timing values never decide pass/fail."""
import json
import math
import statistics
import sys
from pathlib import Path


def percentiles(values):
    ordered = sorted(values)
    return {
        f"p{p}": round(ordered[math.ceil(p * len(ordered) / 100) - 1], 5)
        for p in (50, 95, 99)
    }


def variation(values):
    return {"mean": round(statistics.mean(values), 3),
            "sd": round(statistics.stdev(values), 3) if len(values) > 1 else None}


def summarize(rows, delay):
    samples = [s for r in rows for s in r["samples"]]
    leases = [lease for s in samples for lease in s["leases"]]
    n = len(samples)
    main = [s["elapsedNs"] / 1e6 for s in samples if not s["control"]]
    controls = [s["elapsedNs"] / 1e6 for s in samples if s["control"]]
    rates = [len(r["samples"]) * 1e9 / r["elapsedNs"] for r in rows]
    p95 = [percentiles([s["elapsedNs"] / 1e6 for s in r["samples"]
                        if not s["control"]])["p95"] for r in rows]
    # Capture can retain a lease across the delay. Keep the two flows separate.
    primary = [s for s in samples if not s["control"]]
    result = {
        "work": rows[0]["work"], "concurrency": rows[0]["concurrency"],
        "payments": n, "paymentsPerSecond": variation(rates),
        "primaryMs": percentiles(main), "primaryP95MsAcrossRuns": variation(p95),
        "primaryHoldMs": percentiles([sum(v["holdNs"] for v in s["leases"]) / 1e6
                                      for s in primary]),
        "primaryWaitMs": percentiles([sum(v["waitNs"] for v in s["leases"]) / 1e6
                                      for s in primary]),
        "leases": len(leases),
        "holdMs": percentiles([v["holdNs"] / 1e6 for v in leases]),
        "waitMs": percentiles([v["waitNs"] / 1e6 for v in leases]),
        "holdMsPerPayment": round(sum(v["holdNs"] for v in leases) / 1e6 / n, 4),
        "waitMsPerPayment": round(sum(v["waitNs"] for v in leases) / 1e6 / n, 4),
        "sqlPerPayment": {k: round(sum(r["sql"][k] for r in rows) / n, 4)
                          for k in ("statements", "commits", "execution_ms")},
        "heapMiB": [[round(r[k] / 2**20, 1) for k in ("heapStart", "heapEnd")] for r in rows],
        "peakUnresolved": max(r["peakUnresolved"] for r in rows),
        "maxObservedUnknownMs": round(max(s["unknownNs"] for s in samples) / 1e6, 3),
        "endUnresolved": max(r["backlog"]["unresolved"] for r in rows),
        "oldestEndMs": max(r["backlog"]["oldest_ms"] for r in rows),
    }
    if controls:
        result.update(controlPayments=len(controls), controlMs=percentiles(controls),
                      controlWaitMs=percentiles([sum(v["waitNs"] for v in s["leases"]) / 1e6
                                                 for s in samples if s["control"]]),
                      primaryLessConfiguredDelayMs=percentiles([t - delay for t in main]))
    return result


def report(folder):
    env = json.loads((folder / "environment.json").read_text())
    workloads = ("HEALTHY", "DELAY", "DUPLICATE", "RECOVERY", "CAPTURE", "CAPTURE_DELAY")
    cells = {(w, c): [] for c in (1, 8, 32) for w in workloads}
    with (folder / "samples.jsonl").open() as lines:
        for line in lines:
            row = json.loads(line)
            if len(row["samples"]) != env["plan"]["samples"]:
                raise ValueError("Incomplete sample count")
            if any(not s["leases"] for s in row["samples"]):
                raise ValueError("Missing connection samples")
            if any(row["sql"][k] is None for k in ("statements", "commits", "execution_ms")):
                raise ValueError("Missing database statistics")
            cell = cells[row["work"], row["concurrency"]]
            if row["iteration"] != len(cell) + 1:
                raise ValueError("Missing or duplicate run")
            cell.append(row)
    if any(len(rows) != env["plan"]["repeats"] for rows in cells.values()):
        raise ValueError("Incomplete workload matrix")
    results = [summarize(rows, env["delayMs"]) for rows in cells.values()]
    output = folder / "summary.json"
    output.write_text(json.dumps({"environment": env, "results": results}, indent=2) + "\n")
    print(output)


if __name__ == "__main__":
    report(Path(sys.argv[1]))
