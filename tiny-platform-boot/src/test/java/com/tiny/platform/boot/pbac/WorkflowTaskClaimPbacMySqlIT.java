package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskClaimExecutor;
import com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskCompletionExecutor;
import com.tiny.platform.workflow.camunda7.pbac.WorkflowInstanceStateExecutor;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import liquibase.integration.spring.SpringLiquibase;
import org.camunda.bpm.engine.TaskService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real MySQL PEP fixtures, including a real Camunda lifecycle and policy-filtered queries. */
class WorkflowTaskClaimPbacMySqlIT {
    // The workflow migrations below are replayed before the workflow CRUD suffix migration (600).
    private static final OperationRegistry HISTORICAL_OPERATIONS =
        com.tiny.platform.testsupport.OperationConfigurationFixture.historicalOwnership();
    private static final OperationRegistry REGISTRY = OperationRegistry.aggregate(List.of(
        new OperationRegistry.Module("engine", ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-engine.read")),HISTORICAL_OPERATIONS).operations()),
        new OperationRegistry.Module("content", ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-content.normalize","workflow-content.validate")),HISTORICAL_OPERATIONS).operations()),
        new OperationRegistry.Module("task", ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-task.claim","workflow-task.complete","workflow-task.list")),HISTORICAL_OPERATIONS).operations()),
        new OperationRegistry.Module("instance", ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-instance.activate","workflow-instance.delete","workflow-instance.list","workflow-instance.suspend")),HISTORICAL_OPERATIONS).operations()),
        new OperationRegistry.Module("history", ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-history-instance.list","workflow-history-task.list")),HISTORICAL_OPERATIONS).operations()),
        new OperationRegistry.Module("definition", ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-definition.delete","workflow-definition.list","workflow-definition.read-xml","workflow-definition.start")),HISTORICAL_OPERATIONS).operations()),
        new OperationRegistry.Module("model", ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-model.create","workflow-model.delete","workflow-model.deploy","workflow-model.groups","workflow-model.list","workflow-model.read-content","workflow-model.update","workflow-model.validate")),HISTORICAL_OPERATIONS).operations()),
        new OperationRegistry.Module("deployment", ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-deployment.create","workflow-deployment.delete","workflow-deployment.list")),HISTORICAL_OPERATIONS).operations())));
    private JdbcTemplate admin, jdbc;
    private String database;
    private boolean databaseCreated;
    private String databasePrefix;
    private javax.sql.DataSource source;
    private JdbcPolicyReleaseStore releases;
    private WorkflowTaskClaimExecutor executor;
    private WorkflowTaskCompletionExecutor completionExecutor;
    private TaskService tasks;
    private final MutableClock clock = new MutableClock();
    private final List<PbacExecutionService.AuditRecord> audit = new ArrayList<>();
    private boolean failAudit;
    private final PolicyModel.Scope scope = new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, "1");

    @BeforeEach void setup() throws Exception {
        String password = System.getenv("DB_PASSWORD");
        if (password == null || password.isBlank()) throw new IllegalStateException("DB_PASSWORD required");
        String base = "jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306") + "/";
        String options = "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC&connectTimeout=5000&socketTimeout=30000&nullDatabaseMeansCurrent=true&sessionVariables=transaction_isolation='READ-COMMITTED'";
        String user = env("DB_USER", "root");
        admin = new JdbcTemplate(new DriverManagerDataSource(base + options, user, password));
        databasePrefix = env("PBAC_TEST_DATABASE_PREFIX", "tp_pbac_");
        if (!databasePrefix.matches("tp_pbac_(?:[a-f0-9]{16}_)?")) {
            throw new IllegalArgumentException("Invalid isolated schema namespace");
        }
        database = databasePrefix + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE `" + database + "`");
        databaseCreated = true;
        source = new OwnedSourceDataSource(new DriverManagerDataSource(base + database + options, user, password)); jdbc = new NativeGrantFixtureJdbcTemplate(source);
        migrate("279-pbac-policy-release.yaml");
        migrate("426-human-policy-governance-entitlement.yaml");
        jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY AUTO_INCREMENT, enabled BOOLEAN, lifecycle_status VARCHAR(16), expires_at DATETIME)");
        jdbc.execute("CREATE TABLE `user` (id BIGINT PRIMARY KEY AUTO_INCREMENT, enabled BOOLEAN, account_non_expired BOOLEAN, account_non_locked BOOLEAN, credentials_non_expired BOOLEAN,nickname VARCHAR(100),email VARCHAR(254),phone VARCHAR(50))");
        jdbc.execute("CREATE TABLE tenant_user (id BIGINT PRIMARY KEY, user_id BIGINT, tenant_id BIGINT, status VARCHAR(16), joined_at DATETIME, left_at DATETIME, revision BIGINT NOT NULL DEFAULT 0)");
        jdbc.update("INSERT INTO tenant VALUES (1,TRUE,'ACTIVE',NULL),(2,TRUE,'ACTIVE',NULL)");
        jdbc.update("INSERT INTO `user`(id,enabled,account_non_expired,account_non_locked,credentials_non_expired) VALUES (7,TRUE,TRUE,TRUE,TRUE)");
        jdbc.update("INSERT INTO tenant_user(id,user_id,tenant_id,status,joined_at,left_at) VALUES (71,7,1,'ACTIVE','2026-09-19 00:00:00',NULL)");
        jdbc.execute("CREATE TABLE role (id BIGINT PRIMARY KEY, tenant_id BIGINT, role_level VARCHAR(16), enabled BOOLEAN, description VARCHAR(255) NULL)");
        jdbc.execute("CREATE TABLE role_assignment (id BIGINT PRIMARY KEY, principal_type VARCHAR(16), principal_id BIGINT, role_id BIGINT, scope_type VARCHAR(16), scope_id BIGINT, tenant_id BIGINT, status VARCHAR(16), start_time DATETIME, end_time DATETIME)");
        jdbc.execute("CREATE TABLE role_hierarchy (id BIGINT PRIMARY KEY AUTO_INCREMENT,child_role_id BIGINT, parent_role_id BIGINT, tenant_id BIGINT)");
        // Production carries these keys (041-add-tenant-user-and-role-assignment.yaml and
        // 483-local-resource-lock-indexes.yaml) and JdbcTenantRoleGrantFence / ExplicitNavigationSelections
        // address them with FORCE INDEX, so a fixture without them fails with BadSqlGrammarException
        // instead of exercising the authorization path.
        jdbc.execute("ALTER TABLE tenant_user ADD UNIQUE KEY uk_tenant_user_tenant_user (tenant_id, user_id)");
        jdbc.execute("CREATE INDEX idx_role_assignment_scope_subject ON role_assignment(tenant_id,principal_type,principal_id,scope_type,scope_id,role_id)");
        jdbc.execute("CREATE INDEX idx_role_hierarchy_tenant_child ON role_hierarchy(tenant_id,child_role_id,parent_role_id)");
        jdbc.execute("CREATE TABLE role_permission (id BIGINT PRIMARY KEY AUTO_INCREMENT,role_id BIGINT, permission_id BIGINT, tenant_id BIGINT,normalized_tenant_id BIGINT GENERATED ALWAYS AS(IFNULL(tenant_id,0)) STORED,UNIQUE(role_id,permission_id))");
        jdbc.execute("ALTER TABLE role_permission ADD UNIQUE KEY uk_role_permission_tenant (normalized_tenant_id, role_id, permission_id)");
        // 479-source-authorization.yaml cannot run here (its reviewed customChange pins the production
        // schema and release), so the fence's LEFT JOIN targets are created directly.
        jdbc.execute("CREATE TABLE pbac_source_authorization_receipt (receipt_id VARCHAR(128) NOT NULL PRIMARY KEY, role_permission_id BIGINT NOT NULL, binding_generation BIGINT NOT NULL, condition_generation BIGINT NOT NULL, condition_revision BIGINT NOT NULL, condition_sha256 CHAR(64) NOT NULL, scope_kind VARCHAR(16) NOT NULL, scope_id VARCHAR(64) NOT NULL, action VARCHAR(160) NOT NULL, resource_type VARCHAR(128) NOT NULL, authorization_document LONGTEXT NOT NULL, authorization_sha256 CHAR(64) NOT NULL, activated_epoch BIGINT NOT NULL, provenance_kind VARCHAR(32) NOT NULL, provenance_id VARCHAR(128) NOT NULL, created_at DATETIME(6) NOT NULL)");
        jdbc.execute("CREATE TABLE pbac_source_authorization (role_permission_id BIGINT NOT NULL PRIMARY KEY, receipt_id VARCHAR(128) NOT NULL, binding_generation BIGINT NOT NULL, condition_generation BIGINT NOT NULL, condition_revision BIGINT NOT NULL, condition_sha256 CHAR(64) NOT NULL, scope_kind VARCHAR(16) NOT NULL, scope_id VARCHAR(64) NOT NULL, action VARCHAR(160) NOT NULL, resource_type VARCHAR(128) NOT NULL, authorization_document LONGTEXT NOT NULL, authorization_sha256 CHAR(64) NOT NULL, activated_epoch BIGINT NOT NULL, provenance_kind VARCHAR(32) NOT NULL, provenance_id VARCHAR(128) NOT NULL, created_at DATETIME(6) NOT NULL)");
        jdbc.execute("CREATE TABLE permission (id BIGINT AUTO_INCREMENT PRIMARY KEY, permission_code VARCHAR(128), permission_name VARCHAR(128), module_code VARCHAR(64), action_code VARCHAR(64), permission_type VARCHAR(32), description VARCHAR(255), enabled BOOLEAN, built_in_flag BOOLEAN, tenant_id BIGINT, normalized_tenant_id BIGINT GENERATED ALWAYS AS (IFNULL(tenant_id,0)) STORED, created_at DATETIME, updated_at DATETIME)");
        jdbc.execute("CREATE TABLE api_endpoint (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,resource_level VARCHAR(32),name VARCHAR(128),title VARCHAR(128),uri VARCHAR(255),method VARCHAR(16),permission VARCHAR(128),required_permission_id BIGINT,enabled BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE api_endpoint_permission_requirement (tenant_id BIGINT,api_endpoint_id BIGINT,requirement_group INT,sort_order INT,permission_id BIGINT,negated BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        migrate("386-pbac-durable-delegation-source-proof.yaml");migrate("183-user-token-security-state.yaml");
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (1,?,TRUE,1)", ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.claim")).action()));
        jdbc.update("INSERT INTO role (id,tenant_id,role_level,enabled,description) VALUES (1,1,'TENANT',TRUE,NULL)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,1,1)");
        jdbc.update("INSERT INTO role_assignment VALUES (10,'USER',7,1,'TENANT',1,1,'ACTIVE','2026-09-19 00:00:00',NULL)");
        jdbc.execute("CREATE TABLE ACT_RU_TASK (ID_ VARCHAR(64) PRIMARY KEY,TENANT_ID_ VARCHAR(64),ASSIGNEE_ VARCHAR(64),SUSPENSION_STATE_ INT,PROC_DEF_ID_ VARCHAR(64),NAME_ VARCHAR(128),TASK_DEF_KEY_ VARCHAR(128),PROC_INST_ID_ VARCHAR(64))");
        jdbc.update("INSERT INTO ACT_RU_TASK VALUES ('task-1','1',NULL,1,'definition-1','Review','ReviewTask','instance-1')");
        jdbc.execute("CREATE TABLE ACT_RE_PROCDEF (ID_ VARCHAR(64) PRIMARY KEY, KEY_ VARCHAR(255), TENANT_ID_ VARCHAR(64))");
        jdbc.update("INSERT INTO ACT_RE_PROCDEF VALUES ('definition-1','native_review','1')");
        // WorkflowTaskCompletionExecutor locks the exact process root before any task mutation, so the owned
        // task fixture needs its root execution row; fixtures that assert on runtime instances recreate it.
        jdbc.execute("CREATE TABLE ACT_RU_EXECUTION (ID_ VARCHAR(64) PRIMARY KEY,PROC_INST_ID_ VARCHAR(64),PARENT_ID_ VARCHAR(64),TENANT_ID_ VARCHAR(64),SUSPENSION_STATE_ INT,PROC_DEF_ID_ VARCHAR(64))");
        jdbc.update("INSERT INTO ACT_RU_EXECUTION VALUES ('instance-1','instance-1',NULL,'1',1,'definition-1')");
        releases = new JdbcPolicyReleaseStore(source, REGISTRY, Set.of());
        releases.bootstrapIsolatedValidation(0, release(1, PolicyModel.Effect.ALLOW), "isolated-fixture");
        tasks = mock(TaskService.class);
        doAnswer(invocation -> { jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_=? WHERE ID_=?", invocation.getArgument(1, String.class), invocation.getArgument(0, String.class)); return null; }).when(tasks).claim(anyString(), anyString());
        executor = new WorkflowTaskClaimExecutor(source, new DataSourceTransactionManager(source), releases,
            new JdbcTenantRoleGrantFence(source, ZoneOffset.UTC, clock), REGISTRY, clock,
            record -> { if (failAudit) throw new IllegalStateException("audit unavailable"); audit.add(record); }, tasks);
        completionExecutor = new WorkflowTaskCompletionExecutor(source, new DataSourceTransactionManager(source), releases,
            new JdbcTenantRoleGrantFence(source, ZoneOffset.UTC, clock), REGISTRY, clock,
            record -> { if (failAudit) throw new IllegalStateException("audit unavailable"); audit.add(record); }, tasks, instanceExecutor(mock(org.camunda.bpm.engine.RuntimeService.class)));
        jdbc.execute("CREATE TABLE platform_user_profile(id BIGINT PRIMARY KEY AUTO_INCREMENT,user_id BIGINT NOT NULL UNIQUE,status VARCHAR(16),display_name VARCHAR(100))");
        OwnedNativeAuthenticationFixture.installActualCredentialSchema(jdbc);
        authenticate();
    }
    private void allowStart() {
        jdbc.execute("ALTER TABLE ACT_RE_PROCDEF ADD VERSION_ INT DEFAULT 1, ADD SUSPENSION_STATE_ INT DEFAULT 1");
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (104,?,TRUE,1)", ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.start")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,104,1)");
        releases.bootstrapIsolatedValidation(1, new PolicyRelease(2,List.of(new PolicyModel.Policy(
            "start",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.start")).action()),("workflow-definition"),
            PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),
                new PolicyModel.Text("native_review")),Set.of())),List.of()),"isolated-fixture");
    }
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowProcessStartExecutor startExecutor(
            org.camunda.bpm.engine.RuntimeService runtime,org.camunda.bpm.engine.IdentityService identity) {
        return new com.tiny.platform.workflow.camunda7.pbac.WorkflowProcessStartExecutor(source,
            new DataSourceTransactionManager(source),releases,new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),
            REGISTRY,clock,record->{ if(failAudit) throw new IllegalStateException("audit unavailable");audit.add(record); },runtime,identity);
    }
    @Test void processStartSelectsExactLatestDefinitionAndRestoresEngineIdentity() {
        allowStart();
        jdbc.update("INSERT INTO ACT_RE_PROCDEF VALUES ('definition-2','native_review','1',2,1)");
        var runtime=mock(org.camunda.bpm.engine.RuntimeService.class);
        var identity=mock(org.camunda.bpm.engine.IdentityService.class);
        var builder=mock(org.camunda.bpm.engine.runtime.ProcessInstantiationBuilder.class,RETURNS_SELF);
        var instance=mock(org.camunda.bpm.engine.runtime.ProcessInstanceWithVariables.class);
        when(runtime.createProcessInstanceById("definition-2")).thenReturn(builder);
        when(builder.execute()).thenReturn(instance);when(instance.getId()).thenReturn("started-1");
        var previous=new org.camunda.bpm.engine.impl.identity.Authentication("previous",List.of(),List.of("2"));
        when(identity.getCurrentAuthentication()).thenReturn(previous);
        var executor=startExecutor(runtime,identity);
        var captured=new java.util.concurrent.atomic.AtomicReference<com.tiny.platform.workflow.api.WorkflowProcessStart>();
        assertEquals("started-1",executor.execute("native_review",command->{
            captured.set(command);assertEquals("definition-2",command.context().processDefinitionId());
            assertEquals("1",command.context().recordTenantId());return command.start(java.util.Map.of("value",1));
        }));
        verify(identity).setAuthentication("7",List.of(),List.of("1"));verify(identity).setAuthentication(previous);
        verify(runtime,never()).createProcessInstanceByKey(anyString());
        assertThrows(IllegalStateException.class,()->captured.get().start(java.util.Map.of()));
    }
    @Test void processStartRejectsRevokedAndSuspendedBeforeBusinessCallback() {
        allowStart();var runtime=mock(org.camunda.bpm.engine.RuntimeService.class);
        var executor=startExecutor(runtime,mock(org.camunda.bpm.engine.IdentityService.class));
        jdbc.update("UPDATE ACT_RE_PROCDEF SET SUSPENSION_STATE_=2");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute("native_review",command->{fail("business callback");return null;}));
        jdbc.update("UPDATE ACT_RE_PROCDEF SET SUSPENSION_STATE_=1");jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute("native_review",command->{fail("business callback");return null;}));
        verifyNoInteractions(runtime);
    }
    @Test void processStartCannotSwallowEngineFailureAndCommitBusinessWrites() {
        allowStart();var runtime=mock(org.camunda.bpm.engine.RuntimeService.class);
        var identity=mock(org.camunda.bpm.engine.IdentityService.class);
        when(runtime.createProcessInstanceById(anyString())).thenThrow(new IllegalStateException("engine failed"));
        var executor=startExecutor(runtime,identity);
        assertThrows(IllegalStateException.class,()->executor.execute("native_review",command->{
            jdbc.update("UPDATE ACT_RU_TASK SET NAME_='must rollback'");
            try {command.start(java.util.Map.of());}catch(IllegalStateException expected) { }
            return "swallowed";
        }));
        assertEquals("Review",jdbc.queryForObject("SELECT NAME_ FROM ACT_RU_TASK",String.class));
        verify(identity).clearAuthentication();
    }
    @Test void processStartIdentityLookupFailureCannotBeSwallowedToCommit() {
        allowStart();var runtime=mock(org.camunda.bpm.engine.RuntimeService.class);
        var identity=mock(org.camunda.bpm.engine.IdentityService.class);
        when(identity.getCurrentAuthentication()).thenThrow(new IllegalStateException("identity unavailable"));
        var executor=startExecutor(runtime,identity);
        assertThrows(IllegalStateException.class,()->executor.execute("native_review",command->{
            jdbc.update("UPDATE ACT_RU_TASK SET NAME_='must rollback'");
            try {command.start(java.util.Map.of());}catch(IllegalStateException expected) { }
            return null;
        }));
        assertEquals("Review",jdbc.queryForObject("SELECT NAME_ FROM ACT_RU_TASK",String.class));
        verifyNoInteractions(runtime);
    }
    private void allowDefinitionOperations(long epoch) {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (171,?,TRUE,1),(172,?,TRUE,1)",((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()),((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.delete")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,171,1),(1,172,1)");
        releases.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,List.of(
            new PolicyModel.Policy("xml",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()),("workflow-definition-artifact"),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()),
            new PolicyModel.Policy("delete-definition",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.delete")).action()),("workflow-definition"),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of())),List.of()),"isolated-fixture");
    }
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowDefinitionExecutor definitionExecutor(org.camunda.bpm.engine.RepositoryService repository) {
        return new com.tiny.platform.workflow.camunda7.pbac.WorkflowDefinitionExecutor(source,new DataSourceTransactionManager(source),releases,
            new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),REGISTRY,clock,audit::add,repository);
    }
    private void definitionFixture() {
        jdbc.execute("ALTER TABLE ACT_RE_PROCDEF ADD SUSPENSION_STATE_ INT DEFAULT 1, ADD DEPLOYMENT_ID_ VARCHAR(64) DEFAULT 'deployment-1', ADD RESOURCE_NAME_ VARCHAR(255) DEFAULT 'review.bpmn'");
        allowDefinitionOperations(1);
    }
    @Test void definitionXmlRequiresCurrentSourceAndTrustedResourceIdentity() {
        definitionFixture();var repository=mock(org.camunda.bpm.engine.RepositoryService.class);
        when(repository.getResourceAsStream("deployment-1","review.bpmn"))
            .thenReturn(new java.io.ByteArrayInputStream("<definitions/>".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var executor=definitionExecutor(repository);
        assertEquals("<definitions/>",executor.readXml("definition-1"));
        assertEquals("12:deployment-1review.bpmn",audit.getLast().invocation().resourceId());
        jdbc.update("UPDATE ACT_RE_PROCDEF SET TENANT_ID_='2'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.readXml("definition-1"));
        jdbc.update("UPDATE ACT_RE_PROCDEF SET TENANT_ID_='1'");jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.readXml("definition-1"));
        verify(repository,times(1)).getResourceAsStream("deployment-1","review.bpmn");
    }
    @Test void xmlArtifactPolicyCannotUseDefinitionKeyToAuthorizeSiblingContent() {
        definitionFixture();
        assertThrows(IllegalArgumentException.class,()->releases.bootstrapIsolatedValidation(2,new PolicyRelease(3,List.of(
            new PolicyModel.Policy("unsafe-key",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()),("workflow-definition-artifact"),
                PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),new PolicyModel.Text("native_review")),Set.of())),List.of()),"isolated-fixture"));
        releases.bootstrapIsolatedValidation(2,new PolicyRelease(3,List.of(new PolicyModel.Policy("artifact",scope,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()),("workflow-definition-artifact"),PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId")),new PolicyModel.Text("another-deployment")),Set.of())),List.of()),"isolated-fixture");
        var repository=mock(org.camunda.bpm.engine.RepositoryService.class);
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->definitionExecutor(repository).readXml("definition-1"));
        verifyNoInteractions(repository);
    }
    @Test void definitionXmlRejectsOversizedResource() {
        definitionFixture();var repository=mock(org.camunda.bpm.engine.RepositoryService.class);
        when(repository.getResourceAsStream(anyString(),anyString())).thenReturn(new java.io.ByteArrayInputStream(new byte[4*1024*1024+1]));
        assertThrows(IllegalStateException.class,()->definitionExecutor(repository).readXml("definition-1"));
    }
    @Test void definitionDeletionNeverCascadesOrDeletesWholeDeployment() {
        instanceFixture();jdbc.update("DELETE FROM ACT_RU_EXECUTION");
        definitionFixture();var repository=mock(org.camunda.bpm.engine.RepositoryService.class);
        var select=mock(org.camunda.bpm.engine.repository.DeleteProcessDefinitionsSelectBuilder.class);
        var deletion=mock(org.camunda.bpm.engine.repository.DeleteProcessDefinitionsBuilder.class);
        when(repository.deleteProcessDefinitions()).thenReturn(select);when(select.byIds("definition-1")).thenReturn(deletion);
        definitionExecutor(repository).delete("definition-1");
        verify(deletion).delete();verify(deletion,never()).cascade();verify(repository,never()).deleteDeployment(anyString(),anyBoolean());
    }
    @Test void definitionMigrationRegistersIndependentActionsWithoutCopyingGrants() throws Exception {
        migrate("295-pbac-workflow-definition-operations.yaml");migrate("295-pbac-workflow-definition-operations.yaml");
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code IN ('workflow:definition:read-xml','workflow:definition:delete')",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    private void allowDefinitionRead(long epoch,PolicyModel.Condition condition) {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (173,?,TRUE,1)",((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.list")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,173,1)");
        releases.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,List.of(new PolicyModel.Policy("definition-read",scope,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.list")).action()),("workflow-definition"),PolicyModel.Effect.ALLOW,condition,Set.of())),List.of()),"isolated-fixture");
    }
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowDefinitionQueryExecutor definitionQueryExecutor() {
        return new com.tiny.platform.workflow.camunda7.pbac.WorkflowDefinitionQueryExecutor(source,new DataSourceTransactionManager(source),releases,
            new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),REGISTRY,clock,audit::add);
    }
    @Test void definitionQueryFiltersPolicyBeforeCountAndPage() {
        definitionFixture();
        jdbc.execute("ALTER TABLE ACT_RE_PROCDEF ADD NAME_ VARCHAR(255), ADD VERSION_ INT DEFAULT 1");
        jdbc.execute("CREATE TABLE ACT_RE_DEPLOYMENT (ID_ VARCHAR(64) PRIMARY KEY,TENANT_ID_ VARCHAR(64),DEPLOY_TIME_ DATETIME)");
        jdbc.update("INSERT INTO ACT_RE_DEPLOYMENT VALUES ('deployment-1','1','2026-09-01'),('deployment-2','2','2026-09-01')");
        jdbc.update("INSERT INTO ACT_RE_PROCDEF VALUES ('a','allowed','1',1,'deployment-1','a.bpmn','Allowed 1',1),('b','allowed','1',1,'deployment-1','b.bpmn','Allowed 2',2),('foreign','allowed','2',1,'deployment-2','f.bpmn','Allowed foreign',3),('unknown','allowed','1',0,'deployment-1','u.bpmn','Allowed unknown',4)");
        allowDefinitionRead(2,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),new PolicyModel.Text("allowed")));
        var executor=definitionQueryExecutor();
        var page=executor.query(new com.tiny.platform.workflow.api.WorkflowDefinitionQuery("Allowed",null,1,1));
        assertEquals(2,page.totalElements());assertEquals("a",page.content().getFirst().id());
        assertEquals(0,executor.query(new com.tiny.platform.workflow.api.WorkflowDefinitionQuery("' OR 1=1 --",null,0,10)).totalElements());
        assertEquals(0,executor.query(new com.tiny.platform.workflow.api.WorkflowDefinitionQuery(null,"native_review",0,10)).totalElements());
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.query(new com.tiny.platform.workflow.api.WorkflowDefinitionQuery(null,null,0,10)));
    }
    @Test void definitionProjectionSeparatesArtifactsDeletionAndLatestVersionStart() {
        definitionFixture();
        jdbc.execute("ALTER TABLE ACT_RE_PROCDEF ADD NAME_ VARCHAR(255), ADD VERSION_ INT DEFAULT 1");
        jdbc.execute("CREATE TABLE ACT_RE_DEPLOYMENT (ID_ VARCHAR(64) PRIMARY KEY,TENANT_ID_ VARCHAR(64),DEPLOY_TIME_ DATETIME)");
        jdbc.update("INSERT INTO ACT_RE_DEPLOYMENT VALUES ('deployment-1','1','2026-09-01')");
        jdbc.update("INSERT INTO ACT_RE_PROCDEF VALUES ('latest','native_review','1',1,'deployment-1','sibling.bpmn','Latest',2)");
        allowDefinitionRead(2,new PolicyModel.Constant(true));
        var query=definitionQueryExecutor();
        var request=new com.tiny.platform.workflow.api.WorkflowDefinitionQuery(null,null,0,20);
        assertTrue(query.query(request).content().stream().allMatch(item->item.allowedActions().equals(Set.of("view"))));
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (190,?,TRUE,1)",((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.start")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,190,1)");
        var policies=new ArrayList<>(releases.readActive().policies());
        policies.add(new PolicyModel.Policy("start",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.start")).action()),("workflow-definition"),
            PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.add(new PolicyModel.Policy("delete",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.delete")).action()),("workflow-definition"),
            PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.add(new PolicyModel.Policy("xml",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()),("workflow-definition-artifact"),
            PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"resourceName")),new PolicyModel.Text("review.bpmn")),Set.of()));
        releases.bootstrapIsolatedValidation(3,new PolicyRelease(4,policies,List.of()),"isolated-fixture");
        var page=query.query(request);
        assertEquals(Set.of("view","start","delete"),page.content().stream().filter(item->item.id().equals("latest")).findFirst().orElseThrow().allowedActions());
        assertEquals(Set.of("view","delete","read-xml"),page.content().stream().filter(item->item.id().equals("definition-1")).findFirst().orElseThrow().allowedActions());
        jdbc.update("UPDATE ACT_RE_PROCDEF SET SUSPENSION_STATE_=2 WHERE ID_='latest'");
        assertTrue(query.query(request).content().stream().noneMatch(item->item.allowedActions().contains("start")));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=172");
        assertTrue(query.query(request).content().stream().noneMatch(item->item.allowedActions().contains("delete")));
    }

    @Test void definitionQueryNeedsItsOwnGrantAndBoundsIntent() {
        definitionFixture();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->definitionQueryExecutor().query(new com.tiny.platform.workflow.api.WorkflowDefinitionQuery(null,null,0,10)));
        assertThrows(IllegalArgumentException.class,()->new com.tiny.platform.workflow.api.WorkflowDefinitionQuery(null,null,0,201));
    }
    @Test void definitionReadMigrationNeverInheritsOtherDefinitionGrants() throws Exception {
        migrate("296-pbac-workflow-definition-read.yaml");migrate("296-pbac-workflow-definition-read.yaml");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code='workflow:definition:read'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    private com.tiny.platform.workflow.api.WorkflowDeploymentCommand deploymentCommand() {
        return new com.tiny.platform.workflow.api.WorkflowDeploymentCommand(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" targetNamespace=\"test\"><process id=\"created\" isExecutable=\"true\"><startEvent id=\"start\"/><endEvent id=\"end\"/><sequenceFlow id=\"flow\" sourceRef=\"start\" targetRef=\"end\"/></process></definitions>",
            "Created",com.tiny.platform.workflow.api.WorkflowDeploymentCommand.Source.SAVED_MODEL);
    }
    private void allowDeploymentCreate(PolicyModel.Scope target,PolicyModel.Condition condition) {
        Long tenant=target.kind()==PolicyModel.ScopeKind.TENANT?1L:null;
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (176,?,TRUE,?)",((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-deployment.create")).action()),tenant);
        if(tenant==null) {
            jdbc.execute("CREATE TABLE IF NOT EXISTS platform_user_profile (id BIGINT PRIMARY KEY AUTO_INCREMENT,user_id BIGINT NOT NULL UNIQUE,status VARCHAR(16),display_name VARCHAR(100))");
            jdbc.update("INSERT INTO platform_user_profile(user_id,status) VALUES (7,'ACTIVE')");
            jdbc.update("INSERT INTO role (id,tenant_id,role_level,enabled,description) VALUES (2,NULL,'PLATFORM',TRUE,NULL)");
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (2,176,0)");
            jdbc.update("INSERT INTO role_assignment VALUES (20,'USER',7,2,'PLATFORM',NULL,NULL,'ACTIVE','2026-09-19',NULL)");
            var principal=new SecurityUser(7L,null,"alice","",List.of(),true,true,true,true);
            SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
            TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveScopeId(null);bindVerifiedFixtureCredential(null,"PLATFORM",null);
        } else jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,176,1)");
        releases.bootstrapIsolatedValidation(1,new PolicyRelease(2,List.of(new PolicyModel.Policy("deployment-create",target,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-deployment.create")).action()),("workflow-deployment"),PolicyModel.Effect.ALLOW,condition,Set.of())),List.of()),"isolated-fixture");
    }
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentCreationExecutor creationExecutor(org.camunda.bpm.engine.RepositoryService repository) {
        return new com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentCreationExecutor(new DataSourceTransactionManager(source),releases,
            new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),REGISTRY,clock,
            record->{if(failAudit)throw new IllegalStateException("audit unavailable");audit.add(record);},repository,
            new com.tiny.platform.workflow.core.BpmnValidationHelper());
    }
    @Test void deploymentCreationRejectsOtherGrantAndForeignScopeBeforeEngine() {
        var repository=mock(org.camunda.bpm.engine.RepositoryService.class);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->creationExecutor(repository).create(deploymentCommand()));
        TenantContext.setActiveScopeId(2L);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->creationExecutor(repository).create(deploymentCommand()));
        verifyNoInteractions(repository);
    }
    @Test void deploymentCreationBindsFinalDigestAndRejectsRevocation() throws Exception {
        var command=deploymentCommand();
        var normalized=new com.tiny.platform.workflow.core.BpmnValidationHelper().fixBpmnValidationErrors(command.bpmnXml());
        String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        allowDeploymentCreate(scope,new PolicyModel.All(List.of(
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"contentSha256")),new PolicyModel.Text(digest)),
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"source")),new PolicyModel.Text("SAVED_MODEL")))));
        var repository=mock(org.camunda.bpm.engine.RepositoryService.class);
        var builder=mock(org.camunda.bpm.engine.repository.DeploymentBuilder.class,RETURNS_SELF);
        var deployment=mock(org.camunda.bpm.engine.repository.Deployment.class);
        when(repository.createDeployment()).thenReturn(builder);when(builder.deploy()).thenReturn(deployment);when(deployment.getId()).thenReturn("created");
        // The receipt now reads the deployed definitions back, so the owned repository double must answer that query.
        var definitions=mock(org.camunda.bpm.engine.repository.ProcessDefinitionQuery.class,RETURNS_SELF);
        when(repository.createProcessDefinitionQuery()).thenReturn(definitions);when(definitions.list()).thenReturn(List.of());
        assertEquals("created",creationExecutor(repository).create(command).deploymentId());verify(builder).tenantId("1");
        assertEquals(digest,audit.getLast().invocation().resourceId());
        clearInvocations(repository);
        var changed=new com.tiny.platform.workflow.api.WorkflowDeploymentCommand(command.bpmnXml().replace("id=\"created\"","id=\"changed\""),command.name(),command.source());
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->creationExecutor(repository).create(changed));
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->creationExecutor(repository).create(command));
        verifyNoInteractions(repository);
    }
    @Test void platformCreationUsesOnlyCurrentPlatformSourceAndNoEngineTenant() {
        allowDeploymentCreate(new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),new PolicyModel.Constant(true));
        var repository=mock(org.camunda.bpm.engine.RepositoryService.class);
        var builder=mock(org.camunda.bpm.engine.repository.DeploymentBuilder.class,RETURNS_SELF);
        var deployment=mock(org.camunda.bpm.engine.repository.Deployment.class);
        when(repository.createDeployment()).thenReturn(builder);when(builder.deploy()).thenReturn(deployment);when(deployment.getId()).thenReturn("platform-created");
        var definitions=mock(org.camunda.bpm.engine.repository.ProcessDefinitionQuery.class,RETURNS_SELF);
        when(repository.createProcessDefinitionQuery()).thenReturn(definitions);when(definitions.list()).thenReturn(List.of());
        assertEquals("platform-created",creationExecutor(repository).create(deploymentCommand()).deploymentId());verify(builder,never()).tenantId(anyString());
        clearInvocations(repository);jdbc.update("UPDATE platform_user_profile SET status='DISABLED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->creationExecutor(repository).create(deploymentCommand()));
        verifyNoInteractions(repository);
    }
    @Test void deploymentCreationMigrationRetiresOldRouteWithoutCopyingGrants() throws Exception {
        jdbc.update("INSERT INTO api_endpoint (uri,method) VALUES ('/process/deploy-with-info','POST')");
        migrate("303-pbac-workflow-deployment-create.yaml");migrate("303-pbac-workflow-deployment-create.yaml");
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/process/deploy-with-info'",Integer.class));
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code='workflow:deployment:create'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void realDeploymentCreationRollsBackWithModelAndCommitExpiry() {
        expireOwnedAssignmentsAfter(2);
        allowDeploymentCreate(scope,new PolicyModel.Constant(true));
        jdbc.execute("DROP TABLE ACT_RU_TASK");jdbc.execute("DROP TABLE ACT_RE_PROCDEF");jdbc.execute("DROP TABLE IF EXISTS ACT_RU_EXECUTION");
        var manager=new DataSourceTransactionManager(source);
        var config=new org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration();
        config.setProcessEngineName(database);config.setDataSource(source);config.setTransactionManager(manager);
        config.setDatabaseSchemaUpdate("true");config.setJobExecutorActivate(false);config.setDbMetricsReporterActivate(false);
        config.setMetricsEnabled(false);config.setHistory("full");config.setEnforceHistoryTimeToLive(false);
        var engine=config.buildProcessEngine();
        try {
            var repository=engine.getRepositoryService();var creator=creationExecutor(repository);
            jdbc.execute("CREATE TABLE deployment_model_probe (id INT PRIMARY KEY)");
            var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
            tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(status->{
                creator.create(deploymentCommand());jdbc.update("INSERT INTO deployment_model_probe VALUES (1)");
                throw new IllegalStateException("model persistence failed");
            }));
            assertEquals(0,repository.createDeploymentQuery().count());
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM deployment_model_probe",Integer.class));
            Instant before=clock.now;
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(status->{
                creator.create(deploymentCommand());clock.now=clock.now.plusSeconds(2);
            }));
            assertEquals(0,repository.createDeploymentQuery().count());clock.now=before;
            failAudit=true;
            assertThrows(IllegalStateException.class,()->creator.create(deploymentCommand()));
            assertEquals(0,repository.createDeploymentQuery().count());failAudit=false;
            String id=creator.create(deploymentCommand()).deploymentId();
            assertEquals("1",repository.createDeploymentQuery().deploymentId(id).singleResult().getTenantId());
        } finally { engine.close(); }
    }

    private static final String DRAFT_XML="<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\"><process id=\"allowed\" name=\"Allowed\"/></definitions>";
    private void allowDrafts() {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (180,'workflow:model:create',TRUE,1),(181,'workflow:model:update',TRUE,1)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,180,1),(1,181,1)");
        var condition=new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedName")),new PolicyModel.Text("Allowed"));
        releases.bootstrapIsolatedValidation(1,new PolicyRelease(2,List.of(
            new PolicyModel.Policy("create",scope,"workflow:model:create","workflow-model",PolicyModel.Effect.ALLOW,condition,Set.of()),
            new PolicyModel.Policy("update",scope,"workflow:model:update","workflow-model",PolicyModel.Effect.ALLOW,condition,Set.of())),List.of()),"isolated-fixture");
    }
    /** Uses only setup's owned random database, destroyed by cleanup even on failure. */
    private final class JpaModelFixture implements AutoCloseable {
        final org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean factory=new org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean();
        final com.tiny.platform.infrastructure.workflow.service.ProcessModelService service;
        org.camunda.bpm.engine.ProcessEngine engine;
        boolean expireAfterEngine;
        JpaModelFixture() { this(false); }
        JpaModelFixture(boolean realEngine) {
            factory.setDataSource(source);factory.setJpaVendorAdapter(new org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter());
            factory.setManagedTypes(org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes.of(com.tiny.platform.infrastructure.workflow.model.ProcessModelEntity.class.getName()));
            factory.setJpaPropertyMap(java.util.Map.of("hibernate.hbm2ddl.auto","create-drop"));factory.afterPropertiesSet();
            var emf=factory.getObject();assertNotNull(emf);
            jdbc.execute("ALTER TABLE process_model ADD normalized_tenant_id BIGINT GENERATED ALWAYS AS (IFNULL(tenant_id,0)) STORED, ADD UNIQUE INDEX uk_fixture_model(scope_type,normalized_tenant_id,model_key,version)");
            var manager=new org.springframework.orm.jpa.JpaTransactionManager(emf);
            var store=new JdbcPolicyReleaseStore(source,REGISTRY,Set.of(),manager);
            var mutations=new com.tiny.platform.infrastructure.workflow.pbac.WorkflowModelMutationExecutor(source,manager,store,
                new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),
                REGISTRY,clock,record->{if(failAudit)throw new IllegalStateException("audit unavailable");audit.add(record);});
            var em=org.springframework.orm.jpa.SharedEntityManagerCreator.createSharedEntityManager(emf);
            var repository=new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(em).getRepository(com.tiny.platform.infrastructure.workflow.repository.ProcessModelRepository.class);
            var enginePort=mock(com.tiny.platform.workflow.api.ProcessEngineService.class);
            var bpmn=new com.tiny.platform.workflow.core.BpmnValidationHelper();
            var business=mock(com.tiny.platform.infrastructure.workflow.service.ProcessModelBusinessValidationService.class);
            when(business.validate(any(),any(),any())).thenReturn(com.tiny.platform.infrastructure.workflow.service.ProcessModelBusinessValidationService.BusinessValidationResult.empty());
            if(realEngine) {
                jdbc.execute("DROP TABLE ACT_RU_TASK");jdbc.execute("DROP TABLE ACT_RE_PROCDEF");jdbc.execute("DROP TABLE IF EXISTS ACT_RU_EXECUTION");
                var config=new org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration();
                config.setProcessEngineName(database);config.setDataSource(source);config.setTransactionManager(manager);
                config.setDatabaseSchemaUpdate("true");config.setJobExecutorActivate(false);config.setDbMetricsReporterActivate(false);
                config.setMetricsEnabled(false);config.setHistory("full");config.setEnforceHistoryTimeToLive(false);
                engine=config.buildProcessEngine();
                var creator=new com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentCreationExecutor(manager,store,
                    new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),
                    REGISTRY,clock,audit::add,engine.getRepositoryService(),bpmn);
                when(enginePort.deployProcess(any())).thenAnswer(invocation->{
                    var receipt=creator.create(invocation.getArgument(0));
                    if(expireAfterEngine) clock.now=clock.now.plusSeconds(2);
                    return receipt;
                });
            }
            var target=new com.tiny.platform.infrastructure.workflow.service.ProcessModelService(repository,
                bpmn,business,enginePort,mutations,
                mock(com.tiny.platform.application.oauth.workflow.model.ProcessModelQueries.class));
            var proxy=new org.springframework.aop.framework.ProxyFactory(target);proxy.setProxyTargetClass(true);
            proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(manager,new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
            service=(com.tiny.platform.infrastructure.workflow.service.ProcessModelService)proxy.getProxy();
        }
        public void close() { try { if(engine!=null)engine.close(); } finally { factory.destroy(); } }
    }
    private com.tiny.platform.application.oauth.workflow.model.ProcessModelRequests.Create draftRequest(String name,String xml) {
        return new com.tiny.platform.application.oauth.workflow.model.ProcessModelRequests.Create("allowed",name,"description",null,xml,"<svg/>");
    }
    @Test void modelDraftRealJpaWritesRequireProposedFactsAndCurrentSource() {
        allowDrafts();
        try(var fixture=new JpaModelFixture()) {
            assertThrows(PbacExecutionService.AuthorizationRejected.class,()->fixture.service.create(draftRequest("Denied",DRAFT_XML)));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM process_model",Integer.class));
            var created=fixture.service.create(draftRequest("Allowed",DRAFT_XML));
            assertEquals(DRAFT_XML,jdbc.queryForObject("SELECT bpmn_xml FROM process_model WHERE id=?",String.class,created.id()));
            String changed=DRAFT_XML.replace("name=\"Allowed\"","name=\"Changed\"");
            var update=new com.tiny.platform.application.oauth.workflow.model.ProcessModelRequests.Update("Allowed","new",changed,"<svg/>",created.lockVersion());
            var saved=fixture.service.update(created.id(),update);
            assertEquals(created.lockVersion()+1,saved.lockVersion());
            assertThrows(org.springframework.dao.OptimisticLockingFailureException.class,()->fixture.service.update(created.id(),update));
            jdbc.update("DELETE FROM role_permission WHERE permission_id=181");
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->fixture.service.update(created.id(),
                new com.tiny.platform.application.oauth.workflow.model.ProcessModelRequests.Update("Allowed",null,DRAFT_XML,null,saved.lockVersion())));
            assertEquals(changed,jdbc.queryForObject("SELECT bpmn_xml FROM process_model WHERE id=?",String.class,created.id()));
        }
    }
    @Test void modelDraftJpaRollsBackAuditFailureAndRejectsArchivedAndKeyChanges() {
        allowDrafts();
        try(var fixture=new JpaModelFixture()) {
            failAudit=true;
            assertThrows(IllegalStateException.class,()->fixture.service.create(draftRequest("Allowed",DRAFT_XML)));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM process_model",Integer.class));
            failAudit=false;var created=fixture.service.create(draftRequest("Allowed",DRAFT_XML));
            var changed=new com.tiny.platform.application.oauth.workflow.model.ProcessModelRequests.Update("Allowed",null,DRAFT_XML.replace("id=\"allowed\"","id=\"other\""),null,created.lockVersion());
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->fixture.service.update(created.id(),changed));
            jdbc.update("UPDATE process_model SET status='ARCHIVED' WHERE id=?",created.id());
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->fixture.service.update(created.id(),
                new com.tiny.platform.application.oauth.workflow.model.ProcessModelRequests.Update("Allowed",null,DRAFT_XML,null,created.lockVersion())));
            assertEquals("ARCHIVED",jdbc.queryForObject("SELECT status FROM process_model WHERE id=?",String.class,created.id()));
        }
    }
    @Test void modelDraftContentDigestCannotAuthorizeDifferentBytes() {
        allowDrafts();
        var draft=new com.tiny.platform.workflow.api.WorkflowModelDraft("allowed","Allowed",null,DRAFT_XML,null,null,null);
        releases.bootstrapIsolatedValidation(2,new PolicyRelease(3,List.of(new PolicyModel.Policy("exact-content",scope,"workflow:model:create","workflow-model",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedContentSha256")),new PolicyModel.Text(draft.contentDigest())),Set.of())),List.of()),"isolated-fixture");
        try(var fixture=new JpaModelFixture()) {
            assertThrows(PbacExecutionService.AuthorizationRejected.class,()->fixture.service.create(draftRequest("Allowed",DRAFT_XML.replace("Allowed","Changed"))));
            fixture.service.create(draftRequest("Allowed",DRAFT_XML));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM process_model",Integer.class));
        }
    }
    @Test void modelDraftMigrationDoesNotCopyConfigGrants() throws Exception {
        migrate("306-pbac-workflow-model-drafts.yaml");
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code IN ('workflow:model:create','workflow:model:update')",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON rp.permission_id=p.id WHERE p.permission_code IN ('workflow:model:create','workflow:model:update')",Integer.class));
        assertThrows(IllegalArgumentException.class,()->modelMutationExecutor().execute(("workflow-model.update"),1L,()->true));
    }

    @Test void modelDeploymentRequiresBothIndependentSourcesAndRollsBackRealJpaAndEngine() {
        expireOwnedAssignmentsAfter(2);
        allowDrafts();
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (182,'workflow:model:deploy',TRUE,1),(183,'workflow:deployment:create',TRUE,1)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,182,1)");
        releases.bootstrapIsolatedValidation(2,new PolicyRelease(3,List.of(
            new PolicyModel.Policy("draft",scope,"workflow:model:create","workflow-model",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()),
            new PolicyModel.Policy("model",scope,"workflow:model:deploy","workflow-model",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()),
            new PolicyModel.Policy("engine",scope,"workflow:deployment:create",("workflow-deployment"),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of())),List.of()),"isolated-fixture");
        try(var fixture=new JpaModelFixture(true)) {
            String xml=deploymentCommand().bpmnXml().replace("id=\"created\"","id=\"allowed\"");
            var created=fixture.service.create(draftRequest("Allowed",xml));
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->fixture.service.deploy(created.id()));
            assertEquals(0,fixture.engine.getRepositoryService().createDeploymentQuery().count());
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,183,1)");
            jdbc.update("DELETE FROM role_permission WHERE permission_id=182");
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->fixture.service.deploy(created.id()));
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,182,1)");
            fixture.expireAfterEngine=true;Instant before=clock.now;
            assertExpiredTenantSource(assertThrows(org.springframework.security.access.AccessDeniedException.class,()->fixture.service.deploy(created.id())));
            assertEquals(0,fixture.engine.getRepositoryService().createDeploymentQuery().count());
            assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM process_model WHERE id=?",String.class,created.id()));
            assertNull(jdbc.queryForObject("SELECT deployment_id FROM process_model WHERE id=?",String.class,created.id()));
            clock.now=before;fixture.expireAfterEngine=false;
            var deployed=fixture.service.deploy(created.id());
            assertEquals("DEPLOYED",deployed.status());
            assertEquals(1,fixture.engine.getRepositoryService().createDeploymentQuery().count());
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->fixture.service.deploy(created.id()));
            assertEquals(1,fixture.engine.getRepositoryService().createDeploymentQuery().count());
        }
    }
    @Test void modelDeploymentMigrationRequiresItsOwnAction() throws Exception {
        migrate("307-pbac-workflow-model-deploy.yaml");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code='workflow:model:deploy'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON rp.permission_id=p.id WHERE p.permission_code='workflow:model:deploy'",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN permission p ON p.id=e.required_permission_id WHERE e.uri='/process/models/{id}/deploy' AND p.permission_code='workflow:model:deploy'",Integer.class));
    }

    private void allowContent(String action,PolicyModel.Scope target) {
        boolean platform=target.kind()==PolicyModel.ScopeKind.PLATFORM;
        if(platform) {
            jdbc.execute("CREATE TABLE IF NOT EXISTS platform_user_profile (id BIGINT PRIMARY KEY AUTO_INCREMENT,user_id BIGINT NOT NULL UNIQUE,status VARCHAR(16),display_name VARCHAR(100))");
            jdbc.update("INSERT INTO platform_user_profile(user_id,status) VALUES (7,'ACTIVE')");
            jdbc.update("INSERT INTO role (id,tenant_id,role_level,enabled,description) VALUES (2,NULL,'PLATFORM',TRUE,NULL)");
            jdbc.update("INSERT INTO role_assignment VALUES (20,'USER',7,2,'PLATFORM',NULL,NULL,'ACTIVE','2026-09-19 00:00:00',NULL)");
            TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveScopeId(null);TenantContext.setActiveTenantId(null);
            var principal=new SecurityUser(7L,null,"alice","",List.of(),true,true,true,true);
            SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));bindVerifiedFixtureCredential(null,"PLATFORM",null);
        }
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (190,?,TRUE,?)",action,platform?null:1L);
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (?,190,?)",platform?2L:1L,platform?0L:1L);
        releases.bootstrapIsolatedValidation(1,new PolicyRelease(2,List.of(new PolicyModel.Policy("content",target,action,"workflow-content",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"contentSha256")),
                new PolicyModel.Text(new com.tiny.platform.workflow.api.WorkflowXmlContent(deploymentCommand().bpmnXml()).digest())),Set.of())),List.of()),"isolated-fixture");
    }
    private com.tiny.platform.infrastructure.workflow.pbac.WorkflowContentExecutor contentExecutor(com.tiny.platform.workflow.core.BpmnValidationHelper helper) {
        return new com.tiny.platform.infrastructure.workflow.pbac.WorkflowContentExecutor(new DataSourceTransactionManager(source),releases,
            new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),
            REGISTRY,clock,record->{if(failAudit)throw new IllegalStateException("audit unavailable");audit.add(record);},
            record->{if(failAudit)throw new IllegalStateException("audit unavailable");assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());},helper);
    }
    @Test void contentValidationChecksExactBytesAndRevocationBeforeParsing() {
        String xml=deploymentCommand().bpmnXml();
        var helper=spy(new com.tiny.platform.workflow.core.BpmnValidationHelper());var tools=contentExecutor(helper);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tools.validate(xml));verifyNoInteractions(helper);
        allowContent("workflow:content:validate",scope);
        assertTrue(tools.validate(xml).success());clearInvocations(helper);
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->tools.validate(xml.replace("created","changed")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tools.normalize(xml));verifyNoInteractions(helper);
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=10");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tools.validate(xml));verifyNoInteractions(helper);
    }
    @Test void contentNormalizationIsIndependentAndPlatformIdentityIsCurrent() {
        allowContent("workflow:content:normalize",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"));
        var helper=spy(new com.tiny.platform.workflow.core.BpmnValidationHelper());var tools=contentExecutor(helper);
        var result=tools.normalize(deploymentCommand().bpmnXml());
        assertNotNull(result.fixedBpmnXml());assertTrue(result.fixedBpmnXml().contains("historyTimeToLive"));
        clearInvocations(helper);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tools.validate(deploymentCommand().bpmnXml()));
        jdbc.update("UPDATE platform_user_profile SET status='DISABLED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tools.normalize(deploymentCommand().bpmnXml()));verifyNoInteractions(helper);
    }
    @Test void contentToolsRejectBudgetDtdOuterTransactionAndAuditFailure() {
        var helper=mock(com.tiny.platform.workflow.core.BpmnValidationHelper.class);var tools=contentExecutor(helper);
        assertThrows(IllegalArgumentException.class,()->tools.validate("x".repeat(4*1024*1024+1)));
        assertThrows(IllegalArgumentException.class,()->tools.validate("<!DOCTYPE foo SYSTEM 'file:///unread'><foo/>"));
        assertThrows(IllegalArgumentException.class,()->tools.validate("bad\ud800"));
        var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source));
        assertThrows(IllegalStateException.class,()->tx.execute(status->tools.validate(deploymentCommand().bpmnXml())));
        allowContent("workflow:content:validate",scope);failAudit=true;
        assertThrows(IllegalStateException.class,()->tools.validate(deploymentCommand().bpmnXml()));verifyNoInteractions(helper);
    }
    @Test void contentToolsMigrationDoesNotCopyLegacyConfigGrant() throws Exception {
        migrate("308-pbac-workflow-content-tools.yaml");
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code IN ('workflow:content:validate','workflow:content:normalize')",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON rp.permission_id=p.id WHERE p.permission_code IN ('workflow:content:validate','workflow:content:normalize')",Integer.class));
    }

    private com.tiny.platform.workflow.camunda7.pbac.WorkflowEngineReadExecutor engineReader() {
        return new com.tiny.platform.workflow.camunda7.pbac.WorkflowEngineReadExecutor(new DataSourceTransactionManager(source),releases,
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),REGISTRY,clock,
            record->{if(failAudit)throw new IllegalStateException("audit unavailable");audit.add(record);});
    }
    @Test void engineReadRequiresPlatformCurrentSourceAndMatchingResourcePolicy() {
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->engineReader().read());
        var platform=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        allowContent("workflow:content:validate",platform);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->engineReader().read());
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (191,'workflow:engine:read',TRUE,NULL)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (2,191,0)");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->engineReader().read());
        releases.bootstrapIsolatedValidation(2,new PolicyRelease(3,List.of(new PolicyModel.Policy("engine",platform,"workflow:engine:read","workflow-engine",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"engine")),new PolicyModel.Text("camunda")),Set.of())),List.of()),"isolated-fixture");
        var result=engineReader().read();assertEquals("camunda",result.engine());assertEquals(org.camunda.bpm.engine.ProcessEngine.VERSION,result.version());
        failAudit=true;assertThrows(IllegalStateException.class,()->engineReader().read());failAudit=false;
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=20");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->engineReader().read());
        jdbc.update("UPDATE role_assignment SET status='ACTIVE' WHERE id=20");jdbc.update("UPDATE platform_user_profile SET status='DISABLED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->engineReader().read());
    }
    @Test void engineReadMigrationRetiresIdentityCrudWithoutTouchingBusinessTenants() throws Exception {
        jdbc.update("INSERT INTO api_endpoint (id,tenant_id,uri,method) VALUES (901,NULL,'/process/tenant','POST'),(902,NULL,'/process/tenants','GET'),(903,1,'/process/engine/info','GET')");
        jdbc.update("INSERT INTO api_endpoint_permission_requirement (api_endpoint_id,permission_id) VALUES (901,1),(902,1),(903,1)");
        migrate("309-pbac-workflow-engine-read.yaml");
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri IN ('/process/tenant','/process/tenants') OR (uri='/process/engine/info' AND tenant_id IS NOT NULL)",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement WHERE api_endpoint_id IN (901,902,903)",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code='workflow:engine:read' AND tenant_id IS NULL",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON rp.permission_id=p.id WHERE p.permission_code='workflow:engine:read'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM tenant",Integer.class));
    }

    private void modelMutationFixture() {
        jdbc.execute("CREATE TABLE process_model (id BIGINT PRIMARY KEY,scope_type VARCHAR(16),tenant_id BIGINT,model_key VARCHAR(128),status VARCHAR(32),deployment_id VARCHAR(128),process_definition_id VARCHAR(255),name VARCHAR(200),normalized_tenant_id BIGINT GENERATED ALWAYS AS (IFNULL(tenant_id,0)) STORED)");
        jdbc.update("INSERT INTO process_model (id,scope_type,tenant_id,model_key,status,deployment_id,process_definition_id) VALUES (1,'TENANT',1,'allowed','DRAFT',NULL,NULL),(2,'TENANT',2,'allowed','DRAFT',NULL,NULL),(3,'PLATFORM',NULL,'allowed','DRAFT',NULL,NULL),(4,'TENANT',1,'hidden','DRAFT',NULL,NULL)");
    }
    private void allowModelMutation(long epoch,String action,PolicyModel.Scope target) {
        long permission=action.endsWith(":delete")?177:178;
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (?,?,TRUE,?)",permission,action,
            target.kind()==PolicyModel.ScopeKind.TENANT?1L:null);
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (?,?,?)",target.kind()==PolicyModel.ScopeKind.TENANT?1L:2L,permission,
            target.kind()==PolicyModel.ScopeKind.TENANT?1L:0L);
        releases.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,List.of(new PolicyModel.Policy("model-mutate",target,action,
            ("workflow-model"),PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelKey")),new PolicyModel.Text("allowed")),Set.of())),List.of()),"isolated-fixture");
    }
    private com.tiny.platform.infrastructure.workflow.pbac.WorkflowModelMutationExecutor modelMutationExecutor() {
        return new com.tiny.platform.infrastructure.workflow.pbac.WorkflowModelMutationExecutor(source,new DataSourceTransactionManager(source),releases,
            new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),REGISTRY,clock,
            record->{if(failAudit)throw new IllegalStateException("audit unavailable");audit.add(record);});
    }
    @Test void modelMutationsRequireIndependentSourceAndTrustedCurrentObject() {
        modelMutationFixture();var executor=modelMutationExecutor();
        String point=("workflow-model.delete");
        var writes=new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute(point,1L,writes::incrementAndGet));
        allowModelMutation(1,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-model.delete")).action()),scope);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute(point,2L,writes::incrementAndGet));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute(point,3L,writes::incrementAndGet));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->executor.execute(point,4L,writes::incrementAndGet));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute(
            ("workflow-model.validate"),1L,writes::incrementAndGet));
        assertEquals(0,writes.get());
        Integer affected=executor.execute(point,1L,()->jdbc.update("DELETE FROM process_model WHERE id=1"));assertEquals(1,affected);
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute(point,4L,writes::incrementAndGet));
    }
    @Test void modelMutationRollsBackCallbackAuditFailureAndExpiry() {
        expireOwnedAssignmentsAfter(2);
        modelMutationFixture();allowModelMutation(1,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-model.validate")).action()),scope);
        String point=("workflow-model.validate");var executor=modelMutationExecutor();
        assertThrows(IllegalStateException.class,()->executor.execute(point,1L,()->{
            jdbc.update("UPDATE process_model SET status='VALIDATED' WHERE id=1");throw new IllegalStateException("save failed");
        }));
        Instant before=clock.now;
        assertExpiredTenantSource(assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute(point,1L,()->{
            jdbc.update("UPDATE process_model SET status='VALIDATED' WHERE id=1");clock.now=clock.now.plusSeconds(2);return true;
        })));
        assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM process_model WHERE id=1",String.class));clock.now=before;
        failAudit=true;
        assertThrows(IllegalStateException.class,()->executor.execute(point,1L,()->jdbc.update("DELETE FROM process_model WHERE id=1")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM process_model WHERE id=1",Integer.class));
        var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source));
        assertThrows(IllegalStateException.class,()->tx.execute(status->executor.execute(point,1L,()->true)));
    }
    @Test void platformModelMutationCannotBorrowTenantSourceOrMutateTenantModel() {
        modelMutationFixture();var platformScope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        allowDeploymentCreate(platformScope,new PolicyModel.Constant(true));
        allowModelMutation(2,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-model.validate")).action()),platformScope);
        String point=("workflow-model.validate");var executor=modelMutationExecutor();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute(point,1L,()->true));
        assertTrue(executor.execute(point,3L,()->true));
        jdbc.update("UPDATE platform_user_profile SET status='DISABLED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute(point,3L,()->true));
    }
    @Test void modelMutationMigrationNeverCopiesLegacyConfigGrants() throws Exception {
        migrate("304-pbac-workflow-model-mutations.yaml");migrate("304-pbac-workflow-model-mutations.yaml");
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code IN ('workflow:model:delete','workflow:model:validate')",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    private void modelQueryFixture() {
        modelMutationFixture();
        jdbc.execute("ALTER TABLE process_model ADD description TEXT,ADD version INT NOT NULL DEFAULT 1,ADD validation_status VARCHAR(32) DEFAULT 'NOT_VALIDATED',"
            +"ADD process_definition_key VARCHAR(128),ADD process_definition_version INT,ADD created_by VARCHAR(128),ADD created_at DATETIME,ADD updated_by VARCHAR(128),"
            +"ADD updated_at DATETIME,ADD deployed_by VARCHAR(128),ADD deployed_at DATETIME,ADD lock_version BIGINT NOT NULL DEFAULT 0,ADD bpmn_xml LONGTEXT,ADD svg LONGTEXT,ADD validation_summary TEXT,ADD KEY idx_process_model_scope_updated (scope_type,normalized_tenant_id,updated_at),ADD UNIQUE KEY uk_process_model_scope_key_version (scope_type,normalized_tenant_id,model_key,version)");
        jdbc.update("UPDATE process_model SET name='Allowed',bpmn_xml='<secret-model/>',svg='<secret-svg/>',updated_at='2026-09-20'");
        // The summary projection joins ACT_RE_PROCDEF on DEPLOYMENT_ID_/SUSPENSION_STATE_/VERSION_ to decide the
        // current runtime version, and several fixtures already add some of these columns themselves.
        ensureColumn("ACT_RE_PROCDEF","DEPLOYMENT_ID_","VARCHAR(64)");
        ensureColumn("ACT_RE_PROCDEF","SUSPENSION_STATE_","INT DEFAULT 1");
        ensureColumn("ACT_RE_PROCDEF","VERSION_","INT DEFAULT 1");
    }
    /** Fixtures compose Camunda-shaped tables incrementally, so a shared column is added only when absent. */
    private void ensureColumn(String table,String column,String definition) {
        Integer present=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?",Integer.class,table,column);
        if(present==null||present==0) jdbc.execute("ALTER TABLE `"+table+"` ADD COLUMN `"+column+"` "+definition);
    }
    private void allowModelRead(long epoch,PolicyModel.Scope target,PolicyModel.Condition condition) {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (179,?,TRUE,?)",
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-model.groups","workflow-model.list")).action()),target.kind()==PolicyModel.ScopeKind.TENANT?1L:null);
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (?,179,?)",target.kind()==PolicyModel.ScopeKind.TENANT?1L:2L,target.kind()==PolicyModel.ScopeKind.TENANT?1L:0L);
        var policies=new ArrayList<>(releases.readActive().policies());
        policies.add(new PolicyModel.Policy("model-read",target,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-model.groups","workflow-model.list")).action()),
            ("workflow-model"),PolicyModel.Effect.ALLOW,condition,Set.of()));
        releases.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,policies,List.of()),"isolated-fixture");
    }
    private com.tiny.platform.infrastructure.workflow.pbac.WorkflowModelQueryExecutor modelQueryExecutor() {
        return new com.tiny.platform.infrastructure.workflow.pbac.WorkflowModelQueryExecutor(source,new DataSourceTransactionManager(source),releases,
            new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),
            REGISTRY,clock,record->{if(failAudit)throw new IllegalStateException("audit unavailable");audit.add(record);});
    }
    @Test void modelSummariesFilterBeforePaginationAndHideContentAndHiddenRuntimeVersions() throws Exception {
        modelQueryFixture();
        jdbc.update("INSERT INTO process_model (id,scope_type,tenant_id,model_key,name,status,version,deployment_id,deployed_at,updated_at) VALUES "
            +"(5,'TENANT',1,'allowed','Allowed v2','DEPLOYED',2,'dep2','2026-09-18','2026-09-18'),(6,'TENANT',1,'allowed','SECRET HIDDEN v3','DEPLOYED',3,'dep3','2026-09-19','2026-09-19')");
        allowModelRead(1,scope,new PolicyModel.All(List.of(
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelKey")),new PolicyModel.Text("allowed")),
            new PolicyModel.Not(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelId")),new PolicyModel.Text("6"))))));
        var executor=modelQueryExecutor();var query=new com.tiny.platform.workflow.api.WorkflowModelQuery(null,null,1,1);
        var page=executor.list(query);assertEquals(2,page.totalElements());assertEquals(1L,page.content().getFirst().id());
        var groups=executor.groups(new com.tiny.platform.workflow.api.WorkflowModelQuery(null,null,0,10));
        assertEquals(1,groups.totalElements());var group=groups.content().getFirst();assertEquals(2,group.versionCount());
        assertEquals(2,group.latestVersion());assertNull(group.currentRuntimeVersion());assertNull(group.hasUndeployedChanges());
        String json=new tools.jackson.databind.ObjectMapper().writeValueAsString(groups);
        assertFalse(json.contains("bpmnXml"));assertFalse(json.contains("secret-model"));assertFalse(json.contains("secret-svg"));assertFalse(json.contains("SECRET HIDDEN"));
        assertEquals(Set.of("view"),group.latestModel().allowedActions());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.content(1L));
        assertEquals(0,executor.list(new com.tiny.platform.workflow.api.WorkflowModelQuery("' OR 1=1 --",null,0,10)).totalElements());
    }
    @Test void modelContentNeedsIndependentCurrentSourceObjectPolicyAndPayloadBudget() {
        modelQueryFixture();
        String action=((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-model.read-content")).action());
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (180,?,TRUE,1)",action);
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,180,1)");
        releases.bootstrapIsolatedValidation(1,new PolicyRelease(2,List.of(new PolicyModel.Policy("content",scope,action,
            ("workflow-model"),PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelId")),new PolicyModel.Text("1")),Set.of())),List.of()),"isolated-fixture");
        var executor=modelQueryExecutor();assertEquals("<secret-model/>",executor.content(1L).bpmnXml());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.content(2L));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->executor.content(4L));
        jdbc.update("UPDATE process_model SET bpmn_xml=REPEAT('x',4194305) WHERE id=1");
        assertThrows(IllegalStateException.class,()->executor.content(1L));
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.content(1L));
    }
    @Test void modelSummaryProjectionUsesIndependentMutationPolicyAndLiveRevocation() {
        modelQueryFixture();allowModelMutation(1,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-model.delete")).action()),scope);
        allowModelRead(2,scope,new PolicyModel.Constant(true));var executor=modelQueryExecutor();
        var query=new com.tiny.platform.workflow.api.WorkflowModelQuery(null,"allowed",0,10);
        assertEquals(Set.of("view","delete"),executor.list(query).content().getFirst().allowedActions());
        jdbc.update("UPDATE permission SET enabled=FALSE WHERE id=177");
        assertEquals(Set.of("view"),executor.list(query).content().getFirst().allowedActions());
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.groups(query));
    }
    @Test void platformModelQueryUsesPlatformIdentityAndDoesNotReadTenantRows() {
        modelQueryFixture();var platformScope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        allowDeploymentCreate(platformScope,new PolicyModel.Constant(true));allowModelRead(2,platformScope,new PolicyModel.Constant(true));
        var executor=modelQueryExecutor();var page=executor.list(new com.tiny.platform.workflow.api.WorkflowModelQuery(null,null,0,10));
        assertEquals(1,page.totalElements());assertEquals(3L,page.content().getFirst().id());
        jdbc.update("UPDATE platform_user_profile SET status='DISABLED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.list(new com.tiny.platform.workflow.api.WorkflowModelQuery(null,null,0,10)));
    }
    @Test void modelReadMigrationDoesNotCopyOtherGrants() throws Exception {
        migrate("305-pbac-workflow-model-read.yaml");migrate("305-pbac-workflow-model-read.yaml");
        assertEquals(9,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code IN ('workflow:model:read','workflow:model:read-content')",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    private void allowDeploymentRead(long epoch,PolicyModel.Condition condition) {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (174,?,TRUE,1)",((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-deployment.list")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,174,1)");
        releases.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,List.of(new PolicyModel.Policy("deployment-read",scope,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-deployment.list")).action()),("workflow-deployment"),PolicyModel.Effect.ALLOW,condition,Set.of())),List.of()),"isolated-fixture");
    }
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentQueryExecutor deploymentQueryExecutor() {
        return new com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentQueryExecutor(source,new DataSourceTransactionManager(source),releases,
            new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source, ZoneOffset.UTC, clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source, ZoneOffset.UTC), REGISTRY,clock,audit::add);
    }
    @Test void deploymentQueryFiltersPolicyAndTenantBeforeCountAndPage() {
        jdbc.execute("CREATE TABLE ACT_RE_DEPLOYMENT (ID_ VARCHAR(64) PRIMARY KEY,NAME_ VARCHAR(255),SOURCE_ VARCHAR(255),TENANT_ID_ VARCHAR(64),DEPLOY_TIME_ DATETIME)");
        jdbc.update("INSERT INTO ACT_RE_DEPLOYMENT VALUES ('a','Allowed A','manual','1','2026-09-01'),('b','Allowed B','manual','1','2026-09-02'),('c','Hidden','other','1','2026-09-03'),('d','Foreign','manual','2','2026-09-04')");
        allowDeploymentRead(1,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"source")),new PolicyModel.Text("manual")));
        var executor=deploymentQueryExecutor();
        var page=executor.query(new com.tiny.platform.workflow.api.WorkflowDeploymentQuery(null,null,1,1));
        assertEquals(2,page.totalElements());assertEquals("a",page.content().getFirst().id());
        assertEquals(0,executor.query(new com.tiny.platform.workflow.api.WorkflowDeploymentQuery("' OR 1=1 --",null,0,10)).totalElements());
        assertEquals(0,executor.query(new com.tiny.platform.workflow.api.WorkflowDeploymentQuery(null,"other",0,10)).totalElements());
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.query(new com.tiny.platform.workflow.api.WorkflowDeploymentQuery(null,null,0,10)));
    }
    @Test void deploymentQueryRejectsOtherGrantsAndPlatformScope() {
        var query=new com.tiny.platform.workflow.api.WorkflowDeploymentQuery(null,null,0,10);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->deploymentQueryExecutor().query(query));
        TenantContext.setActiveScopeType("PLATFORM");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->deploymentQueryExecutor().query(query));
        assertThrows(IllegalArgumentException.class,()->new com.tiny.platform.workflow.api.WorkflowDeploymentQuery(null,null,0,201));
    }
    @Test void deploymentReadMigrationNeverCopiesExistingRoleGrants() throws Exception {
        migrate("301-pbac-workflow-deployment-read.yaml");migrate("301-pbac-workflow-deployment-read.yaml");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code='workflow:deployment:read'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    private void allowDeploymentDelete(long epoch,PolicyModel.Condition condition) {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (175,?,TRUE,1)",((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-deployment.delete")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,175,1)");
        var policies=new ArrayList<>(releases.readActive().policies());
        policies.add(new PolicyModel.Policy("deployment-delete",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-deployment.delete")).action()),("workflow-deployment"),
            PolicyModel.Effect.ALLOW,condition,Set.of()));
        releases.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,policies,List.of()),"isolated-fixture");
    }
    private org.camunda.bpm.engine.RepositoryService deploymentDeleteFixture() {
        jdbc.execute("CREATE TABLE ACT_RE_DEPLOYMENT (ID_ VARCHAR(64) PRIMARY KEY,NAME_ VARCHAR(255),SOURCE_ VARCHAR(255),TENANT_ID_ VARCHAR(64),DEPLOY_TIME_ DATETIME)");
        jdbc.update("INSERT INTO ACT_RE_DEPLOYMENT VALUES ('deployment-1','Owned','manual','1','2026-09-01'),('foreign','Foreign','manual','2','2026-09-01')");
        jdbc.execute("ALTER TABLE ACT_RE_PROCDEF ADD DEPLOYMENT_ID_ VARCHAR(64)");
        jdbc.update("UPDATE ACT_RE_PROCDEF SET DEPLOYMENT_ID_='deployment-1'");
        jdbc.execute("DROP TABLE IF EXISTS ACT_RU_EXECUTION");
        jdbc.execute("CREATE TABLE ACT_RU_EXECUTION (ID_ VARCHAR(64) PRIMARY KEY,PROC_DEF_ID_ VARCHAR(64))");
        jdbc.execute("CREATE TABLE ACT_HI_PROCINST (ID_ VARCHAR(64) PRIMARY KEY,PROC_DEF_ID_ VARCHAR(64))");
        return mock(org.camunda.bpm.engine.RepositoryService.class);
    }
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentDeletionExecutor deploymentDeletionExecutor(org.camunda.bpm.engine.RepositoryService repository) {
        return new com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentDeletionExecutor(source,new DataSourceTransactionManager(source),releases,
            new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source, ZoneOffset.UTC, clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source, ZoneOffset.UTC), REGISTRY,clock,audit::add,repository);
    }
    /** Same authenticated JVM observes another node's committed revocation; only owned fixture data. */
    void observeCrossNodeRevocation() throws Exception {
        var repository=deploymentDeleteFixture();
        allowDeploymentRead(1,new PolicyModel.Constant(true));
        allowDeploymentDelete(2,new PolicyModel.Constant(true));
        modelQueryFixture();
        allowModelRead(3,scope,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelKey")),new PolicyModel.Text("allowed")));
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (178,'workflow:model:validate',TRUE,1)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,178,1)");
        var modelPolicies=new ArrayList<>(releases.readActive().policies());
        modelPolicies.add(new PolicyModel.Policy("shared-model",scope,"workflow:model:validate","workflow-model",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        releases.bootstrapIsolatedValidation(4,new PolicyRelease(5,modelPolicies,List.of()),"isolated-fixture");
        var modelQuery=modelQueryExecutor();var modelMutation=modelMutationExecutor();
        var modelRequest=new com.tiny.platform.workflow.api.WorkflowModelQuery(null,null,0,10);
        assertEquals(1,modelQuery.list(modelRequest).totalElements());
        modelMutation.execute(("workflow-model.validate"),1L,
            ()->jdbc.update("UPDATE process_model SET status='VALIDATED' WHERE id=1"));
        var query=deploymentQueryExecutor();
        var deletion=deploymentDeletionExecutor(repository);
        var request=new com.tiny.platform.workflow.api.WorkflowDeploymentQuery(null,null,0,10);
        assertEquals(Set.of("view","delete"),query.query(request).content().getFirst().allowedActions());
        jdbc.execute("CREATE TABLE pbac_probe_control (id INT PRIMARY KEY,stage VARCHAR(32) NOT NULL) ENGINE=InnoDB");
        jdbc.update("INSERT INTO pbac_probe_control VALUES (1,'READY')");
        System.out.println("READY BUSINESS SHARED " + database);
        System.out.flush();
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(120);
        while(!"REVOKED".equals(jdbc.queryForObject("SELECT stage FROM pbac_probe_control WHERE id=1",String.class))) {
            if(System.nanoTime()>=deadline) throw new IllegalStateException("Cross-node revocation not received");
            Thread.sleep(100);
        }
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.query(request));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->deletion.delete("deployment-1"));
        verifyNoInteractions(repository);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ACT_RE_DEPLOYMENT WHERE ID_='deployment-1'",Integer.class));
        System.out.println("PASS BUSINESS SHARED workflow query and deletion reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->modelQuery.list(modelRequest));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->modelMutation.execute(
            ("workflow-model.validate"),1L,
            ()->jdbc.update("UPDATE process_model SET status='DRAFT' WHERE id=1")));
        assertEquals("VALIDATED",jdbc.queryForObject("SELECT status FROM process_model WHERE id=1",String.class));
        System.out.println("PASS BUSINESS SHARED model query and mutation reject committed remote revocation");
    }

    @Test void deploymentDeletionRequiresIndependentGrantAndCurrentOwnership() {
        var repository=deploymentDeleteFixture();var deletion=deploymentDeletionExecutor(repository);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->deletion.delete("deployment-1"));
        allowDeploymentDelete(1,new PolicyModel.Constant(true));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->deletion.delete("foreign"));
        deletion.delete("deployment-1");verify(repository).deleteDeployment("deployment-1",false);
        verify(repository,never()).deleteDeployment(anyString(),eq(true));
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->deletion.delete("deployment-1"));
    }
    @Test void deploymentDeletionPreservesRuntimeAndHistoricalBusinessRecords() {
        var repository=deploymentDeleteFixture();allowDeploymentDelete(1,new PolicyModel.Constant(true));
        var deletion=deploymentDeletionExecutor(repository);
        jdbc.update("INSERT INTO ACT_RU_EXECUTION VALUES ('running','definition-1')");
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->deletion.delete("deployment-1"));
        jdbc.update("DELETE FROM ACT_RU_EXECUTION");jdbc.update("INSERT INTO ACT_HI_PROCINST VALUES ('history','definition-1')");
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->deletion.delete("deployment-1"));
        verifyNoInteractions(repository);assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ACT_HI_PROCINST",Integer.class));
    }
    @Test void deploymentDeletionRollsBackEngineWritesWhenAuthorityExpires() {
        expireOwnedAssignmentsAfter(2);
        var repository=deploymentDeleteFixture();allowDeploymentDelete(1,new PolicyModel.Constant(true));
        doAnswer(call->{jdbc.update("DELETE FROM ACT_RE_PROCDEF WHERE DEPLOYMENT_ID_='deployment-1'");
            jdbc.update("DELETE FROM ACT_RE_DEPLOYMENT WHERE ID_='deployment-1'");clock.now=clock.now.plusSeconds(2);return null;
        }).when(repository).deleteDeployment("deployment-1",false);
        assertExpiredTenantSource(assertThrows(org.springframework.security.access.AccessDeniedException.class,()->deploymentDeletionExecutor(repository).delete("deployment-1")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ACT_RE_DEPLOYMENT WHERE ID_='deployment-1'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ACT_RE_PROCDEF WHERE DEPLOYMENT_ID_='deployment-1'",Integer.class));
    }
    @Test void deploymentDeleteProjectionUsesIndependentCurrentObjectPolicy() {
        deploymentDeleteFixture();allowDeploymentRead(1,new PolicyModel.Constant(true));
        var query=new com.tiny.platform.workflow.api.WorkflowDeploymentQuery(null,null,0,10);
        assertEquals(Set.of("view"),deploymentQueryExecutor().query(query).content().getFirst().allowedActions());
        allowDeploymentDelete(2,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId")),new PolicyModel.Text("deployment-1")));
        assertEquals(Set.of("view","delete"),deploymentQueryExecutor().query(query).content().getFirst().allowedActions());
        jdbc.update("DELETE FROM role_permission WHERE permission_id=175");
        assertEquals(Set.of("view"),deploymentQueryExecutor().query(query).content().getFirst().allowedActions());
    }
    @Test void deploymentDeleteCarrierDoesNotCopyLegacyControlGrants() throws Exception {
        migrate("302-pbac-workflow-deployment-delete.yaml");migrate("302-pbac-workflow-deployment-delete.yaml");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code='workflow:deployment:delete'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    private org.camunda.bpm.engine.RuntimeService instanceFixture() {
        jdbc.execute("DROP TABLE IF EXISTS ACT_RU_EXECUTION");
        jdbc.execute("CREATE TABLE ACT_RU_EXECUTION (ID_ VARCHAR(64) PRIMARY KEY,PROC_INST_ID_ VARCHAR(64),PARENT_ID_ VARCHAR(64),TENANT_ID_ VARCHAR(64),SUSPENSION_STATE_ INT,PROC_DEF_ID_ VARCHAR(64))");
        jdbc.update("INSERT INTO ACT_RU_EXECUTION VALUES ('instance-1','instance-1',NULL,'1',1,'definition-1')");
        var runtime = mock(org.camunda.bpm.engine.RuntimeService.class);
        doAnswer(call -> { jdbc.update("UPDATE ACT_RU_EXECUTION SET SUSPENSION_STATE_=2 WHERE ID_=?", call.getArgument(0, String.class)); return null; })
            .when(runtime).suspendProcessInstanceById(anyString());
        doAnswer(call -> { jdbc.update("UPDATE ACT_RU_EXECUTION SET SUSPENSION_STATE_=1 WHERE ID_=?", call.getArgument(0, String.class)); return null; })
            .when(runtime).activateProcessInstanceById(anyString());
        return runtime;
    }
    private void allowInstanceState(long epoch) {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (101,?,TRUE,1),(102,?,TRUE,1)",
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.suspend")).action()), ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.activate")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,101,1),(1,102,1)");
        var policies = new ArrayList<PolicyModel.Policy>();
        policies.add(new PolicyModel.Policy("suspend", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.suspend")).action()), ("workflow-instance"),
            PolicyModel.Effect.ALLOW, new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), new PolicyModel.Flag(false)), Set.of()));
        policies.add(new PolicyModel.Policy("activate", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.activate")).action()), ("workflow-instance"),
            PolicyModel.Effect.ALLOW, new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), new PolicyModel.Flag(true)), Set.of()));
        releases.bootstrapIsolatedValidation(epoch, new PolicyRelease(epoch+1, policies, List.of()), "isolated-fixture");
    }
    private WorkflowInstanceStateExecutor instanceExecutor(org.camunda.bpm.engine.RuntimeService runtime) {
        return new WorkflowInstanceStateExecutor(source, new DataSourceTransactionManager(source), releases,
            new JdbcTenantRoleGrantFence(source, ZoneOffset.UTC, clock), new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock), new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC), REGISTRY, clock,
            record -> { if (failAudit) throw new IllegalStateException("audit unavailable"); audit.add(record); }, runtime,ZoneOffset.UTC,(actor,scope,tenant,command,instance,cause,detail)->{throw new AssertionError("State-only fixture cannot cancel a process");},new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(source,clock,ZoneOffset.UTC));
    }
    private int instanceState() {
        return jdbc.queryForObject("SELECT SUSPENSION_STATE_ FROM ACT_RU_EXECUTION WHERE ID_='instance-1'", Integer.class);
    }
    @Test void instanceStateTransitionsUseDedicatedSourcesAndCurrentObjectFacts() {
        var runtime = instanceFixture(); allowInstanceState(1);
        var adapter = new com.tiny.platform.workflow.camunda7.CamundaProcessEngineService();
        org.springframework.test.util.ReflectionTestUtils.setField(adapter, "instanceStateExecutor", instanceExecutor(runtime));
        var controller = new com.tiny.platform.application.oauth.workflow.ProcessController();
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "processEngineService", adapter);
        assertEquals(200, controller.suspendInstance("instance-1").getStatusCode().value());
        assertEquals(2, instanceState());
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> controller.suspendInstance("instance-1"));
        assertEquals(200, controller.activateInstance("instance-1").getStatusCode().value());
        assertEquals(1, instanceState());
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> controller.suspendInstance("instance-1"));
        verify(runtime, times(1)).suspendProcessInstanceById("instance-1");
    }
    @Test void instanceStateRejectsCrossTenantChildUnknownStateAndOuterTransaction() {
        var runtime = instanceFixture(); allowInstanceState(1); var executor = instanceExecutor(runtime);
        jdbc.update("UPDATE ACT_RU_EXECUTION SET TENANT_ID_='2'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> executor.suspend("instance-1"));
        jdbc.update("UPDATE ACT_RU_EXECUTION SET TENANT_ID_='1',PARENT_ID_='parent'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> executor.suspend("instance-1"));
        jdbc.update("UPDATE ACT_RU_EXECUTION SET PARENT_ID_=NULL,SUSPENSION_STATE_=NULL");
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> executor.suspend("instance-1"));
        new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source)).execute(status -> {
            assertThrows(IllegalStateException.class, () -> executor.suspend("instance-1")); return null;
        });
        verifyNoInteractions(runtime);
    }
    @Test void instanceStateRejectsMissingDedicatedGrantAndDenyPolicy() {
        var runtime = instanceFixture(); var executor = instanceExecutor(runtime);
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> executor.suspend("instance-1"));
        allowInstanceState(1);
        releases.bootstrapIsolatedValidation(2, new PolicyRelease(3, List.of(new PolicyModel.Policy("deny", scope,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.suspend")).action()), ("workflow-instance"), PolicyModel.Effect.DENY,
            new PolicyModel.Constant(true), Set.of())), List.of()), "isolated-fixture");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> executor.suspend("instance-1"));
        assertEquals(1, instanceState()); verifyNoInteractions(runtime);
    }
    @Test void instanceStateAuditAndExpiredSourceNeverCommitEngineChanges() {
        expireOwnedAssignmentsAfter(2);
        var runtime = instanceFixture(); allowInstanceState(1); var executor = instanceExecutor(runtime);
        failAudit=true;
        assertThrows(IllegalStateException.class, () -> executor.suspend("instance-1"));
        assertEquals(1, instanceState()); verifyNoInteractions(runtime);
        failAudit=false;
        doAnswer(call -> { jdbc.update("UPDATE ACT_RU_EXECUTION SET SUSPENSION_STATE_=2"); clock.now=clock.now.plusSeconds(2); return null; })
            .when(runtime).suspendProcessInstanceById(anyString());
        assertExpiredTenantSource(assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> executor.suspend("instance-1")));
        assertEquals(1, instanceState());
    }
    @Test void concurrentInstanceSuspensionCannotReuseTheEarlierObjectState() throws Exception {
        var runtime = instanceFixture(); allowInstanceState(1);
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        var competitor = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<?>>();
        try {
            var first = new WorkflowInstanceStateExecutor(source, new DataSourceTransactionManager(source), releases,
                new JdbcTenantRoleGrantFence(source, ZoneOffset.UTC, clock), new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock), new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC), REGISTRY, clock, record -> {
                    var started = new java.util.concurrent.CountDownLatch(1);
                    competitor.set(pool.submit(() -> {
                        authenticate();
                        try {
                            started.countDown();
                            assertThrows(org.springframework.security.access.AccessDeniedException.class,
                                () -> instanceExecutor(runtime).suspend("instance-1"));
                        } finally { com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();SecurityContextHolder.clearContext(); TenantContext.clear(); }
                    }));
                    try {
                        assertTrue(started.await(2, java.util.concurrent.TimeUnit.SECONDS));
                        assertThrows(java.util.concurrent.TimeoutException.class,
                            () -> competitor.get().get(150, java.util.concurrent.TimeUnit.MILLISECONDS));
                    } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                }, runtime,ZoneOffset.UTC,(actor,scope,tenant,command,instance,cause,detail)->{throw new AssertionError("State-only fixture cannot cancel a process");},new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(source,clock,ZoneOffset.UTC));
            first.suspend("instance-1");
            competitor.get().get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(2, instanceState());
            verify(runtime, times(1)).suspendProcessInstanceById("instance-1");
        } finally { pool.shutdownNow(); assertTrue(pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)); }
    }
    @Test void instanceStateRejectsMissingIdentityAndPlatformOrMismatchedScope() {
        var runtime = instanceFixture(); allowInstanceState(1); var executor = instanceExecutor(runtime);
        TenantContext.setActiveScopeType("PLATFORM");
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> executor.suspend("instance-1"));
        TenantContext.setActiveScopeType("TENANT"); TenantContext.setActiveScopeId(2L);
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> executor.suspend("instance-1"));
        TenantContext.setActiveScopeId(1L); SecurityContextHolder.clearContext();
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> executor.suspend("instance-1"));
        verifyNoInteractions(runtime);
    }
    @Test void instanceStateMigrationRegistersBothActionsWithoutCopyingLegacyGrants() throws Exception {
        migrate("290-pbac-workflow-instance-state.yaml"); migrate("290-pbac-workflow-instance-state.yaml");
        assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code IN ('workflow:instance:suspend','workflow:instance:activate')", Integer.class));
        assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code IN ('workflow:instance:suspend','workflow:instance:activate')", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM role_permission", Integer.class));
    }
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowInstanceQueryExecutor instanceQueryExecutor() {
        return new com.tiny.platform.workflow.camunda7.pbac.WorkflowInstanceQueryExecutor(source, new DataSourceTransactionManager(source),
            releases, new JdbcTenantRoleGrantFence(source, ZoneOffset.UTC, clock), REGISTRY, clock, audit::add);
    }
    private void allowInstanceRead(long epoch, PolicyModel.Condition condition) {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (103,?,TRUE,1)", ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.list")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,103,1)");
        releases.bootstrapIsolatedValidation(epoch, new PolicyRelease(epoch+1, List.of(new PolicyModel.Policy("instance-read", scope,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.list")).action()), ("workflow-instance"), PolicyModel.Effect.ALLOW, condition, Set.of())), List.of()), "isolated-fixture");
    }
    @Test void instanceActionsAreIndependentAndMatchCurrentSourceState() {
        instanceFixture(); jdbc.execute("ALTER TABLE ACT_RE_PROCDEF ADD NAME_ VARCHAR(255)");
        jdbc.update("INSERT INTO ACT_RU_EXECUTION VALUES ('instance-2','instance-2',NULL,'1',2,'definition-1')");
        allowInstanceRead(1,new PolicyModel.Constant(true));
        var query=instanceQueryExecutor();
        var request=new com.tiny.platform.workflow.api.WorkflowInstanceQuery(null,null,null,0,20);
        assertTrue(query.query(request).content().stream().allMatch(item->item.allowedActions().equals(Set.of("view"))));
        var policies=new ArrayList<>(releases.readActive().policies());
        int id=180;
        for(String action:List.of(((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.suspend")).action()),((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.activate")).action()),((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.delete")).action()))) {
            jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (?, ?, TRUE, 1)",id,action);
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,?,1)",id++);
            policies.add(new PolicyModel.Policy(action,scope,action,("workflow-instance"),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        releases.bootstrapIsolatedValidation(2,new PolicyRelease(3,policies,List.of()),"isolated-fixture");
        var page=query.query(request);
        assertEquals(Set.of("view","suspend","delete"),page.content().getFirst().allowedActions());
        assertEquals(Set.of("view","activate","delete"),page.content().getLast().allowedActions());
        jdbc.update("DELETE FROM role_permission WHERE permission_id=182");
        page=query.query(request);
        assertEquals(Set.of("view","suspend"),page.content().getFirst().allowedActions());
        assertEquals(Set.of("view","activate"),page.content().getLast().allowedActions());
        policies.add(new PolicyModel.Policy("deny-activate",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.activate")).action()),("workflow-instance"),
            PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of()));
        releases.bootstrapIsolatedValidation(3,new PolicyRelease(4,policies,List.of()),"isolated-fixture");
        assertEquals(Set.of("view"),query.query(request).content().getLast().allowedActions());
    }

    @Test void instanceListFiltersBeforePaginationAndOmitsProcessVariables() {
        instanceFixture();
        jdbc.execute("ALTER TABLE ACT_RE_PROCDEF ADD NAME_ VARCHAR(255)");
        jdbc.update("INSERT INTO ACT_RU_EXECUTION VALUES ('instance-2','instance-2',NULL,'1',2,'definition-1'),('other','other',NULL,'2',1,'definition-1'),('child','instance-1','instance-1','1',1,'definition-1'),('unknown','unknown',NULL,'1',NULL,'definition-1')");
        allowInstanceRead(1, new PolicyModel.Constant(true));
        var query = instanceQueryExecutor();
        var page = query.query(new com.tiny.platform.workflow.api.WorkflowInstanceQuery(null,null,null,1,1));
        assertEquals(2, page.totalElements()); assertEquals(1,page.content().size());
        assertEquals("instance-2",page.content().getFirst().id());
        assertTrue(page.content().getFirst().suspended());
        var json = new tools.jackson.databind.ObjectMapper().writeValueAsString(page);
        assertFalse(json.contains("variables")); assertFalse(json.contains("startTime"));
        assertEquals(1,query.query(new com.tiny.platform.workflow.api.WorkflowInstanceQuery("instance-1","native_review","active",0,10)).totalElements());
        assertEquals(0,query.query(new com.tiny.platform.workflow.api.WorkflowInstanceQuery("' OR 1=1 --",null,null,0,10)).totalElements());
        releases.bootstrapIsolatedValidation(2, new PolicyRelease(3, List.of(
            new PolicyModel.Policy("allow", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.list")).action()), ("workflow-instance"),
                PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true),Set.of()),
            new PolicyModel.Policy("deny-suspended", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.list")).action()), ("workflow-instance"),
                PolicyModel.Effect.DENY, new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")),new PolicyModel.Flag(true)),Set.of())),List.of()),"isolated-fixture");
        assertEquals(1, query.query(new com.tiny.platform.workflow.api.WorkflowInstanceQuery(null,null,null,0,10)).totalElements());
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> query.query(new com.tiny.platform.workflow.api.WorkflowInstanceQuery(null,null,null,0,10)));
    }
    @Test void instanceListMissingPolicyAndInvalidBudgetsFailClosed() {
        instanceFixture(); jdbc.execute("ALTER TABLE ACT_RE_PROCDEF ADD NAME_ VARCHAR(255)");
        var query = instanceQueryExecutor();
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> query.query(new com.tiny.platform.workflow.api.WorkflowInstanceQuery(null,null,null,0,10)));
        assertThrows(IllegalArgumentException.class, () -> new com.tiny.platform.workflow.api.WorkflowInstanceQuery(null,null,"completed",0,10));
        assertThrows(IllegalArgumentException.class, () -> new com.tiny.platform.workflow.api.WorkflowInstanceQuery(null,null,null,0,201));
        allowInstanceRead(1, new PolicyModel.Constant(true));
        releases.bootstrapIsolatedValidation(2, new PolicyRelease(3, List.of(),List.of()),"isolated-fixture");
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> query.query(new com.tiny.platform.workflow.api.WorkflowInstanceQuery(null,null,null,0,10)));
    }
    @Test void instanceReadMigrationUsesDedicatedPermissionWithoutGrantBackfill() throws Exception {
        migrate("291-pbac-workflow-instance-read.yaml"); migrate("291-pbac-workflow-instance-read.yaml");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code='workflow:instance:read'",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code='workflow:instance:read'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowHistoryQueryExecutor historyQueryExecutor() {
        return new com.tiny.platform.workflow.camunda7.pbac.WorkflowHistoryQueryExecutor(source, new DataSourceTransactionManager(source),
            releases, new JdbcTenantRoleGrantFence(source, ZoneOffset.UTC, clock), REGISTRY, clock, audit::add);
    }
    private void allowHistory(long epoch) {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (104,?,TRUE,1),(105,?,TRUE,1)",
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-history-instance.list")).action()), ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-history-task.list")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,104,1),(1,105,1)");
        releases.bootstrapIsolatedValidation(epoch, new PolicyRelease(epoch+1,List.of(
            new PolicyModel.Policy("history-instance",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-history-instance.list")).action()),("workflow-history-instance"),
                PolicyModel.Effect.ALLOW,new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"actorId"))),Set.of()),
            new PolicyModel.Policy("history-task",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-history-task.list")).action()),("workflow-history-task"),
                PolicyModel.Effect.ALLOW,new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"actorId"))),Set.of())),List.of()),"isolated-fixture");
    }
    @Test void historicalQueriesKeepActorTenantAndPageConstraintsWithoutLiveDefinitions() {
        jdbc.execute("CREATE TABLE ACT_HI_PROCINST (ID_ VARCHAR(64) PRIMARY KEY,PROC_INST_ID_ VARCHAR(64),PROC_DEF_ID_ VARCHAR(64),PROC_DEF_KEY_ VARCHAR(255),START_USER_ID_ VARCHAR(64),START_TIME_ DATETIME,END_TIME_ DATETIME,TENANT_ID_ VARCHAR(64),STATE_ VARCHAR(255))");
        jdbc.execute("CREATE TABLE ACT_HI_TASKINST (ID_ VARCHAR(64) PRIMARY KEY,PROC_INST_ID_ VARCHAR(64),PROC_DEF_ID_ VARCHAR(64),PROC_DEF_KEY_ VARCHAR(255),ASSIGNEE_ VARCHAR(64),NAME_ VARCHAR(255),START_TIME_ DATETIME,END_TIME_ DATETIME,TENANT_ID_ VARCHAR(64))");
        for (String[] row : List.of(new String[]{"a","1","7"}, new String[]{"b","1","7"}, new String[]{"c","1","8"}, new String[]{"foreign","2","7"}, new String[]{"unknown","1",null})) {
            jdbc.update("INSERT INTO ACT_HI_PROCINST VALUES (?,?,'deleted-definition','old-process',?,'2026-09-01','2026-09-02',?,'EXTERNALLY_TERMINATED')",row[0],row[0],row[2],row[1]);
            jdbc.update("INSERT INTO ACT_HI_TASKINST VALUES (?,?,'deleted-definition','old-process',?,'Review','2026-09-01','2026-09-02',?)",row[0],row[0],row[2],row[1]);
        }
        allowHistory(1); var executor=historyQueryExecutor();
        var request=new com.tiny.platform.workflow.api.WorkflowHistoryQuery(null,"old-process",true,1,1);
        var page=executor.instances(request);
        assertEquals(2,page.totalElements()); assertEquals("b",page.content().getFirst().id());
        assertEquals("terminated",page.content().getFirst().state());
        assertEquals(2,executor.tasks(request).totalElements());
        assertEquals(0,executor.tasks(new com.tiny.platform.workflow.api.WorkflowHistoryQuery("foreign",null,null,0,10)).totalElements());
        assertEquals(0,executor.instances(new com.tiny.platform.workflow.api.WorkflowHistoryQuery("' OR 1=1 --",null,null,0,10)).totalElements());
        jdbc.update("DELETE FROM role_permission WHERE permission_id=105");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.tasks(request));
        assertEquals(2,executor.instances(request).totalElements());
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.instances(request));
    }
    @Test void historicalQueriesRejectMissingCurrentSourcesAndInvalidBudgets() {
        var query=new com.tiny.platform.workflow.api.WorkflowHistoryQuery(null,null,null,0,10);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->historyQueryExecutor().instances(query));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->historyQueryExecutor().tasks(query));
        assertThrows(IllegalArgumentException.class,()->new com.tiny.platform.workflow.api.WorkflowHistoryQuery(null,null,null,0,201));
        TenantContext.setActiveScopeType("PLATFORM");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->historyQueryExecutor().instances(query));
    }
    @Test void historyMigrationDoesNotInheritRuntimeTaskOrInstanceGrants() throws Exception {
        migrate("292-pbac-workflow-history-read.yaml"); migrate("292-pbac-workflow-history-read.yaml");
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code IN ('workflow:history-instance:read','workflow:history-task:read')",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    private void allowDeletion(long epoch) {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (106,?,TRUE,1)",((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.delete")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,106,1)");
        releases.bootstrapIsolatedValidation(epoch,new PolicyRelease(epoch+1,List.of(
            new PolicyModel.Policy("delete-instance",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.delete")).action()),("workflow-instance"),
                PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()),
            new PolicyModel.Policy("complete-task",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()),("workflow-task"),
                PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of())),List.of()),"isolated-fixture");
    }
    private void taskTerminationExecutor(org.camunda.bpm.engine.RuntimeService runtime) {
        doAnswer(call -> {
            jdbc.update("DELETE FROM ACT_RU_TASK WHERE PROC_INST_ID_=?",call.getArgument(0,String.class));
            jdbc.update("DELETE FROM ACT_RU_EXECUTION WHERE ID_=?",call.getArgument(0,String.class)); return null;
        }).when(runtime).deleteProcessInstance(anyString(),anyString());
        completionExecutor=new WorkflowTaskCompletionExecutor(source,new DataSourceTransactionManager(source),releases,
            new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),REGISTRY,clock,audit::add,tasks,instanceExecutor(runtime));
    }



    @Test void deletionMigrationNeverCopiesCompletionOrLegacyInstanceGrants() throws Exception {
        migrate("293-pbac-workflow-instance-delete.yaml");migrate("293-pbac-workflow-instance-delete.yaml");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code='workflow:instance:delete'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    private void authenticate() {
        var principal = new SecurityUser(7L, 1L, "alice", "", List.of(), true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        TenantContext.setActiveTenantId(1L); TenantContext.setActiveScopeType("TENANT"); TenantContext.setActiveScopeId(1L);bindVerifiedFixtureCredential(1L,"TENANT",1L);
    }
    @AfterEach void cleanup() {
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();SecurityContextHolder.clearContext(); TenantContext.clear();
        if (databaseCreated && database != null && database.matches(java.util.regex.Pattern.quote(databasePrefix) + "[a-f0-9]{32}")) {
            admin.execute("DROP DATABASE `" + database + "`");
        }
    }
    private PolicyRelease release(long epoch, PolicyModel.Effect effect) {
        return new PolicyRelease(epoch, List.of(new PolicyModel.Policy("claim-active", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.claim")).action()),
            ("workflow-task"), effect, new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"unassigned")),new PolicyModel.Flag(true)),Set.of())),List.of());
    }
    private void migrate(String file) throws Exception {
        var migration = new SpringLiquibase(); migration.setDataSource(source); migration.setChangeLog("classpath:db/changelog/" + file); migration.afterPropertiesSet();
    }
    private String assignee() { return jdbc.queryForObject("SELECT ASSIGNEE_ FROM ACT_RU_TASK WHERE ID_='task-1'",String.class); }
    /**
     * An expiry rollback case must fail because the commit fence rejected the source, not because some other
     * check happened to deny. The executor reports SourceRejected as an authorization denial and keeps it as
     * the cause, so the cause chain is walked until the fence verdict itself is found.
     */
    private static void assertExpiredTenantSource(org.springframework.security.access.AccessDeniedException denied) {
        Throwable cause=denied;
        while(cause!=null && !(cause instanceof JdbcTenantRoleGrantFence.SourceRejected))cause=cause.getCause();
        assertInstanceOf(JdbcTenantRoleGrantFence.SourceRejected.class,cause);
    }
    /**
     * The commit fence's deadline is the earliest grant end, so an expiring-source case needs a real assignment
     * end; without one every source stays valid until 9999-12-31 and the rollback under test never fires.
     */
    private void expireOwnedAssignmentsAfter(long seconds) {
        jdbc.update("UPDATE role_assignment SET end_time=? WHERE status='ACTIVE'",
            java.time.LocalDateTime.ofInstant(clock.instant().plusSeconds(seconds),ZoneOffset.UTC));
    }

    @Test void claimsOnlyUsingCurrentSourcesAndPolicyWithoutSessionAuthorities() {
        executor.claim("task-1"); assertEquals("7", assignee());
        assertEquals(PolicyModel.Outcome.ALLOW,audit.getFirst().decision().outcome());
        assertFalse(audit.getFirst().decision().grantIds().isEmpty());
    }
    @Test void revokedSourceBlocksOldAuthenticatedSession() {
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.claim("task-1"));
        var adapter = new com.tiny.platform.workflow.camunda7.CamundaProcessEngineService();
        org.springframework.test.util.ReflectionTestUtils.setField(adapter, "taskClaimExecutor", executor);
        var controller = new com.tiny.platform.application.oauth.workflow.ProcessController();
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "processEngineService", adapter);
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> controller.claimTask("task-1"));
        assertNull(assignee()); verifyNoInteractions(tasks);
    }
    @Test void currentDenyPolicyBlocksExecution() {
        releases.bootstrapIsolatedValidation(1,release(2,PolicyModel.Effect.DENY),"isolated-fixture");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->executor.claim("task-1")); assertNull(assignee());
    }
    @Test void tenantMismatchCannotUseOwnGrant() {
        jdbc.update("UPDATE ACT_RU_TASK SET TENANT_ID_='2'");
        assertThrows(RuntimeException.class,()->executor.claim("task-1")); verifyNoInteractions(tasks);
    }
    @Test void claimedOrSuspendedTaskCannotBeOverwritten() {
        jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_='8'");
        assertThrows(RuntimeException.class,()->executor.claim("task-1")); assertEquals("8",assignee());
        jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_=NULL,SUSPENSION_STATE_=2");
        assertThrows(RuntimeException.class,()->executor.claim("task-1")); verifyNoInteractions(tasks);
    }
    @Test void auditFailureStopsEngineCommand() {
        failAudit=true; assertThrows(RuntimeException.class,()->executor.claim("task-1")); assertNull(assignee()); verifyNoInteractions(tasks);
    }
    @Test void sourceDeadlineRollsBackEngineWrite() {
        expireOwnedAssignmentsAfter(1);
        doAnswer(invocation -> { jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_='7'"); clock.now=clock.now.plusSeconds(1); return null; }).when(tasks).claim(anyString(),anyString());
        assertThrows(RuntimeException.class,()->executor.claim("task-1")); assertNull(assignee());
    }
    @Test void clockRegressionRollsBackEngineWrite() {
        doAnswer(invocation -> { jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_='7'"); clock.now=clock.now.minusMillis(1); return null; }).when(tasks).claim(anyString(),anyString());
        assertThrows(RuntimeException.class,()->executor.claim("task-1")); assertNull(assignee());
    }
    @Test void migrationReplacesCarrierRequirementWithoutInventingRoleGrants() throws Exception {
        jdbc.update("INSERT INTO api_endpoint (tenant_id,uri,method,permission,required_permission_id) VALUES (1,'/process/task/{taskId}/claim','POST','workflow:instance:control',99)");
        jdbc.update("INSERT INTO api_endpoint_permission_requirement (tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated) VALUES (1,1,0,1,99,0)");
        migrate("286-pbac-workflow-task-claim.yaml"); migrate("286-pbac-workflow-task-claim.yaml");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code='workflow:task:claim'",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code='workflow:task:claim'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement WHERE permission_id=99",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
        assertEquals(1L,releases.readActive().epoch());
    }

    @Test void completionRequiresDedicatedActionAndCurrentAssignee() {
        addCompletionGrantSource();
        jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_='7'");
        releases.bootstrapIsolatedValidation(1, new PolicyRelease(2, List.of(new PolicyModel.Policy("complete-active", scope,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()), ("workflow-task"),
            PolicyModel.Effect.ALLOW, new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assigneeId")), new PolicyModel.Text("7")), Set.of())), List.of()), "isolated-fixture");
        doAnswer(invocation -> { jdbc.update("DELETE FROM ACT_RU_TASK WHERE ID_=?", invocation.getArgument(0, String.class)); return null; })
            .when(tasks).complete(anyString(), anyMap());
        completionExecutor.complete("task-1", java.util.Map.of("approved", true));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ACT_RU_TASK WHERE ID_='task-1'", Integer.class));
        assertEquals(PolicyModel.Outcome.ALLOW, audit.getLast().decision().outcome());
    }

    @Test void completionRejectsOtherAssigneeAndDeniedPolicyBeforeEngineCommand() {
        addCompletionGrantSource();
        jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_='8'");
        assertThrows(RuntimeException.class, () -> completionExecutor.complete("task-1", java.util.Map.of()));
        verify(tasks, never()).complete(anyString(), anyMap());
        jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_='7'");
        releases.bootstrapIsolatedValidation(1, new PolicyRelease(2, List.of(new PolicyModel.Policy("complete-deny", scope,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()), ("workflow-task"),
            PolicyModel.Effect.DENY, new PolicyModel.Constant(true), Set.of())), List.of()), "isolated-fixture");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> completionExecutor.complete("task-1", java.util.Map.of()));
        verify(tasks, never()).complete(anyString(), anyMap());
        assertEquals("task-1", jdbc.queryForObject("SELECT ID_ FROM ACT_RU_TASK WHERE ID_='task-1'", String.class));
    }

    private void addCompletionGrantSource() {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (2,?,TRUE,1)", ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,2,1)");
    }

    @Test void migrationRegistersCompleteEndpointAndActionWithoutGrantBackfill() throws Exception {
        jdbc.update("INSERT INTO api_endpoint (tenant_id,uri,method,permission,required_permission_id) VALUES (1,'/process/task/{taskId}/complete','POST','workflow:instance:control',99)");
        jdbc.update("INSERT INTO api_endpoint_permission_requirement (tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated) VALUES (1,1,0,1,99,0)");
        migrate("287-pbac-workflow-task-complete.yaml"); migrate("287-pbac-workflow-task-complete.yaml");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code='workflow:task:complete'",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code='workflow:task:complete'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement WHERE permission_id=99",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    private void allowCompletion() {
        addCompletionGrantSource();
        jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_='7'");
        releases.bootstrapIsolatedValidation(1, new PolicyRelease(2, List.of(new PolicyModel.Policy("complete", scope,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()), ("workflow-task"),
            PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of())), List.of()), "isolated-fixture");
        doAnswer(invocation -> { jdbc.update("DELETE FROM ACT_RU_TASK WHERE ID_=?", invocation.getArgument(0, String.class)); return null; })
            .when(tasks).complete(anyString(), anyMap());
    }

    @Test void actualControllerAndAdapterCompleteInOneTransactionWithTrustedDefinition() {
        allowCompletion();
        var business = mock(com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService.class);
        var controller = completionController(business);
        var response = controller.completeTask("task-1", java.util.Map.of("decision", "APPROVE"),
            SecurityContextHolder.getContext().getAuthentication());
        assertEquals(200, response.getStatusCode().value());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ACT_RU_TASK", Integer.class));
        verify(tasks).complete("task-1", java.util.Map.of("decision", "APPROVE"));
        assertEquals(1, audit.size());
    }

    @Test void businessFailureRollsBackEngineCompletionThroughActualController() {
        allowCompletion();
        var business = mock(com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService.class);
        doThrow(new IllegalStateException("business persistence failed")).when(business).finishTask(any(), any(), any(), anyBoolean());
        var response = completionController(business).completeTask("task-1", java.util.Map.of(),
            SecurityContextHolder.getContext().getAuthentication());
        assertEquals(400, response.getStatusCode().value());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ACT_RU_TASK", Integer.class));
    }

    @Test void revokedCompletionSourcePropagatesDenialBeforeBusinessOrEngineWrites() {
        allowCompletion();
        jdbc.update("UPDATE role_assignment SET status='REVOKED'");
        var business = mock(com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService.class);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> completionController(business).completeTask("task-1", java.util.Map.of(),
                SecurityContextHolder.getContext().getAuthentication()));
        verifyNoInteractions(business);
        verify(tasks, never()).complete(anyString(), anyMap());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ACT_RU_TASK", Integer.class));
    }

    @Test void actualControllerPropagatesPolicyDenialBeforeBusinessValidation() {
        allowCompletion();
        releases.bootstrapIsolatedValidation(2, new PolicyRelease(3, List.of(new PolicyModel.Policy("deny", scope,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()), ("workflow-task"), PolicyModel.Effect.DENY,
            new PolicyModel.Constant(true), Set.of())), List.of()), "isolated-fixture");
        var business = mock(com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService.class);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> completionController(business).completeTask("task-1", java.util.Map.of(),
                SecurityContextHolder.getContext().getAuthentication()));
        verifyNoInteractions(business);
        verify(tasks, never()).complete(anyString(), anyMap());
    }

    @Test void completionCommandCannotEscapeOrExecuteTwice() {
        allowCompletion();
        var command = completionExecutor.execute("task-1", c -> c);
        assertThrows(IllegalStateException.class, () -> command.complete(java.util.Map.of()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ACT_RU_TASK", Integer.class));
        assertThrows(IllegalStateException.class, () -> completionExecutor.execute("task-1", c -> {
            c.complete(java.util.Map.of()); c.complete(java.util.Map.of()); return null;
        }));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ACT_RU_TASK", Integer.class));
    }

    @Test void remainingTaskReadIsBoundToAuthorizedInstanceAndCommandLifetime() {
        allowCompletion();
        jdbc.update("INSERT INTO ACT_RU_TASK VALUES ('foreign','2','7',1,'definition-1','Other','ReviewTask','instance-1')");
        jdbc.update("INSERT INTO ACT_RU_TASK VALUES ('other-instance','1','7',1,'definition-1','Other','ReviewTask','instance-2')");
        var escaped=completionExecutor.execute("task-1",command->{
            command.complete(java.util.Map.of());
            assertFalse(command.hasRemainingTasks());
            return command;
        });
        assertThrows(IllegalStateException.class,escaped::hasRemainingTasks);
    }
    @Test void remainingTaskReadBeforeCompletionCannotBeSwallowedToCommit() {
        allowCompletion();
        assertThrows(IllegalStateException.class,()->completionExecutor.execute("task-1",command->{
            jdbc.update("UPDATE ACT_RU_TASK SET NAME_='must rollback'");
            try {command.hasRemainingTasks();}catch(IllegalStateException expected) { }
            return null;
        }));
        assertEquals("Review",jdbc.queryForObject("SELECT NAME_ FROM ACT_RU_TASK WHERE ID_='task-1'",String.class));
    }

    @Test void missingOrCrossTenantDefinitionCannotSkipBusinessValidation() {
        allowCompletion();
        jdbc.update("UPDATE ACT_RE_PROCDEF SET TENANT_ID_='2'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> completionExecutor.complete("task-1", java.util.Map.of()));
        jdbc.update("DELETE FROM ACT_RE_PROCDEF");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> completionExecutor.complete("task-1", java.util.Map.of()));
        verify(tasks, never()).complete(anyString(), anyMap());
    }

    private com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskQueryExecutor queryExecutor(
            java.util.function.Consumer<PbacExecutionService.AuditRecord> sink) {
        return new com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskQueryExecutor(source,
            new DataSourceTransactionManager(source), releases, new JdbcTenantRoleGrantFence(source, ZoneOffset.UTC, clock),
            REGISTRY, clock, sink);
    }

    private void allowQuery(PolicyModel.Condition condition) {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (3,?,TRUE,1)", ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.list")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,3,1)");
        releases.bootstrapIsolatedValidation(1, new PolicyRelease(2, List.of(new PolicyModel.Policy("read", scope,
            ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.list")).action()), ("workflow-task"), PolicyModel.Effect.ALLOW, condition, Set.of())), List.of()), "isolated-fixture");
    }

    private void queryRows() {
        jdbc.execute("ALTER TABLE ACT_RU_TASK ADD CREATE_TIME_ DATETIME DEFAULT '2026-09-20 00:00:00', ADD DUE_DATE_ DATETIME, ADD PRIORITY_ INT DEFAULT 50");
        jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_='7',NAME_='Review' WHERE ID_='task-1'");
        for (String id : List.of("task-2", "task-hidden", "task-other-tenant", "task-unassigned")) {
            jdbc.update("INSERT INTO ACT_RU_TASK (ID_,TENANT_ID_,ASSIGNEE_,SUSPENSION_STATE_,PROC_DEF_ID_,NAME_,PROC_INST_ID_) VALUES (?,?,?,1,'definition-1','Review','instance-1')",
                id, id.equals("task-other-tenant") ? "2" : "1", id.equals("task-hidden") ? "8" : id.equals("task-unassigned") ? null : "7");
        }
    }

    @Test void taskActionsRequireIndependentCurrentGrantsAndObjectPolicies() {
        queryRows(); allowQuery(new PolicyModel.Constant(true));
        var executor=queryExecutor(audit::add);
        var request=new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,null,0,20);
        assertTrue(executor.query(request).content().stream().allMatch(item->item.allowedActions().equals(Set.of("view"))));
        var policies=new ArrayList<>(releases.readActive().policies());
        for(String action:List.of(((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.claim")).action()),((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()))) {
            policies.add(new PolicyModel.Policy(action,scope,action,("workflow-task"),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        releases.bootstrapIsolatedValidation(2,new PolicyRelease(3,policies,List.of()),"isolated-fixture");
        var page=executor.query(request);
        assertEquals(Set.of("view","claim"),page.content().stream().filter(item->item.id().equals("task-unassigned")).findFirst().orElseThrow().allowedActions());
        assertEquals(Set.of("view"),page.content().getFirst().allowedActions());
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (2,?,TRUE,1)",((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,2,1)");
        page=executor.query(request);
        assertEquals(Set.of("view","complete"),page.content().getFirst().allowedActions());
        assertEquals(Set.of("view"),page.content().stream().filter(item->item.id().equals("task-hidden")).findFirst().orElseThrow().allowedActions());
        jdbc.update("UPDATE ACT_RU_TASK SET SUSPENSION_STATE_=2 WHERE ID_='task-1'");
        assertEquals(Set.of("view"),executor.query(request).content().getFirst().allowedActions());
        jdbc.update("DELETE FROM role_permission WHERE permission_id IN (1,2)");
        assertTrue(executor.query(request).content().stream().allMatch(item->item.allowedActions().equals(Set.of("view"))));
    }

    @Test void taskActionProjectionHonorsDenyAndMissingObjectFacts() {
        queryRows(); allowQuery(new PolicyModel.Constant(true));
        var policies=new ArrayList<>(releases.readActive().policies());
        policies.add(new PolicyModel.Policy("claim-allow",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.claim")).action()),("workflow-task"),
            PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.add(new PolicyModel.Policy("claim-deny",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.claim")).action()),("workflow-task"),
            PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of()));
        releases.bootstrapIsolatedValidation(2,new PolicyRelease(3,policies,List.of()),"isolated-fixture");
        var request=new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,"unassigned",0,20);
        assertEquals(Set.of("view"),queryExecutor(audit::add).query(request).content().getFirst().allowedActions());
        policies.removeLast();
        releases.bootstrapIsolatedValidation(3,new PolicyRelease(4,policies,List.of()),"isolated-fixture");
        jdbc.update("UPDATE ACT_RU_TASK SET PROC_DEF_ID_=NULL WHERE ID_='task-unassigned'");
        assertEquals(Set.of("view"),queryExecutor(audit::add).query(request).content().getFirst().allowedActions());
    }

    @Test void taskQueryRestrictsResultsToOneAssignedTask() {
        queryRows();
        allowQuery(new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "taskId"),
            new PolicyModel.Text("task-1")));
        var page = queryExecutor(audit::add).query(
            new com.tiny.platform.workflow.api.WorkflowTaskQuery(null, null, "7", null, 0, 20));
        assertEquals(1, page.totalElements());
        assertEquals("task-1", page.content().getFirst().id());
    }

    @Test void taskQueryPushesSelfPolicyBeforeCountAndPagination() {
        queryRows(); allowQuery(new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assigneeId"))));
        var executor = queryExecutor(audit::add);
        var first = executor.query(new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,null,0,1));
        assertEquals(2, first.totalElements()); assertEquals("task-1", first.content().getFirst().id());
        var second = executor.query(new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,null,1,1));
        assertEquals(2, second.totalElements()); assertEquals("task-2", second.content().getFirst().id());
        var hidden = executor.query(new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,"8",null,0,20));
        assertEquals(0, hidden.totalElements()); assertTrue(hidden.content().isEmpty());
        assertEquals(0, executor.query(new com.tiny.platform.workflow.api.WorkflowTaskQuery("missing",null,null,null,0,20)).totalElements());
    }

    @Test void taskQuerySupportsUnassignedFactsAndRejectsRevokedSession() {
        queryRows(); allowQuery(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"unassigned")), new PolicyModel.Flag(true)));
        var executor = queryExecutor(audit::add);
        var page = executor.query(new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,"unassigned",0,20));
        assertEquals(1, page.totalElements()); assertEquals("task-unassigned", page.content().getFirst().id());
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=10");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> executor.query(new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,null,0,20)));
    }

    @Test void taskQueryDeniesMissingPolicyAndExpiredResponse() {
        queryRows();
        var query = new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,null,0,20);
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> queryExecutor(audit::add).query(query));
        allowQuery(new PolicyModel.Constant(true));
        new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source)).execute(status -> {
            assertThrows(IllegalStateException.class, () -> queryExecutor(audit::add).query(query)); return null;
        });
        assertThrows(IllegalStateException.class, () -> queryExecutor(record -> clock.now = clock.now.plusSeconds(6)).query(query));
        assertThrows(IllegalArgumentException.class, () -> new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,"completed",0,20));
        assertThrows(IllegalArgumentException.class, () -> new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,null,0,201));
    }

    @Test void taskQueryDenyAndUnknownFactsRemainFilteredThroughController() {
        queryRows(); allowQuery(new PolicyModel.Constant(true));
        jdbc.update("UPDATE ACT_RU_TASK SET SUSPENSION_STATE_=2 WHERE ID_='task-2'");
        jdbc.update("UPDATE ACT_RU_TASK SET SUSPENSION_STATE_=3 WHERE ID_='task-hidden'");
        releases.bootstrapIsolatedValidation(2, new PolicyRelease(3, List.of(
            new PolicyModel.Policy("allow", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.list")).action()), ("workflow-task"),
                PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of()),
            new PolicyModel.Policy("deny-suspended", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.list")).action()), ("workflow-task"),
                PolicyModel.Effect.DENY, new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), new PolicyModel.Flag(true)), Set.of())), List.of()), "isolated-fixture");
        var adapter = new com.tiny.platform.workflow.camunda7.CamundaProcessEngineService();
        org.springframework.test.util.ReflectionTestUtils.setField(adapter, "taskQueryExecutor", queryExecutor(audit::add));
        var controller = new com.tiny.platform.application.oauth.workflow.ProcessController();
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "processEngineService", adapter);
        var page = controller.tasks(null,null,null,null,0,20).getBody();
        assertNotNull(page); assertEquals(2, page.totalElements());
        assertEquals(Set.of("task-1", "task-unassigned"), page.content().stream().map(com.tiny.platform.workflow.api.WorkflowTaskPage.Item::id).collect(java.util.stream.Collectors.toSet()));
        assertEquals(0, controller.tasks("' OR 1=1 --",null,null,null,0,20).getBody().totalElements());
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=10");
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> controller.tasks(null,null,null,null,0,20));
    }

    @Test void taskQueryFencesConcurrentReassignmentThroughResponseCommit() throws Exception {
        queryRows(); allowQuery(new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assigneeId"))));
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        var writer = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<Integer>>();
        try {
            var executor = queryExecutor(record -> {
                var started = new java.util.concurrent.CountDownLatch(1);
                writer.set(pool.submit(() -> { started.countDown(); return jdbc.update("UPDATE ACT_RU_TASK SET ASSIGNEE_='8' WHERE ID_='task-1'"); }));
                try {
                    assertTrue(started.await(2, java.util.concurrent.TimeUnit.SECONDS));
                    assertThrows(java.util.concurrent.TimeoutException.class, () -> writer.get().get(150, java.util.concurrent.TimeUnit.MILLISECONDS));
                } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
            });
            assertEquals(2, executor.query(new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,null,0,20)).totalElements());
            assertEquals(1, writer.get().get(3, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(1, queryExecutor(audit::add).query(new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,null,0,20)).totalElements());
        } finally { pool.shutdownNow(); assertTrue(pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)); }
    }

    @Test void instanceFilterCannotBypassTaskPolicyOrTenantBoundary() {
        queryRows(); allowQuery(new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assigneeId"))));
        jdbc.update("UPDATE ACT_RU_TASK SET PROC_INST_ID_='instance-2' WHERE ID_='task-2'");
        var executor = queryExecutor(audit::add);
        var page = executor.query(new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,"instance-1",null,null,0,10));
        assertEquals(1, page.totalElements()); assertEquals("task-1", page.content().getFirst().id());
        assertEquals(0, executor.query(new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,"missing",null,null,0,10)).totalElements());
        jdbc.update("UPDATE ACT_RU_TASK SET PROC_INST_ID_='foreign-only' WHERE TENANT_ID_='2'");
        assertEquals(0, executor.query(new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,"foreign-only",null,null,0,10)).totalElements());
    }

    @Test void migrationRemovesOnlyRetiredInstanceTaskCarrier() throws Exception {
        migrate("288-pbac-workflow-task-read.yaml");
        jdbc.update("INSERT INTO api_endpoint (id,tenant_id,uri,method) VALUES (900,1,'/process/instance/{instanceId}/tasks','GET'), (901,NULL,'/process/instance/{instanceId}/tasks','GET'),(902,1,'/process/instance/{instanceId}/tasks','POST')");
        jdbc.update("INSERT INTO api_endpoint_permission_requirement (tenant_id,api_endpoint_id,permission_id) VALUES (1,900,1),(NULL,901,1),(1,902,1)");
        migrate("289-remove-instance-task-read-bypass.yaml"); migrate("289-remove-instance-task-read-bypass.yaml");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE id IN (900,901)", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement WHERE api_endpoint_id IN (900,901)", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE id=902", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement WHERE api_endpoint_id=902", Integer.class));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/process/tasks' AND method='GET'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM role_permission", Integer.class));
    }

    @Test void migrationRegistersDedicatedReadWithoutGrantBackfill() throws Exception {
        migrate("288-pbac-workflow-task-read.yaml"); migrate("288-pbac-workflow-task-read.yaml");
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/process/tasks' AND method='GET' AND permission='workflow:task:read'", Integer.class));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code='workflow:task:read'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM role_permission", Integer.class));
    }

    @Test void internalCallsRejectMissingOrMismatchedActiveScope() {
        TenantContext.setActiveScopeType(null);
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> executor.claim("task-1"));
        TenantContext.setActiveScopeType("TENANT");
        TenantContext.setActiveScopeId(2L);
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> executor.claim("task-1"));
        verify(tasks, never()).claim(anyString(), anyString());
        allowCompletion();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> completionExecutor.complete("task-1", java.util.Map.of()));
        TenantContext.setActiveScopeId(1L);
        TenantContext.setActiveScopeType(null);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> completionExecutor.complete("task-1", java.util.Map.of()));
        verify(tasks, never()).complete(anyString(), anyMap());
    }

    @Test void realCamundaEngineCompletesAndRollsBackWithBusinessTransaction() {
        allowCompletion();
        jdbc.execute("DROP TABLE ACT_RU_TASK");
        jdbc.execute("DROP TABLE ACT_RE_PROCDEF");
        jdbc.execute("DROP TABLE IF EXISTS ACT_RU_EXECUTION");
        var manager = new DataSourceTransactionManager(source);
        var config = new org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration();
        // Match application READ_COMMITTED connections; PEP owns its explicit RR transaction.
        config.setProcessEngineName(database);
        config.setDataSource(source);
        config.setTransactionManager(manager);
        config.setDatabaseSchemaUpdate("true");
        config.setJobExecutorActivate(false);
        config.setDbMetricsReporterActivate(false);
        config.setMetricsEnabled(false);
        config.setHistory("full");
        config.setEnforceHistoryTimeToLive(false);
        var engine = config.buildProcessEngine();
        try {
            tasks = engine.getTaskService();
            jdbc.execute("CREATE TABLE workflow_business_probe (task_id VARCHAR(64) PRIMARY KEY)");
            releases.bootstrapIsolatedValidation(2, new PolicyRelease(3, List.of(
                release(3, PolicyModel.Effect.ALLOW).policies().getFirst(),
                new PolicyModel.Policy("complete", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()), ("workflow-task"),
                    PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of())), List.of()), "isolated-fixture");
            executor = new WorkflowTaskClaimExecutor(source, manager, releases,
                new JdbcTenantRoleGrantFence(source, ZoneOffset.UTC, clock), REGISTRY, clock,
                record -> { if (failAudit) throw new IllegalStateException("audit unavailable"); audit.add(record); }, tasks);
            completionExecutor = new WorkflowTaskCompletionExecutor(source, manager, releases,
                new JdbcTenantRoleGrantFence(source, ZoneOffset.UTC, clock), REGISTRY, clock,
                audit::add, tasks, instanceExecutor(engine.getRuntimeService()));
            engine.getRepositoryService().createDeployment().tenantId("1").addString("review.bpmn", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:camunda="http://camunda.org/schema/1.0/bpmn" targetNamespace="urn:pbac-test">
                  <process id="native_review" isExecutable="true">
                    <startEvent id="start"/><sequenceFlow id="a" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review"/>
                    <sequenceFlow id="b" sourceRef="review" targetRef="end"/><endEvent id="end"/>
                  </process>
                </definitions>
                """).deploy();
            var runtime = engine.getRuntimeService();
            engine.getIdentityService().setAuthentication("7", List.of(), List.of("1"));
            var instance = runtime.createProcessInstanceByKey("native_review").processDefinitionTenantId("1").execute();
            String taskId = tasks.createTaskQuery().processInstanceId(instance.getId()).singleResult().getId();
            allowInstanceState(3);
            var stateExecutor = instanceExecutor(runtime);
            failAudit=true;
            assertThrows(IllegalStateException.class, () -> stateExecutor.suspend(instance.getId()));
            assertFalse(runtime.createProcessInstanceQuery().processInstanceId(instance.getId()).singleResult().isSuspended());
            failAudit=false;
            stateExecutor.suspend(instance.getId());
            assertTrue(runtime.createProcessInstanceQuery().processInstanceId(instance.getId()).singleResult().isSuspended());
            assertTrue(tasks.createTaskQuery().taskId(taskId).singleResult().isSuspended());
            stateExecutor.activate(instance.getId());
            assertFalse(runtime.createProcessInstanceQuery().processInstanceId(instance.getId()).singleResult().isSuspended());
            releases.bootstrapIsolatedValidation(4, new PolicyRelease(5, List.of(
                release(5, PolicyModel.Effect.ALLOW).policies().getFirst(),
                new PolicyModel.Policy("complete", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()), ("workflow-task"),
                    PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of())), List.of()), "isolated-fixture");
            failAudit = true;
            assertThrows(IllegalStateException.class, () -> executor.claim(taskId));
            assertNull(tasks.createTaskQuery().taskId(taskId).singleResult().getAssignee());
            failAudit = false;
            executor.claim(taskId);
            assertEquals("7", tasks.createTaskQuery().taskId(taskId).singleResult().getAssignee());
            jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (3,?,TRUE,1)", ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.list")).action()));
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,3,1)");
            jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (103,?,TRUE,1)", ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.list")).action()));
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,103,1)");
            releases.bootstrapIsolatedValidation(5, new PolicyRelease(6, List.of(
                new PolicyModel.Policy("instance-read", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-instance.list")).action()), ("workflow-instance"),
                    PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of()),
                new PolicyModel.Policy("read", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.list")).action()), ("workflow-task"),
                    PolicyModel.Effect.ALLOW, new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assigneeId"))), Set.of()),
                new PolicyModel.Policy("complete", scope, ((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-task.complete")).action()), ("workflow-task"),
                    PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of())), List.of()), "isolated-fixture");
            assertEquals(taskId, queryExecutor(audit::add).query(
                new com.tiny.platform.workflow.api.WorkflowTaskQuery(null,null,null,null,0,20)).content().getFirst().id());
            assertEquals(instance.getId(), instanceQueryExecutor().query(
                new com.tiny.platform.workflow.api.WorkflowInstanceQuery(null,null,"active",0,10)).content().getFirst().id());
            var business = mock(com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService.class);
            doAnswer(invocation -> {
                jdbc.update("INSERT INTO workflow_business_probe VALUES (?)", taskId);
                throw new IllegalStateException("business write rejected");
            }).when(business).finishTask(any(), any(), any(), anyBoolean());
            var failed = completionController(business).completeTask(taskId, java.util.Map.of("decision", "APPROVE"),
                SecurityContextHolder.getContext().getAuthentication());
            assertEquals(400, failed.getStatusCode().value());
            assertEquals(1, tasks.createTaskQuery().taskId(taskId).count());
            assertEquals(1, runtime.createProcessInstanceQuery().processInstanceId(instance.getId()).count());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM workflow_business_probe", Integer.class));
            business = mock(com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService.class);
            doAnswer(invocation -> { jdbc.update("INSERT INTO workflow_business_probe VALUES (?)", taskId); return null; })
                .when(business).finishTask(any(), any(), any(), anyBoolean());
            var succeeded = completionController(business).completeTask(taskId, java.util.Map.of("decision", "APPROVE"),
                SecurityContextHolder.getContext().getAuthentication());
            assertEquals(200, succeeded.getStatusCode().value());
            assertEquals(0, tasks.createTaskQuery().taskId(taskId).count());
            assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(instance.getId()).count());
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM workflow_business_probe", Integer.class));
            allowHistory(6);
            var history = historyQueryExecutor();
            var historyRequest = new com.tiny.platform.workflow.api.WorkflowHistoryQuery(instance.getId(),null,true,0,10);
            assertEquals(instance.getId(),history.instances(historyRequest).content().getFirst().id());
            assertEquals("completed",history.instances(historyRequest).content().getFirst().state());
            assertEquals(taskId,history.tasks(historyRequest).content().getFirst().id());
            var rejected=runtime.createProcessInstanceByKey("native_review").processDefinitionTenantId("1").execute();
            String rejectedTask=tasks.createTaskQuery().processInstanceId(rejected.getId()).singleResult().getId();
            tasks.setAssignee(rejectedTask,"7");
            allowDeletion(7);
            // An independent delete grant cannot authorize approval rejection of an unregistered
            // generic process. Registered native business rejection is covered by actual413 tests.
            assertThrows(org.springframework.security.access.AccessDeniedException.class,
                ()->completionExecutor.execute(rejectedTask,command->{command.terminateInstance();return null;}));
            assertEquals(1,runtime.createProcessInstanceQuery().processInstanceId(rejected.getId()).count());
            assertEquals(1,tasks.createTaskQuery().taskId(rejectedTask).count());
            // Fixture-only disposal of this just-created instance; not an application command.
            runtime.deleteProcessInstance(rejected.getId(),"owned generic fixture disposal");
            jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (170,?,TRUE,1)",((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.start")).action()));
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES (1,170,1)");
            releases.bootstrapIsolatedValidation(8,new PolicyRelease(9,List.of(new PolicyModel.Policy(
                "start",scope,((HISTORICAL_OPERATIONS).requireExecutionPoints(Set.of("workflow-definition.start")).action()),("workflow-definition"),
                PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of())),List.of()),"isolated-fixture");
            var start=startExecutor(runtime,engine.getIdentityService());
            assertThrows(IllegalStateException.class,()->start.execute("native_review",command->{
                command.start(java.util.Map.of("business","rollback"));
                jdbc.update("INSERT INTO workflow_business_probe VALUES ('start-rollback')");
                throw new IllegalStateException("business attach failed");
            }));
            assertEquals(0,runtime.createProcessInstanceQuery().count());
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM workflow_business_probe WHERE task_id='start-rollback'",Integer.class));
            String started=start.execute("native_review",command->command.start(java.util.Map.of("business","committed")));
            assertEquals(1,runtime.createProcessInstanceQuery().processInstanceId(started).count());
            assertEquals("7",engine.getHistoryService().createHistoricProcessInstanceQuery().processInstanceId(started).singleResult().getStartUserId());
            allowDefinitionOperations(9);
            var definitions=definitionExecutor(engine.getRepositoryService());
            String activeDefinition=runtime.createProcessInstanceQuery().processInstanceId(started).singleResult().getProcessDefinitionId();
            assertTrue(definitions.readXml(activeDefinition).contains("native_review"));
            assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->definitions.delete(activeDefinition));
            assertEquals(1,runtime.createProcessInstanceQuery().processInstanceId(started).count());
            var disposable=engine.getRepositoryService().createDeployment().tenantId("1").addString("siblings.bpmn", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="urn:pbac-test">
                  <process id="sibling_a" isExecutable="true"><startEvent id="a"/><sequenceFlow id="af" sourceRef="a" targetRef="ae"/><endEvent id="ae"/></process>
                  <process id="sibling_b" isExecutable="true"><startEvent id="b"/><sequenceFlow id="bf" sourceRef="b" targetRef="be"/><endEvent id="be"/></process>
                </definitions>
                """).deploy();
            String one=engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(disposable.getId()).processDefinitionKey("sibling_a").singleResult().getId();
            definitions.delete(one);
            assertEquals(1,engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(disposable.getId()).count());
            assertEquals("sibling_b",engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(disposable.getId()).singleResult().getKey());
            allowDefinitionRead(10,new PolicyModel.Constant(true));
            var definitionPage=definitionQueryExecutor().query(new com.tiny.platform.workflow.api.WorkflowDefinitionQuery(null,"sibling_b",0,10));
            assertEquals(1,definitionPage.totalElements());
            assertEquals(disposable.getId(),definitionPage.content().getFirst().deploymentId());
            assertFalse(definitionPage.content().getFirst().created().isBlank());
            allowDeploymentRead(11,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId")),new PolicyModel.Text(disposable.getId())));
            var deploymentPage=deploymentQueryExecutor().query(new com.tiny.platform.workflow.api.WorkflowDeploymentQuery(null,null,0,10));
            assertEquals(1,deploymentPage.totalElements());assertEquals(disposable.getId(),deploymentPage.content().getFirst().id());
            allowDeploymentDelete(12,new PolicyModel.Constant(true));
            var deploymentDeletion=deploymentDeletionExecutor(engine.getRepositoryService());
            assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->deploymentDeletion.delete(engine.getRepositoryService().createProcessDefinitionQuery().processDefinitionId(activeDefinition).singleResult().getDeploymentId()));
            var empty=engine.getRepositoryService().createDeployment().tenantId("1").name("empty-business-history").addString("empty.bpmn", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="urn:pbac-test">
                  <process id="deletable" isExecutable="true"><startEvent id="start"/><sequenceFlow id="flow" sourceRef="start" targetRef="end"/><endEvent id="end"/></process>
                </definitions>
                """).deploy();
            deploymentDeletion.delete(empty.getId());
            assertEquals(0,engine.getRepositoryService().createDeploymentQuery().deploymentId(empty.getId()).count());


        } finally { engine.getIdentityService().clearAuthentication(); engine.close(); }
    }

    private com.tiny.platform.application.oauth.workflow.ProcessController completionController(
            com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService business) {
        var adapter = new com.tiny.platform.workflow.camunda7.CamundaProcessEngineService();
        org.springframework.test.util.ReflectionTestUtils.setField(adapter, "taskCompletionExecutor", completionExecutor);
        org.springframework.test.util.ReflectionTestUtils.setField(adapter, "taskService", tasks);
        var validation = mock(com.tiny.platform.infrastructure.workflow.service.PlatformWorkflowBusinessDataValidationService.class);
        when(validation.prepareTaskCompleteVariables(any(), any(), any())).thenAnswer(call -> {
            com.tiny.platform.workflow.api.WorkflowTaskContext context = call.getArgument(0);
            assertEquals("native_review", context.processDefinitionKey());
            assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return call.getArgument(1);
        });
        var controller = new com.tiny.platform.application.oauth.workflow.ProcessController();
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "processEngineService", adapter);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "platformWorkflowBusinessDataValidationService", validation);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "workflowBusinessRequestService", business);
        return controller;
    }

    /** Each fixture relation explicitly owns the unrestricted predicate under test, never a production fallback. */
    private static final class NativeGrantFixtureJdbcTemplate extends JdbcTemplate {
        NativeGrantFixtureJdbcTemplate(javax.sql.DataSource source) { super(source); }
        @Override public int update(String sql) { return update(sql,new Object[0]); }
        @Override public int update(String sql, Object... arguments) {
            boolean relation = sql.startsWith("INSERT INTO role_permission(role_id,permission_id,tenant_id)");
            if (relation) {
                sql=sql.replace(",0)",",NULL)");
                arguments=arguments.clone();
                // Platform bindings carry no tenant. Literal forms are rewritten above; parameterized forms
                // (VALUES (?,190,?), VALUES (?,179,?)) must null their own zero owner, otherwise the row keeps
                // tenant_id=0 and every reader derives a TENANT:0 scope for a platform binding.
                for(int i=0;i<arguments.length;i++)if(arguments[i] instanceof Number owner && owner.longValue()==0)arguments[i]=null;
            }
            int result=super.update(sql,arguments);
            if(relation) {
                String database=queryForObject("SELECT DATABASE()",String.class);
                if(database==null||!database.matches("tp_pbac_(?:[a-f0-9]{16}_)?[a-f0-9]{32}"))throw new IllegalStateException("Explicit native fixture requires owned test schema");
                super.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) SELECT rp.id,'{\"kind\":\"constant\",\"value\":true}',0 FROM role_permission rp LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id WHERE c.role_permission_id IS NULL");
            }
            return result;
        }
    }

    /**
     * 479-source-authorization.yaml cannot run in an isolated fixture (its reviewed customChange pins the
     * production schema and release), yet every grant reader keeps only bindings that carry a current activation
     * proof, and an activated source owns its own positives: PolicyDecisionPoint skips published ALLOW policies
     * once a grant carries an authorization. So each owned binding is activated through the production writer
     * with the reviewed allow intersection of the release under test, exactly like the migration's
     * LEGACY_INTERSECTION plan, and re-derived once per published epoch.
     *
     * A binding the release describes only through prohibitions stays current with no positive authority, which
     * keeps published DENY policies observable instead of turning the row into a fence-level denial. A binding the
     * release stops describing at all loses its activation, so a projection that requires an allow candidate fails
     * closed. A binding the fixture has just inserted is activated against the release in force at insert time,
     * because the fixture inserts the relation first and publishes the governing release afterwards.
     */
    private final class OwnedSourceDataSource extends org.springframework.jdbc.datasource.DelegatingDataSource {
        private final javax.sql.DataSource raw;
        private final java.util.Map<Long,Long> derivedAt=new java.util.HashMap<>();
        private PolicyRelease currentRelease;
        private long releaseEpoch=-1;
        OwnedSourceDataSource(javax.sql.DataSource target) { super(target); this.raw=target; }
        @Override public java.sql.Connection getConnection() throws java.sql.SQLException { sync(); return super.getConnection(); }
        @Override public java.sql.Connection getConnection(String username,String password) throws java.sql.SQLException { sync(); return super.getConnection(username,password); }
        private void sync() {
            if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())return;
            var plain=new JdbcTemplate(raw);
            Integer ready=plain.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN "
                +"('role_permission','permission','pbac_grant_condition','pbac_authorization_source_revision','pbac_source_authorization','pbac_source_authorization_receipt','pbac_policy_head','pbac_policy_release')",Integer.class);
            if(ready==null||ready<8)return;
            var heads=plain.queryForList("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class);
            if(heads.size()!=1)return;
            long epoch=heads.getFirst();
            var rows=plain.queryForList("SELECT rp.id binding, p.permission_code action, rp.tenant_id owner FROM role_permission rp JOIN permission p ON p.id=rp.permission_id ORDER BY rp.id");
            var present=new java.util.HashSet<Long>();
            for(var row:rows)present.add(((Number)row.get("binding")).longValue());
            derivedAt.keySet().retainAll(present);
            boolean pending=false;
            for(var row:rows) {
                long binding=((Number)row.get("binding")).longValue();
                Long previous=derivedAt.get(binding);
                if(previous!=null&&previous==epoch)continue;
                pending=true;break;
            }
            if(!pending)return;
            if(releaseEpoch!=epoch) {
                var documents=plain.queryForList("SELECT document FROM pbac_policy_release WHERE epoch=?",byte[].class,epoch);
                if(documents.size()!=1)return;
                currentRelease=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().decode(documents.getFirst());
                releaseEpoch=epoch;
            }
            var release=currentRelease;
            for(var row:rows) {
                long binding=((Number)row.get("binding")).longValue();
                Long previous=derivedAt.get(binding);
                if(previous!=null&&previous==epoch)continue;
                boolean fresh=previous==null;
                String action=(String)row.get("action");
                Number owner=(Number)row.get("owner");
                var bindingScope=owner==null
                    ?new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform")
                    :new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,owner.toString());
                String resource=REGISTRY.requireAction(action).resourceType();
                var described=release.policies().stream()
                    .filter(policy->policy.scope().equals(bindingScope)&&policy.action().equals(action)).toList();
                var reviewed=described.stream().filter(policy->policy.effect()==PolicyModel.Effect.ALLOW).toList();
                if(reviewed.isEmpty()&&described.isEmpty()&&!fresh) {
                    plain.update("DELETE FROM pbac_source_authorization WHERE role_permission_id=?",binding);
                    derivedAt.put(binding,epoch);
                    continue;
                }
                var allows=reviewed.isEmpty()
                    ?List.of(new PolicyModel.Policy("fixture:no-reviewed-allow:"+binding,bindingScope,action,resource,
                        PolicyModel.Effect.ALLOW,new PolicyModel.Constant(false),Set.of()))
                    :reviewed;
                plain.update("INSERT INTO pbac_authorization_source_revision(source_kind,source_id,generation) VALUES('ROLE_PERMISSION',?,1),('CONDITION',?,1)"
                    +" ON DUPLICATE KEY UPDATE generation=generation",binding,binding);
                plain.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) SELECT rp.id,'{\"kind\":\"constant\",\"value\":true}',0 "
                    +"FROM role_permission rp LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id WHERE rp.id=? AND c.role_permission_id IS NULL",binding);
                plain.update("DELETE FROM pbac_source_authorization WHERE role_permission_id=?",binding);
                new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(raw))
                    .executeWithoutResult(tx->com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore.activateInherited(
                        plain,REGISTRY,binding,bindingScope,action,resource,allows,
                        UUID.randomUUID().toString(),epoch,java.time.LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC)));
                derivedAt.put(binding,epoch);
            }
        }
    }
    private static String env(String key,String fallback) { String value=System.getenv(key);return value==null||value.isBlank()?fallback:value; }
    private static final class MutableClock extends Clock {
        Instant now=Instant.parse("2026-09-20T00:00:00Z");
        public ZoneId getZone(){return ZoneOffset.UTC;} public Clock withZone(ZoneId zone){return this;} public Instant instant(){return now;}
    }
    /** Each fixture login fixes the original strong credential version; subsequent revocation does not refresh it. */
    private void bindVerifiedFixtureCredential(Long tenant,String scope,Long scopeId){
        // JdbcCredentialRealmProofFence requires PASSWORD/TOTP material to live in the GLOBAL realm, so the
        // account-level issuer is the only shape this fence admits; scope-realm proofs are rejected at L76.
        var original=OwnedNativeAuthenticationFixture.accountOriginalIssuer(jdbc,7L,tenant,clock,Set.of("FACTOR_PASSWORD"),clock.instant().plusSeconds(300));
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(original);
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(authentication.getPrincipal(),null,
            com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors())));
    }

}
