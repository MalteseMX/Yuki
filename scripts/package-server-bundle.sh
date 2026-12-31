#!/usr/bin/env bash
# Package a self-contained Yuki server deployment bundle (.tar.gz + .zip) pinned to a release tag.
# Users extract the archive on a Linux server, run `./scripts/init-env.sh`, and run `docker compose up -d`.
#
# Usage:
#   ./scripts/package-server-bundle.sh <tag> [output-dir] [ghcr-owner] [web-tag] [admin-tag]
# Example:
#   ./scripts/package-server-bundle.sh server-v1.0.0 ./dist maltesemx latest latest
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <tag> [output-dir] [ghcr-owner] [web-tag] [admin-tag]" >&2
  exit 1
fi

RAW_TAG="$1"
OUT_DIR="${2:-./dist}"
OWNER="$(echo "${3:-maltesemx}" | tr '[:upper:]' '[:lower:]')"
WEB_TAG="${4:-latest}"
ADMIN_TAG="${5:-latest}"

# Normalize `server-v1.2.0` or `v1.2.0` -> IMAGE_TAG=`1.2.0`, DISPLAY_TAG=`v1.2.0`
IMAGE_TAG="${RAW_TAG#server-}"
IMAGE_TAG="${IMAGE_TAG#v}"
DISPLAY_TAG="v${IMAGE_TAG}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
POSTGRES_TAG="$(bash "${SCRIPT_DIR}/resolve-postgres-tag.sh" "${ROOT_DIR}/infra/postgres/Dockerfile")"

mkdir -p "${OUT_DIR}"
OUT_DIR="$(cd "${OUT_DIR}" && pwd)"

BUNDLE_NAME="yuki-server-${DISPLAY_TAG}"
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
node - "${ROOT_DIR}/docker-compose.yaml" "${STAGE}/docker-compose.yaml" "${STAGE}/scripts/init-env.sh" "${STAGE}/.env.example" "${OWNER}" "${IMAGE_TAG}" "${POSTGRES_TAG}" "${WEB_TAG}" "${ADMIN_TAG}" <<'NODE'
const fs = require('node:fs');

const [
  srcCompose,
  dstCompose,
  initEnvPath,
  envExamplePath,
  owner,
  imageTag,
  postgresTag,
  webTag,
  adminTag,
] = process.argv.slice(2);

// 1. Strip `build:` blocks from service definitions and pin image owner + component tags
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

  const updated = line
    .replace(/ghcr\.io\/maltesemx\//g, `ghcr.io/${owner}/`)
    .replace(/\$\{YUKI_IMAGE_TAG:-latest\}/g, `\${YUKI_IMAGE_TAG:-${imageTag}}`)
    .replace(/\$\{YUKI_WEB_TAG:-latest\}/g, `\${YUKI_WEB_TAG:-${webTag}}`)
    .replace(/\$\{YUKI_ADMIN_TAG:-latest\}/g, `\${YUKI_ADMIN_TAG:-${adminTag}}`)
    .replace(/\$\{YUKI_POSTGRES_TAG:-[^}]+\}/g, `\${YUKI_POSTGRES_TAG:-${postgresTag}}`);
  outLines.push(updated);
}

fs.writeFileSync(dstCompose, outLines.join('\n') + '\n', 'utf8');

// 2. Pin default tags in scripts/init-env.sh
const initEnv = fs
  .readFileSync(initEnvPath, 'utf8')
  .replace(/\$\{DEFAULT_IMAGE_TAG:-latest\}/g, `\${DEFAULT_IMAGE_TAG:-${imageTag}}`)
  .replace(/\$\{DEFAULT_WEB_TAG:-latest\}/g, `\${DEFAULT_WEB_TAG:-${webTag}}`)
  .replace(/\$\{DEFAULT_ADMIN_TAG:-latest\}/g, `\${DEFAULT_ADMIN_TAG:-${adminTag}}`)
  .replace(/\$\{DEFAULT_POSTGRES_TAG:-[^}]+\}/g, `\${DEFAULT_POSTGRES_TAG:-${postgresTag}}`);
fs.writeFileSync(initEnvPath, initEnv, 'utf8');

// 3. Pin default tags in .env.example
const envExample = fs
  .readFileSync(envExamplePath, 'utf8')
  .replace(/^YUKI_IMAGE_TAG=.*$/m, `YUKI_IMAGE_TAG=${imageTag}`)
  .replace(/^YUKI_WEB_TAG=.*$/m, `YUKI_WEB_TAG=${webTag}`)
  .replace(/^YUKI_ADMIN_TAG=.*$/m, `YUKI_ADMIN_TAG=${adminTag}`)
  .replace(/^YUKI_POSTGRES_TAG=.*$/m, `YUKI_POSTGRES_TAG=${postgresTag}`);
fs.writeFileSync(envExamplePath, envExample, 'utf8');
NODE

cat > "${STAGE}/DEPLOY.md" <<EOF
# Yuki Server Deployment Bundle (${DISPLAY_TAG})

This archive contains everything required to run the full Yuki stack with prebuilt GHCR images:
- Backend services (\`api\`, \`worker\`, \`js-runtime\`, \`browser-gateway\`): \`${IMAGE_TAG}\`
- Web client (\`yuki-web\`): \`${WEB_TAG}\`
- Admin console (\`yuki-admin\`): \`${ADMIN_TAG}\`
- PostgreSQL (\`yuki-postgres\`): \`${POSTGRES_TAG}\`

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
