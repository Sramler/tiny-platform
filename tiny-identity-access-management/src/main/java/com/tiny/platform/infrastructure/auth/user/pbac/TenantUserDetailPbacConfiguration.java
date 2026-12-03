package com.tiny.platform.infrastructure.auth.user.pbac;
import java.util.Set;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
public class TenantUserDetailPbacConfiguration {
    
    @Bean public JdbcTenantMembershipQueries tenantMembershipQueries(DataSource source,org.springframework.transaction.PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}") String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new JdbcTenantMembershipQueries(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),record->audit.log("PBAC_DECISION",Long.valueOf(record.scope().id()),null,null,"TENANT",Long.valueOf(record.scope().id()),"tenant-membership",record.invocation().executionPoint(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()));
    }
    @Bean public JdbcTenantMembershipOperations tenantMembershipOperations(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,org.springframework.transaction.PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,
            com.tiny.platform.identityaccess.application.service.RoleConstraintService constraints,
            @Value("${tiny.pbac.stored-time-zone}") String zone){
        return new JdbcTenantMembershipOperations(source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),freshness.sensitiveTotp(),constraints,
            record -> {
                boolean platform = record.scope().kind() == com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
                Long targetTenant = Long.valueOf(platform ? record.invocation().resourceId().split(":", 2)[0] : record.scope().id());
                audit.log("PBAC_DECISION", targetTenant, null, null, platform ? "PLATFORM" : "TENANT",
                    platform ? null : targetTenant, "tenant-membership", record.invocation().executionPoint(),
                    mapper.writeValueAsString(record), record.decision().outcome().name(), record.decision().reason());
            },
            mutation->audit.logTenantMembershipMutation(mutation.tenantId(),mutation.actorId(),mutation.actorScope().name(),mutation.actorScopeId(),mutation.action(),mapper.writeValueAsString(mutation)),
            new JdbcTenantMembershipDelegationFence(source));
    }

    

    
    @Bean public JdbcTenantUserQueries tenantUserQueries(DataSource source,org.springframework.transaction.PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock") java.time.Clock nativeClock,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone){
        return new JdbcTenantUserQueries(source,manager,releases,registry,nativeClock,ZoneId.of(storedTimeZone),mapper,record->audit.log("PBAC_DECISION",Long.valueOf(record.scope().id()),null,null,"TENANT",Long.valueOf(record.scope().id()),"tenant-user-query",((registry).requireExecutionPoints(Set.of("tenant-user.list")).action()),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()));
    }

    @Bean public JdbcTenantUserDetailAuthorization tenantUserDetailAuthorization(DataSource source,
            JdbcPolicyReleaseStore releases, OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        return new JdbcTenantUserDetailAuthorization(source, releases, registry, Clock.systemUTC(), ZoneId.of(storedTimeZone), record ->
            audit.log("PBAC_DECISION", Long.valueOf(record.scope().id()), null, null, "TENANT", Long.valueOf(record.scope().id()),
                "tenant-user-detail", ((registry).requireExecutionPoints(Set.of("tenant-user.detail")).action()),
                mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(), "resourceId", record.invocation().resourceId(),
                    "executionPoint", record.invocation().executionPoint(), "subjectId", record.subjectId(),
                    "decidedAt", record.at(), "grantIds", record.decision().grantIds(), "policyIds", record.decision().policyIds())),
                record.decision().outcome().name(), record.decision().reason()));
    }
}
