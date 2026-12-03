#!/usr/bin/env bash
# Read-only regression guard for the retired business authorization mechanisms.
# tiny-web is an independent legacy example, not a tiny-platform-boot dependency.
set -euo pipefail
cd "$(dirname "$0")/../.."
sources=()
while IFS= read -r source; do sources+=("$source"); done < <(
  rg --files tiny-* -g '*.java' | rg '/src/main/java/' | rg -v '^tiny-web/'
)
pattern='\bCodeOwnedMetadataCatalog\b|@PreAuthorize\b|@DataScope\b|FilterInvocationSecurityMetadataSource|FilterSecurityInterceptor|TenantLifecycleAccessGuard|TenantLifecycleReadPolicy|TargetTenantLifecycleReadGuard|AuthenticationAuthoritySupport|\bTrustedRiskMetadata\b|\bRoleDataScope(Item)?(Repository)?\b|validateAssignmentsBeforeGrant|replaceUserScopedRoleAssignments|replaceUserTenantRoleAssignments|shouldEnforceForScope'
if rg -n "$pattern" "${sources[@]}"; then
  echo 'FAIL: retired business authorization source remains' >&2
  exit 1
fi
if rg -n 'resolveAllowlistedReadAccess|auditAllowlistedReadAccess|resolveMatchedAuthority' \
  tiny-tenant-management-spring/src/main/java/com/tiny/platform/core/oauth/tenant/TenantContextFilter.java; then
  echo 'FAIL: lifecycle path/authority exception remains' >&2
  exit 1
fi
stale=$(rg --files --no-ignore tiny-* -g '*.class' | \
  rg '/(TenantLifecycleAccessGuard|TenantLifecycleReadPolicy|TargetTenantLifecycleReadGuard|AuthenticationAuthoritySupport|CodeOwnedMetadataCatalog|WorkflowBusinessOperationsConfiguration|TrustedRiskMetadata|RoleDataScope(Item)?(Repository)?)(\$[^/]*)?\.class$' || true)
if [[ -n "$stale" ]]; then
  echo "$stale"
  echo 'FAIL: retired compiled classes remain; clean build outputs before IDEA verification' >&2
  exit 1
fi
# Incremental Maven/IDEA builds can retain removed HTTP adapters. Check against
# current source ownership instead of maintaining a second list of retired types.
pbac_package='com/tiny/platform/accesscontrol/adapter/web/pbac'
pbac_source="tiny-access-control-web/src/main/java/$pbac_package"
if rg --files "$pbac_source" -g '*Metadata.java' | rg .; then
  echo 'FAIL: per-module HTTP Metadata adapters retired; declare executable API resource attributes instead' >&2
  exit 1
fi
if rg --files "$pbac_source" | rg '/(ScopeAdmissionAuthorizationManager|RequestCredentialAuthorizationManager|ApiResourceDeclarations|CoreApiResourceDeclarations|HttpOperationBindings|AccessControlHttpBindings|AuditHttpBindings|PlatformUserHttpBindings|SchedulingHttpBindings|TenantUserHttpBindings|WorkforceHttpBindings|RoleApprovalHttpBindings|TenantGovernanceHttpBindings|WorkflowHttpBindings)\.java$'; then
  echo 'FAIL: retired HTTP binding parsers/wrappers remain; use the executable resource-attribute directory' >&2
  exit 1
fi
shopt -s nullglob
for compiled in "tiny-access-control-web/target/classes/$pbac_package/"*.class; do
  type="${compiled##*/}"
  type="${type%%\$*}"
  type="${type%.class}"
  if [[ ! -f "$pbac_source/$type.java" ]]; then
    echo "FAIL: orphaned PBAC HTTP class: $compiled; clean tiny-access-control-web before IDEA verification" >&2
    exit 1
  fi
done
echo 'PASS: retired authorization annotations, lifecycle authority/path exceptions and compiled types absent'
echo 'Scope: main application sources; authentication protocols, business invariants and final PBAC require their own tests'
