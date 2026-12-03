package com.tiny.platform.application.config;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.numbering.core.*;
import com.tiny.platform.numbering.pbac.PbacNumberingRuleAdministration;
import java.time.*;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods=false)
public class NumberingRulePbacConfiguration {
    
    @Bean public com.tiny.platform.numbering.pbac.PbacNumberingGovernanceOperations numberingGovernanceOperations(
            DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            AuthorizationAuditService audit,ObjectMapper mapper,Clock clock,CurrentTenantProvider tenants,DocumentNumberTransactionExecutor transactions,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        java.time.Duration age = freshness.sensitiveTotp();
        return new com.tiny.platform.numbering.pbac.PbacNumberingGovernanceOperations(source,manager,releases,registry,clock,ZoneId.of(zone),age,mapper,
            record->audit.log("PBAC_DECISION",Long.valueOf(record.scope().id()),null,null,"TENANT",Long.valueOf(record.scope().id()),"numbering-governance",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),
            record->audit.logNumberingGovernanceMutation(record.tenant(),record.actor(),record.action(),mapper.writeValueAsString(record)));
    }

    
    @Bean public com.tiny.platform.numbering.pbac.PbacNumberingBusinessFlowOperations numberingBusinessFlowOperations(
            DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            AuthorizationAuditService audit,ObjectMapper mapper,Clock clock,CurrentTenantProvider tenants,DocumentNumberTransactionExecutor transactions,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        java.time.Duration age = freshness.sensitiveTotp();
        var domain=new com.tiny.platform.numbering.jdbc.JdbcNumberingBusinessFlowFacade(org.springframework.jdbc.core.simple.JdbcClient.create(source),tenants,transactions,clock);
        return new com.tiny.platform.numbering.pbac.PbacNumberingBusinessFlowOperations(source,manager,releases,registry,clock,ZoneId.of(zone),age,domain,
            record->audit.log("PBAC_DECISION",Long.valueOf(record.scope().id()),null,null,"TENANT",Long.valueOf(record.scope().id()),"numbering-business-flow",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),
            record->audit.logNumberingBusinessFlowMutation(record.tenant(),record.actor(),record.action(),mapper.writeValueAsString(record)));
    }

    
    @Bean public com.tiny.platform.numbering.pbac.PbacNumberingRegulatoryOperations numberingRegulatoryOperations(
            DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            AuthorizationAuditService audit,ObjectMapper mapper,Clock clock,CurrentTenantProvider tenants,DocumentNumberRuleProvider rules,
            SequenceAllocator sequences,DocumentNumberAllocationStore allocations,DocumentNumberTransactionExecutor transactions,
            NumberingRulePolicyProvider policy,NumberingQuotaGuard quota,NumberingAttributeResolver attributes,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        java.time.Duration age = freshness.sensitiveTotp();
        var numbers=new DefaultNumberingService(tenants,rules,sequences,allocations,clock,transactions,policy,quota,attributes);
        var domain=new com.tiny.platform.numbering.jdbc.JdbcRegulatoryNumberingFacade(org.springframework.jdbc.core.simple.JdbcClient.create(source),tenants,transactions,numbers,clock);
        return new com.tiny.platform.numbering.pbac.PbacNumberingRegulatoryOperations(source,manager,releases,registry,clock,ZoneId.of(zone),age,domain,
            record->audit.log("PBAC_DECISION",Long.valueOf(record.scope().id()),null,null,"TENANT",Long.valueOf(record.scope().id()),"numbering-regulatory",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),
            record->audit.logNumberingRegulatoryMutation(record.tenant(),record.actor(),record.action(),mapper.writeValueAsString(record)));
    }

    
    @Bean public com.tiny.platform.numbering.pbac.PbacNumberingAllocationCommands numberingAllocationCommands(
            DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            AuthorizationAuditService audit,ObjectMapper mapper,Clock clock,CurrentTenantProvider tenants,DocumentNumberRuleProvider rules,
            SequenceAllocator sequences,DocumentNumberAllocationStore allocations,DocumentNumberTransactionExecutor transactions,
            NumberingRulePolicyProvider policy,NumberingQuotaGuard quota,NumberingAttributeResolver attributes,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        java.time.Duration age = freshness.sensitiveTotp();
        var domain=new DefaultNumberingService(tenants,rules,sequences,allocations,clock,transactions,policy,quota,attributes);
        return new com.tiny.platform.numbering.pbac.PbacNumberingAllocationCommands(source,manager,releases,registry,clock,ZoneId.of(zone),age,domain,
            record->audit.log("PBAC_DECISION",Long.valueOf(record.scope().id()),null,null,"TENANT",Long.valueOf(record.scope().id()),"numbering-allocation",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),
            record->audit.logNumberingAllocationMutation(record.tenant(),record.actor(),record.action(),mapper.writeValueAsString(record)));
    }

    
    @Bean public com.tiny.platform.numbering.pbac.PbacNumberingLedgerQueries numberingLedgerQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,Clock clock,@Value("${tiny.pbac.stored-time-zone}")String zone){
        return new com.tiny.platform.numbering.pbac.PbacNumberingLedgerQueries(source,manager,releases,registry,clock,ZoneId.of(zone),mapper,record->audit.log("PBAC_DECISION",Long.valueOf(record.scope().id()),null,null,"TENANT",Long.valueOf(record.scope().id()),"numbering-ledger",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()));
    }

    
    @Bean public com.tiny.platform.numbering.pbac.NumberingPublicationResourceResolver numberingPublicationResourceResolver(OperationRegistry registry,DataSource source,@Value("${tiny.pbac.stored-time-zone}")String zone){return new com.tiny.platform.numbering.pbac.NumberingPublicationResourceResolver(source,ZoneId.of(zone),registry);}
    @Bean public PbacNumberingRuleAdministration pbacNumberingRuleAdministration(
            DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            AuthorizationAuditService audit,ObjectMapper mapper,Clock clock,DocumentNumberRuleAdministrationStore store,
            ScheduledRulePublicationStore schedules,RuleAdministrationAuditStore domainAudit,
            DocumentNumberTransactionExecutor transactions,NumberingQuotaGuard quota,com.tiny.platform.identityaccess.application.port.DelegationAuthority delegation,com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort riskFacts,
            @Value("${tiny.pbac.stored-time-zone}") String zone,
            com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        java.time.Duration age = freshness.sensitiveTotp();
        return new PbacNumberingRuleAdministration(source,manager,releases,registry,clock,ZoneId.of(zone),age,mapper,
            record->audit.log("PBAC_DECISION",record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.TENANT?Long.valueOf(record.scope().id()):null,
                null,null,record.scope().kind().name(),record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.TENANT?Long.valueOf(record.scope().id()):null,
                "numbering-rule",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),
            (tenant,actor,action,epoch,before,after)->audit.logNumberingRuleMutation(tenant,actor,action,mapper.writeValueAsString(Map.of("epoch",epoch,"before",before,"after",after))),
            store,schedules,domainAudit,transactions,quota,delegation,riskFacts);
    }
}
