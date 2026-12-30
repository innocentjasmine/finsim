#!/usr/bin/env python3
"""Verify the edge Caddy redirect for /cockpit preserves query parameters."""

import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CONTAINER = "finsim-edge-redirect-check"
BASE = "http://127.0.0.1:18082"


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def location(path):
    opener = urllib.request.build_opener(NoRedirect)
    try:
        with opener.open(BASE + path, timeout=5) as response:
            return response.status, response.headers.get("Location")
    except urllib.error.HTTPError as error:
        return error.code, error.headers.get("Location")


def main():
    subprocess.run(["docker", "rm", "-f", CONTAINER], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    subprocess.run(
        [
            "docker", "run", "-d", "--name", CONTAINER,
            "-p", "127.0.0.1:18082:80",
            "-e", "DOMAIN_NAME=:80",
            "-v", f"{ROOT / 'deploy/caddy/Caddyfile'}:/etc/caddy/Caddyfile:ro",
            "caddy:2-alpine",
        ],
        check=True,
        stdout=subprocess.DEVNULL,
    )
    try:
        deadline = time.time() + 30
        while True:
            try:
                status, loc = location("/cockpit?scenario=demo&tab=trace")
                break
            except OSError:
                if time.time() > deadline:
                    raise
                time.sleep(0.5)
        assert status == 308, (status, loc)
        assert loc == "/cockpit/?scenario=demo&tab=trace", loc
        status, loc = location("/cockpit")
        assert status == 308, (status, loc)
        assert loc == "/cockpit/", loc
    finally:
        subprocess.run(["docker", "rm", "-f", CONTAINER], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    print("PASS: /cockpit redirect preserves query parameters and bare path stays clean")
    return 0


if __name__ == "__main__":
    sys.exit(main())
