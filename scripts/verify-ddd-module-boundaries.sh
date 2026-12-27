#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repo_root"

fail() {
  echo "[ddd-boundary] FAIL: $*" >&2
  exit 1
}

# Active scan roots are mandatory; historical absent hosts are retirement checks only.
for active_root in tiny-identity-access-oauth-server/src/main/java tiny-identity-access-oauth-server/src/test/java tiny-export tiny-tenant-management-spring/src/main/java; do
  test -d "$active_root" || fail "Required active scan root is missing: $active_root"
done

if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-platform-boot/pom.xml; then
  fail "Boot must not depend on the compatibility host"
fi
test -f tiny-platform-boot/src/main/resources/db/changelog/db.changelog-master.yaml \
  || fail "Boot must package the Liquibase changelog"
test -f tiny-platform-migration/src/main/java/com/tiny/platform/migration/AccountPasswordMigration.java \
  || fail "Account credential migration must belong to the cross-context migration adapter"
if rg -l 'import com\.tiny\.platform\.boot\.|<artifactId>tiny-platform-boot</artifactId>' tiny-platform-migration/src tiny-platform-migration/pom.xml; then
  fail "Migration adapters must not depend on the boot assembly"
fi
if rg -l 'com\.tiny\.platform\.boot\.migration' tiny-platform-boot/src scripts/platform/bootstrap; then
  fail "Old migration implementation references must not survive relocation"
fi
while IFS= read -r migration_consumer; do
  case "$migration_consumer" in
    ./tiny-platform-boot/pom.xml|./tiny-platform-migration/pom.xml) ;;
    ./tiny-numbering/tiny-numbering-server/pom.xml)
      if grep -F '<artifactId>tiny-platform-migration</artifactId>' "$migration_consumer" | grep -qv '<scope>test</scope>'; then
        fail "Standalone numbering can use the migration adapter only in tests"
      fi
      ;;
    *) fail "Business modules must not depend on the migration adapter: $migration_consumer" ;;
  esac
done < <(find . -name pom.xml -not -path '*/target/*' -not -path '*/node_modules/*' -not -path './.local/*' -print \
  | xargs grep -l '<artifactId>tiny-platform-migration</artifactId>' || true)
if test -d tiny-platform-boot/target/classes/com/tiny/platform/boot/migration \
  && find tiny-platform-boot/target/classes/com/tiny/platform/boot/migration -name '*.class' | grep -q .; then
  fail "Retired boot migration classes remain; rebuild boot output before running"
fi
test ! -e tiny-oauth-server/src/main/resources/db/changelog/db.changelog-master.yaml \
  || fail "Liquibase changelog must not return to the compatibility host"

for moved_source in \
  application/oauth/controller/IndexController.java; do
  test -f "tiny-identity-access-web/src/main/java/com/tiny/platform/${moved_source}" \
    || fail "Identity HTTP adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/${moved_source}" \
    || fail "Identity HTTP adapter must not return to the OAuth host: ${moved_source}"
done
test ! -e tiny-identity-access-web/src/main/java/com/tiny/platform/application/oauth/controller/MessagesController.java \
  || fail "Retired OAuth sample routes must not return as annotation-authorized endpoints"
test -f tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/pbac/NativeExportDatasetCatalog.java \
  || fail "Native typed export dataset ownership must be present"
for retired_export_provider in UserDataProvider DemoExportUsageDataProvider; do
  if find tiny-export tiny-identity-access-oauth-server -path '*/src/main/java/*' -name "${retired_export_provider}.java" | grep -q .; then
    fail "Retired naked export providers must not return: ${retired_export_provider}"
  fi
done
for moved_source in \
  config/IdempotentHostConfiguration.java \
  controller/idempotent/controller/IdempotentConsoleController.java \
  controller/idempotent/controller/IdempotentMetricsController.java; do
  test -f "tiny-idempotent/tiny-idempotent-web/src/main/java/com/tiny/platform/application/${moved_source}" \
    || fail "idempotency host adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/application/${moved_source}" \
    || fail "idempotency host adapter must not return to the OAuth host: ${moved_source}"
done
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-idempotent/tiny-idempotent-web/pom.xml; then
  fail "idempotency Web adapter must not depend on the OAuth host"
fi
for moved_source in \
  AuditCsvExportSupport.java \
  AuthenticationAuditController.java \
  AuthorizationAuditController.java \
  PlatformAuthorizationAuditController.java \
  AuthorizationAuditQueryController.java \
  PlatformAuthenticationAuditController.java \
  AuthenticationAuditQueryController.java; do
  test -f "tiny-audit/tiny-audit-web/src/main/java/com/tiny/platform/application/controller/audit/${moved_source}" \
    || fail "audit HTTP adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/application/controller/audit/${moved_source}" \
    || fail "audit HTTP adapter must not return to the OAuth host: ${moved_source}"
done
test ! -e tiny-audit/tiny-audit-web/src/main/java/com/tiny/platform/application/controller/audit/security/AuthenticationAuditAccessGuard.java \
  || fail "authentication audit legacy Guard must not return"
test ! -e tiny-audit/tiny-audit-web/src/main/java/com/tiny/platform/application/controller/audit/security/AuthorizationAuditAccessGuard.java \
  || fail "authorization audit legacy Guard must not return"
if rg -n 'deleteByCreatedAtBefore|public int purge\(' \
  tiny-audit/tiny-audit-jpa/src/main/java/com/tiny/platform/infrastructure/auth/audit/repository/AuthorizationAuditLogRepository.java \
  tiny-audit/tiny-audit-spring/src/main/java/com/tiny/platform/infrastructure/auth/audit/service/AuthorizationAuditService.java; then
  fail "authorization audit retention must use the scoped PBAC command, not a global delete"
fi
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-audit/tiny-audit-web/pom.xml; then
  fail "audit Web adapter must not depend on the OAuth host"
fi
for retired_source in DataScopeController.java security/DataScopeAccessGuard.java; do
  for host in tiny-access-control-web tiny-oauth-server; do
    test ! -e "${host}/src/main/java/com/tiny/platform/application/controller/datascope/${retired_source}" \
      || fail "retired data-scope HTTP adapter must not return: ${retired_source}"
  done
done
test -f tiny-access-control-web/src/main/java/com/tiny/platform/application/controller/role/GrantConditionController.java \
  || fail "native grant-condition control plane is missing"
test ! -e tiny-workforce/tiny-workforce-web/src/main/java/com/tiny/platform/application/controller/org/security/OrganizationAccessGuard.java \
  || fail "retired organization authority guard must not return"
for moved_source in OrganizationController.java; do
  test -f "tiny-workforce/tiny-workforce-web/src/main/java/com/tiny/platform/application/controller/org/${moved_source}" \
    || fail "workforce HTTP adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/application/controller/org/${moved_source}" \
    || fail "workforce HTTP adapter must not return to the OAuth host: ${moved_source}"
done
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-workforce/tiny-workforce-web/pom.xml; then
  fail "workforce Web adapter must not depend on the OAuth host"
fi
for moved_source in \
  AsyncExecutionConfig.java ContextPropagationConfig.java CorsConfig.java \
  SpaCsrfTokenRequestHandler.java TinyPlatformJwtGrantedAuthoritiesConverter.java ClientProperties.java; do
  test -f "tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/${moved_source}" \
    || fail "OAuth server configuration missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/${moved_source}" \
    || fail "OAuth server configuration must not return to the compatibility host: ${moved_source}"
done
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-identity-access-oauth-server/pom.xml; then
  fail "OAuth server adapter must not depend on the compatibility host"
fi
for moved_source in \
  CurrentIssuerIdentifierResolver.java \
  IssuerDelegatingOAuth2AuthorizationConsentService.java \
  IssuerDelegatingOAuth2AuthorizationService.java \
  IssuerDelegatingRegisteredClientRepository.java \
  TenantPerIssuerComponentRegistry.java; do
  test -f "tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/core/oauth/multitenancy/${moved_source}" \
    || fail "OAuth tenant issuer adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/multitenancy/${moved_source}" \
    || fail "OAuth tenant issuer adapter must not return to the compatibility host: ${moved_source}"
done
for moved_source in \
  AuthorizationServerConfig.java DefaultSecurityConfig.java JwtTokenCustomizer.java \
  OAuth2DataConfig.java RegisteredClientConfig.java; do
  test -f "tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/${moved_source}" \
    || fail "OAuth server security configuration missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/${moved_source}" \
    || fail "OAuth server security configuration must not return to the compatibility host: ${moved_source}"
done
for moved_source in \
  CustomWebAuthenticationDetailsJackson3Deserializer.java JacksonConfig.java \
  MultiFactorAuthenticationTokenJackson3Deserializer.java \
  MultiFactorAuthenticationTokenJackson3Serializer.java ResourceResponseDtoMixin.java; do
  test -f "tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/jackson/${moved_source}" \
    || fail "OAuth authorization JSON adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/jackson/${moved_source}" \
    || fail "OAuth authorization JSON adapter must not return to the compatibility host: ${moved_source}"
done
for moved_source in \
  AuthorizationEndpointMfaAuthorizationManager.java AuthorizationEndpointMfaEntryPoint.java \
  MultiAuthenticationProvider.java; do
  test -f "tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/${moved_source}" \
    || fail "OAuth MFA adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/${moved_source}" \
    || fail "OAuth MFA adapter must not return to the compatibility host: ${moved_source}"
done
for moved_source in CsrfController.java LoginController.java SecurityController.java; do
  test -f "tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/core/oauth/controller/${moved_source}" \
    || fail "OAuth HTTP adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/controller/${moved_source}" \
    || fail "OAuth HTTP adapter must not return to the compatibility host: ${moved_source}"
done
for moved_source in \
  authentication/OAuth2PasswordAuthenticationProvider.java \
  authentication/OAuth2PasswordAuthenticationToken.java \
  authentication/OAuth2PasswordGrantAuthenticationToken.java \
  config/annotation/web/configurers/OAuth2Utils.java \
  web/authentication/OAuth2PasswordAuthenticationConverter.java; do
  test -f "tiny-identity-access-oauth-server/src/main/java/org/springframework/security/oauth2/server/authorization/${moved_source}" \
    || fail "OAuth password-grant adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/org/springframework/security/oauth2/server/authorization/${moved_source}" \
    || fail "OAuth password-grant adapter must not return to the compatibility host: ${moved_source}"
