#!/usr/bin/env bash
# Explicit local E2E authentication material only. Native business grants are reviewed separately.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
export DB_HOST="${E2E_DB_HOST:-${DB_HOST:-127.0.0.1}}" DB_PORT="${E2E_DB_PORT:-${DB_PORT:-3306}}"
export DB_NAME="${E2E_DB_NAME:-${DB_NAME:-}}" DB_USER="${E2E_DB_USER:-${DB_USER:-root}}" DB_PASSWORD="${E2E_DB_PASSWORD:-${DB_PASSWORD:-}}"
: "${DB_NAME:?Explicit migrated E2E database required}" "${DB_PASSWORD:?Database password required}"
prepare() {
 local scope="$1" name="$2" password="$3" tenant="$4" totp="$5"
 [[ -n "$name" ]] || return 0
 BOOTSTRAP_SCOPE="$scope" BOOTSTRAP_USERNAME="$name" BOOTSTRAP_USER_CODE="$name" \
 BOOTSTRAP_PASSWORD="$password" BOOTSTRAP_PASSWORD_ENCODED='' BOOTSTRAP_TENANT_CODE="$tenant" BOOTSTRAP_TOTP_SECRET="$totp" \
 BOOTSTRAP_CREATE_IDENTITY="${E2E_BOOTSTRAP_CREATE_IDENTITY:-false}" BOOTSTRAP_CREATE_MEMBERSHIP="${E2E_BOOTSTRAP_CREATE_MEMBERSHIP:-false}" \
 BOOTSTRAP_COMMAND_ID="$(uuidgen)" bash "${ROOT}/scripts/platform/bootstrap/run-native-authentication-bootstrap.sh"
}
: "${E2E_USERNAME:?Primary E2E identity required}" "${E2E_PASSWORD:?Explicit E2E password required}" "${E2E_TENANT_CODE:?Explicit target tenant required}"
prepare TENANT "$E2E_USERNAME" "$E2E_PASSWORD" "$E2E_TENANT_CODE" "${E2E_TOTP_SECRET:-}"
prepare TENANT "${E2E_USERNAME_BIND:-}" "${E2E_PASSWORD_BIND:-}" "${E2E_TENANT_CODE_BIND:-$E2E_TENANT_CODE}" ''
prepare TENANT "${E2E_USERNAME_READONLY:-}" "${E2E_PASSWORD_READONLY:-}" "${E2E_TENANT_CODE_READONLY:-$E2E_TENANT_CODE}" "${E2E_TOTP_SECRET_READONLY:-}"
prepare PLATFORM "${E2E_PLATFORM_USERNAME:-}" "${E2E_PLATFORM_PASSWORD:-}" '' "${E2E_PLATFORM_TOTP_SECRET:-}"
echo 'E2E exact-realm authentication prepared; no business authorization or carrier seeds were changed.'
