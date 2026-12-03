#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUTPUT_DIR="$(mktemp -d "${TMPDIR:-/tmp}/tiny-ui-optional-bundle.XXXXXX")"
trap 'rm -rf "${OUTPUT_DIR}"' EXIT

cd "${ROOT_DIR}"
VITE_TINY_UI_MODULES=dict vite build --outDir "${OUTPUT_DIR}" --emptyOutDir >/dev/null

if grep -q 'modulepreload[^>]*vendor-bpmn' "${OUTPUT_DIR}/index.html"; then
  echo '[ui-optional-bundle] FAIL: BPMN vendor chunk is eagerly preloaded' >&2
  exit 1
fi

for required in 'dictType-' 'dictItem-'; do
  find "${OUTPUT_DIR}/assets" -type f -name "${required}*" | grep -q . \
    || { echo "[ui-optional-bundle] FAIL: selected Dict chunk missing: ${required}" >&2; exit 1; }
done

for excluded in 'AuthenticationAudit-' 'AuthorizationAudit-' 'ExportTask-' 'ExportTaskExamples-' 'Overview-'; do
  if find "${OUTPUT_DIR}/assets" -type f -name "${excluded}*" | grep -q .; then
    echo "[ui-optional-bundle] FAIL: excluded optional chunk remains: ${excluded}" >&2
    exit 1
  fi
done

echo '[ui-optional-bundle] PASS'