done
test -f tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/user/pbac/JdbcNativeAvatarCommands.java \
  || fail "native scoped avatar commands belong to Identity Management"
test ! -e tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/service/impl/AvatarServiceImpl.java \
  || fail "retired global avatar service must not return"
test -f tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/JdbcPlatformRoleApprovalExecutor.java \
  || fail "role approval facts belong to Identity Management"
test -f tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/application/controller/audit/PlatformTokenDebugController.java \
  || fail "platform token diagnostics belong to the OAuth server adapter"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/application/controller/audit/PlatformTokenDebugController.java \
  || fail "platform token diagnostics must not return to the compatibility host"
for moved_source in \
  application/config/NumberingTenantConfiguration.java \
  config/NumberingAttributeConfiguration.java; do
  test -f "tiny-numbering/tiny-numbering-platform-adapter/src/main/java/com/tiny/platform/${moved_source}" \
    || fail "platform numbering adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/${moved_source}" \
    || fail "platform numbering adapter must not return to the compatibility host: ${moved_source}"
done

if rg -q 'new DefaultNumberingRuleAdministrationService|documentNumberRuleAdministrationFacade' tiny-numbering/tiny-numbering-spring-boot-starter/src/main/java/com/tiny/platform/numbering/starter/NumberingAutoConfiguration.java; then
  fail "numbering starter must not expose a raw administration facade outside the final host PEP"
fi
if rg -q '@PreAuthorize' tiny-numbering/tiny-numbering-web/src/main/java/com/tiny/platform/numbering/web/NumberingRuleController.java; then
  fail "numbering rule HTTP admission belongs to security metadata; final authorization belongs to the application PEP"
fi

pure_java_modules=(tiny-platform-kernel tiny-identity-access tiny-tenant-management tiny-access-control)
for module in "${pure_java_modules[@]}"; do
  forbidden_import='org\.springframework|jakarta\.persistence|jakarta\.servlet|javax\.servlet'
  if grep -R -n -E "$forbidden_import" "$module/src/main/java" >/dev/null 2>&1; then
    fail "$module must remain pure Java"
  fi
  if grep -n -E '<artifactId>(spring-|jakarta\.persistence|jakarta\.servlet|hibernate-|mysql-|postgresql)' \
      "$module/pom.xml" >/dev/null 2>&1; then
    fail "$module POM contains a framework/infrastructure dependency"
  fi
done

for module in tiny-platform-kernel tiny-identity-access tiny-tenant-management tiny-access-control tiny-web-api tiny-runtime-version; do
  if grep -q '<artifactId>tiny-oauth-server</artifactId>' "$module/pom.xml"; then
    fail "$module must not depend on the legacy composition host"
  fi
done

for version_type in RuntimeVersionKey RuntimeVersionSnapshot RuntimeVersionStore JdbcRuntimeVersionStore; do
  test -f "tiny-runtime-version/src/main/java/com/tiny/platform/infrastructure/runtime/version/${version_type}.java" \
    || fail "${version_type} belongs to tiny-runtime-version"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/runtime/version/${version_type}.java" \
    || fail "${version_type} must not return to the OAuth host"
done
for web_contract in \
  exception/UnauthorizedException.java \
  response/ErrorResponse.java \
  util/ExceptionUtils.java \
  util/ResponseUtils.java; do
  test -f "tiny-web-api/src/main/java/com/tiny/platform/infrastructure/core/exception/${web_contract}" \
    || fail "${web_contract} belongs to tiny-web-api"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/exception/${web_contract}" \
    || fail "${web_contract} must not return to the OAuth host"
done
test -f tiny-web-spring-boot-starter/src/main/java/com/tiny/platform/infrastructure/core/exception/base/BaseExceptionHandler.java \
  || fail "BaseExceptionHandler belongs to tiny-web-spring-boot-starter"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/exception/base/BaseExceptionHandler.java \
  || fail "BaseExceptionHandler must not return to the OAuth host"
test -f tiny-web-spring-boot-starter/src/main/java/com/tiny/platform/infrastructure/core/exception/handler/OAuthServerExceptionHandler.java \
  || fail "shared OAuth/idempotency HTTP advice belongs to tiny-web-spring-boot-starter"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/exception/handler/OAuthServerExceptionHandler.java \
  || fail "shared HTTP advice must not return to the OAuth host"
for identity_util in PemUtils QrCodeUtil; do
  test -f "tiny-identity-access-spring/src/main/java/com/tiny/platform/infrastructure/core/util/${identity_util}.java" \
    || fail "${identity_util} belongs to Identity Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/util/${identity_util}.java" \
    || fail "${identity_util} must not return to the OAuth host"
done
for credential_type in \
  domain/UserAuthCredential.java \
  domain/UserAuthScopePolicy.java \
  repository/UserAuthCredentialRepository.java \
  repository/UserAuthScopePolicyRepository.java; do
  test -f "tiny-identity-access-jpa/src/main/java/com/tiny/platform/infrastructure/auth/user/${credential_type}" \
    || fail "${credential_type} belongs to Identity JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/${credential_type}" \
    || fail "${credential_type} must not return to the OAuth host"
done
test -f tiny-identity-access-jpa/src/main/java/com/tiny/platform/infrastructure/core/converter/JsonStringConverter.java \
  || fail "credential JSON converter belongs to Identity JPA"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/converter/JsonStringConverter.java \
  || fail "credential JSON converter must not return to the OAuth host"
for identity_contract in \
  domain/UserAuthenticationMethod.java \
  support/UserAuthenticationMethodProfile.java \
  support/UserAuthenticationMethodProfiles.java; do
  test -f "tiny-identity-access/src/main/java/com/tiny/platform/infrastructure/auth/user/${identity_contract}" \
    || fail "${identity_contract} belongs to Identity core"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/${identity_contract}" \
    || fail "${identity_contract} must not return to the OAuth host"
done
# PBAC408 retires the authentication write bridge; read-only native realm profiles remain IAM-owned.
if find tiny-* -type f -name 'UserAuthenticationBridgeWriter.java' 2>/dev/null | grep -q .; then
  fail "Retired UserAuthenticationBridgeWriter must not return in any runtime module"
fi
test -f tiny-identity-access-spring/src/main/java/com/tiny/platform/infrastructure/auth/user/service/UserAuthenticationMethodProfileService.java \
  || fail "Native exact-realm method profile reads belong to Identity Spring"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/service/UserAuthenticationMethodProfileService.java \
  || fail "Native exact-realm profile reader must not return to the OAuth host"
for native_credential_adapter in JdbcCredentialRealmVerifier JdbcCredentialTotpVerifier JdbcCredentialAuthenticationAcceptance JdbcActiveScopeCredentialAcceptance; do
  test -f "tiny-identity-access-jpa/src/main/java/com/tiny/platform/identityaccess/infrastructure/jpa/pbac/${native_credential_adapter}.java" \
    || fail "${native_credential_adapter} is the required native Identity JPA replacement"
done
for identity_entity in PlatformUserProfile TenantUser; do
  test -f "tiny-identity-access-jpa/src/main/java/com/tiny/platform/infrastructure/auth/user/domain/${identity_entity}.java" \
    || fail "${identity_entity} belongs to Identity JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/domain/${identity_entity}.java" \
    || fail "${identity_entity} must not return to the OAuth host"
done
for identity_repository in PlatformUserProfileRepository TenantUserRepository PlatformUserDetailProjection PlatformUserListProjection; do
  test -f "tiny-identity-access-jpa/src/main/java/com/tiny/platform/infrastructure/auth/user/repository/${identity_repository}.java" \
    || fail "${identity_repository} belongs to Identity JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/repository/${identity_repository}.java" \
    || fail "${identity_repository} must not return to the OAuth host"
done
test -f tiny-identity-access-spring/src/main/java/com/tiny/platform/infrastructure/auth/user/adapter/JpaIdentityScopeReader.java \
  || fail "JpaIdentityScopeReader belongs to Identity Spring"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/adapter/JpaIdentityScopeReader.java \
  || fail "JpaIdentityScopeReader must not return to the OAuth host"
test -f tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/config/LoginProtectionProperties.java \
  || fail "LoginProtectionProperties belongs to Identity Spring"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/LoginProtectionProperties.java \
  || fail "LoginProtectionProperties must not return to the OAuth host"
test -f tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/security/LoginFailurePolicy.java \
  || fail "LoginFailurePolicy belongs to Identity Spring"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/LoginFailurePolicy.java \
  || fail "LoginFailurePolicy must not return to the OAuth host"
test -f tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/security/TokenSecurityStateService.java \
  || fail "TokenSecurityStateService belongs to Identity Spring"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/TokenSecurityStateService.java \
  || fail "TokenSecurityStateService must not return to the OAuth host"
if find tiny-* -type f -name 'TotpVerificationGuard.java' 2>/dev/null | grep -q .; then
  fail "Retired TotpVerificationGuard must not return; use native realm TOTP verification"
fi
for identity_security_type in SessionTokenSecurityState TotpService; do
  test -f "tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/security/${identity_security_type}.java" \
    || fail "${identity_security_type} belongs to Identity Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/${identity_security_type}.java" \
    || fail "${identity_security_type} must not return to the OAuth host"
done
test -f tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/config/MfaProperties.java \
  || fail "MfaProperties belongs to Identity Spring"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/MfaProperties.java \
  || fail "MfaProperties must not return to the OAuth host"
for scheduling_layer in controller executor service; do
  if find "tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/infrastructure/scheduling/${scheduling_layer}" \
      -type f -name '*.java' 2>/dev/null | grep -q .; then
    fail "Scheduling ${scheduling_layer} runtime adapters must not return to the OAuth host"
  fi
done
test -f tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/TaskWorkerService.java \
  || fail "Scheduling runtime services belong to tiny-scheduling-runtime"
