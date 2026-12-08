#!/usr/bin/env bash
set -euo pipefail

case "${1:-preview}" in
  preview|apply) mode="${1:-preview}" ;;
  -h|--help)
    echo 'Usage: scripts/postman/sync.sh [preview|apply] [collection-directory]'
    echo 'preview regenerates, validates and previews. apply also syncs and verifies the bound collections and missing dev environment variables.'
    exit 0
    ;;
  *) echo 'Usage: scripts/postman/sync.sh [preview|apply] [collection-directory]' >&2; exit 2 ;;
esac
if (( $# > 2 )); then
  echo 'Usage: scripts/postman/sync.sh [preview|apply] [collection-directory]' >&2
  exit 2
fi

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
for dependency in java node postman; do
  if ! command -v "$dependency" >/dev/null; then
    echo "Missing required tool: $dependency" >&2
    exit 1
  fi
done

node --test scripts/postman/inventory.test.mjs scripts/postman/http-sync-verification.test.mjs \
  scripts/postman/sync-entrypoint.test.mjs scripts/postman/guide-links.test.mjs \
  scripts/postman/export-test-data.test.mjs scripts/postman/export-flow-fixture.test.mjs \
  scripts/postman/export-flow-requests.test.mjs
exec node scripts/postman/workspace.mjs "$mode" "${2:-}"
