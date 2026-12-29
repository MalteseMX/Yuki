#!/usr/bin/env python3
"""Idempotently register or update the Debezium PostgreSQL Outbox connector."""

import json
import os
import sys
import time
import urllib.error
import urllib.request


def main() -> int:
    connect_url = os.environ.get("DEBEZIUM_CONNECT_URL", "http://debezium:8083").rstrip("/")
    connector_name = os.environ.get("DEBEZIUM_CONNECTOR_NAME", "yuki-outbox-connector")
    config_path = os.environ.get("DEBEZIUM_CONFIG_PATH", "/config/outbox-connector.json")

    pg_password = os.environ.get("POSTGRES_PASSWORD", "")
    if not pg_password:
        print("Error: POSTGRES_PASSWORD must be set", file=sys.stderr)
        return 1

    with open(config_path, "r", encoding="utf-8") as fh:
        cfg = json.load(fh)

    cfg["database.hostname"] = os.environ.get("DEBEZIUM_POSTGRES_HOST", "postgres")
    cfg["database.port"] = os.environ.get("DEBEZIUM_POSTGRES_PORT", "5432")
    cfg["database.user"] = os.environ.get("POSTGRES_USER", "yuki")
    cfg["database.password"] = pg_password
    cfg["database.dbname"] = os.environ.get("POSTGRES_DB", "yuki")

    print(f"Waiting for Debezium Connect at {connect_url}...", flush=True)
    ready = False
    for _ in range(60):
        try:
            with urllib.request.urlopen(f"{connect_url}/connectors", timeout=5) as resp:
                if 200 <= resp.status < 300:
                    ready = True
                    break
        except Exception:
            pass
        time.sleep(2)

    if not ready:
        print(f"Error: Debezium Connect at {connect_url} did not become ready in time", file=sys.stderr)
        return 1

    payload = json.dumps(cfg).encode("utf-8")
    req = urllib.request.Request(
        f"{connect_url}/connectors/{connector_name}/config",
        data=payload,
        headers={"Content-Type": "application/json"},
        method="PUT",
    )

    last_err = None
    for attempt in range(1, 11):
        try:
            with urllib.request.urlopen(req, timeout=15) as resp:
                body = resp.read().decode("utf-8", errors="replace")
                print(f"Connector {connector_name} registered (HTTP {resp.status}): {body}", flush=True)
                return 0
        except urllib.error.HTTPError as err:
            err_body = err.read().decode("utf-8", errors="replace")
            last_err = f"HTTP {err.code}: {err_body}"
            # Retry transient 409 rebalance / 5xx errors from Connect startup
            if err.code in (409, 500, 502, 503, 504):
                print(f"Attempt {attempt}/10 transient error ({err.code}); retrying...", flush=True)
                time.sleep(3)
                continue
            print(f"Failed to register connector {connector_name}: {last_err}", file=sys.stderr)
            return 1
        except Exception as err:
            last_err = str(err)
            print(f"Attempt {attempt}/10 failed ({last_err}); retrying...", flush=True)
            time.sleep(3)

    print(f"Failed to register connector {connector_name} after retries: {last_err}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
