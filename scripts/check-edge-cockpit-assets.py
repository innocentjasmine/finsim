#!/usr/bin/env python3
"""Verify missing Cockpit bundles are excluded from the immutable SPA fallback."""

import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CONTAINER = "finsim-edge-assets-check"
BASE = "http://127.0.0.1:18083"


def fetch(path):
    try:
        with urllib.request.urlopen(BASE + path, timeout=5) as response:
            return response.status, response.headers.get("Cache-Control", ""), response.read().decode()
    except urllib.error.HTTPError as error:
        return error.code, error.headers.get("Cache-Control", ""), error.read().decode(errors="replace")


def main():
    with tempfile.TemporaryDirectory() as tmp:
        srv = Path(tmp)
        (srv / "assets").mkdir()
        (srv / "index.html").write_text("<html>cockpit</html>")
        (srv / "assets" / "app.js").write_text("console.log('cockpit')")
        subprocess.run(["docker", "rm", "-f", CONTAINER], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        subprocess.run(
            [
                "docker", "run", "-d", "--name", CONTAINER,
                "-p", "127.0.0.1:18083:80",
                "-v", f"{ROOT / 'web/Caddyfile'}:/etc/caddy/Caddyfile:ro",
                "-v", f"{srv}:/srv:ro",
                "caddy:2-alpine",
            ],
            check=True,
            stdout=subprocess.DEVNULL,
        )
        try:
            deadline = time.time() + 30
            while True:
                try:
                    status, cache, body = fetch("/assets/missing.js")
                    break
                except OSError:
                    if time.time() > deadline:
                        raise
                    time.sleep(0.5)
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
        finally:
            subprocess.run(["docker", "rm", "-f", CONTAINER], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    print("PASS: missing bundle 404 without immutable, existing asset immutable, SPA route falls back")
    return 0


if __name__ == "__main__":
    sys.exit(main())
