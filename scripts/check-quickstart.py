#!/usr/bin/env python3
"""Follow the local path of the built Quickstart page, from the clone to the reset.

Every Bash block of the page runs as it is displayed, in one shell and in its order. The clone comes
from the last commit of this checkout. The payment must end with one debit and one credit, and with
the balances that the page promises.
"""

import json
import os
import subprocess
import sys
import tempfile
from html.parser import HTMLParser
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PAGE = ROOT / "site/out/quickstart/index.html"
SECTIONS = ("setup", "scenario", "local")
REPOSITORY = "https://github.com/mhnuk2007/finsim.git"
# A project of its own: the reset must not delete the database of a developer's stack.
PROJECT = "finsim-quickstart-check"


class Blocks(HTMLParser):
    """The code blocks of the local path, without those for PowerShell."""

    def __init__(self, text):
        super().__init__()
        self.section = self.heading = self.tag = None
        self.found = []
        self.feed(text)

    def handle_starttag(self, tag, attrs):
        if tag == "section":
            self.section, self.heading = dict(attrs).get("id"), None
        elif tag in ("h2", "h3"):
            self.tag, self.heading = tag, ""
        elif tag == "pre":
            self.tag = tag
            if self.section in SECTIONS and self.heading != "PowerShell":
                self.found.append("")

    def handle_endtag(self, tag):
        if tag == self.tag:
            self.tag = None

    def handle_data(self, data):
        if self.tag in ("h2", "h3"):
            self.heading += data
        elif self.tag == "pre" and self.section in SECTIONS and self.heading != "PowerShell":
            self.found[-1] += data


class Shell:
    """One Bash session, which ends at the first command that fails."""

    def __init__(self, folder):
        self.folder = folder
        settings = {
            "COMPOSE_PROJECT_NAME": PROJECT,
            "GIT_CONFIG_COUNT": "1",
            "GIT_CONFIG_KEY_0": f"url.{ROOT}.insteadOf",
            "GIT_CONFIG_VALUE_0": REPOSITORY,
        }
        environment = {k: v for k, v in os.environ.items() if k != "FINSIM_URL"} | settings
        self.process = subprocess.Popen(
            ["bash", "--noprofile", "--norc", "-e"],
            cwd=folder, env=environment, text=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
        )

    def run(self, code, answer):
        for name, text in (("block", code), ("answer", answer)):
            (self.folder / name).write_text(text + "\n", encoding="utf-8")
        block, typed, output = (self.folder / name for name in ("block", "answer", "output"))
        self.process.stdin.write(f"source '{block}' < '{typed}' > '{output}'\necho done\n")
        self.process.stdin.flush()
        finished = self.process.stdout.readline() == "done\n"
        printed = output.read_text(encoding="utf-8")
        print(printed, flush=True)
        if not finished:
            raise AssertionError(f"A command of this block failed:\n{code}")
        return printed


def json_objects(text):
    decoder, found, at = json.JSONDecoder(), [], text.find("{")
    while at >= 0:
        try:
            value, end = decoder.raw_decode(text, at)
            found.append(value)
        except json.JSONDecodeError:
            end = at + 1
        at = text.find("{", end)
    return found


def require(what, actual, expected):
    if actual != expected:
        raise AssertionError(f"{what}: {actual}, not {expected}")


def check(answers):
    payments = [a for a in answers if "transactionId" in a and "state" in a]
    require("States after the transfer, the resolution and the replay",
            [p["state"] for p in payments], ["UNKNOWN", "COMPLETED", "COMPLETED"])
    require("Transactions", len({p["transactionId"] for p in payments}), 1)

    traces = [a["events"] for a in answers if "events" in a]
    calls = [[e["stage"] for e in trace if e["kind"] == "OUTBOUND_CALL"] for trace in traces]
    require("Traces", len(calls), 2)
    require("Status lookups before and after the resolution",
            [[stage for stage in stages if stage.startswith("query_")] for stages in calls],
            [[], ["query_debit", "query_credit"]])
    legs = [(e.get("request") or {}).get("direction") for e in traces[1] if e["kind"] == "OUTBOUND_CALL"]
    require("Payment legs sent", [leg for leg in legs if leg], ["DEBIT", "CREDIT"])

    balances = [a for a in answers if "ACC-1" in a]
    pairs = [(a["ACC-1"], b["ACC-2"]) for a, b in zip(balances[::2], balances[1::2])]
    require("Sender and recipient after the resolution, the replay and the reset",
            pairs, [("950.00", "150.00"), ("950.00", "150.00"), ("1000.00", "100.00")])


def main():
    if not PAGE.exists():
        sys.exit("Build the site before following its Quickstart")
    blocks = Blocks(PAGE.read_text(encoding="utf-8")).found
    answers = []
    with tempfile.TemporaryDirectory(prefix="finsim-quickstart-", ignore_cleanup_errors=True) as folder:
        shell = Shell(Path(folder))
        try:
            for code in blocks:
                print("\n".join(f"$ {line}" for line in code.splitlines()), flush=True)
                payments = [a["transactionId"] for a in answers if "transactionId" in a]
                answers += json_objects(shell.run(code, payments[-1] if payments else ""))
        finally:
            shell.process.stdin.close()
            shell.process.wait()
            subprocess.run(
                ["docker", "compose", "--project-name", PROJECT, "down", "--volumes"], cwd=ROOT, check=True
            )
    check(answers)
    print(f"Followed {len(blocks)} blocks of the Quickstart, from the clone to the reset")


if __name__ == "__main__":
    main()
