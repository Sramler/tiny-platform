#!/usr/bin/env bash
# Explicit local PLATFORM authentication bootstrap; business role sources remain unchanged.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
: "${PLATFORM_TENANT_CODE:?Explicit platform source tenant code required}"
export DB_HOST="${DB_HOST:-127.0.0.1}" DB_PORT="${DB_PORT:-3306}" DB_USER="${DB_USER:-root}"
: "${DB_NAME:?Explicit migrated database required}" "${DB_PASSWORD:?Database password required}"
export BOOTSTRAP_SCOPE=PLATFORM
export BOOTSTRAP_USERNAME="${PLATFORM_ADMIN_USERNAME:-${E2E_PLATFORM_USERNAME:-}}"
export BOOTSTRAP_USER_CODE="${PLATFORM_ADMIN_USER_CODE:-${BOOTSTRAP_USERNAME}}"
export BOOTSTRAP_PASSWORD="${E2E_PLATFORM_PASSWORD:-}"
export BOOTSTRAP_PASSWORD_ENCODED="${PLATFORM_ADMIN_PASSWORD_BCRYPT:-}"
export BOOTSTRAP_TOTP_SECRET="${E2E_PLATFORM_TOTP_SECRET:-}"
export BOOTSTRAP_CREATE_IDENTITY="${PLATFORM_BOOTSTRAP_CREATE_IDENTITY:-false}"
export BOOTSTRAP_COMMAND_ID="${PLATFORM_BOOTSTRAP_COMMAND_ID:-$(uuidgen)}"
exec bash "${ROOT}/scripts/platform/bootstrap/run-native-authentication-bootstrap.sh"
