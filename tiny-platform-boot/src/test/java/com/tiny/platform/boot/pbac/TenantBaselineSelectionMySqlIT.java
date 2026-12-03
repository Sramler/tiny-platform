package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Native source predicates are applied before list totals/pages and exact immutable read PDP. */
class TenantBaselineSelectionMySqlIT extends WorkflowNativeDomainEngineEndMySqlIT {
    JdbcTenantBaselineSelection selection;final ObjectMapper mapper=new ObjectMapper();String visibleDocument;
    void selectionFixture()throws Exception {
        nativeFixture();
        jdbc.execute("ALTER TABLE permission MODIFY id BIGINT NOT NULL AUTO_INCREMENT,ADD permission_name VARCHAR(200),ADD module_code VARCHAR(64),ADD action_code VARCHAR(64),ADD permission_type VARCHAR(32),ADD description VARCHAR(255),ADD built_in_flag BOOLEAN,ADD created_at DATETIME,ADD updated_at DATETIME");
        jdbc.execute("CREATE TABLE api_endpoint(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,resource_level VARCHAR(16),name VARCHAR(100),title VARCHAR(200),uri VARCHAR(255),method VARCHAR(16),permission VARCHAR(128),required_permission_id BIGINT,enabled BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE api_endpoint_permission_requirement(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,api_endpoint_id BIGINT,requirement_group INT,sort_order INT,permission_id BIGINT,negated BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        migrate("404-pbac-tenant-baseline-selection.yaml");
        var registry=OperationRegistry.aggregate(List.of(new OperationRegistry.Module("existing",REGISTRY.operations()),ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("tenant-baseline-selection"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        releases=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore(source,registry,Set.of());
        String sourceCondition=new String(new PolicyReleaseCodec().encodeCondition(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"baselineKey")),new PolicyModel.Text("visible"))),StandardCharsets.UTF_8);
        Long list=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code=?",Long.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("tenant.baseline.list")).action())),read=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code=?",Long.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("tenant.baseline.read")).action()));
        for(Long permission:List.of(list,read)){jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(1,?,NULL)",permission);Long edge=jdbc.queryForObject("SELECT id FROM role_permission WHERE permission_id=?",Long.class,permission);jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,0)",edge,sourceCondition);}
        var policies=new ArrayList<>(releases.readActive().policies());policies.add(policy("baseline-list",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("tenant.baseline.list")).action()),("tenant-baseline-publication"),new PolicyModel.Constant(true)));policies.add(policy("baseline-read",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("tenant.baseline.read")).action()),("tenant-baseline-publication"),new PolicyModel.Constant(true)));releases.bootstrapIsolatedValidation(2,new PolicyRelease(3,policies,List.of()),"isolated-native-baseline-query");
        var payload=Map.of("schemaVersion",1,"templateKind","TENANT_BASELINE","roles",List.of(Map.of("code","ROLE_TENANT_ADMIN","name","Initial administrator","description","","initialAdministrator",true,"grants",List.of(Map.of("action",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-task.list")).action()),"condition",Map.of("kind","constant","value",true))))),"carriers",List.of(),"policies",List.of(Map.of("id","task-read","action",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-task.list")).action()),"effect","ALLOW","condition",Map.of("kind","constant","value",true),"obligations",List.of())));
        visibleDocument=" \n"+mapper.writeValueAsString(payload)+" \n";
        publish(301,"visible",1,visibleDocument);publish(302,"visible",2,visibleDocument);publish(303,"hidden",1,mapper.writeValueAsString(payload));
        var validator=new TenantBaselineTemplateValidator(registry,mapper);var nativeReader=new NativeTenantBaseline(source,mapper,validator,registry);
        selection=new JdbcTenantBaselineSelection(source,new DataSourceTransactionManager(source),releases,registry,nativeReader,mock(AuthorizationAuditService.class),mapper,"UTC");
    }
    @Test void nativeSourcePredicateFiltersBeforeCountAndPaginationAndReturnsServerRawDigest()throws Exception {
        selectionFixture();var page=selection.list(0,1);assertThat(page.total()).isEqualTo(2);assertThat(page.items()).hasSize(1);assertThat(page.items().getFirst().templateAssetId()).isEqualTo("302");assertThat(page.items().getFirst().templateSha256()).isEqualTo(hash(visibleDocument));
        assertThat(selection.list(1,1).items().getFirst().templateAssetId()).isEqualTo("301");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri LIKE '/platform/tenant-baselines%'",Integer.class)).isEqualTo(2);
    }
    @Test void exactNativeVersionReadRetainsHistoricalPublicationAndDeniesOtherSourceRange()throws Exception {
        selectionFixture();assertThat(selection.read("301","1").publication().templateSha256()).isEqualTo(hash(visibleDocument));
        assertThat(selection.read("301","1").payload()).containsEntry("templateKind","TENANT_BASELINE");
        assertThatThrownBy(()->selection.read("303","1")).isInstanceOf(RuntimeException.class);assertThatThrownBy(()->selection.read("301","2")).isInstanceOf(RuntimeException.class);
    }
    @Test void sourceRevocationAndTenantScopeCannotReadNativeBaselineThroughCachedIdentity()throws Exception {
        selectionFixture();jdbc.update("UPDATE permission SET enabled=FALSE WHERE permission_code=?",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("tenant.baseline.list")).action()));assertThatThrownBy(()->selection.list(0,20)).isInstanceOf(RuntimeException.class);
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);assertThatThrownBy(()->selection.read("301","1")).isInstanceOf(RuntimeException.class);
    }
    private void publish(long id,String key,int version,String document){jdbc.update("INSERT INTO workflow_governance_asset(id,scope_type,asset_type,asset_key,asset_name,action_code,version,status,payload_json) VALUES(?,'PLATFORM','TEMPLATE',?,'Native baseline','PUBLISH',?,'PUBLISHED',?)",id,key,version,document);jdbc.update("INSERT INTO workflow_governance_asset_head(asset_type,asset_key,asset_id,revision) VALUES('TEMPLATE',?,?,1) ON DUPLICATE KEY UPDATE asset_id=VALUES(asset_id),revision=revision+1",key,id);}
}
