#!/usr/bin/env bash
# Synchronize Yuki release version across Mobile (Expo), Desktop (Tauri v2), and Web packages.
# Usage:
#   ./scripts/bump-version.sh 0.1.0 [--no-bump-code] [--dry-run]
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <semver> [--no-bump-code] [--dry-run]" >&2
  echo "Example: $0 0.1.0" >&2
  exit 1
fi

RAW_VERSION="$1"
shift
VERSION="${RAW_VERSION#v}"
BUMP_CODE="true"
DRY_RUN="false"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --no-bump-code)
      BUMP_CODE="false"
      shift
      ;;
    --dry-run)
      DRY_RUN="true"
      shift
      ;;
    -h|--help)
      echo "Usage: $0 <semver> [--no-bump-code] [--dry-run]"
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

if ! [[ "${VERSION}" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]]; then
  echo "Error: invalid SemVer '${RAW_VERSION}' (expected e.g. 0.1.0 or 1.0.0-rc.1)" >&2
  exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

if ! command -v node >/dev/null 2>&1; then
  echo "Error: node is required to update version manifests." >&2
  exit 1
fi

node - "${ROOT_DIR}" "${VERSION}" "${BUMP_CODE}" "${DRY_RUN}" <<'NODE'
const fs = require('node:fs');
const path = require('node:path');

const [rootDir, version, bumpCodeStr, dryRunStr] = process.argv.slice(2);
const bumpCode = bumpCodeStr === 'true';
const dryRun = dryRunStr === 'true';

function writeIfNeeded(relPath, nextContent) {
  const fullPath = path.join(rootDir, relPath);
  if (dryRun) {
    console.log(`[dry-run] would update ${relPath}`);
    return;
  }
  fs.writeFileSync(fullPath, nextContent, 'utf8');
  console.log(`Updated ${relPath}`);
}

function updateJson(relPath, mutator) {
  const fullPath = path.join(rootDir, relPath);
  const raw = fs.readFileSync(fullPath, 'utf8');
  const eol = raw.includes('\r\n') ? '\r\n' : '\n';
  const data = JSON.parse(raw);
  mutator(data);
  const serialized = JSON.stringify(data, null, 2).replace(/\n/g, eol) + eol;
  writeIfNeeded(relPath, serialized);
}

// 1. Mobile App (Expo)
let nextVersionCode = null;
updateJson('frontend/app/app.json', (cfg) => {
  cfg.expo = cfg.expo || {};
  cfg.expo.version = version;
  cfg.expo.android = cfg.expo.android || {};
  const currentCode = Number.isInteger(cfg.expo.android.versionCode) ? cfg.expo.android.versionCode : 0;
  nextVersionCode = bumpCode ? currentCode + 1 : Math.max(1, currentCode);
  cfg.expo.android.versionCode = nextVersionCode;
  cfg.expo.ios = cfg.expo.ios || {};
  cfg.expo.ios.buildNumber = String(nextVersionCode);
});

// 2. Desktop Tauri v2 config & package manifests
updateJson('frontend/desktop/src-tauri/tauri.conf.json', (cfg) => {
  cfg.version = version;
});
updateJson('frontend/desktop/package.json', (pkg) => {
  pkg.version = version;
});
updateJson('frontend/web/package.json', (pkg) => {
  pkg.version = version;
});
updateJson('frontend/shared/package.json', (pkg) => {
  pkg.version = version;
});

// 3. Desktop Cargo.toml ([package] section only)
{
  const relPath = 'frontend/desktop/src-tauri/Cargo.toml';
  const fullPath = path.join(rootDir, relPath);
  const raw = fs.readFileSync(fullPath, 'utf8');
  const eol = raw.includes('\r\n') ? '\r\n' : '\n';
  const lines = raw.split(/\r?\n/);
  let inPackage = false;
  let replaced = false;
  for (let i = 0; i < lines.length; i++) {
    const trimmed = lines[i].trim();
    if (trimmed.startsWith('[')) {
      inPackage = trimmed === '[package]';
      continue;
    }
    if (inPackage && /^version\s*=\s*"[^"]*"/.test(trimmed)) {
      lines[i] = `version = "${version}"`;
      replaced = true;
      break;
    }
  }
  if (!replaced) {
    throw new Error(`Could not locate [package] version in ${relPath}`);
  }
  writeIfNeeded(relPath, lines.join(eol));
}

console.log(`\nVersion synchronized to ${version} (Android versionCode / iOS buildNumber: ${nextVersionCode}).`);
if (!dryRun) {
  console.log('\nNext steps:');
  console.log('  cargo check --manifest-path frontend/desktop/src-tauri/Cargo.toml   # refresh Cargo.lock if version changed');
  console.log(`  git add frontend/ && git commit -m "chore(release): bump version to v${version}"`);
  console.log(`  git tag -a v${version} -m "Release v${version}"`);
  console.log(`  git push origin main v${version}`);
}
NODE
