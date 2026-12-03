package com.tiny.platform.infrastructure.scheduling.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods=false)
public class SchedulingTaskConfiguration {
    
    @Bean public SchedulingTaskQueries schedulingTaskQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new JdbcSchedulingTaskQueries(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),records->{
            var first=records.getFirst();var last=records.getLast();boolean platform=first.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
            Long tenant=platform?null:Long.valueOf(first.scope().id());
            audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,"scheduling-task",first.invocation().executionPoint(),mapper.writeValueAsString(records),last.decision().outcome().name(),last.decision().reason());
        });
    }
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
    public SchedulingTaskCommands schedulingTaskCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,com.tiny.platform.infrastructure.scheduling.service.TaskExecutorRegistry executors,com.tiny.platform.infrastructure.scheduling.service.JsonSchemaValidationService schemas,com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization executionAuthorization,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        var commands=new JdbcSchedulingTaskCommands(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),mapper,executors::descriptors,(schema,params)->{schemas.ensureValidSchema(schema);schemas.validate(schema,params);},record->{boolean platform=record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;Long tenant=platform?null:Long.valueOf(record.scope().id());audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,"scheduling-task",record.invocation().executionPoint(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason());});
        commands.setScheduleAuthorization(c->executionAuthorization.establishSchedule(c.taskId(),c.tenantId(),c.subjectId(),c.commandId(),c.enabled(),c.executionAuthorityUntil()));
        return commands;
    }

}
