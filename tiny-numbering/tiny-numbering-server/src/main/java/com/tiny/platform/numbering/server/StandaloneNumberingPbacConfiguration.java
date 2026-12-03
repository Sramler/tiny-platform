package com.tiny.platform.numbering.server;

import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.application.config.NumberingRulePbacConfiguration;
import com.tiny.platform.config.NumberingAttributeConfiguration;
import com.tiny.platform.core.oauth.security.NativeJwtCredentialAdmission;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditWriterConfiguration;
import com.tiny.platform.numbering.grpc.server.NumberingGrpcCredentialAdmission;
import java.time.Clock;
import java.time.ZoneId;
import com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance;
import java.util.List;
import java.util.Set;
import com.tiny.platform.infrastructure.runtime.version.JdbcRuntimeVersionStore;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Independent protocol host over the platform-owned authority schema. No OAuth/boot application scanning. */
@Configuration(proxyBeanMethods=false)
@Import({com.tiny.platform.core.oauth.config.AuthenticationFreshnessConfiguration.class,com.tiny.platform.accesscontrol.spring.pbac.TrustedRiskPbacConfiguration.class,NumberingRulePbacConfiguration.class,NumberingAttributeConfiguration.class,AuthorizationAuditService.class,AuthorizationAuditWriterConfiguration.class,JdbcRuntimeVersionStore.class})
@EntityScan(basePackageClasses=AuthorizationAuditLog.class)
@EnableJpaRepositories(basePackageClasses=AuthorizationAuditLogRepository.class)
public class StandaloneNumberingPbacConfiguration {
    @Bean @org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization public OperationRegistry numberingOperationRegistry(DataSource source,PlatformTransactionManager manager){var store=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration(source,manager);store.get();return OperationRegistry.configured(store);}
    @Bean public JdbcPolicyReleaseStore numberingPolicyReleaseStore(DataSource source,OperationRegistry registry,PlatformTransactionManager manager){return new JdbcPolicyReleaseStore(source,registry,Set.of(),manager);}
    @Bean public CredentialAuthenticationAcceptance numberingCredentialAuthenticationAcceptance(DataSource source,
            @Value("${tiny.pbac.stored-time-zone:Asia/Shanghai}") String storedTimeZone) {
        return new JdbcCredentialAuthenticationAcceptance(source, Clock.systemUTC(), ZoneId.of(storedTimeZone));
    }
    @Bean public NativeJwtCredentialAdmission nativeJwtCredentialAdmission(DataSource source,
            @Value("${tiny.numbering.grpc.issuer}") String issuer, CredentialAuthenticationAcceptance acceptance) {
        return new NativeJwtCredentialAdmission(source, Clock.systemUTC(), issuer, acceptance);
    }
    @Bean public NumberingGrpcCredentialAdmission numberingGrpcCredentialAdmission(NativeJwtCredentialAdmission nativeAdmission,com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort riskFacts){return new NumberingGrpcCredentialAdmission(){public Boundary bind(org.springframework.security.oauth2.jwt.Jwt jwt){var boundary=nativeAdmission.bind(jwt);var risk=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.bind(riskFacts);return ()->{try{risk.close();}finally{boundary.close();}};}public void clear(){nativeAdmission.clear();}};}
    @Bean public com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader numberingAuthorizationSourceProofReader(DataSource source,@Value("${tiny.pbac.stored-time-zone}")String zone){return new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,ZoneId.of(zone));}
    @Bean public com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator numberingWorkloadCredentialAuthenticator(org.springframework.core.env.Environment environment){
        String secret=environment.getProperty("tiny.pbac.workloads.numbering-publication-worker.credential");
        return new com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator(secret==null||secret.isBlank()?java.util.Map.of():java.util.Map.of("numbering-publication-worker",secret));
    }
    @Bean public com.tiny.platform.identityaccess.application.port.DelegationAuthority.CurrentAuthority numberingDelegationCurrentAuthority(
            DataSource source,com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            List<com.tiny.platform.core.oauth.security.DelegationResourceResolver> resolvers,com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator workloads,
            tools.jackson.databind.ObjectMapper mapper,Clock clock,AuthorizationAuditService audit,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority(freshness,source,proofs,new com.tiny.platform.core.oauth.security.TokenSecurityStateService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source)),releases,registry,resolvers,workloads,mapper,clock,ZoneId.of(zone),records->{
            byte[] payload=mapper.writeValueAsBytes(records);if(payload.length>4*1024*1024)throw new org.springframework.security.access.AccessDeniedException("Delegation audit budget exceeded");
            var first=records.getFirst();var last=records.getLast();boolean platform=first.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
            Long tenant=platform?null:Long.valueOf(first.scope().id());
            audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,"durable-delegation",first.invocation().executionPoint(),new String(payload,java.nio.charset.StandardCharsets.UTF_8),last.decision().outcome().name(),last.decision().reason());
        });
    }
    @Bean public com.tiny.platform.identityaccess.application.port.DelegationAuthority numberingDelegationAuthority(DataSource source,com.tiny.platform.identityaccess.application.port.DelegationAuthority.CurrentAuthority current,Clock clock,@Value("${tiny.pbac.stored-time-zone}")String zone){return new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcDelegationAuthority(source,current,clock,ZoneId.of(zone));}
    @Bean public SmartInitializingSingleton numberingAuthoritySchemaReadiness(DataSource source,JdbcPolicyReleaseStore policies,OperationRegistry registry,@Value("${tiny.numbering.authority-schema.owner}")String owner){return ()->{
        if(!"tiny-platform".equals(owner))throw new IllegalStateException("Numbering requires the explicitly platform-managed authority schema");
        var jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        jdbc.queryForList("SELECT user_id,scope_type,token_version,token_not_before,normalized_tenant_id,normalized_scope_id FROM user_token_security_state WHERE 1=0");
        jdbc.queryForList("SELECT role_permission_id,condition_document,revision FROM pbac_grant_condition WHERE 1=0");
        jdbc.queryForList("SELECT source_kind,source_id,generation FROM pbac_authorization_source_revision WHERE 1=0");
        jdbc.queryForList("SELECT id,tenant_id,user_id,status,joined_at,left_at FROM tenant_user WHERE 1=0");
        jdbc.queryForList("SELECT id,role_id,permission_id,normalized_tenant_id FROM role_permission WHERE 1=0");
        jdbc.queryForList("SELECT id FROM authorization_audit_log WHERE 1=0");
        jdbc.queryForList("SELECT id,source_proof,token_security_version,authenticated_until,expires_at,delegation_purpose,consent_until FROM pbac_delegation WHERE 1=0");
        jdbc.queryForList("SELECT delegation_id,subject_id,scope_type,scope_id,action_code,resource_revision,input_hash FROM pbac_delegation_claim WHERE 1=0");
        jdbc.queryForList("SELECT source_id,principal_id,generation,credential_digest,starts_at,ends_at,status,revision,approval_receipt_id,definition_sha256 FROM pbac_workload_source WHERE 1=0");
        jdbc.queryForList("SELECT principal_id,current_source_id,current_generation,revision FROM pbac_workload_source_head WHERE 1=0");
        jdbc.queryForList("SELECT receipt_id,source_id,definition_sha256,proposer_id,approver_id FROM pbac_workload_source_approval_receipt WHERE 1=0");
        jdbc.queryForList("SELECT source_id,ordinal,scope_type,scope_id,action,resource_type,condition_document FROM pbac_workload_source_grant WHERE 1=0");
        jdbc.queryForList("SELECT id,role_level,tenant_id,enabled FROM role WHERE 1=0");
        jdbc.queryForList("SELECT id,principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time FROM role_assignment WHERE 1=0");
        jdbc.queryForList("SELECT child_role_id,parent_role_id,tenant_id FROM role_hierarchy WHERE 1=0");
        jdbc.queryForList("SELECT id,permission_code,enabled,normalized_tenant_id FROM permission WHERE 1=0");
        jdbc.queryForList("SELECT id,enabled,account_non_expired,account_non_locked,credentials_non_expired FROM `user` WHERE 1=0");
        jdbc.queryForList("SELECT user_id,status FROM platform_user_profile WHERE 1=0");
        jdbc.queryForList("SELECT user_id,scope_key,display_name FROM user_scope_profile WHERE 1=0");
        jdbc.queryForList("SELECT id,user_id,authentication_provider,authentication_type,authentication_configuration,realm_key,credential_generation FROM user_auth_credential WHERE 1=0");
        jdbc.queryForList("SELECT credential_id,scope_type,scope_id,scope_key,is_method_enabled FROM user_auth_scope_policy WHERE 1=0");
        jdbc.queryForList("SELECT id,enabled,lifecycle_status,expires_at FROM tenant WHERE 1=0");
        for(String table:List.of("document_number_allocation","document_number_allocation_history","document_number_replacement","document_number_rule","document_number_rule_element","document_number_rule_version","numbering_business_relation","numbering_external_identifier","numbering_monthly_usage","numbering_outbox_event","numbering_plan_quota","numbering_regulatory_audit","numbering_regulatory_audit_head","numbering_regulatory_governance","numbering_regulatory_ledger","numbering_reservation_expiry_lease","numbering_rule_administration_audit","numbering_rule_publication_schedule","numbering_tenant_subscription","sequence_allocation","sequence_state"))
            jdbc.queryForList("SELECT * FROM "+table+" WHERE 1=0");
        jdbc.queryForList("SELECT created_by_user_id,request_fingerprint FROM numbering_external_identifier WHERE 1=0");
        jdbc.queryForList("SELECT created_by_user_id,request_fingerprint FROM numbering_business_relation WHERE 1=0");
        jdbc.queryForList("SELECT posted_by_user_id,request_fingerprint FROM numbering_regulatory_ledger WHERE 1=0");
        jdbc.queryForList("SELECT requested_by_user_id,approved_by_user_id,request_fingerprint,decision_fingerprint FROM numbering_regulatory_governance WHERE 1=0");
        policies.readActive().compile(registry,Set.of());
    };}
}