for workflow_layer in model repository service config; do
  if find "tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/infrastructure/workflow/${workflow_layer}" \
      -type f -name '*.java' 2>/dev/null | grep -q .; then
    fail "Workflow ${workflow_layer} implementation must not return to the OAuth host"
  fi
done
test -f tiny-workflow/tiny-workflow-jpa/src/main/java/com/tiny/platform/infrastructure/workflow/repository/ProcessModelRepository.java \
  || fail "Workflow repositories belong to tiny-workflow-jpa"
test -f tiny-workflow/tiny-workflow-spring/src/main/java/com/tiny/platform/infrastructure/workflow/service/ProcessModelService.java \
  || fail "Workflow services belong to tiny-workflow-spring"
for camunda_adapter in CamundaIdentityBridgeFilter HeaderTenantResolver TenantContext TenantResolver; do
  test -f "tiny-workflow/tiny-workflow-camunda7/src/main/java/com/tiny/platform/application/oauth/workflow/${camunda_adapter}.java" \
    || fail "${camunda_adapter} belongs to Workflow Camunda7"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/application/oauth/workflow/${camunda_adapter}.java" \
    || fail "${camunda_adapter} must not return to the OAuth host"
done
for retired_identity_adapter in CamundaIdentityProvider CamundaIdentityProviderSessionFactory CustomIdentityPlugin; do
  test ! -e "tiny-workflow/tiny-workflow-camunda7/src/main/java/com/tiny/platform/application/oauth/workflow/${retired_identity_adapter}.java" \
    || fail "Unregistered legacy identity adapter ${retired_identity_adapter} must not bypass PBAC queries"
done
for workflow_web in ProcessController ProcessDisabledFallbackController; do
  test -f "tiny-workflow/tiny-workflow-web/src/main/java/com/tiny/platform/application/oauth/workflow/${workflow_web}.java" \
    || fail "${workflow_web} belongs to Workflow Web"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/application/oauth/workflow/${workflow_web}.java" \
    || fail "${workflow_web} must not return to the OAuth host"
done
if find tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/infrastructure/export \
    -type f -name '*.java' 2>/dev/null | grep -q .; then
  fail "Export application, persistence and web adapters must not return to the OAuth host"
fi
test -f tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java \
  || fail "Native demo final object PEP belongs to Export Spring"
test -f tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/pbac/NativeExportConfiguration.java \
  || fail "Native export immutable delegation assembly belongs to Export Spring"
for retired_export_service in ExportService ExportTaskService ExportTaskCleanupScheduler DemoExportUsageService; do
  if find tiny-export -path '*/src/main/java/*' -name "${retired_export_service}.java" | grep -q .; then
    fail "Retired naked export service must not return: ${retired_export_service}"
  fi
done
test -f tiny-export/tiny-export-web/src/main/java/com/tiny/platform/infrastructure/export/web/ExportController.java \
  || fail "export HTTP adapter belongs to tiny-export-web"
if find tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/application/oauth/model \
    -type f -name '*.java' 2>/dev/null | grep -q .; then
  fail "legacy OAuth model contracts must not return to the OAuth host"
fi
if find tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/application/oauth/validation \
    -type f -name '*.java' 2>/dev/null | grep -q .; then
  fail "legacy OAuth validation contracts must not return to the OAuth host"
fi
test -f tiny-access-control-web-api/src/main/java/com/tiny/platform/application/oauth/model/ResourceResponseDto.java \
  || fail "legacy resource HTTP contract belongs to Access Control Web API"
test -f tiny-identity-access-spring/src/main/java/com/tiny/platform/infrastructure/auth/user/dto/UserCreateUpdateDto.java \
  || fail "current user HTTP contract belongs to Identity Spring"
test ! -e tiny-identity-access-web/src/main/java/com/tiny/platform/identityaccess/adapter/web/security/RoleManagementAccessGuard.java \
  || fail "retired role-management string guard must not return; use final PBAC execution"
for retired_user_contract in model/UserCreateUpdateDto.java validation/PasswordConfirm.java validation/PasswordConfirmValidator.java; do
  test ! -e "tiny-identity-access-spring/src/main/java/com/tiny/platform/application/oauth/${retired_user_contract}" \
    || fail "retired implicit-role user contract must not return: ${retired_user_contract}"
done
for access_web_layer in role resource; do
  if find "tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/application/controller/${access_web_layer}" \
      -type f -name '*.java' 2>/dev/null | grep -q .; then
    fail "${access_web_layer} HTTP adapters must not return to the OAuth host"
  fi
done
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/ApiEndpointRequirementFilter.java \
  || fail "API endpoint requirement filter must not return to the OAuth host"
test ! -e tiny-access-control-web/src/main/java/com/tiny/platform/core/oauth/security/ApiEndpointRequirementFilter.java \
  || fail "Legacy API requirement filter must be retired"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/CurrentActorResolver.java \
  || fail "CurrentActorResolver must not return to the OAuth host"
test -f tiny-identity-access-management/src/main/java/com/tiny/platform/core/oauth/security/CurrentActorResolver.java \
  || fail "CurrentActorResolver belongs to Identity Management"
if find tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/application/controller/menu \
    -type f -name '*.java' 2>/dev/null | grep -q .; then
  fail "Menu HTTP and runtime tree adapters must not return to the OAuth host"
fi
test -f tiny-access-control-web/src/main/java/com/tiny/platform/application/controller/menu/runtime/MenuRuntimeTreeService.java \
  || fail "menu runtime tree belongs to Access Control Web"
for identity_type in MultiFactorAuthenticationSessionManager; do
  test -f "tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/security/${identity_type}.java" \
    || fail "${identity_type} belongs to Identity Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/${identity_type}.java" \
    || fail "${identity_type} must not return to the OAuth host"
done
for identity_config in CustomWebAuthenticationDetailsSource FrontendProperties; do
  test -f "tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/config/${identity_config}.java" \
    || fail "${identity_config} belongs to Identity Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/${identity_config}.java" \
    || fail "${identity_config} must not return to the OAuth host"
done
for identity_service in service/SecurityService.java service/impl/SecurityServiceImpl.java; do
  test -f "tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/${identity_service}" \
    || fail "${identity_service} belongs to Identity Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/${identity_service}" \
    || fail "${identity_service} must not return to the OAuth host"
done
for login_handler in CustomLoginFailureHandler CustomLoginSuccessHandler; do
  test -f "tiny-identity-access-management/src/main/java/com/tiny/platform/core/oauth/config/${login_handler}.java" \
    || fail "${login_handler} belongs to Identity Management"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/${login_handler}.java" \
    || fail "${login_handler} must not return to the OAuth host"
done
for dict_controller in DictController PlatformDictController; do
  test -f "tiny-dict/tiny-dict-web/src/main/java/com/tiny/platform/application/controller/dict/${dict_controller}.java" \
    || fail "${dict_controller} belongs to Dict Web"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/application/controller/dict/${dict_controller}.java" \
    || fail "${dict_controller} must not return to the OAuth host"
done
for identity_dto in PlatformUserManagementDtos UserCreateUpdateDto UserRequestDto UserResponseDto; do
  test -f "tiny-identity-access-spring/src/main/java/com/tiny/platform/infrastructure/auth/user/dto/${identity_dto}.java" \
    || fail "${identity_dto} belongs to Identity Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/dto/${identity_dto}.java" \
    || fail "${identity_dto} must not return to the OAuth host"
done
for validation_type in PasswordConfirm PasswordConfirmValidator; do
  test -f "tiny-identity-access-spring/src/main/java/com/tiny/platform/infrastructure/core/validation/${validation_type}.java" \
    || fail "${validation_type} belongs to Identity Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/validation/${validation_type}.java" \
    || fail "${validation_type} must not return to the OAuth host"
done
test -f tiny-identity-access/src/main/java/com/tiny/platform/identityaccess/application/port/NativeAvatarCommands.java \
  || fail "native scoped avatar port belongs to Identity core"
test ! -e tiny-identity-access/src/main/java/com/tiny/platform/infrastructure/auth/user/service/AvatarService.java \
  || fail "retired global AvatarService must not return"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/service/AvatarService.java \
  || fail "AvatarService must not return to the OAuth host"
for identity_service in PlatformTenantUserManagementService PlatformTenantUserManagementServiceImpl; do
  test ! -e "tiny-identity-access-spring/src/main/java/com/tiny/platform/infrastructure/auth/user/service/${identity_service}.java" \
    || fail "${identity_service} is retired; stewardship requires final PBAC queries"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/service/${identity_service}.java" \
    || fail "${identity_service} must not return to the OAuth host"
done
test -f tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/user/pbac/JdbcPlatformTenantUserQueries.java \
  || fail "Platform tenant user queries require the Identity Management final PEP"
for identity_service in PlatformUserManagementService PlatformUserManagementServiceImpl UserService UserServiceImpl; do
  test -f "tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/user/service/${identity_service}.java" \
    || fail "${identity_service} belongs to Identity Management"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/service/${identity_service}.java" \
    || fail "${identity_service} must not return to the OAuth host"
done
for auth_type in AuthResolvedUser AuthUserResolutionService; do
  test -f "tiny-identity-access-management/src/main/java/com/tiny/platform/core/oauth/security/${auth_type}.java" \
    || fail "${auth_type} belongs to Identity Management"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/${auth_type}.java" \
    || fail "${auth_type} must not return to the OAuth host"
done
for role_entity in PlatformRoleAssignmentRequest RoleAssignment RoleCardinality RoleConstraintViolationLog RoleHierarchy RoleMutex RolePrerequisite; do
  test -f "tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/role/domain/${role_entity}.java" \
    || fail "${role_entity} belongs to Access Control JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/role/domain/${role_entity}.java" \
    || fail "${role_entity} must not return to the OAuth host"
  test -f "tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/role/repository/${role_entity}Repository.java" \
    || fail "${role_entity}Repository belongs to Access Control JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/role/repository/${role_entity}Repository.java" \
    || fail "${role_entity}Repository must not return to the OAuth host"
