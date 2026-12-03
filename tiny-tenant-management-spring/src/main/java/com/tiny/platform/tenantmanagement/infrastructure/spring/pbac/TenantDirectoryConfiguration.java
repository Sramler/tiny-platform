package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
@Configuration(proxyBeanMethods=false)
public class TenantDirectoryConfiguration {
    
    
    @Bean public JdbcTenantProfileCommands tenantProfileCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,OperationRegistry registry,ObjectMapper mapper,AuthorizationAuditService audit,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantRetainedStorageUsage retainedStorage){
        java.time.Duration recentAge = freshness.sensitiveTotp();
        return new JdbcTenantProfileCommands(source,manager,policies,registry,java.time.Clock.systemUTC(),java.time.ZoneId.of(zone),recentAge,record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"tenant-profile",((registry).requireExecutionPoints(Set.of("platform-tenant.profile.update")).action()),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),record->audit.logTenantProfileMutation(((registry).requireExecutionPoints(Set.of("platform-tenant.profile.update")).action()),mapper.writeValueAsString(record)),retainedStorage);
    }

    
    @Bean public JdbcTenantLifecycleCommands tenantLifecycleCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,OperationRegistry registry,ObjectMapper mapper,AuthorizationAuditService audit,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        java.time.Duration recentAge = freshness.sensitiveTotp();
        return new JdbcTenantLifecycleCommands(source,manager,policies,registry,java.time.Clock.systemUTC(),java.time.ZoneId.of(zone),recentAge,record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"tenant-lifecycle",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),record->audit.logTenantLifecycleMutation(record.action(),mapper.writeValueAsString(record)));
    }

    
    @Bean public JdbcTenantAuthorizationSummary tenantAuthorizationSummary(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,OperationRegistry registry,ObjectMapper mapper,AuthorizationAuditService audit,@Value("${tiny.pbac.stored-time-zone}")String zone){
        return new JdbcTenantAuthorizationSummary(source,manager,policies,registry,java.time.Clock.systemUTC(),java.time.ZoneId.of(zone),record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"tenant-authorization-summary",((registry).requireExecutionPoints(Set.of("platform-tenant.authorization.summary")).action()),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()));
    }
    
    @Bean public JdbcTenantDirectory tenantDirectory(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,OperationRegistry registry,ObjectMapper mapper,AuthorizationAuditService audit,@Value("${tiny.pbac.stored-time-zone}")String zone){
        return new JdbcTenantDirectory(source,manager,policies,registry,java.time.Clock.systemUTC(),java.time.ZoneId.of(zone),mapper,record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"platform-tenant",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()));
    }
}
