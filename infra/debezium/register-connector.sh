#!/usr/bin/env bash
# Idempotently register or update the Debezium PostgreSQL Outbox connector.
# Run after Flyway V1__init.sql has created public.outbox_events and public.debezium_heartbeat.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CONNECT_URL="${DEBEZIUM_CONNECT_URL:-http://localhost:8083}"
CONNECTOR_NAME="${DEBEZIUM_CONNECTOR_NAME:-yuki-outbox-connector}"
CONFIG_FILE="${SCRIPT_DIR}/outbox-connector.json"

echo "Waiting for Debezium Connect at ${CONNECT_URL}..."
for _ in $(seq 1 30); do
  if curl -fsS "${CONNECT_URL}/connectors" >/dev/null 2>&1; then
    break
  fi
  sleep 2
done

echo "Registering connector ${CONNECTOR_NAME}..."
curl -fsS -X PUT \
  -H "Content-Type: application/json" \
  --data @"${CONFIG_FILE}" \
  "${CONNECT_URL}/connectors/${CONNECTOR_NAME}/config"
echo
echo "Connector ${CONNECTOR_NAME} registered successfully."
