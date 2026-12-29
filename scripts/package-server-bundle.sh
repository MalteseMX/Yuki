#!/usr/bin/env bash
# Package a self-contained Yuki server deployment bundle (.tar.gz + .zip) pinned to a release tag.
# Users extract the archive on a Linux server, run `./scripts/init-env.sh`, and run `docker compose up -d`.
#
# Usage:
#   ./scripts/package-server-bundle.sh <tag> [output-dir] [ghcr-owner]
# Example:
#   ./scripts/package-server-bundle.sh v1.0.0 ./dist maltesemx
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <tag> [output-dir] [ghcr-owner]" >&2
  exit 1
fi

TAG="$1"
OUT_DIR="${2:-./dist}"
OWNER="$(echo "${3:-maltesemx}" | tr '[:upper:]' '[:lower:]')"
IMAGE_TAG="${TAG#v}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

mkdir -p "${OUT_DIR}"
OUT_DIR="$(cd "${OUT_DIR}" && pwd)"

BUNDLE_NAME="yuki-server-${TAG}"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "${WORK_DIR}"' EXIT

STAGE="${WORK_DIR}/${BUNDLE_NAME}"
mkdir -p \
  "${STAGE}/infra/postgres" \
  "${STAGE}/infra/debezium" \
  "${STAGE}/infra/clickhouse" \
  "${STAGE}/infra/nginx" \
  "${STAGE}/infra/prometheus" \
  "${STAGE}/scripts"

cp "${ROOT_DIR}/infra/postgres/init.sql" "${STAGE}/infra/postgres/init.sql"
cp "${ROOT_DIR}/infra/debezium/outbox-connector.json" "${STAGE}/infra/debezium/outbox-connector.json"
cp "${ROOT_DIR}/infra/debezium/init-connector.py" "${STAGE}/infra/debezium/init-connector.py"
cp "${ROOT_DIR}/infra/clickhouse/init.sql" "${STAGE}/infra/clickhouse/init.sql"
cp "${ROOT_DIR}/infra/nginx/yuki.host.conf.example" "${STAGE}/infra/nginx/yuki.host.conf.example"
cp "${ROOT_DIR}/infra/prometheus/prometheus.yml" "${STAGE}/infra/prometheus/prometheus.yml"
cp "${ROOT_DIR}/scripts/init-env.sh" "${STAGE}/scripts/init-env.sh"
cp "${ROOT_DIR}/.env.example" "${STAGE}/.env.example"

chmod 0755 "${STAGE}/scripts/init-env.sh" "${STAGE}/infra/debezium/init-connector.py"

# Pin release version in packaged docker-compose.yaml (strip source-only `build:` blocks) and scripts/init-env.sh
node - "${ROOT_DIR}/docker-compose.yaml" "${STAGE}/docker-compose.yaml" "${STAGE}/scripts/init-env.sh" "${STAGE}/.env.example" "${OWNER}" "${IMAGE_TAG}" <<'NODE'
const fs = require('node:fs');

const [srcCompose, dstCompose, initEnvPath, envExamplePath, owner, imageTag] = process.argv.slice(2);

// 1. Strip `build:` blocks from service definitions and pin image owner + release tag
const composeLines = fs.readFileSync(srcCompose, 'utf8').split(/\r?\n/);
const outLines = [];
let skippingBuildIndent = -1;