done
for scope_entity in RoleDataScope RoleDataScopeItem; do
  test ! -e "tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/datascope/domain/${scope_entity}.java" \
    || fail "${scope_entity} is retired; legacy tables are accessed only by explicit migration/reference SQL"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/datascope/domain/${scope_entity}.java" \
    || fail "${scope_entity} must not return to the OAuth host"
  test ! -e "tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/datascope/repository/${scope_entity}Repository.java" \
    || fail "${scope_entity}Repository is retired; do not register legacy data-scope JPA repositories"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/datascope/repository/${scope_entity}Repository.java" \
    || fail "${scope_entity}Repository must not return to the OAuth host"
done
for workforce_entity in OrganizationUnit UserUnit; do
  test -f "tiny-workforce/tiny-workforce-jpa/src/main/java/com/tiny/platform/infrastructure/auth/org/domain/${workforce_entity}.java" \
    || fail "${workforce_entity} belongs to Workforce JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/org/domain/${workforce_entity}.java" \
    || fail "${workforce_entity} must not return to the OAuth host"
  test -f "tiny-workforce/tiny-workforce-jpa/src/main/java/com/tiny/platform/infrastructure/auth/org/repository/${workforce_entity}Repository.java" \
    || fail "${workforce_entity}Repository belongs to Workforce JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/org/repository/${workforce_entity}Repository.java" \
    || fail "${workforce_entity}Repository must not return to the OAuth host"
done
for retired_workforce_service in OrganizationUnitService UserUnitService; do
  if find tiny-* -type f -name "${retired_workforce_service}.java" 2>/dev/null | grep -q .; then
    fail "Retired administrative authorization/write service must not return: ${retired_workforce_service}"
  fi
done
for native_workforce_adapter in JdbcOrganizationQueries JdbcOrganizationCommands JdbcOrganizationAffiliations; do
  test -f "tiny-workforce/tiny-workforce-spring/src/main/java/com/tiny/platform/workforce/application/pbac/${native_workforce_adapter}.java" \
    || fail "${native_workforce_adapter} is the required native Workforce query/command replacement"
done
for workforce_dto in OrganizationUnitResponseDto UserUnitResponseDto; do
  test -f "tiny-workforce/tiny-workforce-api/src/main/java/com/tiny/platform/infrastructure/auth/org/dto/${workforce_dto}.java" \
    || fail "${workforce_dto} belongs to Workforce API"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/org/dto/${workforce_dto}.java" \
    || fail "${workforce_dto} must not return to the OAuth host"
done
# PBAC owns query constraints; retired annotation/ThreadLocal fallback must not return.
for retired_scope_type in DataScope DataScopeContext ResolvedDataScope DataScopeSpecification DataScopeAspect DataScopeResolverService; do
  if rg --files tiny-access-control tiny-access-control-jpa tiny-access-control-spring tiny-identity-access-oauth-server | rg "/${retired_scope_type}\.java$" >/dev/null; then
    fail "Retired data-scope compatibility type must not return: ${retired_scope_type}"
  fi
done
test -f tiny-access-control-jpa/src/main/java/com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/SqlPolicyQueryCompiler.java \
  || fail "Native SQL policy compilation belongs to Access Control JPA"
test -f tiny-access-control-jpa/src/main/java/com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/GrantSourceConditions.java \
  || fail "Explicit native source predicates belong to Access Control JPA"
for access_service in RoleAssignmentSyncService EffectiveRoleResolutionService; do
  test -f "tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/role/service/${access_service}.java" \
    || fail "${access_service} belongs to Access Control Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/role/service/${access_service}.java" \
    || fail "${access_service} must not return to the OAuth host"
done
test ! -e tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/role/service/PlatformRoleAssignmentApplyExecutor.java \
  || fail "retired independent role apply transaction must not return"
for access_service in PlatformRoleAssignmentRequestService \
  PlatformRoleAssignmentRequestServiceImpl RoleConstraintRuleAdminService RoleConstraintServiceImpl \
  RoleConstraintViolationLogQueryService RoleConstraintViolationLogWriteService RoleService RoleServiceImpl; do
  test -f "tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/role/service/${access_service}.java" \
    || fail "${access_service} belongs to Access Control Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/role/service/${access_service}.java" \
    || fail "${access_service} must not return to the OAuth host"
done
test -f tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/role/adapter/JpaRoleHierarchyReader.java \
  || fail "JpaRoleHierarchyReader belongs to Access Control Spring"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/role/adapter/JpaRoleHierarchyReader.java \
  || fail "JpaRoleHierarchyReader must not return to the OAuth host"
for resource_dto in ResourceProjection ResourceResponseDto ResourceSortDto; do
  test -f "tiny-access-control-web-api/src/main/java/com/tiny/platform/infrastructure/auth/resource/dto/${resource_dto}.java" \
    || fail "${resource_dto} belongs to Access Control Web API"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/resource/dto/${resource_dto}.java" \
    || fail "${resource_dto} must not return to the OAuth host"
done
for retired_resource_service in CarrierPermissionRequirementEvaluator ResourceService ResourceServiceImpl ResourcePermissionBindingService; do
  for retired_resource_owner in tiny-access-control-spring tiny-oauth-server; do
    test ! -e "${retired_resource_owner}/src/main/java/com/tiny/platform/infrastructure/auth/resource/service/${retired_resource_service}.java" \
      || fail "${retired_resource_service} is retired; native PBAC must not restore legacy requirement fallback"
  done
done
for menu_runtime in MenuConfigVersionInvalidator MenuConfigVersionKeys; do
  test -f "tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/menu/runtime/${menu_runtime}.java" \
    || fail "${menu_runtime} belongs to Access Control Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/menu/runtime/${menu_runtime}.java" \
    || fail "${menu_runtime} must not return to the OAuth host"
done
test -f tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/support/PlatformControlPlaneResourcePolicy.java \
  || fail "PlatformControlPlaneResourcePolicy belongs to Access Control Spring"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/resource/support/PlatformControlPlaneResourcePolicy.java \
  || fail "PlatformControlPlaneResourcePolicy must not return to the OAuth host"
if rg -n 'class ResourceManagementAccessGuard|class ResourceCreateUpdateDto|class ResourceRequestDto' tiny-access-control*/src/main/java; then
  echo "ERROR: retired aggregate carrier administration contract returned" >&2
  exit 1
fi
test ! -e tiny-access-control-web/src/main/java/com/tiny/platform/application/controller/resource/ResourceController.java \
  || fail "retired aggregate resource controller must not return"
if rg -n 'findAllowedUiActionDtos|canAccessApiEndpoint' tiny-access-control-spring/src/main/java; then
  fail "retired authority-union runtime introspection must not return"
fi
for menu_service in PbacMenuAdministration PbacMenuNavigation; do
  test -f "tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/menu/pbac/${menu_service}.java" \
    || fail "${menu_service} belongs to Access Control Spring"
done
for menu_service in MenuService MenuServiceImpl; do
  test ! -e "tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/menu/service/${menu_service}.java" \
    || fail "${menu_service} must not bypass final PBAC navigation"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/menu/service/${menu_service}.java" \
    || fail "${menu_service} must not return to the OAuth host"
done
for menu_entity in MenuEntry MenuPermissionRequirement; do
  test -f "tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/menu/domain/${menu_entity}.java" \
    || fail "${menu_entity} belongs to Access Control JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/menu/domain/${menu_entity}.java" \
    || fail "${menu_entity} must not return to the OAuth host"
  test -f "tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/menu/repository/${menu_entity}Repository.java" \
    || fail "${menu_entity}Repository belongs to Access Control JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/menu/repository/${menu_entity}Repository.java" \
    || fail "${menu_entity}Repository must not return to the OAuth host"
done
for carrier_entity in ApiEndpointEntry ApiEndpointPermissionRequirement UiActionEntry UiActionPermissionRequirement; do
  test -f "tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/resource/domain/${carrier_entity}.java" \
    || fail "${carrier_entity} belongs to Access Control JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/resource/domain/${carrier_entity}.java" \
    || fail "${carrier_entity} must not return to the OAuth host"
  test -f "tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/resource/repository/${carrier_entity}Repository.java" \
    || fail "${carrier_entity}Repository belongs to Access Control JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/resource/repository/${carrier_entity}Repository.java" \
    || fail "${carrier_entity}Repository must not return to the OAuth host"
done
test -f tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/resource/domain/Resource.java \
  || fail "legacy carrier resource projection belongs to Access Control JPA"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/resource/domain/Resource.java \
  || fail "legacy carrier resource projection must not return to the OAuth host"
test -f tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/resource/converter/ResourceTypeConverter.java \
  || fail "ResourceTypeConverter belongs to Access Control JPA"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/resource/converter/ResourceTypeConverter.java \
  || fail "ResourceTypeConverter must not return to the OAuth host"
for carrier_projection in CarrierPermissionRequirementRow; do
  test -f "tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/resource/repository/${carrier_projection}.java" \
    || fail "${carrier_projection} belongs to Access Control JPA"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/resource/repository/${carrier_projection}.java" \
    || fail "${carrier_projection} must not return to the OAuth host"
done

test ! -e tiny-tenant-management-spring/src/main/java/com/tiny/platform/core/oauth/tenant/TenantLifecycleAccessGuard.java \
  || fail "retired authority-based lifecycle guard must not return"

for source in \
  tiny-identity-access-management/src/main/java/com/tiny/platform/core/oauth/security/SecurityUserAuthorityService.java \
  tiny-identity-access-management/src/main/java/com/tiny/platform/core/oauth/security/PermissionVersionService.java; do
  if grep -q 'PermissionAuthorityReadRepository' "$source"; then
    fail "identity use cases must depend on PermissionGrantReader, not the JDBC repository"
  fi
done

