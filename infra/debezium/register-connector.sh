#!/usr/bin/env bash
# Idempotently register or update the Debezium PostgreSQL Outbox connector.
# Run after Flyway V1__init.sql has created public.outbox_events and public.debezium_heartbeat.
# Required env: POSTGRES_PASSWORD (e.g. `set -a && source .env && set +a`).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CONNECT_URL="${DEBEZIUM_CONNECT_URL:-http://localhost:8083}"
CONNECTOR_NAME="${DEBEZIUM_CONNECTOR_NAME:-yuki-outbox-connector}"
CONFIG_FILE="${SCRIPT_DIR}/outbox-connector.json"

export DEBEZIUM_POSTGRES_HOST="${DEBEZIUM_POSTGRES_HOST:-postgres}"
export DEBEZIUM_POSTGRES_PORT="${DEBEZIUM_POSTGRES_PORT:-5432}"
export POSTGRES_USER="${POSTGRES_USER:-yuki}"
export POSTGRES_DB="${POSTGRES_DB:-yuki}"
: "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD must be set before registering the Debezium connector}"
export POSTGRES_PASSWORD

render_config() {
  if command -v python3 >/dev/null 2>&1; then
    python3 - "${CONFIG_FILE}" <<'PY'
import json, os, sys
with open(sys.argv[1], "r", encoding="utf-8") as f:
    cfg = json.load(f)
cfg["database.hostname"] = os.environ["DEBEZIUM_POSTGRES_HOST"]
cfg["database.port"] = os.environ["DEBEZIUM_POSTGRES_PORT"]
cfg["database.user"] = os.environ["POSTGRES_USER"]
cfg["database.password"] = os.environ["POSTGRES_PASSWORD"]
cfg["database.dbname"] = os.environ["POSTGRES_DB"]
json.dump(cfg, sys.stdout)
PY
  elif command -v jq >/dev/null 2>&1; then
    jq \
      --arg host "${DEBEZIUM_POSTGRES_HOST}" \
      --arg port "${DEBEZIUM_POSTGRES_PORT}" \
      --arg user "${POSTGRES_USER}" \
      --arg pass "${POSTGRES_PASSWORD}" \
      --arg db "${POSTGRES_DB}" \
      '."database.hostname" = $host
       | ."database.port" = $port
       | ."database.user" = $user
       | ."database.password" = $pass
       | ."database.dbname" = $db' \
      "${CONFIG_FILE}"
  else
    echo "Error: python3 or jq is required to render ${CONFIG_FILE}" >&2
    exit 1
  fi
}

echo "Waiting for Debezium Connect at ${CONNECT_URL}..."
for _ in $(seq 1 30); do
  if curl -fsS "${CONNECT_URL}/connectors" >/dev/null 2>&1; then
    break
  fi
  sleep 2
done

echo "Registering connector ${CONNECTOR_NAME}..."
render_config | curl -fsS -X PUT \
  --output /dev/null \
  -H "Content-Type: application/json" \
  --data-binary @- \
  "${CONNECT_URL}/connectors/${CONNECTOR_NAME}/config"
echo
echo "Connector ${CONNECTOR_NAME} registered successfully."