for (const line of composeLines) {
  const indentMatch = line.match(/^(\s*)/);
  const indent = indentMatch ? indentMatch[1].length : 0;
  const trimmed = line.trim();

  if (skippingBuildIndent >= 0) {
    if (trimmed === '' || indent > skippingBuildIndent) {
      continue;
    }
    skippingBuildIndent = -1;
  }

  if (trimmed === 'build:') {
    skippingBuildIndent = indent;
    continue;
  }

  let updated = line
    .replace(/ghcr\.io\/maltesemx\//g, `ghcr.io/${owner}/`)
    .replace(/\$\{YUKI_IMAGE_TAG:-latest\}/g, `\${YUKI_IMAGE_TAG:-${imageTag}}`)
    .replace(/\$\{YUKI_POSTGRES_TAG:-17-bigm\}/g, `\${YUKI_POSTGRES_TAG:-${imageTag}}`);
  outLines.push(updated);
}

fs.writeFileSync(dstCompose, outLines.join('\n') + '\n', 'utf8');

// 2. Pin default tags in scripts/init-env.sh
const initEnv = fs
  .readFileSync(initEnvPath, 'utf8')
  .replace(/\$\{DEFAULT_IMAGE_TAG:-latest\}/g, `\${DEFAULT_IMAGE_TAG:-${imageTag}}`)
  .replace(/\$\{DEFAULT_POSTGRES_TAG:-17-bigm\}/g, `\${DEFAULT_POSTGRES_TAG:-${imageTag}}`);
fs.writeFileSync(initEnvPath, initEnv, 'utf8');

// 3. Pin default tag in .env.example
const envExample = fs
  .readFileSync(envExamplePath, 'utf8')
  .replace(/^YUKI_IMAGE_TAG=.*$/m, `YUKI_IMAGE_TAG=${imageTag}`);
fs.writeFileSync(envExamplePath, envExample, 'utf8');
NODE

cat > "${STAGE}/DEPLOY.md" <<EOF
# Yuki Server Deployment Bundle (${TAG})

This archive contains everything required to run the full Yuki stack (backend, web, admin, and all middleware) with prebuilt GHCR images pinned to \`${IMAGE_TAG}\`.

## Quick Start

\`\`\`bash
# 1. Generate a production .env with strong random secrets
./scripts/init-env.sh --domain yuki.example.com --admin-email admin@example.com

# 2. Start the full stack (Postgres, Redis, Kafka + topics, Debezium + connector,
#    ClickHouse, RustFS, Temporal, Neo4j, js_runtime, api, worker, browser-gateway, web, admin)
docker compose up -d

# 3. Verify all services are healthy
docker compose ps
\`\`\`

## Host Nginx Reverse Proxy

All services bind to \`127.0.0.1\` only. Copy \`infra/nginx/yuki.host.conf.example\` to your host Nginx config (e.g. \`/etc/nginx/conf.d/yuki.conf\`), set your domains and TLS certificate paths, and reload Nginx:

- Web client (with \`/api/\`, \`/api/v1/ws\`, \`/ws/\`): \`127.0.0.1:3000\`
- Admin console (with \`/api/\`): \`127.0.0.1:3001\`
- Direct API (for Mobile / Desktop clients): \`127.0.0.1:8080\`
- Browser Gateway (optional): \`127.0.0.1:8085\`
- RustFS S3 public endpoint: \`127.0.0.1:9000\`
EOF

if command -v docker >/dev/null 2>&1; then
  (
    cd "${STAGE}"
    POSTGRES_PASSWORD=pkg REDIS_PASSWORD=pkg NEO4J_PASSWORD=pkg CLICKHOUSE_PASSWORD=pkg \
    RUSTFS_ACCESS_KEY=pkg RUSTFS_SECRET_KEY=pkg RUSTFS_PUBLIC_ENDPOINT=https://s3.example.com \
    YUKI_JWT_SECRET=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef \
    YUKI_CREDENTIAL_KEY=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA= \
    YUKI_CORS_ALLOWED_ORIGINS=https://yuki.example.com \
      docker compose -f docker-compose.yaml config --quiet
  )
fi

tar -czf "${OUT_DIR}/${BUNDLE_NAME}.tar.gz" -C "${WORK_DIR}" "${BUNDLE_NAME}"
if command -v zip >/dev/null 2>&1; then
  (cd "${WORK_DIR}" && zip -qr "${OUT_DIR}/${BUNDLE_NAME}.zip" "${BUNDLE_NAME}")
elif python3 -c "import zipfile" >/dev/null 2>&1; then
  python3 - "${WORK_DIR}" "${BUNDLE_NAME}" "${OUT_DIR}/${BUNDLE_NAME}.zip" <<'PY'
import os, sys, zipfile
work_dir, bundle_name, out_zip = sys.argv[1:4]
src = os.path.join(work_dir, bundle_name)
with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED) as zf:
    for root, _, files in os.walk(src):
        for fn in sorted(files):
            full = os.path.join(root, fn)
            rel = os.path.relpath(full, work_dir)
            zf.write(full, rel)
PY
fi

echo "Packaged server bundle:"
ls -lh "${OUT_DIR}/${BUNDLE_NAME}."*