identity_owned_contracts=(
  identityaccess/domain/security/TokenSecurityState.java
  identityaccess/domain/role/PlatformRoleGovernanceCodes.java
  identityaccess/application/dto/role/PlatformRoleOptionDto.java
  identityaccess/application/service/PlatformRoleLookupService.java
  identityaccess/application/model/UserAuthenticationCredential.java
  identityaccess/application/model/UserAuthenticationScopePolicy.java
  identityaccess/application/dto/role/PlatformRoleAssignmentRequestDtos.java
  identityaccess/application/dto/role/RoleCardinalityRuleDto.java
  identityaccess/application/dto/role/RoleConstraintViolationLogDto.java
  identityaccess/application/dto/role/RoleCreateUpdateDto.java
  identityaccess/application/dto/role/RoleHierarchyEdgeDto.java
  identityaccess/application/dto/role/RoleMutexRuleDto.java
  identityaccess/application/dto/role/RolePrerequisiteRuleDto.java
  identityaccess/application/dto/role/RoleRequestDto.java
  identityaccess/application/dto/role/RoleResponseDto.java
  identityaccess/application/service/RoleConstraintService.java
)
for relative_path in "${identity_owned_contracts[@]}"; do
  [[ -f "tiny-identity-access/src/main/java/com/tiny/platform/$relative_path" ]] \
    || fail "identity contract is not owned by tiny-identity-access: $relative_path"
  [[ ! -f "tiny-oauth-server/src/main/java/com/tiny/platform/$relative_path" ]] \
    || fail "identity contract leaked back into tiny-oauth-server: $relative_path"
done

tenant_owned_contracts=(
  tenantmanagement/application/TenantProfileCommands.java
  tenantmanagement/application/TenantLifecycleCommands.java
  tenantmanagement/application/TenantProvisionSubmission.java
  tenantmanagement/application/TenantBaselineSelection.java
  tenantmanagement/application/TenantBaselineDiff.java
  tenantmanagement/application/dto/TenantPermissionSummaryDto.java
  tenantmanagement/application/dto/TenantRequestDto.java
  tenantmanagement/application/dto/TenantResponseDto.java
  tenantmanagement/application/model/PlatformTemplateDiffResult.java
)
for relative_path in "${tenant_owned_contracts[@]}"; do
  [[ -f "tiny-tenant-management/src/main/java/com/tiny/platform/$relative_path" ]] \
    || fail "tenant contract is not owned by tiny-tenant-management: $relative_path"
  [[ ! -f "tiny-oauth-server/src/main/java/com/tiny/platform/$relative_path" ]] \
    || fail "tenant contract leaked back into tiny-oauth-server: $relative_path"
done

for retired_tenant_dto in TenantCreateUpdateDto TenantInitializationSummaryDto TenantPrecheckIssueDto TenantPrecheckResponseDto; do
  test ! -e "tiny-tenant-management/src/main/java/com/tiny/platform/tenantmanagement/application/dto/${retired_tenant_dto}.java" \
    || fail "retired tenant write contract must not return: ${retired_tenant_dto}"
done

legacy_tenant_contract_package='com\.tiny\.platform\.infrastructure\.tenant\.(dto|service\.(PlatformTemplateDiffResult|TenantBootstrapPreview))'
if grep -R -n -E "$legacy_tenant_contract_package" \
    tiny-tenant-management/src/main/java tiny-identity-access-oauth-server/src/main/java tiny-identity-access-oauth-server/src/test/java >/dev/null 2>&1; then
  fail "tenant application contracts must use the canonical tenantmanagement package"
fi

access_control_owned_contracts=(
  accesscontrol/application/dto/PermissionManagementDtos.java
  accesscontrol/application/dto/PermissionOptionDto.java
  accesscontrol/application/service/PermissionLookupService.java
  accesscontrol/application/service/PermissionManagementService.java
  accesscontrol/domain/model/ResourceType.java
  accesscontrol/domain/model/ApiEndpointRequirementDecision.java
)
for relative_path in "${access_control_owned_contracts[@]}"; do
  [[ -f "tiny-access-control/src/main/java/com/tiny/platform/$relative_path" ]] \
    || fail "access-control contract is not owned by tiny-access-control: $relative_path"
  [[ ! -f "tiny-oauth-server/src/main/java/com/tiny/platform/$relative_path" ]] \
    || fail "access-control contract leaked back into tiny-oauth-server: $relative_path"
done

legacy_core_contract_package='com\.tiny\.platform\.(core\.oauth\.security\.TokenSecurityState[^A-Za-z0-9_]|infrastructure\.auth\.(role\.(domain\.PlatformRoleGovernanceCodes|dto\.|service\.(PlatformRoleLookupService|RoleConstraintService))|user\.support\.(UserAuthenticationCredential|UserAuthenticationScopePolicy)|permission\.(dto\.PermissionManagementDtos|service\.(PermissionLookupService|PermissionManagementService))|resource\.(dto\.PermissionOptionDto|enums\.ResourceType|service\.ApiEndpointRequirementDecision)))'
if grep -R -n -E "$legacy_core_contract_package" \
    tiny-identity-access/src/main/java tiny-access-control/src/main/java \
    tiny-identity-access-oauth-server/src/main/java tiny-identity-access-oauth-server/src/test/java >/dev/null 2>&1; then
  fail "identity/access-control contracts must use canonical context packages"
fi

[[ ! -d tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/infrastructure/tenant ]] \
  || ! find tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/infrastructure/tenant -type f -name '*.java' | grep -q . \
  || fail "tenant infrastructure adapters leaked back into tiny-oauth-server"
[[ ! -d tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/application/controller/tenant ]] \
  || ! find tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/application/controller/tenant -type f -name '*.java' | grep -q . \
  || fail "tenant web adapter leaked back into tiny-oauth-server"

grep -q 'tiny-tenant-management-spring' tiny-platform-boot/pom.xml \
  || fail "tiny-platform-boot must compose the tenant Spring adapter"
grep -q 'tiny-tenant-management-web' tiny-platform-boot/pom.xml \
  || fail "tiny-platform-boot must compose the tenant Web adapter"
grep -q 'tiny-identity-access-spring' tiny-platform-boot/pom.xml \
  || fail "tiny-platform-boot must compose the Identity and Access Spring adapter"
grep -q 'tiny-identity-access-jpa' tiny-platform-boot/pom.xml \
  || fail "tiny-platform-boot must compose the Identity and Access JPA adapter"
grep -q 'tiny-identity-access-web' tiny-platform-boot/pom.xml \
  || fail "tiny-platform-boot must compose the Identity and Access Web adapter"
grep -q 'tiny-access-control-spring' tiny-platform-boot/pom.xml \
  || fail "tiny-platform-boot must compose the Access Control Spring adapter"
grep -q 'tiny-access-control-jpa' tiny-platform-boot/pom.xml \
  || fail "tiny-platform-boot must compose the Access Control JPA adapter"
grep -q 'tiny-access-control-web' tiny-platform-boot/pom.xml \
  || fail "tiny-platform-boot must compose the Access Control Web adapter"

identity_spring_adapter="tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/JdbcPlatformRoleCatalogExecutor.java"
[[ -f "$identity_spring_adapter" ]] \
  || fail "platform role catalog PEP must be owned by Identity Management"
[[ ! -f tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/role/service/PlatformRoleLookupServiceImpl.java ]] \
  || fail "platform role lookup adapter leaked back into tiny-oauth-server"
for retired in PlatformRoleLookupRepository RoleLookupJpaEntity; do
  [[ ! -f "tiny-identity-access-jpa/src/main/java/com/tiny/platform/identityaccess/infrastructure/jpa/role/${retired}.java" ]] \
    || fail "unfiltered platform catalog persistence must not return: $retired"
done
for contract in JdbcPlatformRoleGrantFence SqlPolicyQueryCompiler; do
  grep -q "$contract" "$identity_spring_adapter" || fail "platform catalog requires current PBAC sources and query policy: $contract"
done
grep -Fq 'OperationContracts.requireExecutionPoint("platform-role-catalog.read").attributeSchema()' "$identity_spring_adapter" \
  || fail "platform catalog must bind query fields to the installed read execution schema"
grep -Fq 'requireExecutionPoints(Set.of("platform-role-catalog.read")).action()' "$identity_spring_adapter" \
  || fail "platform catalog must resolve its business action from current operation configuration"
if grep -q 'PlatformRoleCatalogMetadata' "$identity_spring_adapter"; then
  fail "retired platform catalog metadata must not replace configured operation lookup"
fi
for module_pom in tiny-identity-access-jpa/pom.xml tiny-identity-access-spring/pom.xml; do
  if grep -q '<artifactId>tiny-oauth-server</artifactId>' "$module_pom"; then
    fail "Identity and Access adapter must not depend on the compatibility host: $module_pom"
  fi
done
if grep -R -qE 'com\.tiny\.platform\.infrastructure\.auth\.role\.(domain\.Role|repository\.RoleRepository)' \
    tiny-identity-access-jpa/src/main/java tiny-identity-access-spring/src/main/java; then
  fail "Identity and Access adapters must use their own ports and persistence projections"
fi
[[ -f tiny-tenant-management/src/main/java/com/tiny/platform/core/oauth/tenant/TenantContext.java ]] \
  || fail "active request TenantContext must be owned by tiny-tenant-management"
[[ ! -f tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/tenant/TenantContext.java ]] \
  || fail "active request TenantContext leaked back into tiny-oauth-server"
[[ -f tiny-identity-access-spring/src/main/java/com/tiny/platform/identityaccess/infrastructure/spring/scope/TenantContextActiveScopeReader.java ]] \
  || fail "TenantContext ActiveScopeReader adapter must be owned by tiny-identity-access-spring"
[[ ! -f tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/adapter/TenantContextActiveScopeReader.java ]] \
  || fail "TenantContext ActiveScopeReader adapter leaked back into tiny-oauth-server"

for adapter in PermissionLookupServiceImpl PermissionManagementServiceImpl; do
  [[ -f "tiny-access-control-spring/src/main/java/com/tiny/platform/accesscontrol/infrastructure/spring/permission/${adapter}.java" ]] \
    || fail "permission adapter must be owned by tiny-access-control-spring: $adapter"
  [[ ! -f "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/permission/service/${adapter}.java" ]] \
    || fail "permission adapter leaked back into tiny-oauth-server: $adapter"
done
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-access-control-spring/pom.xml; then
  fail "tiny-access-control-spring must not depend on the compatibility host"
fi

identity_web_adapter="tiny-identity-access-web/src/main/java/com/tiny/platform/identityaccess/adapter/web/role/PlatformRoleLookupController.java"
[[ -f "$identity_web_adapter" ]] \
  || fail "platform role lookup controller must be owned by tiny-identity-access-web"
