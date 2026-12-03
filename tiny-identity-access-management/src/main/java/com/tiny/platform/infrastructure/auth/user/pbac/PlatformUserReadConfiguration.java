package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods=false)
public class PlatformUserReadConfiguration {
    
    @Bean public JdbcPlatformTenantUserQueries platformTenantUserQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock") java.time.Clock nativeClock,@Value("${tiny.pbac.stored-time-zone}")String zone){
        return new JdbcPlatformTenantUserQueries(source,manager,releases,registry,nativeClock,java.time.ZoneId.of(zone),mapper,
            record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"platform-tenant-user",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()));
    }
    
    @Bean public JdbcPlatformUserQueries platformUserQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone){
        return new JdbcPlatformUserQueries(source,manager,releases,registry,java.time.Clock.systemUTC(),java.time.ZoneId.of(zone),
            record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"platform-user",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()));
    }
    
    @Bean public JdbcPlatformUserMutations platformUserMutations(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,
            com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        java.time.Duration recentAge = freshness.sensitiveTotp();
        return new JdbcPlatformUserMutations(source,manager,releases,registry,java.time.Clock.systemUTC(),java.time.ZoneId.of(zone),recentAge,
            record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"platform-user",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),
            record->audit.logPbacMutation(record.target(),null,record.action(),mapper.writeValueAsString(record),record.before().equals(record.after())));
    }
}
