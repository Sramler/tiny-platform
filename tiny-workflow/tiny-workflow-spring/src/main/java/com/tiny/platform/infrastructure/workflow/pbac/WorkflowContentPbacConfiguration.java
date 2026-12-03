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
public class WorkflowContentPbacConfiguration {
    
    @Bean public WorkflowContentExecutor workflowContentMutationExecutor(DataSource source,PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        Clock clock=Clock.systemUTC();
        return new WorkflowContentExecutor(manager,releases,new JdbcTenantRoleGrantFence(source,ZoneId.of(storedTimeZone),clock),
            new JdbcPlatformRoleGrantFence(source,ZoneId.of(storedTimeZone),clock),registry,clock,record->{
                boolean platform=record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
                Long tenant=platform?null:Long.valueOf(record.scope().id());
                audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,("workflow-content"),
                    registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                    mapper.writeValueAsString(Map.of("policyEpoch",record.policyEpoch(),"contentSha256",record.invocation().resourceId(),
                        "subjectId",record.subjectId(),"grantIds",record.decision().grantIds(),"policyIds",record.decision().policyIds())),
                    record.decision().outcome().name(),record.decision().reason());
            },event->{
                Long tenant=event.scope().kind()==PolicyModel.ScopeKind.TENANT?Long.valueOf(event.scope().id()):null;
                audit.logSourcePreconditionRejection(event.actor(),tenant,"workflow-content",event.action(),mapper.writeValueAsString(event));
            },new com.tiny.platform.workflow.core.BpmnValidationHelper());
    }
}
