#!/usr/bin/env python3
"""Verify that the SPA fallback of the Cockpit answers neither missing bundles nor API calls."""

import json
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CONTAINER = "finsim-edge-assets-check"
API_CONTAINER = "finsim-edge-assets-check-api"
NETWORK = "finsim-edge-assets-check"
API_PATHS = ("/actuator/health", "/api/v1/networks")
BASE = "http://127.0.0.1:18083"


def fetch(path):
    try:
        with urllib.request.urlopen(BASE + path, timeout=5) as response:
            return response.status, response.headers.get("Cache-Control", ""), response.read().decode()
    except urllib.error.HTTPError as error:
        return error.code, error.headers.get("Cache-Control", ""), error.read().decode(errors="replace")


def start(name, *args):
    subprocess.run(["docker", "run", "-d", "--name", name, *args], check=True, stdout=subprocess.DEVNULL)


def start_cockpit(srv, *options):
    start(
        CONTAINER,
        *options,
        "-p", "127.0.0.1:18083:80",
        "-v", f"{ROOT / 'web/Caddyfile'}:/etc/caddy/Caddyfile:ro",
        "-v", f"{srv}:/srv:ro",
        "caddy:2-alpine",
    )


def remove(*containers):
    subprocess.run(["docker", "rm", "-f", *containers], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def remove_all():
    remove(CONTAINER, API_CONTAINER)
    subprocess.run(["docker", "network", "rm", NETWORK], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def wait_for(path, accept=lambda answer: True):
    deadline = time.time() + 30
    while True:
        try:
            answer = fetch(path)
            if accept(answer) or time.time() > deadline:
                return answer
        except OSError:
            if time.time() > deadline:
                raise
        time.sleep(0.5)


def check_api_paths(srv):
    """The container alone names the missing setting; with it set, the calls reach the API."""
    for path in API_PATHS:
        status, _, body = fetch(path)
        assert status == 502, (path, status, body)
        assert json.loads(body)["code"] == "LIVE_API_NOT_CONFIGURED", (path, body)

    remove(CONTAINER)
    subprocess.run(["docker", "network", "create", NETWORK], check=True, stdout=subprocess.DEVNULL)
    answer = '{"status":"UP"}'
    start(API_CONTAINER, "--network", NETWORK, "caddy:2-alpine",
          "caddy", "respond", "--listen", ":8080", "--body", answer)
    start_cockpit(srv, "--network", NETWORK, "-e", f"FINSIM_API_UPSTREAM={API_CONTAINER}:8080")
    for path in API_PATHS:
        status, _, body = wait_for(path, lambda found: found[0] == 200)
        assert (status, body) == (200, answer), (path, status, body)
    status, _, body = fetch("/some/spa/route")
    assert status == 200 and "cockpit" in body, (status, body)


def main():
    with tempfile.TemporaryDirectory() as tmp:
        srv = Path(tmp)
        (srv / "assets").mkdir()
        (srv / "index.html").write_text("<html>cockpit</html>")
        (srv / "assets" / "app.js").write_text("console.log('cockpit')")
        remove_all()
        try:
            start_cockpit(srv)
            status, cache, body = wait_for("/assets/missing.js")
            assert status == 404, (status, cache, body)
            assert "immutable" not in cache, cache
            assert "cockpit" not in body, body
            status, cache, body = fetch("/assets/app.js")
            assert status == 200, (status, cache, body)
            assert "immutable" in cache, cache
            status, cache, body = fetch("/some/spa/route")
            assert status == 200, (status, cache, body)
            assert "immutable" not in cache, cache
            assert "cockpit" in body, body
            check_api_paths(srv)
        finally:
            remove_all()
    print(
        "PASS: missing bundle 404 without immutable, existing asset immutable, SPA route falls back, "
        "API paths reach the upstream or name the missing setting"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
