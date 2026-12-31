#!/usr/bin/env bash
# Derives the immutable content-versioned PostgreSQL image tag directly from infra/postgres/Dockerfile
# (e.g., `17-bigm-v1.2-20261118`). Updating PostgreSQL major version or PG_BIGM_VERSION automatically
# produces a new tag, triggering CI rebuilds without affecting older pinned deployment bundles.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DOCKERFILE="${1:-${SCRIPT_DIR}/../infra/postgres/Dockerfile}"

PG_MAJOR="$(grep -E '^FROM[[:space:]]+postgres:' "${DOCKERFILE}" | head -n 1 | sed -E 's/^FROM[[:space:]]+postgres:([0-9]+).*/\1/')"
BIGM_VER="$(grep -E '^ARG[[:space:]]+PG_BIGM_VERSION=' "${DOCKERFILE}" | head -n 1 | sed -E 's/^ARG[[:space:]]+PG_BIGM_VERSION=([^[:space:]]+).*/\1/')"

if [[ -z "${PG_MAJOR}" || -z "${BIGM_VER}" ]]; then
  echo "Failed to parse postgres major version or PG_BIGM_VERSION from ${DOCKERFILE}" >&2
  exit 1
fi

echo "${PG_MAJOR}-bigm-${BIGM_VER}"
