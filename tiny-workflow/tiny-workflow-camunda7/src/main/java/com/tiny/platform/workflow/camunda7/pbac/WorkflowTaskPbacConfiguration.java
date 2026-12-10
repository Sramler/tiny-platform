package com.tiny.platform.workflow.camunda7.pbac;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import io.micrometer.tracing.Tracer;
import org.camunda.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.springframework.beans.factory.ObjectProvider;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Map;
import javax.sql.DataSource;
import org.camunda.bpm.engine.TaskService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Imported only by the conditional workflow auto-configuration; not a component-scan root. */
public class WorkflowTaskPbacConfiguration {
    @Bean
    public ProcessEnginePlugin workflowAsyncTracingPlugin(ObjectProvider<Tracer> tracers) {
        return new WorkflowAsyncTracingPlugin(tracers);
    }

    @Bean public org.camunda.bpm.engine.impl.cfg.ProcessEnginePlugin workflowRepeatableReadTransactionPlugin(DataSource dataSource,PlatformTransactionManager transactionManager) {
        return new WorkflowRepeatableReadTransactionPlugin(dataSource,transactionManager);
    }
    
    @Bean public WorkflowEngineReadExecutor workflowEngineReadExecutor(DataSource source,PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock=Clock.systemUTC();
        return new WorkflowEngineReadExecutor(manager,releases,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneId.of(storedTimeZone),clock),
            registry,clock,record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"workflow-engine",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(Map.of("policyEpoch",record.policyEpoch(),"subjectId",record.subjectId(),"grantIds",record.decision().grantIds(),"policyIds",record.decision().policyIds())),
                record.decision().outcome().name(),record.decision().reason()));
    }
    @Bean
    public WorkflowDeploymentCreationExecutor workflowDeploymentCreationExecutor(PlatformTransactionManager transactionManager,
            DataSource dataSource, JdbcPolicyReleaseStore releases, OperationRegistry registry,
            AuthorizationAuditService audit, ObjectMapper mapper, org.camunda.bpm.engine.RepositoryService repository,
            com.tiny.platform.workflow.core.BpmnValidationHelper bpmn,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock=Clock.systemUTC();
        return new WorkflowDeploymentCreationExecutor(transactionManager,releases,
            new JdbcTenantRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            registry,clock,record -> {
                boolean platform=record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
                Long tenant=platform?null:Long.valueOf(record.scope().id());
                audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,"workflow-deployment",
                    ((registry).requireExecutionPoints(Set.of("workflow-deployment.create")).action()),
                    mapper.writeValueAsString(Map.of("policyEpoch",record.policyEpoch(),"contentSha256",record.invocation().resourceId(),
                        "subjectId",record.subjectId(),"grantIds",record.decision().grantIds(),"policyIds",record.decision().policyIds())),
                    record.decision().outcome().name(),record.decision().reason());
            },repository,bpmn);
    }
    
    
    @Bean
    public WorkflowProcessStartExecutor workflowProcessStartExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            org.camunda.bpm.engine.RuntimeService runtime, org.camunda.bpm.engine.IdentityService identity,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock = Clock.systemUTC();
        return new WorkflowProcessStartExecutor(dataSource,transactionManager,releases,
            new JdbcTenantRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,ZoneId.of(storedTimeZone)),registry,clock,
            record -> audit.log("PBAC_DECISION",record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()),null,null,
                record.scope().kind().name(),record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()),"workflow-definition",
                registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(Map.of("policyEpoch",record.policyEpoch(),"resourceId",record.invocation().resourceId(),
                    "subjectId",record.subjectId(),"grantIds",record.decision().grantIds(),"policyIds",record.decision().policyIds())),
                record.decision().outcome().name(),record.decision().reason()),runtime,identity);
    }
    @Bean
    public WorkflowDeploymentDeletionExecutor workflowDeploymentDeletionExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            org.camunda.bpm.engine.RepositoryService repository,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock = Clock.systemUTC();
        return new WorkflowDeploymentDeletionExecutor(dataSource,transactionManager,releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource, ZoneId.of(storedTimeZone)),
            registry, clock,
            record -> audit.log("PBAC_DECISION",record.scope().kind() == com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM ? null : Long.valueOf(record.scope().id()),null,null,
                record.scope().kind().name(),record.scope().kind() == com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM ? null : Long.valueOf(record.scope().id()),registry.requireExecutionPoint(record.invocation().executionPoint()).resourceType(),
                registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(Map.of("policyEpoch",record.policyEpoch(),"resourceId",record.invocation().resourceId(),
                    "subjectId",record.subjectId(),"grantIds",record.decision().grantIds(),"policyIds",record.decision().policyIds())),
                record.decision().outcome().name(),record.decision().reason()),repository);
    }
    @Bean
    public WorkflowDefinitionExecutor workflowDefinitionExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            org.camunda.bpm.engine.RepositoryService repository,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock = Clock.systemUTC();
        return new WorkflowDefinitionExecutor(dataSource,transactionManager,releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource, ZoneId.of(storedTimeZone)),
            registry, clock,
            record -> audit.log("PBAC_DECISION",
                record.scope().kind() == com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM ? null : Long.valueOf(record.scope().id()),
                null, null, record.scope().kind().name(),
                record.scope().kind() == com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM ? null : Long.valueOf(record.scope().id()),
                registry.requireExecutionPoint(record.invocation().executionPoint()).resourceType(),
                registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(Map.of("policyEpoch",record.policyEpoch(),"resourceId",record.invocation().resourceId(),
                    "subjectId",record.subjectId(),"grantIds",record.decision().grantIds(),"policyIds",record.decision().policyIds())),
                record.decision().outcome().name(),record.decision().reason()),repository);
    }
    
    @Bean
    public WorkflowHistoryQueryExecutor workflowHistoryQueryExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock = Clock.systemUTC();
        return new WorkflowHistoryQueryExecutor(dataSource, transactionManager, releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,ZoneId.of(storedTimeZone)),registry,clock,
            record -> audit.log("PBAC_DECISION", record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), null, null,
                record.scope().kind().name(), record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()),
                registry.requireExecutionPoint(record.invocation().executionPoint()).resourceType(),
                registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(Map.of("policyEpoch",record.policyEpoch(),"subjectId",record.subjectId(),
                    "executionPoint",record.invocation().executionPoint(),"decidedAt",record.at())),
                record.decision().outcome().name(),record.decision().reason()));
    }
    
    @Bean
    public WorkflowInstanceStateExecutor workflowInstanceStateExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            org.camunda.bpm.engine.RuntimeService runtime,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock = Clock.systemUTC();
        return new WorkflowInstanceStateExecutor(dataSource, transactionManager, releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,ZoneId.of(storedTimeZone)),registry,clock,
            record -> audit.log("PBAC_DECISION", record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), null, null,
                record.scope().kind().name(), record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), "workflow-instance",
                registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(), "resourceId", record.invocation().resourceId(),
                    "subjectId", record.subjectId(), "grantIds", record.decision().grantIds(),
                    "policyIds", record.decision().policyIds(), "decidedAt", record.at())),
                record.decision().outcome().name(), record.decision().reason()), runtime,ZoneId.of(storedTimeZone),
            audit::logWorkflowCancellation,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(dataSource,clock,ZoneId.of(storedTimeZone)));
    }
    
    @Bean
    public WorkflowTaskClaimExecutor workflowTaskClaimExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper, TaskService tasks,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock = Clock.systemUTC();
        return new WorkflowTaskClaimExecutor(dataSource, transactionManager, releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,ZoneId.of(storedTimeZone)),registry,clock,
            record -> audit.log("PBAC_DECISION", record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), null, null,
                record.scope().kind().name(), record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), "workflow-task", ((registry).requireExecutionPoints(Set.of("workflow-task.claim")).action()),
                mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(), "resourceId", record.invocation().resourceId(),
                    "subjectId", record.subjectId(), "grantIds", record.decision().grantIds(),
                    "policyIds", record.decision().policyIds(), "decidedAt", record.at())),
                record.decision().outcome().name(), record.decision().reason()), tasks);
    }

    @Bean
    public WorkflowTaskReleaseExecutor workflowTaskReleaseExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper, TaskService tasks,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock = Clock.systemUTC();
        return new WorkflowTaskReleaseExecutor(dataSource, transactionManager, releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource, ZoneId.of(storedTimeZone)), registry, clock,
            record -> audit.log("PBAC_DECISION", record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), null, null,
                record.scope().kind().name(), record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), "workflow-task", ((registry).requireExecutionPoints(Set.of("workflow-task.release")).action()),
                mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(), "resourceId", record.invocation().resourceId(),
                    "subjectId", record.subjectId(), "grantIds", record.decision().grantIds(),
                    "policyIds", record.decision().policyIds(), "decidedAt", record.at())),
                record.decision().outcome().name(), record.decision().reason()), tasks);
    }

    @Bean
    public WorkflowInstanceQueryExecutor workflowInstanceQueryExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock = Clock.systemUTC();
        return new WorkflowInstanceQueryExecutor(dataSource, transactionManager, releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,ZoneId.of(storedTimeZone)),registry,clock,
            record -> audit.log("PBAC_DECISION", record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), null, null,
                record.scope().kind().name(), record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), "workflow-instance", ((registry).requireExecutionPoints(Set.of("workflow-instance.list")).action()),
                mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(), "subjectId", record.subjectId(),
                    "executionPoint", record.invocation().executionPoint(), "decidedAt", record.at())),
                record.decision().outcome().name(), record.decision().reason()));
    }

    @Bean
    public WorkflowDeploymentQueryExecutor workflowDeploymentQueryExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock = Clock.systemUTC();
        return new WorkflowDeploymentQueryExecutor(dataSource, transactionManager, releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource, ZoneId.of(storedTimeZone)),
            registry, clock,
            record -> audit.log("PBAC_DECISION", record.scope().kind() == com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM ? null : Long.valueOf(record.scope().id()), null, null,
                record.scope().kind().name(), record.scope().kind() == com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM ? null : Long.valueOf(record.scope().id()), "workflow-deployment", ((registry).requireExecutionPoints(Set.of("workflow-deployment.list")).action()),
                mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(), "subjectId", record.subjectId(),
                    "executionPoint", record.invocation().executionPoint(), "decidedAt", record.at())),
                record.decision().outcome().name(), record.decision().reason()));
    }

    @Bean
    public WorkflowDefinitionQueryExecutor workflowDefinitionQueryExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock = Clock.systemUTC();
        return new WorkflowDefinitionQueryExecutor(dataSource, transactionManager, releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,ZoneId.of(storedTimeZone)),registry,clock,
            record -> audit.log("PBAC_DECISION", record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), null, null,
                record.scope().kind().name(), record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), "workflow-definition", ((registry).requireExecutionPoints(Set.of("workflow-definition.list")).action()),
                mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(), "subjectId", record.subjectId(),
                    "executionPoint", record.invocation().executionPoint(), "decidedAt", record.at())),
                record.decision().outcome().name(), record.decision().reason()));
    }

    @Bean
    public WorkflowTaskQueryExecutor workflowTaskQueryExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone,
            java.util.List<com.tiny.platform.workflow.api.WorkflowDirectAssignment> directWorkflows) {
        Clock clock = Clock.systemUTC();
        return new WorkflowTaskQueryExecutor(dataSource, transactionManager, releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,ZoneId.of(storedTimeZone)),registry,clock,
            record -> audit.log("PBAC_DECISION", record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), null, null,
                record.scope().kind().name(), record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), "workflow-task", ((registry).requireExecutionPoints(Set.of("workflow-task.list")).action()),
                mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(), "subjectId", record.subjectId(),
                    "executionPoint", record.invocation().executionPoint(), "decidedAt", record.at())),
                record.decision().outcome().name(), record.decision().reason()), new DirectAssignmentAuthority(directWorkflows, ZoneId.of(storedTimeZone)));
    }

    @Bean
    public WorkflowTaskCompletionExecutor workflowTaskCompletionExecutor(DataSource dataSource,
            PlatformTransactionManager transactionManager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper, TaskService tasks, WorkflowInstanceStateExecutor instances,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone,
            java.util.List<com.tiny.platform.workflow.api.WorkflowDirectAssignment> directWorkflows) {
        Clock clock = Clock.systemUTC();
        return new WorkflowTaskCompletionExecutor(dataSource, transactionManager, releases,
            new JdbcTenantRoleGrantFence(dataSource, ZoneId.of(storedTimeZone), clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource,ZoneId.of(storedTimeZone),clock),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,ZoneId.of(storedTimeZone)),registry,clock,
            record -> audit.log("PBAC_DECISION", record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), null, null,
                record.scope().kind().name(), record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(record.scope().id()), "workflow-task", ((registry).requireExecutionPoints(Set.of("workflow-task.complete")).action()),
                mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(), "resourceId", record.invocation().resourceId(),
                    "subjectId", record.subjectId(), "grantIds", record.decision().grantIds(),
                    "policyIds", record.decision().policyIds(), "decidedAt", record.at())),
                record.decision().outcome().name(), record.decision().reason()), tasks, instances, new DirectAssignmentAuthority(directWorkflows, ZoneId.of(storedTimeZone)));
    }
}
