"""Loopback test fixture. The normal participant does not expose balances."""

import sys

import uvicorn

from app import app, bank


if __name__ == "__main__":
    @app.get("/sample/accounts")
    def accounts() -> dict[str, str]:
        with bank._lock:
            return {ref: str(bank._balances[ref]) for ref in ("ACC-1", "ACC-2")}

    uvicorn.run(app, host="127.0.0.1", port=int(sys.argv[1]))
