package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.workflow.api.*;
import com.tiny.platform.workflow.camunda7.pbac.*;
import java.time.*;
import java.util.*;
import liquibase.integration.spring.SpringLiquibase;
import org.camunda.bpm.engine.ProcessEngine;
import org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.assertj.core.api.Assertions.*;

/** Real source lineage, explicit native predicates, platform PEP and actual Camunda task claim. */
class NativeWorkflowPlatformAdmissionMySqlIT {
    static final String KEY="platform_tenant_onboarding";
    static final String APPROVE=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),KEY).orElseThrow().approve(com.tiny.platform.testsupport.OperationConfigurationFixture.load());
    static final String TRUE="{\"kind\":\"constant\",\"value\":true}";
    static final String FALSE="{\"kind\":\"constant\",\"value\":false}";
    static final OperationRegistry REGISTRY=OperationRegistry.aggregate(List.of(
        new OperationRegistry.Module("task",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-task.claim","workflow-task.complete","workflow-task.list")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("definition",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-definition.delete","workflow-definition.list","workflow-definition.read-xml","workflow-definition.start")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("business",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-business.platform_config_change.approve","workflow-business.platform_config_change.manage","workflow-business.platform_config_change.start","workflow-business.platform_connector_publish.approve","workflow-business.platform_connector_publish.manage","workflow-business.platform_connector_publish.start","workflow-business.platform_permission_publish.approve","workflow-business.platform_permission_publish.manage","workflow-business.platform_permission_publish.start","workflow-business.platform_role_baseline_change.approve","workflow-business.platform_role_baseline_change.manage","workflow-business.platform_role_baseline_change.start","workflow-business.platform_template_publish.approve","workflow-business.platform_template_publish.manage","workflow-business.platform_template_publish.start","workflow-business.platform_tenant_onboarding.approve","workflow-business.platform_tenant_onboarding.manage","workflow-business.platform_tenant_onboarding.start","workflow-business.platform_tenant_plan_change.approve","workflow-business.platform_tenant_plan_change.manage","workflow-business.platform_tenant_plan_change.start","workflow-business.platform_tenant_suspend_restore.approve","workflow-business.platform_tenant_suspend_restore.manage","workflow-business.platform_tenant_suspend_restore.start")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("instance",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-instance.activate","workflow-instance.delete","workflow-instance.list","workflow-instance.suspend")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("history",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-history-instance.list","workflow-history-task.list")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("asset",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-asset.configuration.publish","workflow-asset.connector.publish","workflow-asset.template.publish")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations())));
    final Clock clock=Clock.systemUTC();
    final PolicyModel.Scope scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
    JdbcTemplate admin,jdbc; DriverManagerDataSource source;String database,definition,instance,task;
    ProcessEngine engine;JdbcPolicyReleaseStore releases;
    @BeforeEach void setup()throws Exception {
        String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
        String prefix=env("PBAC_TEST_DATABASE_PREFIX","tp_pbac_");if(!prefix.matches("tp_pbac_(?:[a-f0-9]{16}_)?"))throw new IllegalArgumentException("Isolated schema namespace required");
        String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/";
        String options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC&connectTimeout=5000&socketTimeout=30000&nullDatabaseMeansCurrent=true&sessionVariables=transaction_isolation='READ-COMMITTED'";
        admin=new JdbcTemplate(new DriverManagerDataSource(base+options,env("DB_USER","root"),password));database=prefix+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");
        source=new DriverManagerDataSource(base+database+options,env("DB_USER","root"),password);jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY AUTO_INCREMENT,enabled BOOLEAN,account_non_expired BOOLEAN,account_non_locked BOOLEAN,credentials_non_expired BOOLEAN,nickname VARCHAR(100),email VARCHAR(254),phone VARCHAR(50))");
        jdbc.execute("CREATE TABLE platform_user_profile(id BIGINT PRIMARY KEY AUTO_INCREMENT,user_id BIGINT NOT NULL UNIQUE,status VARCHAR(16),display_name VARCHAR(100))");
        jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY AUTO_INCREMENT,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME)");
        jdbc.execute("CREATE TABLE tenant_user(id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,revision BIGINT NOT NULL DEFAULT 0)");
        jdbc.execute("CREATE TABLE role(id BIGINT PRIMARY KEY,tenant_id BIGINT,role_level VARCHAR(16),enabled BOOLEAN)");
        jdbc.execute("CREATE TABLE role_assignment(id BIGINT PRIMARY KEY,principal_type VARCHAR(16),principal_id BIGINT,role_id BIGINT,scope_type VARCHAR(16),scope_id BIGINT,tenant_id BIGINT,status VARCHAR(16),start_time DATETIME,end_time DATETIME)");
        jdbc.execute("CREATE TABLE role_hierarchy(id BIGINT PRIMARY KEY,child_role_id BIGINT,parent_role_id BIGINT,tenant_id BIGINT)");
        jdbc.execute("CREATE TABLE permission(id BIGINT PRIMARY KEY,permission_code VARCHAR(128),enabled BOOLEAN,tenant_id BIGINT,normalized_tenant_id BIGINT GENERATED ALWAYS AS(COALESCE(tenant_id,0)) STORED)");
        jdbc.execute("CREATE TABLE role_permission(id BIGINT PRIMARY KEY AUTO_INCREMENT,role_id BIGINT,permission_id BIGINT,tenant_id BIGINT,normalized_tenant_id BIGINT GENERATED ALWAYS AS(COALESCE(tenant_id,0)) STORED,UNIQUE(role_id,permission_id))");
        migrate("386-pbac-durable-delegation-source-proof.yaml");migrate("279-pbac-policy-release.yaml");migrate("183-user-token-security-state.yaml");
        jdbc.update("INSERT INTO `user`(id,enabled,account_non_expired,account_non_locked,credentials_non_expired) VALUES(7,TRUE,TRUE,TRUE,TRUE)");jdbc.update("INSERT INTO platform_user_profile(user_id,status) VALUES(7,'ACTIVE')");
        jdbc.update("INSERT INTO role VALUES(1,NULL,'PLATFORM',TRUE)");jdbc.update("INSERT INTO role_assignment VALUES(10,'USER',7,1,'PLATFORM',NULL,NULL,'ACTIVE','2000-01-01','2099-01-01')");
        grant(1,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-task.list")).action()),TRUE);grant(2,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-task.claim")).action()),TRUE);grant(3,APPROVE,TRUE);grant(4,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-definition.list")).action()),TRUE);grant(5,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-definition.start")).action()),TRUE);grant(6,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-instance.list")).action()),TRUE);
        grant(7,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-history-instance.list")).action()),TRUE);grant(8,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-history-task.list")).action()),TRUE);
        releases=new JdbcPolicyReleaseStore(source,REGISTRY,Set.of());
        releases.bootstrapIsolatedValidation(0,new PolicyRelease(1,List.of(
            policy("task-read",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-task.list")).action()),("workflow-task"),new PolicyModel.Constant(true)),
            policy("task-claim",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-task.claim")).action()),("workflow-task"),new PolicyModel.Constant(true)),
            policy("definition-read",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-definition.list")).action()),("workflow-definition"),new PolicyModel.Constant(true)),
            policy("definition-start",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-definition.start")).action()),("workflow-definition"),new PolicyModel.Constant(true)),
            policy("business-approve",APPROVE,("workflow-business-request"),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),new PolicyModel.Text(KEY))),
            policy("instance-read",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-instance.list")).action()),("workflow-instance"),new PolicyModel.Constant(true)),
            policy("history-instance",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-history-instance.list")).action()),("workflow-history-instance"),new PolicyModel.Constant(true)),
            policy("history-task",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-history-task.list")).action()),("workflow-history-task"),new PolicyModel.Constant(true))),List.of()),"isolated-native-platform-workflow-fixture");
        var configuration=new SpringTransactionsProcessEngineConfiguration();configuration.setProcessEngineName(database);configuration.setDataSource(source);configuration.setTransactionManager(new DataSourceTransactionManager(source));
        configuration.setDatabaseSchemaUpdate("true");configuration.setJobExecutorActivate(false);configuration.setMetricsEnabled(false);configuration.setDbMetricsReporterActivate(false);configuration.setHistory("full");configuration.setEnforceHistoryTimeToLive(false);
        configuration.setBeans(new HashMap<>());configuration.setProcessEnginePlugins(List.of(new WorkflowRepeatableReadTransactionPlugin(source,configuration.getTransactionManager())));engine=configuration.buildProcessEngine();
        deploy(null);definition=engine.getRepositoryService().createProcessDefinitionQuery().processDefinitionKey(KEY).withoutTenantId().singleResult().getId();
        instance=engine.getRuntimeService().startProcessInstanceById(definition,"pbac-request:91").getId();task=engine.getTaskService().createTaskQuery().processInstanceId(instance).singleResult().getId();
        // Explicit immutable request facts only. No historical request or engine variable identity bridge.
        for(String file:List.of("186-workflow-business-request.yaml","187-workflow-governance-asset.yaml","388-pbac-workflow-business-delegation.yaml","399-pbac-workflow-prepared-confirmation.yaml"))migrate(file);
        String requestHash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        jdbc.update("INSERT INTO workflow_business_request(id,scope_type,request_id,request_title,process_key,process_instance_id,process_definition_id,payload_json,status,submitted_subject_id,submitted_input_hash,submitted_input_keys) VALUES(91,'PLATFORM','native-workflow-91','Native workflow request',?,?,?,'{}','SUBMITTED',7,?,'[]')",KEY,instance,definition,requestHash);
        OwnedNativeAuthenticationFixture.installActualCredentialSchema(jdbc);
        authenticate();
    }
    @AfterEach void cleanup(){com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();TenantContext.clear();try{if(engine!=null)engine.close();}finally{if(admin!=null&&database!=null)admin.execute("DROP DATABASE IF EXISTS `"+database+"`");}}
    void grant(long id,String action,String condition){jdbc.update("INSERT INTO permission(id,permission_code,enabled,tenant_id) VALUES(?,?,TRUE,NULL)",id,action);jdbc.update("INSERT INTO role_permission(id,role_id,permission_id,tenant_id) VALUES(?,1,?,NULL)",id,id);jdbc.update("INSERT INTO pbac_grant_condition VALUES(?,?,0)",id,condition);}
    PolicyModel.Policy policy(String id,String action,String resource,PolicyModel.Condition condition){return new PolicyModel.Policy(id,scope,action,resource,PolicyModel.Effect.ALLOW,condition,Set.of());}
    void migrate(String file)throws Exception{var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/"+file);migration.afterPropertiesSet();}
    void deploy(String tenant){var deployment=engine.getRepositoryService().createDeployment();if(tenant!=null)deployment.tenantId(tenant);deployment.addString("native-platform.bpmn","""
        <?xml version="1.0" encoding="UTF-8"?>
        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="native-pbac">
          <process id="platform_tenant_onboarding" isExecutable="true"><startEvent id="start"/><sequenceFlow id="s1" sourceRef="start" targetRef="review"/><userTask id="review" name="Native review"/><sequenceFlow id="s2" sourceRef="review" targetRef="end"/><endEvent id="end"/></process>
        </definitions>
        """).deploy();}
    void authenticate(){var principal=new SecurityUser(7L,null,"native-reviewer","",List.of(),true,true,true,true);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of(org.springframework.security.core.authority.FactorGrantedAuthority.withAuthority("FACTOR_PASSWORD").issuedAt(clock.instant()).build())));TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeId(null);bindVerifiedFixtureCredential(null,"PLATFORM",null);}
    WorkflowTaskClaimExecutor claim(){return new WorkflowTaskClaimExecutor(source,new DataSourceTransactionManager(source),releases,new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),REGISTRY,clock,record->{},engine.getTaskService());}
    WorkflowTaskQueryExecutor tasks(){return new WorkflowTaskQueryExecutor(source,new DataSourceTransactionManager(source),releases,new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),REGISTRY,clock,record->{});}
    WorkflowDefinitionQueryExecutor definitions(){return new WorkflowDefinitionQueryExecutor(source,new DataSourceTransactionManager(source),releases,new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),REGISTRY,clock,record->{});}
    @Test void platformListAndClaimUseRealEngineAndOriginalSourcePredicates(){assertThat(tasks().query(new WorkflowTaskQuery(null,null,null,null,0,20)).content()).extracting(WorkflowTaskPage.Item::id).containsExactly(task);claim().claim(task);assertThat(engine.getTaskService().createTaskQuery().taskId(task).singleResult().getAssignee()).isEqualTo("7");}
    @Test void missingNativeFamilyPredicateNeverFallsBackToTaskClaim(){jdbc.update("DELETE FROM pbac_grant_condition WHERE role_permission_id=3");assertThatThrownBy(()->claim().claim(task)).isInstanceOf(AccessDeniedException.class);assertUnclaimed();}
    @Test void changedFamilyPredicateReevaluatesBeforeActualEngineMutation(){jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=3",FALSE);assertThatThrownBy(()->claim().claim(task)).isInstanceOf(PbacExecutionService.AuthorizationRejected.class);assertUnclaimed();}
    @Test void requestMustMatchExactDeployedDefinition(){jdbc.update("UPDATE workflow_business_request SET process_definition_id='different-definition'");assertThatThrownBy(()->claim().claim(task)).isInstanceOf(AccessDeniedException.class);assertUnclaimed();}
    @Test void nativeDefinitionProjectionUsesPlatformNullTenantAndCorrectLatestVersion(){deploy("21");deploy(null);var page=definitions().query(new WorkflowDefinitionQuery(null,KEY,0,20));assertThat(page.content()).hasSize(2);assertThat(page.content()).allSatisfy(item->assertThat(item.recordTenantId()).isNull());assertThat(page.content().stream().filter(item->item.allowedActions().contains("start")).count()).isEqualTo(1);}
    @Test void platformSubjectCannotClaimTenantTaskOrUseRevokedIdentity(){deploy("21");String target=engine.getRepositoryService().createProcessDefinitionQuery().processDefinitionKey(KEY).tenantIdIn("21").singleResult().getId();String tenantInstance=engine.getRuntimeService().startProcessInstanceById(target).getId();String tenantTask=engine.getTaskService().createTaskQuery().processInstanceId(tenantInstance).singleResult().getId();assertThatThrownBy(()->claim().claim(tenantTask)).isInstanceOf(AccessDeniedException.class);jdbc.update("UPDATE `user` SET enabled=FALSE WHERE id=7");assertThatThrownBy(()->tasks().query(new WorkflowTaskQuery(null,null,null,null,0,20))).isInstanceOf(AccessDeniedException.class);assertUnclaimed();}
    WorkflowInstanceQueryExecutor instances(){return new WorkflowInstanceQueryExecutor(source,new DataSourceTransactionManager(source),releases,new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),REGISTRY,clock,record->{});}
    WorkflowHistoryQueryExecutor history(){return new WorkflowHistoryQueryExecutor(source,new DataSourceTransactionManager(source),releases,new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),REGISTRY,clock,record->{});}
    @Test void platformInstanceAndHistoricalQueriesRemainInsideExactScopeWithIndependentSources(){
        deploy("21");String tenantDefinition=engine.getRepositoryService().createProcessDefinitionQuery().processDefinitionKey(KEY).tenantIdIn("21").singleResult().getId();engine.getRuntimeService().startProcessInstanceById(tenantDefinition);
        assertThat(instances().query(new WorkflowInstanceQuery(null,null,null,0,20)).totalElements()).isEqualTo(1);
        assertThat(history().instances(new WorkflowHistoryQuery(null,null,null,0,20)).totalElements()).isEqualTo(1);
        assertThat(history().tasks(new WorkflowHistoryQuery(null,null,null,0,20)).totalElements()).isEqualTo(1);
        jdbc.update("DELETE FROM pbac_grant_condition WHERE role_permission_id=7");
        assertThatThrownBy(()->history().instances(new WorkflowHistoryQuery(null,null,null,0,20))).isInstanceOf(AccessDeniedException.class);
        assertThat(history().tasks(new WorkflowHistoryQuery(null,null,null,0,20)).totalElements()).isEqualTo(1);
    }
    @Test void historyRemainsAuthorizedAfterDefinitionDeletionAndTaskCompletion(){
        claim().claim(task);engine.getTaskService().complete(task);engine.getRepositoryService().deleteProcessDefinitions().byIds(definition).delete();
        assertThat(history().instances(new WorkflowHistoryQuery(instance,null,true,0,20)).totalElements()).isEqualTo(1);
        assertThat(history().tasks(new WorkflowHistoryQuery(instance,null,true,0,20)).totalElements()).isEqualTo(1);
    }
    void assertUnclaimed(){assertThat(engine.getTaskService().createTaskQuery().taskId(task).singleResult().getAssignee()).isNull();}
    static String env(String key,String fallback){String value=System.getenv(key);return value==null||value.isBlank()?fallback:value;}
    /** Test authentication issues one immutable verified credential; revocation tests retain this original stamp. */
    void bindVerifiedFixtureCredential(Long tenant,String scope,Long scopeId){
        var original=OwnedNativeAuthenticationFixture.originalIssuer(jdbc,7L,tenant,clock,java.util.Set.of("FACTOR_PASSWORD"),clock.instant().plusSeconds(300));
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(original);
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(authentication.getPrincipal(),null,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors())));
    }

}
