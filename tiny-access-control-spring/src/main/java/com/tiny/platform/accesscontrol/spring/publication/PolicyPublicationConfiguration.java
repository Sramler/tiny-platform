package com.tiny.platform.accesscontrol.spring.publication;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
@Configuration(proxyBeanMethods = false)
public class PolicyPublicationConfiguration {
    @Bean
    public JdbcPolicyPublicationService policyPublicationService(DataSource dataSource,
            org.springframework.transaction.PlatformTransactionManager transactionManager,
            JdbcPolicyReleaseStore store, OperationRegistry registry, AuthorizationAuditService audit, ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone,
            @Value("${tiny.pbac.policy-proposal-lifetime:PT24H}") java.time.Duration lifetime, com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,
            com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort risk) {
        return new JdbcPolicyPublicationService(
            new com.tiny.platform.core.oauth.security.NativeOriginalAuthenticationProof(new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(dataSource, Clock.systemUTC(), ZoneId.of(storedTimeZone)), freshness),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource, ZoneId.of(storedTimeZone)),
            risk, dataSource, transactionManager, store, registry, Clock.systemUTC(),
            ZoneId.of(storedTimeZone), lifetime, new PolicyPublicationDecisionAudit(audit, mapper,registry), mapper);
    }

    @Bean
    public JdbcWorkloadSourceGovernanceService workloadSourceGovernanceService(DataSource dataSource,
            com.tiny.platform.identityaccess.application.port.RegisteredWorkloadCredentialVerifier workloadCredentials,
            AuthorizationAuditService audit,
            org.springframework.transaction.PlatformTransactionManager transactionManager,
            JdbcPolicyReleaseStore store, OperationRegistry registry, ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone,
            @Value("${tiny.pbac.workload-source-proposal-lifetime:PT24H}") Duration lifetime,
            com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,
            com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort risk) {
        var clock=Clock.systemUTC();var zone=ZoneId.of(storedTimeZone);
        return new JdbcWorkloadSourceGovernanceService(dataSource,transactionManager,registry,store,
            new com.tiny.platform.core.oauth.security.NativeOriginalAuthenticationProof(
                new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(dataSource,clock,zone),freshness),
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,zone),
            risk,mapper,clock,zone,lifetime,workloadCredentials, record -> audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"workload-source",
                registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(java.util.Map.of("policyEpoch",record.policyEpoch(),"resourceId",record.invocation().resourceId(),
                    "executionPoint",record.invocation().executionPoint(),"subjectId",record.subjectId(),"grantIds",record.decision().grantIds(),"policyIds",record.decision().policyIds())),
                record.decision().outcome().name(),record.decision().reason()));
    }

}
