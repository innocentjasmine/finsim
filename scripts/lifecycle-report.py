"""Validate the complete #323 matrix and summarize nearest-rank latencies."""
import csv
import math
import sys
from collections import defaultdict
from pathlib import Path
from statistics import mean


def percentile(values, fraction):
    return sorted(values)[math.ceil(len(values) * fraction) - 1]


def summarize(directory):
    metadata = (directory / "environment.txt").read_text().splitlines()[0]
    count = int(metadata.split("samples=")[1])
    groups = defaultdict(dict)
    with (directory / "samples.csv").open(newline="") as source:
        for row in csv.DictReader(source):
            size, batch, i = (int(row[k]) for k in ("accounts", "batch", "iteration"))
            op = row["operation"]
            key = size, batch, op
            if not 1 <= i <= count or i in groups[key]:
                raise ValueError(f"Invalid or repeated sample: {key} #{i}")
            entries = math.ceil(size / batch) if batch else 1
            postings = 0 if op == "capture" else size + entries
            if int(row["v9_calls"]) != postings:
                raise ValueError(f"Unexpected deferred checks: {key} #{i} {row}")
            if any(int(row[k]) <= 0 for k in ("elapsed_ns", "sql_calls", "commits", "commit_ns")):
                raise ValueError(f"Incomplete measurement: {row}")
            groups[key][i] = row
    output = []
    for size in (2, 100, 500, 1000):
        for batch in (0, 50, 100, 250):
            for op in ("reset", "capture", "restore"):
                rows = groups.pop((size, batch, op)).values()
                if len(rows) != count:
                    raise ValueError(f"Incomplete group: {size} {batch} {op}")
                timings = [int(r["elapsed_ns"]) / 1e6 for r in rows]
                values = [percentile(timings, q) for q in (0.50, 0.95)]
                values.extend((mean(int(r["sql_calls"]) for r in rows),
                               mean(int(r["commit_ns"]) for r in rows) / 1e6,
                               mean(float(r["v9_ms"]) for r in rows)))
                output.append([size, batch, op, count, *(f"{v:.3f}" for v in values)])
    if groups:
        raise ValueError(f"Unknown groups: {list(groups)}")
    with (directory / "summary.csv").open("w", newline="") as target:
        writer = csv.writer(target, lineterminator="\n")
        writer.writerow(["accounts", "batch", "operation", "samples", "p50_ms", "p95_ms",
                         "mean_sql_calls", "mean_commit_ms", "mean_v9_ms"])
        writer.writerows(output)
    print(f"Validated {len(output) * count} samples in {directory}")
    print("Lock wait log lines:", len((directory / "lock-waits.log").read_text().splitlines()))


if __name__ == "__main__":
    summarize(Path(sys.argv[1]))