[[ ! -f tiny-oauth-server/src/main/java/com/tiny/platform/application/controller/role/PlatformRoleLookupController.java ]] \
  || fail "platform role lookup controller leaked back into tiny-oauth-server"
for constraint_controller in RoleConstraintRuleController PlatformRoleConstraintRuleController; do
  if grep -qE 'PreAuthorize|Idempotent' "tiny-access-control-web/src/main/java/com/tiny/platform/application/controller/role/${constraint_controller}.java"; then
    fail "constraint commands must reach their final PBAC execution: ${constraint_controller}"
  fi
done
[[ ! -f tiny-identity-access-web/src/main/java/com/tiny/platform/identityaccess/adapter/web/security/PlatformUserManagementAccessGuard.java ]] \
  || fail "retired platform-user authority guard must not return"
if grep -qE 'PreAuthorize|Idempotent' tiny-identity-access-web/src/main/java/com/tiny/platform/application/controller/user/PlatformUserManagementController.java; then
  fail "platform-user commands must reach their current application PEP"
fi
[[ ! -f tiny-identity-access-web/src/main/java/com/tiny/platform/identityaccess/adapter/web/security/PlatformRoleApprovalAccessGuard.java ]] \
  || fail "retired catalog approval guard must not return"
if grep -qE 'PreAuthorize|canReadRoleCatalog' "$identity_web_adapter"; then
  fail "platform catalog must use HTTP metadata and its application PEP"
fi
[[ ! -f tiny-access-control-web/src/main/java/com/tiny/platform/application/controller/role/security/RoleManagementAccessGuard.java ]] \
  || fail "retired duplicate role guard must not return"
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-identity-access-web/pom.xml; then
  fail "tiny-identity-access-web must not depend on the compatibility host"
fi
test ! -e tiny-identity-access-web/src/main/java/com/tiny/platform/application/controller/user/security/UserManagementAccessGuard.java \
  || fail "retired user authority guard must not return"
for moved_source in \
  PlatformTenantUserManagementController.java \
  PlatformUserManagementController.java \
  UserController.java; do
  test -f "tiny-identity-access-web/src/main/java/com/tiny/platform/application/controller/user/${moved_source}" \
    || fail "Identity user HTTP adapter missing: ${moved_source}"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/application/controller/user/${moved_source}" \
    || fail "Identity user HTTP adapter must not return to the OAuth host: ${moved_source}"
done
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/application/controller/user/security/PlatformUserManagementAccessGuard.java \
  || fail "legacy platform-user guard must not return to the OAuth host"

test ! -e tiny-tenant-management/src/main/java/com/tiny/platform/tenantmanagement/application/port/TargetTenantLifecycleReadGuard.java \
  || fail "retired target lifecycle guard port must not return"
[[ -f tiny-web-api/src/main/java/com/tiny/web/core/PageResponse.java ]] \
  || fail "stable pagination response contract must be owned by tiny-web-api"
if grep -R 'com\.tiny\.platform\.core\.oauth' tiny-tenant-management-web/src/main/java \
    | grep -v -q 'com\.tiny\.platform\.core\.oauth\.tenant\.TenantContext'; then
  fail "tiny-tenant-management-web production code may only use the Tenant-owned compatibility-package TenantContext"
fi
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-tenant-management-web/pom.xml; then
  fail "tiny-tenant-management-web must not depend on the compatibility host"
fi
test ! -e tiny-tenant-management-spring/src/main/java/com/tiny/platform/core/oauth/tenant/TenantLifecycleReadPolicy.java \
  || fail "path-based lifecycle authorization exceptions must not return"
[[ -f tiny-tenant-management/src/main/java/com/tiny/platform/tenantmanagement/application/port/TenantUsageReader.java ]] \
  || fail "cross-context tenant usage reads must be owned by a Tenant Management port"
grep -q 'implements TenantUsageReader' \
  tiny-tenant-management-spring/src/main/java/com/tiny/platform/core/oauth/tenant/TenantUsageRepositoryAdapter.java \
  || fail "Tenant Spring must adapt Identity/Export usage repositories behind TenantUsageReader"
if grep -Eq 'UserAvatarRepository|TenantUserRepository|ExportTaskRepository' \
    tiny-tenant-management-spring/src/main/java/com/tiny/platform/tenantmanagement/infrastructure/spring/service/TenantQuotaService.java; then
  fail "TenantQuotaService must not depend directly on Identity or Export repositories"
fi
test ! -e tiny-tenant-management/src/main/java/com/tiny/platform/tenantmanagement/application/port/TenantInitialAdminProvisioner.java \
  || fail "retired tenant initialization port must not return"
test ! -e tiny-tenant-management-spring/src/main/java/com/tiny/platform/core/oauth/tenant/TenantInitialAdminProvisioningAdapter.java \
  || fail "retired global identity bridge adapter must not return"
test -f tiny-identity-access/src/main/java/com/tiny/platform/identityaccess/application/port/TenantInitialIdentity.java \
  || fail "native initial identity port must be owned by Identity"
grep -q 'implements TenantInitialIdentity' tiny-identity-access-spring/src/main/java/com/tiny/platform/infrastructure/auth/user/pbac/JdbcTenantInitialIdentity.java \
  || fail "native initial identity adapter is missing"
test ! -e tiny-tenant-management-spring/src/main/java/com/tiny/platform/tenantmanagement/infrastructure/spring/service/TenantServiceImpl.java \
  || fail "retired tenant service must not return"
for port in CurrentOperatorReader TenantGovernanceAuditWriter; do
  [[ -f "tiny-tenant-management/src/main/java/com/tiny/platform/tenantmanagement/application/port/${port}.java" ]] \
    || fail "Tenant governance port must be owned by tiny-tenant-management: $port"
done
grep -q 'implements CurrentOperatorReader' \
  tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/tenant/SecurityContextCurrentOperatorAdapter.java \
  || fail "Identity Spring must adapt the authenticated operator snapshot"
grep -q 'implements TenantGovernanceAuditWriter' \
  tiny-audit/tiny-audit-spring/src/main/java/com/tiny/platform/core/oauth/tenant/AuthorizationTenantGovernanceAuditAdapter.java \
  || fail "Audit Spring must adapt tenant governance audit writes"

bash scripts/platform/verify-tenant-template-retirement.sh \
  || fail "implicit tenant template inference must remain retired"
if grep -REq 'RoleRepository|ResourceRepository|RolePermissionBindingService' \
    tiny-tenant-management-spring/src/main/java/com/tiny/platform/tenantmanagement/infrastructure/spring/service; then
  fail "Tenant application services must not directly compose Identity/Access template repositories"
fi
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-tenant-management-spring/pom.xml; then
  fail "tiny-tenant-management-spring must not depend on the compatibility host"
fi
for exception in BusinessException NotFoundException; do
  [[ -f "tiny-web-api/src/main/java/com/tiny/platform/infrastructure/core/exception/exception/${exception}.java" ]] \
    || fail "stable HTTP exception contract must be owned by tiny-web-api: $exception"
  [[ ! -f "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/exception/exception/${exception}.java" ]] \
    || fail "stable HTTP exception contract leaked back into tiny-oauth-server: $exception"
done
[[ -f tiny-web-api/src/main/java/com/tiny/platform/infrastructure/core/exception/code/ErrorCode.java ]] \
  || fail "stable HTTP error code contract must be owned by tiny-web-api"
[[ ! -f tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/exception/code/ErrorCode.java ]] \
  || fail "stable HTTP error code contract leaked back into tiny-oauth-server"

for adapter in PermissionLookupController PermissionManagementController; do
  [[ -f "tiny-access-control-web/src/main/java/com/tiny/platform/accesscontrol/adapter/web/permission/${adapter}.java" ]] \
    || fail "permission controller must be owned by tiny-access-control-web: $adapter"
  [[ ! -f "tiny-oauth-server/src/main/java/com/tiny/platform/application/controller/permission/${adapter}.java" ]] \
    || fail "permission controller leaked back into tiny-oauth-server: $adapter"
done
[[ ! -f tiny-access-control-web/src/main/java/com/tiny/platform/accesscontrol/adapter/web/permission/security/PermissionManagementAccessGuard.java ]] \
  || fail "permission control must not restore a legacy independent guard"
for retired in PermissionLookupRepository PermissionManagementRepository PermissionJpaEntity; do
  [[ ! -f "tiny-access-control-jpa/src/main/java/com/tiny/platform/accesscontrol/infrastructure/jpa/permission/${retired}.java" ]] \
    || fail "permission control must not restore bare persistence bypass: $retired"
done
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-access-control-jpa/pom.xml; then
  fail "tiny-access-control-jpa must not depend on the compatibility host"
fi
# Role now belongs to Access Control JPA itself; ownership is checked below.
[[ ! -f tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/permission/repository/PermissionManagementRepository.java ]] \
  || fail "permission management repository leaked back into tiny-oauth-server"
if grep -q 'findPermissionOptionsByTenantIdAndKeyword' \
    tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/role/repository/RoleRepository.java; then
  fail "RoleRepository must not expose the Access Control permission lookup query"
fi

legacy_boot_source="tiny-oauth-server/src/main/java/com/tiny/platform/OauthServerApplication.java"
test ! -e "$legacy_boot_source" || fail "legacy OAuth Boot configuration must be removed"
test ! -e tiny-oauth-server/pom.xml || fail "legacy OAuth Maven module must be removed"
for retired_module in tiny-oauth-server tiny-oauth-client tiny-oauth-resource; do
  test ! -e "$retired_module" || fail "retired OAuth module directory must not return: $retired_module"
done
if test -d tiny-oauth-server/src && find tiny-oauth-server/src -type f | grep -q .; then
  fail "legacy OAuth source tree must remain empty"
fi
if grep -q '<module>tiny-oauth-server</module>\|<artifactId>tiny-oauth-server</artifactId>' pom.xml; then
  fail "reactor and dependency management must not reference the legacy OAuth module"
fi

