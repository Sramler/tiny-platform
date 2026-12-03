#!/usr/bin/env bash
# Read-only, account-independent verification of existing resource/API relations.
# Usage: bash scripts/platform/verify-resource-api-dependencies.sh tiny_web [report-directory]
set -euo pipefail
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DATABASE="${1:?Explicit database name required (local dev: tiny_web)}"
REPORT_DIR="${2:-${ROOT_DIR}/output/resource-api-dependencies/$(date -u +%Y%m%dT%H%M%SZ)}"
export DB_PASSWORD="${DB_PASSWORD:-${E2E_DB_PASSWORD:-}}"
export DB_HOST="${DB_HOST:-${E2E_DB_HOST:-127.0.0.1}}"
export DB_PORT="${DB_PORT:-${E2E_DB_PORT:-3306}}"
export DB_USER="${DB_USER:-${E2E_DB_USER:-root}}"
if [[ -z "${DB_PASSWORD}" ]]; then
  echo 'DB_PASSWORD or E2E_DB_PASSWORD required' >&2
  exit 2
fi
cd "${ROOT_DIR}"
python3 scripts/platform/resource_api_dependencies.py --capture-db "${DATABASE}" --report-dir "${REPORT_DIR}"
python3 scripts/platform/resource_api_dependencies.py \
  --manifest scripts/platform/resource-api-dependencies-core.json \
  --manifest scripts/platform/resource-api-dependencies-modules.json \
  --manifest scripts/platform/resource-api-dependencies-support.json \
  --manifest scripts/platform/resource-api-dependencies-presentation.json \
  --menus "${REPORT_DIR}/resource-menu-inventory.json" \
  --actions "${REPORT_DIR}/resource-action-inventory.json" \
  --endpoints "${REPORT_DIR}/resource-endpoint-inventory.json" \
  --edges "${REPORT_DIR}/resource-edge-inventory.json" \
  --report "${REPORT_DIR}/report.json" --verify-evidence --require-complete --require-applied
printf 'Resource/API closure verified: %s\n' "${REPORT_DIR}/report.json"
