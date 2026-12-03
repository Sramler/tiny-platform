package com.tiny.platform.infrastructure.auth.role.service;
import java.util.Set;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods=false)
public class RoleConstraintMutationPbacConfiguration {
    
    @Bean public RoleConstraintMutationPolicy roleConstraintMutationPolicy(DataSource source,PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        java.time.Duration recentAge = freshness.sensitiveTotp();
        return new RoleConstraintMutationPolicy(source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),recentAge,record->{
            Long tenant=record.scope().kind()==PolicyModel.ScopeKind.TENANT?Long.valueOf(record.scope().id()):null;
            audit.log("PBAC_DECISION",tenant,null,null,record.scope().kind().name(),tenant,"role-constraint",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason());
        },record->audit.logRoleConstraintMutation(record.command().tenantId(),registry.requireExecutionPoint(record.command().executionPoint()).action(),mapper.writeValueAsString(record)));
    }
}