if find . -maxdepth 1 -type d -name 'tiny_*' | grep -q .; then
  fail "Maven module directories must use hyphens, not underscores"
fi

# Policy publication HTTP depends on the Access-owned use case, never its JDBC implementation/DTOs.
if rg -n 'JdbcPolicyPublicationService' tiny-access-control-web/src/main/java; then
  fail "Access HTTP policy publication must depend on PolicyPublicationUseCase, not JDBC implementation"
fi
test -f tiny-access-control-web-api/src/main/java/com/tiny/platform/accesscontrol/adapter/web/api/PolicyPublicationUseCase.java \
  || fail "Access-owned policy publication contract must be present"

# Publication orchestration belongs to Access; identity proof validation remains behind a port.
for publication_type in JdbcPolicyPublicationService PolicyProposalOriginalEvidence PolicyRecoveryPublicationFence PolicyPublicationDecisionAudit; do
  test -f "tiny-access-control-spring/src/main/java/com/tiny/platform/accesscontrol/spring/publication/${publication_type}.java" \
    || fail "Access must own publication orchestration: $publication_type"
  test ! -e "tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/${publication_type}.java" \
    || fail "Publication orchestration must not return to Identity Management"
done
if rg -n 'CredentialRealmProof|new JdbcCredentialAuthenticationAcceptance|CurrentActorResolver' tiny-access-control-spring/src/main/java/com/tiny/platform/accesscontrol/spring/publication; then
  fail "Publication must consume original-authentication ports rather than parse identity factors"
fi
if grep -q '<artifactId>tiny-identity-access-management</artifactId>' tiny-access-control-web/pom.xml; then
  fail "Access HTTP must not depend on Identity Management implementation"
fi
if rg -n 'import .*\.(CurrentActorResolver|PermissionVersionService|RoleNavigationGrants);|JdbcPolicyReleaseStore\.PublicationConflictException' tiny-access-control-web/src/main/java; then
  fail "Access HTTP must use identity response, navigation and publication contracts"
fi

# Explicit assembly adapters, not a broad exception for arbitrary Boot implementation code.
while IFS= read -r source; do
  case "$source" in
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/TinyPlatformBootApplication.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/EmbeddedUiConfiguration.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/HttpAuditIdentityResolverAdapter.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/DemoUsageApprovalWorkflowAdapter.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/DemoUsageApprovalModelInvariants.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/StandardExtendProbes.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/DevPbacAcceptanceEvidence.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/CarrierHttpOwnershipConfiguration.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/CodeOwnedCarrierHttpBindingOwnership.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/CamundaSmokeVerifierApplication.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/PbacCompositionConfiguration.java|\
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/ClonePausedConfiguration.java) ;;
    *) fail "non-assembly source must leave tiny-platform-boot: $source" ;;
  esac
done < <(find tiny-platform-boot/src/main/java -type f -name '*.java')
if find tiny-platform-boot/src/main/resources -type f -path '*/scheduling-demo/*' | grep -q .; then
  fail "scheduling demo resources belong to the opt-in example module"
fi
if grep -q '<artifactId>tiny-oauth-server</artifactId>' examples/scheduling-handler/pom.xml; then
  fail "handler examples must depend on scheduling contracts, not OAuth host"
fi
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-access-control-web/pom.xml; then
  fail "Access Control Web must not depend on the OAuth host"
fi
test -f tiny-scheduling/tiny-scheduling-core/src/main/java/com/tiny/platform/infrastructure/scheduling/service/TaskRouteSelector.java \
  || fail "task route selection belongs to Scheduling core"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/scheduling/service/TaskRouteSelector.java \
  || fail "task route selection must not return to the OAuth host"
for exception_type in SchedulingException SchedulingExceptions; do
  test -f "tiny-scheduling/tiny-scheduling-web/src/main/java/com/tiny/platform/infrastructure/scheduling/exception/${exception_type}.java" \
    || fail "${exception_type} belongs to Scheduling Web"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/scheduling/exception/${exception_type}.java" \
    || fail "${exception_type} must not return to the OAuth host"
done
test -f tiny-scheduling/tiny-scheduling-jpa/src/main/java/com/tiny/platform/infrastructure/scheduling/service/TaskExecutionGuard.java \
  || fail "task execution liveness guard belongs to Scheduling persistence adapter"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/scheduling/service/TaskExecutionGuard.java \
  || fail "task execution liveness guard must not return to the OAuth host"
test -f tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/TaskChainPolicy.java \
  || fail "task chain policy belongs to Scheduling Runtime"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/scheduling/service/TaskChainPolicy.java \
  || fail "task chain policy must not return to the OAuth host"
test -f tiny-scheduling/tiny-scheduling-web/src/main/java/com/tiny/platform/infrastructure/scheduling/service/JsonSchemaValidationService.java \
  || fail "JSON schema validation belongs to Scheduling Web"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/scheduling/service/JsonSchemaValidationService.java \
  || fail "JSON schema validation must not return to the OAuth host"
test -f tiny-scheduling/tiny-scheduling-spring-boot-starter/src/main/java/com/tiny/platform/infrastructure/scheduling/config/SchedulingWorkerConfig.java \
  || fail "scheduling worker configuration belongs to the Scheduling starter"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/scheduling/config/SchedulingWorkerConfig.java \
  || fail "scheduling worker configuration must not return to the OAuth host"
for status_type in ProcessModelStatus ProcessModelValidationStatus ProcessModelScopeType WorkflowBusinessRequestStatus; do
  test -f "tiny-workflow/tiny-workflow-core/src/main/java/com/tiny/platform/infrastructure/workflow/model/${status_type}.java" \
    || fail "${status_type} belongs to Workflow core"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/workflow/model/${status_type}.java" \
    || fail "${status_type} must not return to the OAuth host"
done

boot_source="tiny-platform-boot/src/main/java/com/tiny/platform/boot/TinyPlatformBootApplication.java"
grep -q '@SpringBootApplication' "$boot_source" \
  || fail "tiny-platform-boot must own the Spring Boot composition root"
if grep -q 'OauthServerApplication\.main' "$boot_source"; then
  fail "tiny-platform-boot must not delegate execution to the legacy composition root"
fi
if grep -q 'import com\.tiny\.platform\.OauthServerApplication' "$boot_source"; then
  fail "Boot must not compile against the legacy configuration class"
fi
for avatar_source in model/UserAvatar.java repository/UserAvatarRepository.java; do
  test ! -e "tiny-identity-access-jpa/src/main/java/com/tiny/platform/core/oauth/${avatar_source}" \
    || fail "retired global avatar persistence must not return: $avatar_source"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/${avatar_source}" \
    || fail "avatar persistence must not return to the OAuth host: $avatar_source"
done
test -f tiny-web-api/src/main/java/com/tiny/platform/infrastructure/core/util/IpUtils.java \
  || fail "trusted client IP extraction belongs to Web API"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/util/IpUtils.java \
  || fail "trusted client IP extraction must not return to the OAuth host"
test -f tiny-web-api/src/main/java/com/tiny/platform/infrastructure/core/util/DeviceUtils.java \
  || fail "HTTP device extraction belongs to Web API"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/util/DeviceUtils.java \
  || fail "HTTP device extraction must not return to the OAuth host"
test -f tiny-web-api/src/main/java/com/tiny/platform/infrastructure/core/dto/PageResponse.java \
  || fail "HTTP pagination response belongs to Web API"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/core/dto/PageResponse.java \
  || fail "HTTP pagination response must not return to the OAuth host"
for auth_type in MultiFactorAuthenticationToken AuthenticationFactorAuthorities RecentAuthenticationFacts; do
  test -f "tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/security/${auth_type}.java" \
    || fail "${auth_type} belongs to Identity Spring"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/${auth_type}.java" \
    || fail "${auth_type} must not return to the OAuth host"
done
test -f tiny-web-api/src/main/java/com/tiny/platform/core/oauth/security/RedirectPathSanitizer.java \
  || fail "login redirect sanitization belongs to Web API"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/security/RedirectPathSanitizer.java \
  || fail "login redirect sanitization must not return to the OAuth host"
for audit_source in model/HttpRequestLog.java repository/HttpRequestLogRepository.java; do
  test -f "tiny-audit/tiny-audit-jpa/src/main/java/com/tiny/platform/core/oauth/${audit_source}" \
    || fail "HTTP audit persistence belongs to Audit JPA: $audit_source"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/${audit_source}" \
    || fail "HTTP audit persistence must not return to the OAuth host: $audit_source"
done
for audit_source in service/HttpRequestLogService.java service/impl/HttpRequestLogServiceImpl.java \
    filter/HttpRequestLoggingFilter.java logging/HttpLogSanitizer.java \
    config/HttpRequestLoggingFilterConfig.java config/HttpRequestLoggingProperties.java \
    config/HttpRequestLoggingMvcConfig.java interceptor/HttpRequestLoggingInterceptor.java \
    service/AuthenticationAuditService.java service/impl/AuthenticationAuditServiceImpl.java; do
  test -f "tiny-audit/tiny-audit-spring/src/main/java/com/tiny/platform/core/oauth/${audit_source}" \
    || fail "HTTP audit adapter belongs to Audit Spring: $audit_source"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/${audit_source}" \
    || fail "HTTP audit adapter must not return to the OAuth host: $audit_source"
done
if grep -q 'TenantContextFilter' \
    tiny-audit/tiny-audit-spring/src/main/java/com/tiny/platform/core/oauth/service/impl/AuthenticationAuditServiceImpl.java; then
  fail "authentication audit must use the Tenant source contract, not the OAuth host filter"
fi
for audit_source in infrastructure/auth/audit/service/AuthorizationAuditService.java \
    core/oauth/tenant/AuthorizationTenantGovernanceAuditAdapter.java; do
  test -f "tiny-audit/tiny-audit-spring/src/main/java/com/tiny/platform/$audit_source" \
    || fail "authorization audit belongs to Audit Spring: $audit_source"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/$audit_source" \
    || fail "authorization audit must not return to the OAuth host: $audit_source"
done
test -f tiny-audit/tiny-audit-spring/src/main/java/com/tiny/platform/core/oauth/interceptor/HttpAuditIdentityResolver.java \
  || fail "HTTP audit identity port belongs to Audit Spring"
