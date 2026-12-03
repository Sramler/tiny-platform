package com.tiny.platform.infrastructure.auth.audit.pbac;
import java.util.Set;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.*;
import javax.sql.DataSource;
import java.time.*;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods=false)
public class AuthenticationAuditQueryPbacConfiguration {
    
    @Bean public AuthenticationAuditQueries authenticationAuditQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,
            com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        java.time.Duration recentAge = freshness.sensitiveTotp();
        return new JdbcAuthenticationAuditQueries(source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),recentAge,record->{
            Long tenant=record.scope().kind()==PolicyModel.ScopeKind.TENANT?Long.valueOf(record.scope().id()):null;
            audit.log("PBAC_DECISION",tenant,null,null,record.scope().kind().name(),tenant,"authentication-audit",
                registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason());
        },record->{
            Long tenant=record.scope().kind()==PolicyModel.ScopeKind.TENANT?Long.valueOf(record.scope().id()):null;
            audit.log("PBAC_EXPORT_PREPARED",tenant,null,null,record.scope().kind().name(),tenant,"authentication-audit",
                tenant==null?((registry).requireExecutionPoints(Set.of("platform-authentication-audit.export")).action()):((registry).requireExecutionPoints(Set.of("tenant-authentication-audit.export")).action()),mapper.writeValueAsString(record),"PREPARED",null);
        });
    }
}
