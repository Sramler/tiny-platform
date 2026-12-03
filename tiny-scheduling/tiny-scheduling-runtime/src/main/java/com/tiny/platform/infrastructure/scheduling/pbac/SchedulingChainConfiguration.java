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
public class SchedulingChainConfiguration {
    
    @Bean public SchedulingChainQueries schedulingChainQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new JdbcSchedulingChainQueries(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),records->{
            var first=records.getFirst();var last=records.getLast();boolean platform=first.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
            Long tenant=platform?null:Long.valueOf(first.scope().id());
            audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,"scheduling-chain",first.invocation().executionPoint(),mapper.writeValueAsString(records),last.decision().outcome().name(),last.decision().reason());
        });
    }
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
    public SchedulingChainCommands schedulingChainCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,com.tiny.platform.infrastructure.scheduling.service.ChainControlRuntime references,com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization executionAuthorization,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        var commands=new JdbcSchedulingChainCommands(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),mapper,references::assertUnreferenced,record->{boolean platform=record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;Long tenant=platform?null:Long.valueOf(record.scope().id());audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,"scheduling-chain",record.invocation().executionPoint(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason());});
        commands.setScheduleAuthorization(c->executionAuthorization.establishChainSchedule(c.chainId(),c.tenantId(),c.subjectId(),c.commandId(),c.enabled(),c.executionAuthorityUntil()));
        return commands;
    }
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
    public JdbcSchedulingChainReconciler schedulingChainReconciler(DataSource source,PlatformTransactionManager manager,com.tiny.platform.infrastructure.scheduling.service.QuartzSchedulerService quartz,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority recovery){return new JdbcSchedulingChainReconciler(source,manager,quartz,Clock.systemUTC(),ZoneId.of(zone),recovery);}
    
    @Bean public SchedulingChainVersionQueries schedulingChainVersionQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){return new JdbcSchedulingChainVersionQueries(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),versionAudit(audit,mapper));}
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
    public SchedulingChainVersionCommands schedulingChainVersionCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,com.tiny.platform.infrastructure.scheduling.service.ChainControlRuntime references,com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization executionAuthorization,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){var commands=new JdbcSchedulingChainVersionCommands(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),mapper,references::validateVersion,versionAudit(audit,mapper));commands.setScheduleAuthorization(c->executionAuthorization.establishChainSchedule(c.chainId(),c.tenantId(),c.subjectId(),c.commandId(),c.enabled(),c.executionAuthorityUntil()));return commands;}
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
    public SchedulingChainViewportCommands schedulingChainViewportCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){return new JdbcSchedulingChainViewportCommands(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),mapper,record->versionAudit(audit,mapper).accept(java.util.List.of(record)));}
    private static java.util.function.Consumer<java.util.List<com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord>> versionAudit(AuthorizationAuditService audit,ObjectMapper mapper){return records->{var first=records.getFirst();var last=records.getLast();boolean platform=first.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;Long tenant=platform?null:Long.valueOf(first.scope().id());audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,"scheduling-chain-version",first.invocation().executionPoint(),mapper.writeValueAsString(records),last.decision().outcome().name(),last.decision().reason());};}
}