test -f tiny-identity-access/src/main/java/com/tiny/platform/identityaccess/domain/security/AuthenticatedIdentityPrincipal.java \
  || fail "authenticated identity snapshot belongs to Identity"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/interceptor/HostHttpAuditIdentityResolver.java \
  || fail "HTTP audit identity adapter must not return to the OAuth host"
if grep -Eq 'import com\.tiny\.platform\.core\.oauth\.model\.SecurityUser' \
    tiny-platform-boot/src/main/java/com/tiny/platform/boot/HttpAuditIdentityResolverAdapter.java; then
  fail "Boot audit adapter must use Identity/Tenant contracts, not OAuth host implementations"
fi
test -f tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/tenant/ActiveTenantResponseSupport.java \
  || fail "authenticated active-scope support belongs to Identity Spring"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/tenant/ActiveTenantResponseSupport.java \
  || fail "authenticated active-scope support must not return to the OAuth host"
test -f tiny-identity-access/src/main/java/com/tiny/platform/core/oauth/tenant/IssuerTenantSupport.java \
  || fail "issuer routing belongs to Identity core"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/tenant/IssuerTenantSupport.java \
  || fail "issuer routing must not return to the OAuth host"
test -f tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/tenant/SecurityContextCurrentOperatorAdapter.java \
  || fail "current operator adapter belongs to Identity Spring"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/tenant/SecurityContextCurrentOperatorAdapter.java \
  || fail "current operator adapter must not return to the OAuth host"
for identity_source in infrastructure/auth/user/domain/User.java core/oauth/model/SecurityUser.java \
    core/oauth/config/jackson/SecurityUserLongDeserializer.java \
    core/oauth/config/jackson/SecurityUserLongSerializer.java; do
  case "$identity_source" in
    infrastructure/auth/user/domain/User.java) owner=tiny-identity-access-jpa ;;
    *) owner=tiny-identity-access-spring ;;
  esac
  test -f "$owner/src/main/java/com/tiny/platform/$identity_source" \
    || fail "identity type belongs to $owner: $identity_source"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/$identity_source" \
    || fail "identity type must not return to the OAuth host: $identity_source"
done
test -f tiny-access-control-jpa/src/main/java/com/tiny/platform/infrastructure/auth/role/domain/Role.java \
  || fail "Role entity belongs to Access Control JPA"
test ! -e tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/role/domain/Role.java \
  || fail "Role entity must not return to the OAuth host"
for repository_source in user/repository/UserRepository.java role/repository/RoleRepository.java; do
  case "$repository_source" in
    user/*) owner=tiny-identity-access-jpa ;;
    *) owner=tiny-access-control-jpa ;;
  esac
  test -f "$owner/src/main/java/com/tiny/platform/infrastructure/auth/$repository_source" \
    || fail "auth repository belongs to $owner: $repository_source"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/$repository_source" \
    || fail "auth repository must not return to the OAuth host: $repository_source"
done
for session_source in UserSessionState SessionTouchRequest UserSessionView; do
  test -f "tiny-identity-access/src/main/java/com/tiny/platform/core/oauth/session/${session_source}.java" \
    || fail "session state belongs to Identity core: $session_source"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/session/${session_source}.java" \
    || fail "session state must not return to the OAuth host: $session_source"
done
for session_source in UserSession UserSessionRepository; do
  test -f "tiny-identity-access-jpa/src/main/java/com/tiny/platform/core/oauth/session/${session_source}.java" \
    || fail "session persistence belongs to Identity JPA: $session_source"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/session/${session_source}.java" \
    || fail "session persistence must not return to the OAuth host: $session_source"
done
for session_source in UserSessionService SessionStorePolicyValidator TinySessionProperties \
    TinySessionStoreConfiguration UserSessionActivityFilter UserSessionHttpSessionListener \
    UserSessionServiceImpl SessionRevokeAuditPort SessionAuditLogoutHandler SessionLogoutAuditPort; do
  test -f "tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/session/${session_source}.java" \
    || fail "session adapter belongs to Identity Spring: $session_source"
  test ! -e "tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/session/${session_source}.java" \
    || fail "session adapter must not return to the OAuth host: $session_source"
done
test -f tiny-tenant-management/src/main/java/com/tiny/platform/tenantmanagement/application/TenantLoginLifecycleReader.java \
  || fail "tenant login lifecycle port belongs to Tenant core"
if grep -Eq 'import com\.tiny\.platform\.(core\.oauth\.service\.AuthenticationAuditService|tenantmanagement\.infrastructure\.jpa\.repository\.TenantRepository)' \
    tiny-identity-access-spring/src/main/java/com/tiny/platform/core/oauth/session/UserSessionServiceImpl.java; then
  fail "Identity session service must use audit and tenant ports, not host/JPA implementations"
fi
test -f tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/model/RoleCodeView.java \
  || fail "role-code view belongs to Access Control core"
if grep -q '<artifactId>tiny-access-control-jpa</artifactId>' tiny-identity-access-spring/pom.xml; then
  fail "Identity Spring must not depend on Access Control JPA"
fi
if grep -q '<artifactId>tiny-oauth-server</artifactId>' tiny-audit/tiny-audit-spring/pom.xml; then
  fail "Audit Spring must not depend on the OAuth host"
fi

# Public dictionary contracts and scheduling policy code must not inherit persistence APIs.
if grep -q '<artifactId>tiny-dict-jpa</artifactId>' tiny-dict/tiny-dict-api/pom.xml ||
    grep -R -q 'import com\.tiny\.platform\.core\.dict\.model\.' tiny-dict/tiny-dict-api/src/main/java; then
  fail "Dict API must not depend on Dict JPA entities"
fi
if grep -q '<artifactId>tiny-scheduling-jpa</artifactId>' tiny-scheduling/tiny-scheduling-core/pom.xml ||
    grep -R -q 'import com\.tiny\.platform\.infrastructure\.scheduling\.\(model\|repository\)\.' tiny-scheduling/tiny-scheduling-core/src/main/java; then
  fail "Scheduling core must not depend on scheduling persistence"
fi
test -f tiny-scheduling/tiny-scheduling-jpa/src/main/java/com/tiny/platform/infrastructure/scheduling/service/TaskExecutionGuard.java \
  || fail "Scheduling JDBC execution guard belongs to scheduling JPA adapter"


if rg -n 'getMetricsMap|public IdempotentMetricsSnapshot getMetrics' tiny-idempotent/tiny-idempotent-console/src/main/java; then
  fail "idempotent metric reads must not return through the legacy console service"
fi
if rg -n '@GetMapping\("/metrics"\)' tiny-idempotent/tiny-idempotent-web/src/main/java/com/tiny/platform/application/controller/idempotent/controller/IdempotentConsoleController.java; then
  fail "retired console metrics alias must not return"
fi

test ! -e tiny-idempotent/tiny-idempotent-console/src/main/java/com/tiny/platform/infrastructure/idempotent/console/IdempotentConsoleService.java \
  || fail "idempotent governance must not restore raw console CRUD service"
test ! -e tiny-idempotent/tiny-idempotent-web/src/main/java/com/tiny/platform/application/controller/idempotent/security/IdempotentMetricsAccessGuard.java \
  || fail "idempotent governance must not restore old operations Guard"
if rg -n '@PreAuthorize|BaseExceptionHandler|parseIds|request.get' tiny-idempotent/tiny-idempotent-web/src/main/java/com/tiny/platform/application/controller/idempotent/controller/IdempotentConsoleController.java; then
  fail "idempotent governance must use strict commands and final PBAC executor"
fi

if rg -n '@PreAuthorize|authorizationAuditAccessGuard|authenticationAuditAccessGuard|jwtDecoder.decode' tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/application/controller/audit/PlatformTokenDebugController.java; then
  fail "token diagnostics must execute through independent final PBAC service"
fi


for retired_dictionary_type in DictPlatformAdminService DictPlatformAdminServiceImpl DictPlatformAccessGuard DictItemService DictTypeService DictManagementAccessGuard DictTenantScope; do
  if rg -n "$retired_dictionary_type" tiny-dict --glob '*.java'; then fail "Retired dictionary authorization/write boundary must not return"; fi
done
if rg -n '@PreAuthorize|@Idempotent|DictPlatformAccessGuard|DictPlatformAdminService' tiny-dict/tiny-dict-web/src/main/java/com/tiny/platform/application/controller/dict/PlatformDictController.java tiny-dict/tiny-dict-web/src/main/java/com/tiny/platform/application/controller/dict/DictController.java; then
  fail "Platform dictionary controller must use the final PBAC boundary"
fi


# Tenant authorization aggregation is a final PBAC query, not a command-facade projection.
for retired in TenantPermissionSummaryRepository TenantPermissionSummaryProjection; do
  test ! -e "tiny-tenant-management-jpa/src/main/java/com/tiny/platform/tenantmanagement/infrastructure/jpa/repository/${retired}.java" || fail "${retired} is retired; use the final summary query"
done
if rg -n 'summarizeTenantPermissions' tiny-tenant-management/src/main/java tiny-tenant-management-spring/src/main/java; then
  fail "Raw tenant summary must not return to the command facade"
fi

for tenant_native_command in Lifecycle Profile; do
  tenant_native_source="tiny-tenant-management-spring/src/main/java/com/tiny/platform/tenantmanagement/infrastructure/spring/pbac/JdbcTenant${tenant_native_command}Commands.java"
  test -f "$tenant_native_source" || fail "Required native tenant command source is missing"
  grep -q "implements Tenant${tenant_native_command}Commands" "$tenant_native_source" || fail "Tenant command must implement its owned native port"
done
if rg -n '@PreAuthorize|@Idempotent' tiny-tenant-management-web/src/main/java/com/tiny/platform/tenantmanagement/adapter/web/TenantLifecycleController.java tiny-tenant-management-web/src/main/java/com/tiny/platform/tenantmanagement/adapter/web/TenantProfileController.java; then
  fail "Lifecycle HTTP metadata must not bypass final authorization through annotation or response caching"
fi
echo "[ddd-boundary] PASS"
