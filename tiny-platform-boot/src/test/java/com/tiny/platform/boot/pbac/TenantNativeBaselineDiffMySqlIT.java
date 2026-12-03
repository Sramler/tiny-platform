package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
/** Actual 409 migration and source-fenced diff against a baseline made by the native approved engine path. */
class TenantNativeBaselineDiffMySqlIT extends WorkflowTenantOnboardingEngineEndMySqlIT {
    JdbcTenantBaselineDiff diffs;long nativeTenant;AuthorizationAuditService audit;
    void diffFixture()throws Exception {
        onboardingFixture();execute();nativeTenant=jdbc.queryForObject("SELECT id FROM tenant WHERE code='native-new-tenant'",Long.class);login(7L,null);
        migrate("181-runtime-version-store.yaml");migrate("182-rename-runtime-version-signal.yaml");
        migrate("409-pbac-native-tenant-submission-and-baseline-diff.yaml");
        registry=OperationRegistry.aggregate(List.of(new OperationRegistry.Module("existing",registry.operations()),ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("tenant-native-baseline-diff"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())));releases=new JdbcPolicyReleaseStore(source,registry,Set.of());
        long permission=jdbc.queryForObject("SELECT id FROM permission WHERE tenant_id IS NULL AND permission_code=?",Long.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("tenant.baseline.diff")).action()));
        jdbc.update("INSERT INTO role_permission(id,role_id,permission_id,tenant_id) VALUES(450,1,?,NULL)",permission);jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(450,?,0)",TRUE);
        var active=releases.readActive();var policies=new ArrayList<>(active.policies());policies.add(policy("native-baseline-diff",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("tenant.baseline.diff")).action()),("tenant-native-baseline"),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text(Long.toString(nativeTenant)))));releases.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,policies,active.platformConstraints()),"isolated-diff-native-fixture");
        audit=mock(AuthorizationAuditService.class);var templates=new NativeTenantBaseline(source,mapper,new TenantBaselineTemplateValidator(registry,mapper),registry);
        diffs=new JdbcTenantBaselineDiff(source,preparedTransaction.getTransactionManager(),releases,registry,templates,audit,mapper,"UTC");
    }
    @Test void explicitNativeProvenancePreservesIndependentNamespacesAndFullRequirements()throws Exception {diffFixture();var result=diffs.diff(nativeTenant);assertThat(result.summary().totalPlatformEntries()).isEqualTo(4);assertThat(result.summary().totalTenantEntries()).isEqualTo(4);assertThat(result.diffs()).isEmpty();assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/tenants/platform-template/initialize'",Long.class)).isZero();assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint e ON e.id=r.api_endpoint_id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND e.uri IN('/sys/tenants','/sys/tenants/precheck') AND p.permission_code='workflow:platform:tenant-onboarding:start'",Long.class)).isEqualTo(2);}
    @Test void nativeConditionAndNegatedRequirementChangesAppearWithoutNameBasedReidentification()throws Exception {diffFixture();jdbc.update("UPDATE pbac_grant_condition c JOIN role_permission rp ON rp.id=c.role_permission_id JOIN permission p ON p.id=rp.permission_id SET c.condition_document=?,c.revision=c.revision+1 WHERE rp.tenant_id=? AND p.permission_code=?",TRUE,nativeTenant,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-history-task.list")).action()));jdbc.update("UPDATE menu_permission_requirement SET negated=FALSE WHERE tenant_id=? AND requirement_group=7 AND negated=TRUE",nativeTenant);var result=diffs.diff(nativeTenant);assertThat(result.diffs()).extracting(d->d.carrierType()).containsExactlyInAnyOrder("role","menu");assertThat(result.diffs().stream().flatMap(d->d.fieldDiffs().keySet().stream())).contains("grants","requirements");}
    @Test void independentDiffSourceAndExactPlatformScopeAreRequired()throws Exception {diffFixture();jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=450",FALSE);assertThatThrownBy(()->diffs.diff(nativeTenant)).isInstanceOf(PbacExecutionService.AuthorizationRejected.class);login(7L,nativeTenant);assertThatThrownBy(()->diffs.diff(nativeTenant)).isInstanceOf(AccessDeniedException.class);}
    @Test void corruptedCarrierNamespaceReceiptIsRejectedBeforeProjection()throws Exception {diffFixture();var receipt=mapper.readValue(jdbc.queryForObject("SELECT result_snapshot FROM pbac_tenant_baseline WHERE tenant_id=?",String.class,nativeTenant),Map.class);var carriers=(Map<String,Object>)receipt.get("carriers");var inbox=(Map<String,Object>)carriers.get("inbox");inbox.put("type","ui_action");jdbc.update("UPDATE pbac_tenant_baseline SET result_snapshot=? WHERE tenant_id=?",mapper.writeValueAsString(receipt),nativeTenant);assertThatThrownBy(()->diffs.diff(nativeTenant)).isInstanceOf(AccessDeniedException.class);}
}
