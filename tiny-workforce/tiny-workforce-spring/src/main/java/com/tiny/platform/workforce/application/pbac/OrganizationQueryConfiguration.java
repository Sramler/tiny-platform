package com.tiny.platform.workforce.application.pbac;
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
public class OrganizationQueryConfiguration {
    
    @Bean public OrganizationQueries organizationQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new JdbcOrganizationQueries(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),records->{var first=records.getFirst();var last=records.getLast();Long tenant=Long.valueOf(first.scope().id());audit.log("PBAC_DECISION",tenant,null,null,"TENANT",tenant,"organization-query",first.invocation().executionPoint(),mapper.writeValueAsString(records),last.decision().outcome().name(),last.decision().reason());});
    }
    
    @Bean public OrganizationAffiliations organizationAffiliations(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new JdbcOrganizationAffiliations(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),records->{var first=records.getFirst();var last=records.getLast();Long tenant=Long.valueOf(first.scope().id());audit.log("PBAC_DECISION",tenant,null,null,"TENANT",tenant,"organization-affiliation",first.invocation().executionPoint(),mapper.writeValueAsString(records),last.decision().outcome().name(),last.decision().reason());},mutation->audit.logOrganizationAffiliationMutation(mutation.actorId(),mutation.tenantId(),mapper.writeValueAsString(mutation)));
    }
    
    @Bean public OrganizationCommands organizationCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new JdbcOrganizationCommands(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),records->{String payload=mapper.writeValueAsString(records);if(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>4*1024*1024)throw new org.springframework.security.access.AccessDeniedException("Organization decision audit budget exceeded");var first=records.getFirst();var last=records.getLast();Long tenant=Long.valueOf(first.scope().id());audit.log("PBAC_DECISION",tenant,null,null,"TENANT",tenant,"organization-definition",first.invocation().executionPoint(),payload,last.decision().outcome().name(),last.decision().reason());},mutation->audit.logOrganizationDefinitionMutation(mutation.actorId(),mutation.tenantId(),mutation.action(),mapper.writeValueAsString(mutation)));
    }

}
