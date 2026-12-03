package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.core.oauth.security.pbac.*;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.scheduling.delegation.*;
import com.tiny.platform.infrastructure.scheduling.model.*;
import com.tiny.platform.infrastructure.scheduling.repository.*;
import com.tiny.platform.infrastructure.scheduling.service.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual service/JPA, original user proof, service PDP, fixed graph derivation and InnoDB execution fencing. */
class SchedulingDelegatedGraphMySqlIT {
    private JdbcTemplate admin;
    protected JdbcTemplate jdbc;
    private String database;
    private DataSource source;
    private final java.util.concurrent.atomic.AtomicLong sqlStatementCount=new java.util.concurrent.atomic.AtomicLong();
    private LocalContainerEntityManagerFactoryBean factory;
    private TransactionTemplate tx;
    private SchedulingService service;
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingRuntimeCommands commands;
    private com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Scope credentialScope;
    private com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot originalAuthentication;
    private TaskWorkerService worker;
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingRuntimeQueries queries;
    private ChainControlRuntime controls;
    private SchedulingInstanceAuthorization authorization;
    private JdbcScheduleRecoveryAuthority recovery;
    private DelegationAuthority recoveryOriginalAuthority;
    private SchedulingHandlerControlAuthorization handlerAuthority;
    private SchedulingCoverCoordinator cover;
    private final java.util.concurrent.atomic.AtomicInteger coverTargetAuditsBeforeFailure=new java.util.concurrent.atomic.AtomicInteger(-1);
    private final java.util.concurrent.atomic.AtomicReference<HandlerControlService> coverHandlers=new java.util.concurrent.atomic.AtomicReference<>();
    private SchedulingTaskInstanceRepository instances;
    private final AdvancingClock clock=new AdvancingClock();
    private static final class AdvancingClock extends Clock { private long seconds; public java.time.ZoneId getZone(){return ZoneOffset.UTC;} public Clock withZone(java.time.ZoneId zone){return this;} public Instant instant(){return Instant.now().plusSeconds(seconds);} void advance(long value){seconds+=value;} }
    @BeforeEach void prepare()throws Exception {
        String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
        String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/";
        String options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=Asia/Shanghai&connectTimeout=5000&socketTimeout=30000";
        admin=new JdbcTemplate(new DriverManagerDataSource(base+options,env("DB_USER","root"),password));
        String candidate="tp_pbac_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+candidate+"`");database=candidate;
        source=new CountingOwnedJdbcDataSource(new DriverManagerDataSource(base+database+options,env("DB_USER","root"),password),sqlStatementCount);jdbc=new JdbcTemplate(source);
        factory=new LocalContainerEntityManagerFactoryBean();factory.setDataSource(source);factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setManagedTypes(PersistenceManagedTypes.of(SchedulingTask.class.getName(),SchedulingTaskType.class.getName(),SchedulingChain.class.getName(),SchedulingChainVersion.class.getName(),SchedulingChainNode.class.getName(),SchedulingChainEdge.class.getName(),SchedulingChainRun.class.getName(),SchedulingTaskInstance.class.getName(),SchedulingTaskHistory.class.getName(),SchedulingAudit.class.getName(),
            com.tiny.platform.infrastructure.auth.user.domain.User.class.getName(),com.tiny.platform.infrastructure.auth.role.domain.Role.class.getName(),com.tiny.platform.infrastructure.auth.role.domain.RoleAssignment.class.getName(),com.tiny.platform.infrastructure.auth.role.domain.RoleHierarchy.class.getName()));
        factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","create"));factory.afterPropertiesSet();
        var emf=factory.getObject();assertNotNull(emf);var em=SharedEntityManagerCreator.createSharedEntityManager(emf);
        var repositories=new JpaRepositoryFactory(em);var manager=new JpaTransactionManager(emf);tx=new TransactionTemplate(manager);tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        // Model baseline is intentionally pre-migration: the real SpringLiquibase adds each delivery column/table.
        jdbc.execute("ALTER TABLE scheduling_task_instance DROP COLUMN authorization_delegation_id,DROP COLUMN authorization_subject_id,DROP COLUMN command_revision");
        jdbc.execute("ALTER TABLE scheduling_task_instance MODIFY execution_active BOOLEAN NOT NULL DEFAULT FALSE,MODIFY cover_requested BOOLEAN NOT NULL DEFAULT FALSE");
        jdbc.execute("ALTER TABLE scheduling_chain_run DROP COLUMN authorization_parent_id,DROP COLUMN authorization_subject_id");
        jdbc.execute("ALTER TABLE scheduling_task ADD COLUMN revision BIGINT NOT NULL DEFAULT 0");
        jdbc.execute("ALTER TABLE scheduling_chain ADD COLUMN revision BIGINT NOT NULL DEFAULT 0");
        jdbc.execute("ALTER TABLE scheduling_chain_run ADD COLUMN parent_instance_id BIGINT NULL");
        jdbc.execute("ALTER TABLE scheduling_chain_edge ADD COLUMN edge_type VARCHAR(16) NOT NULL DEFAULT 'TASK'");
        jdbc.execute("CREATE TABLE scheduling_handler_execution(instance_id BIGINT NOT NULL,attempt_no INT NOT NULL,tenant_id BIGINT,handler_id VARCHAR(255) NOT NULL,callback_hash VARCHAR(64) NOT NULL,phase VARCHAR(32) NOT NULL,remote_id VARCHAR(512),result_json JSON,error_code VARCHAR(128),local_exited BOOLEAN NOT NULL DEFAULT FALSE,consumed BOOLEAN NOT NULL DEFAULT FALSE,execution_epoch BIGINT NOT NULL DEFAULT 1,invocation_context JSON,invocation_params JSON,input_digest VARCHAR(64),created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),PRIMARY KEY(instance_id,attempt_no))");
        jdbc.execute("CREATE TABLE scheduling_handler_control(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,scope_id BIGINT GENERATED ALWAYS AS (COALESCE(tenant_id,0)) STORED,command_id VARCHAR(36) NOT NULL,instance_id BIGINT NOT NULL,attempt_no INT NOT NULL,execution_epoch BIGINT NOT NULL,expected_version BIGINT NOT NULL,action VARCHAR(16) NOT NULL,phase VARCHAR(32) NOT NULL,checkpoint_json JSON,confirmation_reference VARCHAR(512),reason VARCHAR(512) NOT NULL,actor VARCHAR(128) NOT NULL,deadline DATETIME(6) NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),UNIQUE KEY uk_handler_control_command(scope_id,command_id))");
        jdbc.execute("CREATE TABLE platform_user_profile(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id BIGINT NOT NULL UNIQUE,status VARCHAR(16),display_name VARCHAR(100))");
        jdbc.execute("CREATE TABLE permission(id BIGINT PRIMARY KEY,permission_code VARCHAR(128),enabled BOOLEAN,tenant_id BIGINT,normalized_tenant_id BIGINT GENERATED ALWAYS AS (IFNULL(tenant_id,0)) STORED)");
        jdbc.execute("CREATE TABLE role_permission(id BIGINT AUTO_INCREMENT PRIMARY KEY,role_id BIGINT,permission_id BIGINT,tenant_id BIGINT,normalized_tenant_id BIGINT GENERATED ALWAYS AS (IFNULL(tenant_id,0)) STORED)");
        jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME)");
        jdbc.execute("CREATE TABLE tenant_user(id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,revision BIGINT NOT NULL DEFAULT 0)");
        for(String migration:List.of("279-pbac-policy-release.yaml","183-user-token-security-state.yaml","386-pbac-durable-delegation-source-proof.yaml","389-pbac-workload-principal.yaml","387-pbac-scheduling-execution-lease.yaml","390-pbac-chain-execution-state.yaml","394-pbac-schedule-consent.yaml","395-pbac-scheduling-explicit-consent.yaml","396-pbac-scheduling-native-runtime-commands.yaml")){
            var liquibase=new SpringLiquibase();liquibase.setDataSource(source);liquibase.setChangeLog("classpath:db/changelog/"+migration);liquibase.afterPropertiesSet();
        }
        jdbc.update("INSERT INTO `user`(id,user_code,username,enabled,account_non_expired,account_non_locked,credentials_non_expired,failed_login_count) VALUES(7,'pbac_7','pbac_7',TRUE,TRUE,TRUE,TRUE,0)");
        jdbc.update("INSERT INTO platform_user_profile(user_id,status) VALUES(7,'ACTIVE')");
        jdbc.update("INSERT INTO role(id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES(1,'PLATFORM','PBAC_GRAPH','Graph',TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO role_assignment(id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES(1,'USER',7,1,'PLATFORM','ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
        var module=com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.materialize(new com.tiny.platform.authorization.contracts.SchedulingOperationContracts().modules().stream().filter(m -> m.id().equals("scheduling-execution")).findFirst().orElseThrow(),com.tiny.platform.testsupport.OperationConfigurationFixture.load());var registry=OperationRegistry.aggregate(List.of(module,ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-runtime-read"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-handler-control"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-cover"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        var policies=new JdbcPolicyReleaseStore(source,registry,Set.of());
        var document=new ArrayList<PolicyModel.Policy>();int id=0;
        var actions=new ArrayList<>(List.of("platform:scheduling:task:execute","platform:scheduling:chain:execute","platform:scheduling:chain:stop","platform:scheduling:chain:retry","platform:scheduling:node:trigger","platform:scheduling:node:retry","platform:scheduling:node:pause","platform:scheduling:node:resume"));
        for(String verb:(Set.of("instance:list","instance:read","log:read","stats:read","run:list","run:read")))actions.add(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true)) + "|" + String.valueOf((verb))){case "false|log:read" -> Set.of("tenant.scheduling.log.read"); case "false|run:list" -> Set.of("tenant.scheduling.run.list"); case "false|instance:read" -> Set.of("tenant.scheduling.instance.read"); case "false|run:read" -> Set.of("tenant.scheduling.run.read"); case "false|stats:read" -> Set.of("tenant.scheduling.stats.read"); case "false|instance:list" -> Set.of("tenant.scheduling.instance.list"); case "true|log:read" -> Set.of("platform.scheduling.log.read"); case "true|run:list" -> Set.of("platform.scheduling.run.list"); case "true|instance:read" -> Set.of("platform.scheduling.instance.read"); case "true|run:read" -> Set.of("platform.scheduling.run.read"); case "true|stats:read" -> Set.of("platform.scheduling.stats.read"); case "true|instance:list" -> Set.of("platform.scheduling.instance.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));
        for(String verb:(Set.of("pause","resume","terminate")))actions.add(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true)) + "|" + String.valueOf((verb))){case "false|resume" -> Set.of("tenant.scheduling.execution.resume"); case "false|terminate" -> Set.of("tenant.scheduling.execution.terminate"); case "false|pause" -> Set.of("tenant.scheduling.execution.pause"); case "true|resume" -> Set.of("platform.scheduling.execution.resume"); case "true|terminate" -> Set.of("platform.scheduling.execution.terminate"); case "true|pause" -> Set.of("platform.scheduling.execution.pause"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));
        actions.add(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true))){case "false" -> Set.of("tenant.scheduling.task.cover"); case "true" -> Set.of("platform.scheduling.task.cover"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));
        for(String action:actions){
            jdbc.update("INSERT INTO permission(id,permission_code,enabled) VALUES(?,?,TRUE)",++id,action);
            if(!action.endsWith(":task:cover"))jdbc.update("INSERT INTO role_permission(role_id,permission_id) VALUES(1,?)",id);
            PolicyModel.Condition condition=action.endsWith("chain:stop")?new PolicyModel.All(List.of(new PolicyModel.Any(List.of(new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"currentState"),new PolicyModel.Text("RUNNING")),new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"currentState"),new PolicyModel.Text("PENDING")))),new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedState"),new PolicyModel.Text("CANCELLED")))):new PolicyModel.Constant(true);
            document.add(new PolicyModel.Policy("owned-"+id,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),action,action.endsWith(":task:cover")?("scheduling-cover"):action.contains(":execution:")?("scheduling-handler-control"):action.contains(":run:")||action.contains(":instance:")||action.contains(":log:")||action.contains(":stats:")?("scheduling-runtime"):SchedulingInstanceResourceResolver.RESOURCE,PolicyModel.Effect.ALLOW,condition,Set.of()));
        }
        jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) SELECT id,'{\"kind\":\"constant\",\"value\":true}',0 FROM role_permission");
        policies.bootstrapIsolatedValidation(0,new PolicyRelease(1,document,List.of()),"owned-graph-fixture");
        queries=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingRuntimeQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,records->{});
        String secret="owned-graph-service-secret-32-bytes";String digest=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        jdbc.update("INSERT INTO pbac_workload_principal(principal_id,credential_digest,enabled,revision,expires_at) VALUES('scheduling-worker',?,TRUE,0,'2099-01-01')",digest);
        var workloadActions=new java.util.LinkedHashMap<String,String>();
        for(String action:actions)workloadActions.put(action,action.endsWith(":task:cover")?"scheduling-cover":action.contains(":execution:")?"scheduling-handler-control":SchedulingInstanceResourceResolver.RESOURCE);
        WorkloadSourceFixture.install(jdbc,"scheduling-worker",digest,workloadActions,clock.instant().minusSeconds(60),clock.instant().plusSeconds(3600));
        var resources=new SchedulingInstanceResourceResolver(source,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var authorityReference=new java.util.concurrent.atomic.AtomicReference<DelegationAuthority>();
        org.springframework.beans.factory.ObjectProvider<HandlerControlService> coverProvider=mock(org.springframework.beans.factory.ObjectProvider.class);when(coverProvider.getObject()).thenAnswer(ignored->{var h=coverHandlers.get();if(h==null)throw new SecurityException("No actual registered handler service");return h;});
        cover=new SchedulingCoverCoordinator(source,resources,authorityReference::get,coverProvider,manager,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        handlerAuthority=new SchedulingHandlerControlAuthorization(jdbc,authorityReference::get,()->cover,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var current=new JdbcDelegationCurrentAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),new TokenSecurityStateService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source)),policies,registry,List.of(resources,handlerAuthority,cover),new WorkloadCredentialAuthenticator(Map.of("scheduling-worker",secret)),new tools.jackson.databind.ObjectMapper(),clock,ZoneOffset.UTC,records->{if(coverTargetAuditsBeforeFailure.get()>0&&records.stream().anyMatch(record->record.invocation().resourceId().startsWith("target:"))&&coverTargetAuditsBeforeFailure.decrementAndGet()==0)throw new IllegalStateException("owned-cover-audit-unavailable");});
        DelegationAuthority authority=new JdbcDelegationAuthority(source,current,clock,ZoneOffset.UTC);authorityReference.set(authority);
        recoveryOriginalAuthority=authority;
        recovery=new JdbcScheduleRecoveryAuthority(source,manager,authority,resources,"scheduling-worker");
        authorization=new SchedulingInstanceAuthorization(new SchedulingDelegatedExecution(authority,new JdbcSchedulingExecutionLeaseStore(source,clock)),resources,"scheduling-worker",source,authority);
        instances=repositories.getRepository(SchedulingTaskInstanceRepository.class);
        var target=new SchedulingService(repositories.getRepository(SchedulingTaskTypeRepository.class),repositories.getRepository(SchedulingTaskRepository.class),repositories.getRepository(SchedulingChainRepository.class),repositories.getRepository(SchedulingChainVersionRepository.class),repositories.getRepository(SchedulingChainNodeRepository.class),repositories.getRepository(SchedulingChainEdgeRepository.class),repositories.getRepository(SchedulingChainRunRepository.class),instances,repositories.getRepository(SchedulingTaskHistoryRepository.class),repositories.getRepository(SchedulingAuditRepository.class),mock(com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository.class),mock(QuartzSchedulerService.class),mock(TaskExecutorRegistry.class),mock(JsonSchemaValidationService.class),new tools.jackson.databind.ObjectMapper(),mock(com.tiny.platform.tenantmanagement.application.TenantWriteGuard.class));
        ReflectionTestUtils.setField(target,"instanceAuthorization",authorization);
        var proxy=new ProxyFactory(target);proxy.setProxyTargetClass(true);proxy.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));service=(SchedulingService)proxy.getProxy();
        var workerTarget=new TaskWorkerService(instances,repositories.getRepository(SchedulingTaskHistoryRepository.class),repositories.getRepository(SchedulingTaskRepository.class),repositories.getRepository(SchedulingTaskTypeRepository.class),repositories.getRepository(SchedulingChainRunRepository.class),repositories.getRepository(SchedulingChainNodeRepository.class),repositories.getRepository(SchedulingChainEdgeRepository.class),mock(TaskExecutorService.class),mock(DependencyCheckerService.class),new tools.jackson.databind.ObjectMapper(),mock(java.util.concurrent.ExecutorService.class),mock(java.util.concurrent.ExecutorService.class));
        ReflectionTestUtils.setField(workerTarget,"instanceAuthorization",authorization);ReflectionTestUtils.setField(workerTarget,"coverCoordinator",cover);
        var workerProxy=new ProxyFactory(workerTarget);workerProxy.setProxyTargetClass(true);workerProxy.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));worker=(TaskWorkerService)workerProxy.getProxy();
        var beans=new org.springframework.beans.factory.support.DefaultListableBeanFactory();beans.registerSingleton("service",service);beans.registerSingleton("worker",worker);
        controls=new ChainControlRuntime(jdbc,new tools.jackson.databind.ObjectMapper(),instances,beans.getBeanProvider(SchedulingService.class),manager,new SchedulingExecutionLogStore(jdbc));
        ReflectionTestUtils.setField(controls,"instanceAuthorization",authorization);ReflectionTestUtils.setField(controls,"workers",beans.getBeanProvider(TaskWorkerService.class));
        commands=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingRuntimeCommands(source,manager,service,instances,repositories.getRepository(SchedulingChainRunRepository.class),resources,authority,"scheduling-worker",new tools.jackson.databind.ObjectMapper());
        jdbc.execute("ALTER TABLE permission MODIFY id BIGINT NOT NULL AUTO_INCREMENT,ADD COLUMN permission_name VARCHAR(128),ADD COLUMN module_code VARCHAR(64),ADD COLUMN action_code VARCHAR(64),ADD COLUMN permission_type VARCHAR(32),ADD COLUMN description VARCHAR(255),ADD COLUMN built_in_flag BOOLEAN,ADD COLUMN created_at DATETIME,ADD COLUMN updated_at DATETIME");
        jdbc.execute("CREATE TABLE api_endpoint(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,resource_level VARCHAR(16),name VARCHAR(128),title VARCHAR(128),uri VARCHAR(255),method VARCHAR(16),permission VARCHAR(128),required_permission_id BIGINT,enabled BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE api_endpoint_permission_requirement(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,api_endpoint_id BIGINT,requirement_group INT,sort_order INT,permission_id BIGINT,negated BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("ALTER TABLE scheduling_task_instance DROP COLUMN trigger_type");
        var logMigration=new SpringLiquibase();logMigration.setDataSource(source);logMigration.setChangeLog("classpath:db/changelog/273-scheduling-execution-log.yaml");logMigration.afterPropertiesSet();
        var carriers=new SpringLiquibase();carriers.setDataSource(source);carriers.setChangeLog("classpath:db/changelog/403-pbac-scheduling-native-runtime-reads.yaml");carriers.afterPropertiesSet();
        var handlerMigration=new SpringLiquibase();handlerMigration.setDataSource(source);handlerMigration.setChangeLog("classpath:db/changelog/405-pbac-scheduling-native-handler-control.yaml");handlerMigration.afterPropertiesSet();
        var coverMigration=new SpringLiquibase();coverMigration.setDataSource(source);coverMigration.setChangeLog("classpath:db/changelog/410-pbac-scheduling-independent-cover-control.yaml");coverMigration.afterPropertiesSet();
        OwnedNativeAuthenticationFixture.installActualCredentialSchema(jdbc);
        originalAuthentication=OwnedNativeAuthenticationFixture.originalIssuer(jdbc,7L,null,clock,Set.of("FACTOR_PASSWORD","FACTOR_TOTP"),clock.instant().plusSeconds(300));
        authenticate();
        credentialScope=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(originalAuthentication);
        seedGraph();
    }
    private void authenticate(){
        TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveScopeId(null);
        var user=new SecurityUser(7L,null,"pbac_7","",List.of(),true,true,true,true);
        var factors=new ArrayList<org.springframework.security.core.GrantedAuthority>();
        for(var proof:java.util.Objects.requireNonNull(originalAuthentication,"Explicit owned original issuer required").originalFactors()){
            factors.add(FactorGrantedAuthority.withAuthority(proof.factorAuthority()).issuedAt(proof.verifiedAt()).build());
            factors.add(new com.tiny.platform.core.oauth.security.RealmVerifiedFactorAuthority(proof));
        }
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,factors));
    }
    private void seedGraph(){
        tx.executeWithoutResult(s->{
            var task=new SchedulingTask();task.setCode("owned_task");task.setName("Owned task");task.setExecutor("bean");task.setEnabled(true);task.setParams("{\"value\":1}");task.setParamSchema("{}");task.setCreatedBy("7");
            var em=SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());em.persist(task);em.flush();jdbc.update("UPDATE scheduling_task SET id=10 WHERE id=?",task.getId());em.clear();
            var chain=new SchedulingChain();chain.setCode("owned_graph");chain.setName("Owned graph");chain.setEnabled(false);chain.setCreatedBy("7");chain.setCronTimezone("UTC");em.persist(chain);em.flush();jdbc.update("UPDATE scheduling_chain SET id=20 WHERE id=?",chain.getId());em.clear();
            var version=new SchedulingChainVersion();version.setChainId(20L);version.setStatus("ACTIVE");version.setDefinition("{\"editor\":\"diagram-js\"}");version.setActivatedAt(LocalDateTime.now());em.persist(version);em.flush();jdbc.update("UPDATE scheduling_chain_version SET id=30 WHERE id=?",version.getId());em.clear();
            var node=new SchedulingChainNode();node.setChainVersionId(30L);node.setNodeCode("task");node.setNodeType("TASK");node.setTaskId(10L);node.setOverrideParams("{}");em.persist(node);em.flush();em.clear();
            jdbc.update("UPDATE scheduling_chain_version SET published_body_revision=0 WHERE id=30");
        });
    }
    private static byte[] sha(String value){try{return java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    protected record HandlerFixture(SchedulingTaskInstance instance,HandlerControlService controls,HandlerExecutionService execution){}
    @SuppressWarnings("unchecked") protected HandlerFixture nativeHandler(){return nativeHandler(null);}
    @SuppressWarnings("unchecked") protected HandlerFixture nativeHandler(JobHandler supplied){
        jdbc.update("UPDATE scheduling_task SET executor='owned-handler' WHERE id=10");
        var instance=service.triggerTask(10L);tx.executeWithoutResult(status->authorization.claim(instance,"owned-handler-worker"));
        jdbc.update("UPDATE scheduling_task_instance SET status='RUNNING',locked_by='owned-handler-worker' WHERE id=?",instance.getId());instance.setStatus("RUNNING");instance.setLockedBy("owned-handler-worker");
        var mapper=new tools.jackson.databind.ObjectMapper();String inputDigest=HexFormat.of().formatHex(sha("{\"value\":1}"));
        jdbc.update("INSERT INTO scheduling_handler_execution(instance_id,attempt_no,handler_id,callback_hash,phase,local_exited,execution_epoch,invocation_context,invocation_params,input_digest,authorization_lease) VALUES(?,1,'owned-handler',?,'RUNNING',TRUE,1,?,?,?,CAST(? AS JSON))",instance.getId(),HexFormat.of().formatHex(sha("owned-callback")),mapper.writeValueAsString(com.tiny.platform.infrastructure.scheduling.delegation.NativeInvocationBinding.context(instance,SchedulingExecutionContext.builder().build()).toMap()),"{\"value\":1}",inputDigest,mapper.writeValueAsString(instance.getExecutionLease()));
        JobControlHandler handler=new JobControlHandler(){
            public Capabilities capabilities(){return new Capabilities(Mode.BEAN,ResultMode.SYNC,false,false);}
            public ControlCapabilities controlCapabilities(){return new ControlCapabilities(1,PauseMode.CHECKPOINT_EXIT,true,"v1",TerminationMode.COOPERATIVE_CANCEL,ConfirmationMode.QUERY);}
            public Observation submit(Invocation invocation,Map<String,Object> params){return Observation.accepted("owned");}
            public ControlObservation requestPause(Command command){return new ControlObservation(command.commandId(),command.execution(),ControlPhase.PAUSED,new Checkpoint("owned-checkpoint","v1",inputDigest),"owned-pause");}
            public ControlObservation resume(Command command,Invocation invocation,Checkpoint checkpoint){return new ControlObservation(command.commandId(),command.execution(),ControlPhase.RESUMED,null,"owned-resume",Observation.success("done"));}
            public ControlObservation requestTermination(Command command){return new ControlObservation(command.commandId(),command.execution(),ControlPhase.TERMINATED,null,"owned-terminate");}
            public ControlObservation observeControl(Command command){return requestPause(command);}
        };
        var registry=mock(TaskExecutorRegistry.class);when(registry.find("owned-handler")).thenReturn(Optional.of(new TaskExecutorRegistry.ManagedExecutor(supplied==null?handler:supplied)));
        org.springframework.beans.factory.ObjectProvider<TaskExecutorRegistry> registries=mock(org.springframework.beans.factory.ObjectProvider.class);when(registries.getObject()).thenReturn(registry);
        var handlerWorker=mock(TaskWorkerService.class);when(handlerWorker.getWorkerId()).thenReturn("owned-handler-worker");
        org.springframework.beans.factory.ObjectProvider<TaskWorkerService> workers=mock(org.springframework.beans.factory.ObjectProvider.class);when(workers.getObject()).thenReturn(handlerWorker);
        var manager=new JpaTransactionManager(factory.getObject());var controls=new HandlerControlService(jdbc,mapper,registries,workers,manager);
        ReflectionTestUtils.setField(controls,"controlAuthority",handlerAuthority);ReflectionTestUtils.setField(controls,"executionAuthority",authorization);ReflectionTestUtils.setField(controls,"instances",instances);
        var execution=new HandlerExecutionService(jdbc,mapper,registries,workers,instances,manager);ReflectionTestUtils.setField(execution,"instanceAuthorization",authorization);
        coverHandlers.set(controls);return new HandlerFixture(instance,controls,execution);
    }
    protected TaskExecutorService nativePlainExecutor(java.util.function.BiFunction<SchedulingExecutionContext,Map<String,Object>,Object> action){
        TaskExecutorService.TaskExecutor executor=new TaskExecutorService.TaskExecutor(){@Override public Object execute(SchedulingExecutionContext context,Map<String,Object> params){return action.apply(context,params);}};
        var registry=mock(TaskExecutorRegistry.class);when(registry.find("owned-handler")).thenReturn(Optional.of(executor));
        var result=new TaskExecutorService(mock(com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskRepository.class),mock(com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskTypeRepository.class),mock(com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainNodeRepository.class),mock(org.springframework.context.ApplicationContext.class),new tools.jackson.databind.ObjectMapper(),mock(JsonSchemaValidationService.class),registry);
        ReflectionTestUtils.setField(result,"instanceAuthorization",authorization);ReflectionTestUtils.setField(result,"authorizationTransactions",new JpaTransactionManager(factory.getObject()));return result;
    }
    @Test void nativeHandlerPauseResumePreservesOriginalExecutionAndRotatesEpoch(){
        var fixture=nativeHandler();var request=new HandlerControlService.Request(UUID.randomUUID(),JobControlHandler.Action.PAUSE,"0","owned pause");
        fixture.controls().command(fixture.instance().getId(),null,request,"7");fixture.controls().reconcile();var paused=fixture.controls().status(fixture.instance().getId(),null);assertEquals("PAUSED",paused.phase());
        var resumed=new HandlerControlService.Request(UUID.randomUUID(),JobControlHandler.Action.RESUME,paused.version(),"owned resume");fixture.controls().command(fixture.instance().getId(),null,resumed,"7");fixture.controls().reconcile();
        assertEquals("RESUMED",fixture.controls().status(fixture.instance().getId(),null).phase());assertEquals("2",fixture.controls().status(fixture.instance().getId(),null).executionEpoch());
    }
    @Test void nativeHandlerOriginalControlSourceCannotRegrantOrDrift(){
        var fixture=nativeHandler();var request=new HandlerControlService.Request(UUID.randomUUID(),JobControlHandler.Action.TERMINATE,"0","owned termination");fixture.controls().command(fixture.instance().getId(),null,request,"7");
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");jdbc.update("UPDATE role_assignment SET status='ACTIVE' WHERE id=1");
        assertThrows(RuntimeException.class,()->fixture.controls().command(fixture.instance().getId(),null,request,"7"));fixture.controls().reconcile();assertEquals("REQUESTED",fixture.controls().status(fixture.instance().getId(),null).phase());
    }
    @Test void taskExecuteCannotImplicitlyCoverAnotherInstance(){
        var old=nativeHandler();jdbc.update("UPDATE scheduling_task_instance SET execution_active=TRUE WHERE id=?",old.instance().getId());
        jdbc.update("UPDATE scheduling_task SET block_strategy='COVER',concurrency_policy='SINGLETON' WHERE id=10");
        assertThrows(RuntimeException.class,()->service.triggerTask(10L));
        assertEquals("RUNNING",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,old.instance().getId()));
        assertEquals(Boolean.FALSE,jdbc.queryForObject("SELECT cover_requested FROM scheduling_task_instance WHERE id=?",Boolean.class,old.instance().getId()));
        assertEquals(Boolean.TRUE,jdbc.queryForObject("SELECT execution_active FROM scheduling_task_instance WHERE id=?",Boolean.class,old.instance().getId()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_handler_control",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_target",Integer.class));
    }
    @Test void nativeHandlerFreshTerminationCleansRevokedExecutionWithoutRevivingIt(){
        var fixture=nativeHandler();var old=new HandlerControlService.Request(UUID.randomUUID(),JobControlHandler.Action.PAUSE,"0","old source");
        fixture.controls().command(fixture.instance().getId(),null,old,"7");
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");jdbc.update("UPDATE role_assignment SET status='ACTIVE' WHERE id=1");
        assertThrows(RuntimeException.class,()->fixture.controls().command(fixture.instance().getId(),null,old,"7"));
        assertThrows(RuntimeException.class,()->tx.executeWithoutResult(state->authorization.checkpoint(fixture.instance())));
        var current=fixture.controls().status(fixture.instance().getId(),null);
        assertTrue(current.allowedActions().contains(JobControlHandler.Action.TERMINATE));
        fixture.controls().command(fixture.instance().getId(),null,new HandlerControlService.Request(UUID.randomUUID(),JobControlHandler.Action.TERMINATE,current.version(),"fresh cleanup"),"7");
        fixture.controls().reconcile();assertEquals("TERMINATED",fixture.controls().status(fixture.instance().getId(),null).phase());
        assertEquals("SUPERSEDED",jdbc.queryForObject("SELECT phase FROM scheduling_handler_control WHERE command_id=?",String.class,old.commandId().toString()));
        assertEquals("CANCELLED",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,fixture.instance().getId()));
        assertEquals(Boolean.TRUE,jdbc.queryForObject("SELECT consumed FROM scheduling_handler_execution WHERE instance_id=?",Boolean.class,fixture.instance().getId()));
        assertEquals(0L,jdbc.queryForObject("SELECT valid_until_micros FROM scheduling_execution_lease WHERE instance_id=?",Long.class,fixture.instance().getId()));
        assertThrows(RuntimeException.class,()->tx.executeWithoutResult(state->authorization.checkpoint(fixture.instance())));
    }
    @Test void nativeHandlerOldPhysicalEpochCannotAcknowledgeNewInvocationExit(){
        var fixture=nativeHandler();fixture.instance().setPhysicalExecutionEpoch(1L);
        jdbc.update("UPDATE scheduling_handler_execution SET execution_epoch=2,local_exited=FALSE WHERE instance_id=?",fixture.instance().getId());
        jdbc.update("UPDATE scheduling_task_instance SET execution_active=TRUE WHERE id=?",fixture.instance().getId());
        new com.tiny.platform.infrastructure.scheduling.service.TaskExecutionGuard(jdbc).active(fixture.instance(),false);
        assertEquals(Boolean.FALSE,jdbc.queryForObject("SELECT local_exited FROM scheduling_handler_execution WHERE instance_id=?",Boolean.class,fixture.instance().getId()));
        assertEquals(Boolean.TRUE,jdbc.queryForObject("SELECT execution_active FROM scheduling_task_instance WHERE id=?",Boolean.class,fixture.instance().getId()));
    }
    @Test void nativeHandlerHeartbeatPublishesRenewedPersistentCapability(){
        var fixture=nativeHandler();Instant original=fixture.instance().getExecutionLease().until();clock.advance(2);
        tx.executeWithoutResult(status->{authorization.checkpoint(fixture.instance());fixture.execution().synchronizeLease(fixture.instance());});
        String document=jdbc.queryForObject("SELECT authorization_lease FROM scheduling_handler_execution WHERE instance_id=?",String.class,fixture.instance().getId());var persisted=new tools.jackson.databind.ObjectMapper().readValue(document,SchedulingExecutionLeaseReference.class);assertTrue(persisted.until().isAfter(original));assertEquals(fixture.instance().getExecutionLease(),persisted);
        clock.advance(9);assertTrue(clock.instant().isAfter(original));assertTrue(fixture.execution().callback(fixture.instance().getId(),1,null,"owned-callback",JobHandler.Observation.success("done")));
    }
    @Test void runtimeProjectionFiltersScopeBeforeCountAndSeparatesPrivateRead(){
        long task=10L;var instance=service.triggerTask(task);assertEquals("1",queries.instances(new com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries.Instances(Long.toString(task),null,null,null,null,null,null,null,null),0,10).totalElements());assertEquals(instance.getId().toString(),queries.instances(new com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries.Instances(Long.toString(task),null,null,null,null,null,null,null,null),0,10).content().getFirst().get("id"));
        assertFalse(queries.instances(new com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries.Instances(Long.toString(task),null,null,null,null,null,null,null,null),0,10).content().getFirst().containsKey("executionSnapshot"));
        assertNotNull(queries.instance(null,null,instance.getId().toString()).get("executionSnapshot"));
        jdbc.update("DELETE g FROM pbac_grant_condition g JOIN role_permission rp ON rp.id=g.role_permission_id JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='platform:scheduling:instance:read'");
        jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='platform:scheduling:instance:read'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.instance(null,null,instance.getId().toString()));assertEquals("1",queries.instances(new com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries.Instances(Long.toString(task),null,null,null,null,null,null,null,null),0,10).totalElements());
        jdbc.update("UPDATE scheduling_task_instance SET tenant_id=123 WHERE id=?",instance.getId());assertEquals("0",queries.instances(new com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries.Instances(Long.toString(task),null,null,null,null,null,null,null,null),0,10).totalElements());
    }
    @Test void nativeRuntimeReadRejectsStrongRevocationOfAdmittedRequest(){
        service.triggerTask(10L);
        jdbc.update("UPDATE user_token_security_state SET token_version=token_version+1 WHERE user_id=7 AND scope_type='GLOBAL'");
        assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->queries.instances(new com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries.Instances("10",null,null,null,null,null,null,null,null),0,10));
    }
    @Test void nativeRuntimeSourceConditionFiltersRowsBeforePaginationAndCount(){
        var mine=service.triggerTask(10L);var other=service.triggerTask(10L);jdbc.update("UPDATE scheduling_task_instance SET authorization_subject_id=8 WHERE id=?",other.getId());
        var owner=new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("createdBy"))),new PolicyModel.Text("7"));
        String condition=new String(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(owner),java.nio.charset.StandardCharsets.UTF_8);
        jdbc.update("UPDATE pbac_grant_condition g JOIN role_permission rp ON rp.id=g.role_permission_id JOIN permission p ON p.id=rp.permission_id SET g.condition_document=? WHERE p.permission_code='platform:scheduling:instance:list'",condition);
        var page=queries.instances(new com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries.Instances("10",null,null,null,null,null,null,null,null),0,1);assertEquals("1",page.totalElements());assertEquals(mine.getId().toString(),page.content().getFirst().get("id"));
        var empty=queries.instances(new com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries.Instances("10",null,null,null,null,null,null,null,null),1,1);assertEquals("1",empty.totalElements());assertTrue(empty.content().isEmpty());
    }
    @AfterEach void cleanup(){if(credentialScope!=null)credentialScope.close();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();TenantContext.clear();if(factory!=null)factory.destroy();if(database!=null)admin.execute("DROP DATABASE `"+database+"`");}
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints={32,64,128})
    void realClockCompleteGraphCapacityPreservesTransactionalFence(int tasks){
        assertEquals(0,clock.seconds);
        tx.executeWithoutResult(status->{
            jdbc.update("DELETE FROM scheduling_chain_node WHERE chain_version_id=30");
            var em=SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());
            for(int i=0;i<tasks;i++){
                var task=new SchedulingTask();task.setCode("capacity_"+i);task.setName("Capacity "+i);task.setExecutor("bean");task.setEnabled(true);task.setParams("{\"value\":1}");task.setParamSchema("{}");task.setCreatedBy("7");em.persist(task);em.flush();
                var node=new SchedulingChainNode();node.setChainVersionId(30L);node.setNodeCode("task_"+i);node.setNodeType("TASK");node.setTaskId(task.getId());node.setOverrideParams("{}");em.persist(node);
            }
            for(String code:List.of("start","end")){var node=new SchedulingChainNode();node.setChainVersionId(30L);node.setNodeCode(code);node.setNodeType(code.toUpperCase());em.persist(node);}
            em.flush();
            String from="start";
            for(int i=0;i<=tasks;i++){String to=i==tasks?"end":"task_"+i;jdbc.update("INSERT INTO scheduling_chain_edge(chain_version_id,from_node_code,to_node_code,edge_type,created_at) VALUES(30,?,?, 'CONTROL',NOW())",from,to);from=to;}
            em.clear();
        });
        long started=System.nanoTime();
        try{
            var run=service.triggerChain(20L);
            assertEquals(tasks+2,instances.findByChainRunId(run.getId()).size());
            assertEquals(tasks+2,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance WHERE authorization_delegation_id IS NOT NULL",Integer.class));
            System.out.println("PBAC_REAL_CLOCK_CAPACITY nodes="+(tasks+2)+" outcome=COMMITTED elapsed_ms="+((System.nanoTime()-started)/1000000));
        }catch(RuntimeException failure){
            String reason=failure.toString();for(Throwable cause=failure.getCause();cause!=null;cause=cause.getCause())reason+=" "+cause;
            assertTrue(reason.toLowerCase().contains("expir")||reason.toLowerCase().contains("fence")||reason.toLowerCase().contains("budget"),reason);
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_run",Integer.class));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance",Integer.class));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation",Integer.class));
            System.out.println("PBAC_REAL_CLOCK_CAPACITY nodes="+(tasks+2)+" outcome=SAFELY_REJECTED elapsed_ms="+((System.nanoTime()-started)/1000000)+" reason="+reason);
        }
    }
    private tools.jackson.databind.node.ObjectNode runtime(String operation,String revision){
        var body=new tools.jackson.databind.ObjectMapper().createObjectNode();body.put("commandId",UUID.randomUUID().toString());
        if(operation.equals("chain-trigger")){body.put("expectedRootRevision",revision);body.put("versionId","30");body.put("expectedPublishedBodyRevision","0");}
        else body.put(operation.equals("task-trigger")?"expectedTaskRevision":"expectedRunRevision",revision);
        return body;
    }
    private void restrictTaskExecutionToCapturedGraph(){
        var condition=new PolicyModel.Not(new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"chain_id"),new PolicyModel.Text("0")));
        String document=new String(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(condition),java.nio.charset.StandardCharsets.UTF_8);
        jdbc.update("UPDATE pbac_grant_condition g JOIN role_permission rp ON rp.id=g.role_permission_id JOIN permission p ON p.id=rp.permission_id SET g.condition_document=?,g.revision=g.revision+1 WHERE p.permission_code='platform:scheduling:task:execute'",document);
    }
    @Test void graphScopedTaskExecutionDoesNotAuthorizeStandaloneTask(){
        restrictTaskExecutionToCapturedGraph();
        var launched=commands.execute("chain-trigger",20,null,null,runtime("chain-trigger","0"));
        var node=instances.findByChainRunId(Long.parseLong(launched.id())).stream().filter(i->"TASK".equals(i.getNodeType())).findFirst().orElseThrow();
        tx.executeWithoutResult(state->authorization.claim(node,"owned-graph-scope-worker"));
        tx.executeWithoutResult(state->authorization.checkpoint(node));
        assertThrows(RuntimeException.class,()->commands.execute("task-trigger",10,null,null,runtime("task-trigger","0")));
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation_claim WHERE resource_id='graph-task:30:10'",Integer.class)>0);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance WHERE chain_run_id IS NULL",Integer.class));
    }
    @Test void graphScopedOriginalTaskGrantCannotBeReplacedAtCheckpoint(){
        restrictTaskExecutionToCapturedGraph();
        var launched=commands.execute("chain-trigger",20,null,null,runtime("chain-trigger","0"));
        var node=instances.findByChainRunId(Long.parseLong(launched.id())).stream().filter(i->"TASK".equals(i.getNodeType())).findFirst().orElseThrow();
        tx.executeWithoutResult(state->authorization.claim(node,"owned-graph-scope-worker"));
        jdbc.update("UPDATE pbac_grant_condition g JOIN role_permission rp ON rp.id=g.role_permission_id JOIN permission p ON p.id=rp.permission_id SET g.condition_document='{\"kind\":\"constant\",\"value\":true}',g.revision=g.revision+1 WHERE p.permission_code='platform:scheduling:task:execute'");
        assertThrows(RuntimeException.class,()->tx.executeWithoutResult(state->authorization.checkpoint(node)));
    }
    @Test void nativeDispatchReceiptDoesNotRecreateAndRetainsOriginalGrantEpoch(){
        var body=runtime("chain-trigger","0");var first=commands.execute("chain-trigger",20,null,null,body);
        assertEquals(first,commands.execute("chain-trigger",20,null,null,body));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_run",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_runtime_command",Integer.class));
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");jdbc.update("UPDATE role_assignment SET status='ACTIVE' WHERE id=1");
        assertThrows(RuntimeException.class,()->commands.execute("chain-trigger",20,null,null,body));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_run",Integer.class));
    }
    @Test void nativeStateConditionalStopFencesLiveWorkerAndReplaysWithoutFurtherMutation(){
        var launched=commands.execute("chain-trigger",20,null,null,runtime("chain-trigger","0"));long run=Long.parseLong(launched.id());
        var node=instances.findByChainRunId(run).getFirst();tx.executeWithoutResult(s->authorization.claim(node,"node-a"));
        String revision=jdbc.queryForObject("SELECT lock_version FROM scheduling_chain_run WHERE id=?",String.class,run);var body=runtime("run-stop",revision);
        var stopped=commands.execute("run-stop",20,run,null,body);
        assertEquals("CANCELLED",jdbc.queryForObject("SELECT status FROM scheduling_chain_run WHERE id=?",String.class,run));
        assertEquals("CANCELLED",instances.findById(node.getId()).orElseThrow().getStatus());
        assertEquals(0L,jdbc.queryForObject("SELECT valid_until_micros FROM scheduling_execution_lease WHERE instance_id=?",Long.class,node.getId()));
        assertEquals(stopped,commands.execute("run-stop",20,run,null,body));
        assertThrows(RuntimeException.class,()->tx.executeWithoutResult(s->authorization.require(node,DelegationAuthority.Stage.FINAL_COMMIT)));
    }
    @Test void nativeResumeCannotReviveDelegationAfterExecuteGrantReplacement(){
        long run=Long.parseLong(commands.execute("chain-trigger",20,null,null,runtime("chain-trigger","0")).id());var node=instances.findByChainRunId(run).getFirst();long graphNode=jdbc.queryForObject("SELECT id FROM scheduling_chain_node WHERE chain_version_id=30 AND node_code='task'",Long.class);
        var pause=runtime("node-pause",jdbc.queryForObject("SELECT lock_version FROM scheduling_chain_run WHERE id=?",String.class,run));pause.put("instanceId",node.getId().toString());pause.put("expectedInstanceRevision",jdbc.queryForObject("SELECT command_revision FROM scheduling_task_instance WHERE id=?",String.class,node.getId()));
        commands.execute("node-pause",20,run,graphNode,pause);assertEquals("PAUSED",instances.findById(node.getId()).orElseThrow().getStatus());
        long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='platform:scheduling:task:execute'",Long.class);long source=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=1 AND permission_id=?",Long.class,permission);
        jdbc.update("DELETE FROM role_permission WHERE id=?",source);jdbc.update("INSERT INTO role_permission(role_id,permission_id) VALUES(1,?)",permission);
        jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) SELECT id,'{\"kind\":\"constant\",\"value\":true}',0 FROM role_permission WHERE role_id=1 AND permission_id=?",permission);
        var resume=runtime("node-resume",jdbc.queryForObject("SELECT lock_version FROM scheduling_chain_run WHERE id=?",String.class,run));resume.put("instanceId",node.getId().toString());resume.put("expectedInstanceRevision",jdbc.queryForObject("SELECT command_revision FROM scheduling_task_instance WHERE id=?",String.class,node.getId()));
        assertThrows(RuntimeException.class,()->commands.execute("node-resume",20,run,graphNode,resume));assertEquals("PAUSED",instances.findById(node.getId()).orElseThrow().getStatus());
        assertNotNull(commands.execute("task-trigger",10,null,null,runtime("task-trigger","0")));
    }
    @Test void nativeCommandsRejectStaleRevisionForeignScopeAndChangedRetryIntent(){
        var stale=runtime("task-trigger","1");assertThrows(RuntimeException.class,()->commands.execute("task-trigger",10,null,null,stale));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance",Integer.class));
        jdbc.update("UPDATE scheduling_task SET tenant_id=999 WHERE id=10");assertThrows(RuntimeException.class,()->commands.execute("task-trigger",10,null,null,runtime("task-trigger","0")));
        jdbc.update("UPDATE scheduling_task SET tenant_id=NULL WHERE id=10");var body=runtime("task-trigger","0");commands.execute("task-trigger",10,null,null,body);
        body.put("expectedTaskRevision","1");assertThrows(RuntimeException.class,()->commands.execute("task-trigger",10,null,null,body));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance",Integer.class));
    }
    @Test void manualDisabledAutoGraphDerivesPersistentTaskAndRejectsRevokedOriginal(){
        var run=service.triggerChain(20L);
        var node=instances.findByChainRunId(run.getId()).getFirst();assertNotNull(run.getAuthorizationParentId());assertNotNull(node.getAuthorizationDelegationId());
        tx.executeWithoutResult(s->authorization.claim(node,"node-a"));
        tx.executeWithoutResult(s->authorization.require(node,DelegationAuthority.Stage.START));
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        jdbc.update("UPDATE role_assignment SET status='ACTIVE' WHERE id=1");
        assertThrows(RuntimeException.class,()->tx.executeWithoutResult(s->authorization.complete(node,()->{node.setStatus("SUCCESS");instances.saveAndFlush(node);})));
        assertEquals("PENDING",instances.findById(node.getId()).orElseThrow().getStatus());
    }
    @Test void archivedImmutableVersionAndAutoSwitchDoNotInvalidateFixedRun(){
        var run=service.triggerChain(20L);var node=instances.findByChainRunId(run.getId()).getFirst();
        jdbc.update("UPDATE scheduling_chain_version SET status='ARCHIVED',lock_version=lock_version+1 WHERE id=30");
        jdbc.update("UPDATE scheduling_chain SET enabled=TRUE,revision=revision+1 WHERE id=20");
        tx.executeWithoutResult(s->authorization.claim(node,"node-a"));
        tx.executeWithoutResult(s->authorization.complete(node,()->{node.setStatus("SUCCESS");instances.saveAndFlush(node);}));
        assertEquals("SUCCESS",instances.findById(node.getId()).orElseThrow().getStatus());
    }
    @Test void actualWorkerReservationRunningHistoryAndFinalDownstreamFence(){
        var run=service.triggerChain(20L);var node=instances.findByChainRunId(run.getId()).getFirst();
        assertTrue(worker.reserveTask(node));
        var running=worker.markTaskRunning(node);assertNotNull(running);assertEquals("RUNNING",running.instance().getStatus());
        var completed=worker.markTaskSuccess(running.instance(),running.history().getId(),TaskExecutorService.TaskExecutionResult.success(Map.of("answer",42)),LocalDateTime.now(),1);
        worker.scheduleDownstreamTasks(completed);
        assertEquals("SUCCESS",instances.findById(node.getId()).orElseThrow().getStatus());
        assertEquals("SUCCESS",jdbc.queryForObject("SELECT status FROM scheduling_task_history WHERE id=?",String.class,running.history().getId()));
        assertEquals(0L,jdbc.queryForObject("SELECT valid_until_micros FROM scheduling_execution_lease WHERE instance_id=?",Long.class,node.getId()));
        assertThrows(RuntimeException.class,()->tx.executeWithoutResult(s->authorization.require(completed,DelegationAuthority.Stage.FINAL_COMMIT)));
    }
    @Test void recoveryRejectsLegacyEnabledGraphWithoutOriginalConsent() {
        jdbc.update("UPDATE scheduling_chain SET enabled=TRUE,fixed_rate_seconds=5 WHERE id=20");
        var projected=new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(SecurityException.class,()->recovery.recover(new com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority.Definition(20,null,null,"UTC",5,"DO_NOTHING"),projected::incrementAndGet));
        assertEquals(0,projected.get());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_schedule_authorization",Integer.class));
        assertTrue(jdbc.queryForObject("SELECT enabled FROM scheduling_chain WHERE id=20",Boolean.class));
    }
    @Test void reconciliationRequiresOriginalAutomaticConsentBeforeUpdatingProjection() throws Exception {
        jdbc.execute("ALTER TABLE scheduling_chain DROP COLUMN revision");
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/380-pbac-chain-command-state.yaml");migration.afterPropertiesSet();
        Instant consent=clock.instant().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("UPDATE scheduling_chain SET enabled=TRUE,fixed_rate_seconds=5,execution_authority_until=? WHERE id=20",LocalDateTime.ofInstant(consent,ZoneOffset.UTC));
        jdbc.update("INSERT INTO scheduling_chain_reconcile(chain_id,definition_revision) VALUES(20,0)");
        long first=jdbc.queryForObject("SELECT MAX(id) FROM scheduling_chain_reconcile",Long.class);
        var quartz=mock(QuartzSchedulerService.class);
        var reconciler=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainReconciler(source,tx.getTransactionManager(),quartz,clock,ZoneOffset.UTC,recovery);
        assertThrows(SecurityException.class,()->reconciler.reconcile(first,20));
        org.mockito.Mockito.verifyNoInteractions(quartz);
        assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM scheduling_chain_reconcile WHERE id=?",String.class,first));
        tx.executeWithoutResult(s->authorization.establishChainSchedule(20,null,7,UUID.randomUUID(),true,consent));
        String original=jdbc.queryForObject("SELECT delegation_id FROM scheduling_chain_schedule_authorization WHERE chain_id=20",String.class);
        SecurityContextHolder.clearContext();
        reconciler.reconcile(first,20);
        org.mockito.Mockito.verify(quartz).createOrUpdateChainJob(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.isNull(),org.mockito.ArgumentMatchers.eq("UTC"));
        assertEquals("APPLIED",jdbc.queryForObject("SELECT status FROM scheduling_chain_reconcile WHERE id=?",String.class,first));
        jdbc.update("INSERT INTO scheduling_chain_reconcile(chain_id,definition_revision) VALUES(20,0)");
        long second=jdbc.queryForObject("SELECT MAX(id) FROM scheduling_chain_reconcile",Long.class);
        jdbc.update("DELETE FROM role_permission");
        assertThrows(SecurityException.class,()->reconciler.reconcile(second,20));
        org.mockito.Mockito.verifyNoMoreInteractions(quartz);
        assertEquals(original,jdbc.queryForObject("SELECT delegation_id FROM scheduling_chain_schedule_authorization WHERE chain_id=20",String.class));
        assertTrue(jdbc.queryForObject("SELECT enabled FROM scheduling_chain WHERE id=20",Boolean.class));
    }
    @Test void recoveryRejectsMalformedOriginalDelegationWithoutProjection() {
        Instant consent=clock.instant().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("UPDATE scheduling_chain SET enabled=TRUE,fixed_rate_seconds=5,execution_authority_until=? WHERE id=20",LocalDateTime.ofInstant(consent,ZoneOffset.UTC));
        tx.executeWithoutResult(s->authorization.establishChainSchedule(20,null,7,UUID.randomUUID(),true,consent));
        jdbc.update("UPDATE scheduling_chain_schedule_authorization SET delegation_id='not-a-uuid' WHERE chain_id=20");
        var projected=new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(SecurityException.class,()->recovery.recover(new com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority.Definition(20,null,null,"UTC",5,"DO_NOTHING"),projected::incrementAndGet));
        assertEquals(0,projected.get());
    }
    @Test void recoveryRollbackDoesNotPublishProjection() {
        Instant consent=clock.instant().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("UPDATE scheduling_chain SET enabled=TRUE,fixed_rate_seconds=5,execution_authority_until=? WHERE id=20",LocalDateTime.ofInstant(consent,ZoneOffset.UTC));
        tx.executeWithoutResult(s->authorization.establishChainSchedule(20,null,7,UUID.randomUUID(),true,consent));
        var actual=tx.getTransactionManager();
        var rollbackManager=new org.springframework.transaction.PlatformTransactionManager(){
            public org.springframework.transaction.TransactionStatus getTransaction(org.springframework.transaction.TransactionDefinition definition){return actual.getTransaction(definition);}
            public void rollback(org.springframework.transaction.TransactionStatus status){actual.rollback(status);}
            public void commit(org.springframework.transaction.TransactionStatus status){actual.rollback(status);throw new IllegalStateException("owned commit rejection");}
        };
        var rejected=new JdbcScheduleRecoveryAuthority(source,rollbackManager,recoveryOriginalAuthority,new SchedulingInstanceResourceResolver(source,com.tiny.platform.testsupport.OperationConfigurationFixture.load()),"scheduling-worker");
        var projected=new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(IllegalStateException.class,()->rejected.recover(new com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority.Definition(20,null,null,"UTC",5,"DO_NOTHING"),projected::incrementAndGet));
        assertEquals(0,projected.get());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_schedule_authorization",Integer.class));
    }
    @Test void recoveryRetainsOriginalAutomaticConsentAndRejectsRevocation() {
        Instant consent=clock.instant().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("UPDATE scheduling_chain SET enabled=TRUE,fixed_rate_seconds=5,execution_authority_until=? WHERE id=20",LocalDateTime.ofInstant(consent,ZoneOffset.UTC));
        tx.executeWithoutResult(s->authorization.establishChainSchedule(20,null,7,UUID.randomUUID(),true,consent));
        String original=jdbc.queryForObject("SELECT delegation_id FROM scheduling_chain_schedule_authorization WHERE chain_id=20",String.class);
        SecurityContextHolder.clearContext();clock.advance(3601);
        var projected=new java.util.concurrent.atomic.AtomicInteger();
        var definition=new com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority.Definition(20,null,null,"UTC",5,"DO_NOTHING");
        recovery.recover(definition,projected::incrementAndGet);
        assertEquals(1,projected.get());
        assertEquals(original,jdbc.queryForObject("SELECT delegation_id FROM scheduling_chain_schedule_authorization WHERE chain_id=20",String.class));
        jdbc.update("DELETE FROM role_permission");
        assertThrows(RuntimeException.class,()->recovery.recover(definition,projected::incrementAndGet));
        assertEquals(1,projected.get());
        assertThrows(RuntimeException.class,()->service.executeChain(20L,null,null));
    }
    @Test void automaticGraphUsesOriginalPublishedClosureWithoutRequestAuthentication(){
        Instant consent=clock.instant().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("UPDATE scheduling_chain SET enabled=TRUE,fixed_rate_seconds=5,execution_authority_until=? WHERE id=20",LocalDateTime.ofInstant(consent,ZoneOffset.UTC));
        tx.executeWithoutResult(s->authorization.establishChainSchedule(20,null,7,UUID.randomUUID(),true,consent));
        SecurityContextHolder.clearContext();
        service.executeChain(20L,null,null);
        var id=jdbc.queryForObject("SELECT id FROM scheduling_task_instance",Long.class);var node=instances.findById(id).orElseThrow();
        assertNotNull(node.getAuthorizationDelegationId());assertEquals(7L,node.getAuthorizationSubjectId());
        assertTrue(worker.reserveTask(node));assertNotNull(worker.markTaskRunning(node));
    }
    @Test void explicitAutomaticConsentOutlivesInteractiveAuthenticationAndExpiresWithoutRenewal(){
        Instant consent=clock.instant().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("UPDATE scheduling_chain SET enabled=TRUE,fixed_rate_seconds=5,execution_authority_until=? WHERE id=20",LocalDateTime.ofInstant(consent,ZoneOffset.UTC));
        tx.executeWithoutResult(s->authorization.establishChainSchedule(20,null,7,UUID.randomUUID(),true,consent));
        SecurityContextHolder.clearContext();clock.advance(3601);
        service.executeChain(20L,null,null);
        var node=instances.findById(jdbc.queryForObject("SELECT id FROM scheduling_task_instance",Long.class)).orElseThrow();
        assertTrue(worker.reserveTask(node));assertNotNull(worker.markTaskRunning(node));
        clock.advance(86400);
        assertThrows(RuntimeException.class,()->service.executeChain(20L,null,null));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_run",Integer.class));
    }
    @Test void automaticTaskDerivesTypedSnapshotAndCursorInOneTransaction(){
        Instant consent=clock.instant().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("UPDATE scheduling_task SET auto_schedule_enabled=TRUE,schedule_type='FIX_RATE',schedule_config='5',next_trigger_at=?,execution_authority_until=? WHERE id=10",LocalDateTime.now(),LocalDateTime.ofInstant(consent,ZoneOffset.UTC));
        tx.executeWithoutResult(s->authorization.establishSchedule(10,null,7,UUID.randomUUID(),true,consent));
        SecurityContextHolder.clearContext();
        service.fireScheduledTask(10L,null);
        var id=jdbc.queryForObject("SELECT id FROM scheduling_task_instance",Long.class);var node=instances.findById(id).orElseThrow();
        assertNotNull(node.getAuthorizationDelegationId());assertEquals(7L,node.getAuthorizationSubjectId());
        assertTrue(worker.reserveTask(node));assertNotNull(worker.markTaskRunning(node));
        assertEquals(1,jdbc.queryForObject("SELECT next_trigger_at>NOW() FROM scheduling_task WHERE id=10",Integer.class));
    }
    @Test void controlEdgesDoNotDispatchTaskBeforeStartAndEndRequiresTaskSuccess(){
        jdbc.update("INSERT INTO scheduling_chain_node(chain_version_id,node_code,node_type,control_config,created_at) VALUES(30,'start','START','{}',NOW()),(30,'end','END','{}',NOW())");
        jdbc.update("INSERT INTO scheduling_chain_edge(chain_version_id,from_node_code,to_node_code,edge_type,created_at) VALUES(30,'start','task','CONTROL',NOW()),(30,'task','end','CONTROL',NOW())");
        var run=service.triggerChain(20L);
        var task=instances.findByChainRunId(run.getId()).stream().filter(n->"TASK".equals(n.getNodeType())).findFirst().orElseThrow();assertNull(task.getScheduledAt());
        controls.advanceRun(run.getId());
        var current=instances.findById(task.getId()).orElseThrow();assertNotNull(current.getScheduledAt());
        assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE chain_run_id=? AND node_code='end'",String.class,run.getId()));
        assertTrue(worker.reserveTask(current));var running=worker.markTaskRunning(current);
        var completed=worker.markTaskSuccess(running.instance(),running.history().getId(),TaskExecutorService.TaskExecutionResult.success(Map.of()),LocalDateTime.now(),1);worker.scheduleDownstreamTasks(completed);
        controls.advanceRun(run.getId());
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance WHERE chain_run_id=? AND status='SUCCESS'",Integer.class,run.getId()));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_execution_log WHERE event_code='CONTROL_SUCCESS'",Integer.class));
    }
    private static String env(String name,String fallback){String value=System.getenv(name);return value==null||value.isBlank()?fallback:value;}
}
