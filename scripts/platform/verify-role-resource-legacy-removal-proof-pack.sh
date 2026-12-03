#!/usr/bin/env bash
# W-Off proof pack (steps 1-3): static guards + targeted unit/integration tests.
# Step 4 (DROP role_resource) is applied by Liquibase 117 on application migrate.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT_DIR"

echo "[role-resource-removal-proof] repo root: ${ROOT_DIR}"

echo "== 1) Static guard: no legacy role_resource repository hooks or JPA join table in app sources =="
legacy_api_hits() {
  grep -RInE --include='*.java' --exclude-dir=target \
    'addRoleResourceRelation|deleteRoleResourceRelations|findRoleResourceRelationsByTenantId' \
    tiny-access-control* tiny-identity-access* tiny-tenant-management* tiny-web* tiny-platform-boot/src/main/java 2>/dev/null || true
}
join_table_hits() {
  grep -RInE --include='*.java' --exclude-dir=target \
    '@JoinTable\([^)]*role_resource' \
    tiny-access-control* tiny-identity-access* tiny-tenant-management* tiny-web* tiny-platform-boot/src/main/java 2>/dev/null || true
}
if legacy_api_hits | grep -q .; then
  legacy_api_hits
  echo "[role-resource-removal-proof] FAIL: legacy role_resource repository API still referenced" >&2
  exit 1
fi
if join_table_hits | grep -q .; then
  join_table_hits
  echo "[role-resource-removal-proof] FAIL: JPA @JoinTable role_resource still present" >&2
  exit 1
fi

echo "== 2) Targeted Maven tests: permission + bootstrap + menu RBAC =="
mvn -q -pl tiny-platform-boot -am -Dsurefire.failIfNoSpecifiedTests=false -Dpermission.signal.source=TEST test "-Dtest=TenantBaselineTemplateValidatorTest,NativeTenantBaselineExplicitGrantTest,RetiredTenantTemplateConfigurationTest,RoleServiceImplTest,SecurityUserTest,JwtTokenCustomizerTest,PermissionVersionServiceTest,UserDetailsServiceImplTest,SecurityUserAuthorityServiceTest,MenuControllerRbacIntegrationTest"

echo "== 3) Optional DB checks: set MYSQL_* or MYSQL_PASSWORD =="
if [[ -n "${MYSQL_PASSWORD:-}" || -n "${MYSQL_ROOT_PASSWORD:-}" ]]; then
  PW="${MYSQL_PASSWORD:-${MYSQL_ROOT_PASSWORD}}"
  HOST="${MYSQL_HOST:-127.0.0.1}"
  PORT="${MYSQL_PORT:-3306}"
  USER="${MYSQL_USER:-root}"
  DB="${MYSQL_DB:-tiny_web}"
  mysql -h"$HOST" -P"$PORT" -u"$USER" -p"$PW" "$DB" \
    < "$ROOT_DIR/scripts/platform/verify-role-permission-canonical-health.sql" | head -n 5
else
  echo "[role-resource-removal-proof] skip DB (no MYSQL_PASSWORD / MYSQL_ROOT_PASSWORD)"
fi

echo "[role-resource-removal-proof] PASS"
