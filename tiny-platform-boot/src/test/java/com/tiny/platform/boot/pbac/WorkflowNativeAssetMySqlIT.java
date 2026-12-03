package com.tiny.platform.boot.pbac;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.workflow.pbac.*;
import com.tiny.platform.workflow.api.*;
import java.time.Instant;
import java.util.*;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Actual native publication/CAS/consumer/rollback; shared production source proof has separate integration coverage. */
class WorkflowNativeAssetMySqlIT {
    JdbcTemplate admin,jdbc;String database;DriverManagerDataSource source;TransactionTemplate transaction;
    DelegatedWorkflowAssetAdapter adapter;WorkflowPublishedAssets consumers;DelegationAuthority authority;WorkflowDelegationInputs inputs;AuthorizationAuditService audit;
    @BeforeEach void setup()throws Exception {
        String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
        String prefix=env("PBAC_TEST_DATABASE_PREFIX","tp_pbac_");if(!prefix.matches("tp_pbac_(?:[a-f0-9]{16}_)?"))throw new IllegalArgumentException("Isolated test namespace required");
        String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/";
        String options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC&connectTimeout=5000&socketTimeout=30000";
        admin=new JdbcTemplate(new DriverManagerDataSource(base+options,env("DB_USER","root"),password));database=prefix+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");
        source=new DriverManagerDataSource(base+database+options,env("DB_USER","root"),password);jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE workflow_business_request(id BIGINT PRIMARY KEY)");
        migrate("187-workflow-governance-asset.yaml");migrate("388-pbac-workflow-business-delegation.yaml");
        transaction=new TransactionTemplate(new DataSourceTransactionManager(source));transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
        authority=mock(DelegationAuthority.class);inputs=mock(WorkflowDelegationInputs.class);audit=mock(AuthorizationAuditService.class);
        ObjectProvider<WorkflowAssetPayloadValidator> validators=mock(ObjectProvider.class);when(validators.orderedStream()).thenAnswer(call->java.util.stream.Stream.empty());
        var mapper=new ObjectMapper();adapter=new DelegatedWorkflowAssetAdapter(source,mapper,provider(authority),provider(inputs),validators,audit,com.tiny.platform.testsupport.OperationConfigurationFixture.load());consumers=new WorkflowPublishedAssets(source,mapper);
    }
    @AfterEach void cleanup(){if(admin!=null&&database!=null)admin.execute("DROP DATABASE IF EXISTS `"+database+"`");}
    private void migrate(String path)throws Exception{var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/"+path);migration.afterPropertiesSet();}
    private static <T>ObjectProvider<T> provider(T value){ObjectProvider<T> provider=mock(ObjectProvider.class);when(provider.getObject()).thenReturn(value);return provider;}
    private WorkflowBusinessDomainCommands.Command command(String family,String key,Map<String,Object> payload,String revision,String version) {
        var fields=Map.<String,Object>of("assetKey",key,"assetName","Native governed publication","assetPayload",payload,"expectedRevision",revision,"assetVersion",version);
        String hash="a".repeat(64);var submission=new WorkflowBusinessDomainCommands.Submission(7,"PLATFORM",null,10,family,"definition-1",hash,fields);
        var claims=adapter.bindings(submission);when(inputs.read(any())).thenReturn(new WorkflowDelegationInputs.Input(10,9,family,"definition-1","instance-1",hash,fields));
        UUID id=UUID.randomUUID();when(authority.revalidate(eq(id),eq(claims),eq("camunda-engine"),eq(DelegationAuthority.Stage.FINAL_COMMIT))).thenReturn(new DelegationAuthority.Delegation(id,claims,
            new DelegationAuthority.Evidence("original-proof","strong-state",Instant.EPOCH,Instant.now().plusSeconds(60),Instant.now().plusSeconds(30))));
        return new WorkflowBusinessDomainCommands.Command(10,family,"definition-1","instance-1","0",hash,fields,id,claims);
    }
    @Test void configurationPublicationChangesActualConsumerAndRejectsStaleHead() {
        transaction.executeWithoutResult(tx->{var result=adapter.execute(command("platform_config_change",WorkflowPublishedAssets.INPUT_LIMIT,Map.of("value",4096),"0","1"));assertThat(result.get("status")).isEqualTo("PUBLISHED");});
        transaction.executeWithoutResult(tx->{assertThat(consumers.submittedInputLimit()).isEqualTo(4096);
            assertThatThrownBy(()->command("platform_config_change",WorkflowPublishedAssets.INPUT_LIMIT,Map.of("value",8192),"0","2")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);});
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_governance_asset",Integer.class)).isEqualTo(1);
        assertThatThrownBy(()->jdbc.update("UPDATE workflow_governance_asset SET payload_json='{}'"))
            .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void publishedConnectorDisableIsConsumedAtNativeExecution() {
        transaction.executeWithoutResult(tx->adapter.execute(command("platform_connector_publish","platformTenantPlanChangeConnector",Map.of("enabled",false),"0","1")));
        transaction.executeWithoutResult(tx->assertThatThrownBy(()->consumers.assertConnectorEnabled("platformTenantPlanChangeConnector")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class));
        transaction.executeWithoutResult(tx->adapter.execute(command("platform_connector_publish","platformTenantPlanChangeConnector",Map.of("enabled",true),"1","2")));
        transaction.executeWithoutResult(tx->assertThatCode(()->consumers.assertConnectorEnabled("platformTenantPlanChangeConnector")).doesNotThrowAnyException());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_governance_asset",Integer.class)).isEqualTo(2);
    }
    @Test void auditFailureRollsBackPublicationAndHead() {
        when(audit.logDelegatedWorkflowMutation(eq(7L),eq("workflow-asset"),anyString(),anyString())).thenThrow(new IllegalStateException("audit unavailable"));
        assertThatThrownBy(()->transaction.executeWithoutResult(tx->adapter.execute(command("platform_config_change",WorkflowPublishedAssets.INPUT_LIMIT,Map.of("value",4096),"0","1")))).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_governance_asset",Integer.class)).isZero();assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_governance_asset_head",Integer.class)).isZero();
    }
    @Test void missingTemplateOwnerAndUnregisteredConnectorFailBeforeAuthority() {
        transaction.executeWithoutResult(tx->{assertThatThrownBy(()->command("platform_template_publish","template-one",Map.of("unchecked",true),"0","1")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
            assertThatThrownBy(()->command("platform_connector_publish","arbitraryScript",Map.of("enabled",true),"0","1")).isInstanceOf(IllegalArgumentException.class);});verifyNoInteractions(authority);
    }
    private static String env(String key,String fallback){String value=System.getenv(key);return value==null||value.isBlank()?fallback:value;}
}
