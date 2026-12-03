package com.tiny.platform.infrastructure.workflow.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(prefix="camunda.bpm",name="enabled",havingValue="true",matchIfMissing=true)
public class WorkflowModelPbacConfiguration {
    @Bean public com.tiny.platform.workflow.api.WorkflowDelegationInputs workflowDelegationInputs(DataSource source,ObjectMapper mapper) {
        return new JdbcWorkflowDelegationInputs(source,mapper);
    }
    @Bean public com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands workflowBusinessDomainCommands(
            org.springframework.beans.factory.ObjectProvider<com.tiny.platform.workflow.api.WorkflowBusinessDomainAdapter> adapters,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) {
        return new WorkflowBusinessDomainRouter(adapters.orderedStream().toList(),registry);
    }
    @Bean public WorkflowBusinessDelegationResourceResolver workflowBusinessDelegationResourceResolver(DataSource source,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) {
        return new WorkflowBusinessDelegationResourceResolver(source,registry);
    }
    
    @Bean public WorkflowModelQueryExecutor workflowModelQueryExecutor(DataSource source,PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock=Clock.systemUTC();
        return new WorkflowModelQueryExecutor(source,manager,releases,new JdbcTenantRoleGrantFence(source,ZoneId.of(storedTimeZone),clock),
            new JdbcPlatformRoleGrantFence(source,ZoneId.of(storedTimeZone),clock),registry,clock,record->{
                boolean platform=record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
                Long tenant=platform?null:Long.valueOf(record.scope().id());
                audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,("workflow-model"),
                    registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                    mapper.writeValueAsString(Map.of("policyEpoch",record.policyEpoch(),"modelId",record.invocation().resourceId(),
                        "subjectId",record.subjectId(),"grantIds",record.decision().grantIds(),"policyIds",record.decision().policyIds())),
                    record.decision().outcome().name(),record.decision().reason());
            });
    }
    @Bean public WorkflowModelMutationExecutor workflowModelMutationExecutor(DataSource source,PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock=Clock.systemUTC();
        return new WorkflowModelMutationExecutor(source,manager,releases,new JdbcTenantRoleGrantFence(source,ZoneId.of(storedTimeZone),clock),
            new JdbcPlatformRoleGrantFence(source,ZoneId.of(storedTimeZone),clock),registry,clock,record->{
                boolean platform=record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
                Long tenant=platform?null:Long.valueOf(record.scope().id());
                audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,("workflow-model"),
                    registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                    mapper.writeValueAsString(Map.of("policyEpoch",record.policyEpoch(),"modelId",record.invocation().resourceId(),
                        "subjectId",record.subjectId(),"grantIds",record.decision().grantIds(),"policyIds",record.decision().policyIds())),
                    record.decision().outcome().name(),record.decision().reason());
            });
    }
}
