package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Current original role/source/material fences for scope-owned image decisions; no authentication-only ownership bypass. */
final class NativeAvatarAuthority {
    private final TrustedRiskFactsPort riskFacts;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    final ZoneId zone;final Clock clock;private final Duration recentAge;private final TransactionTemplate tx;
    private final JdbcTenantRoleGrantFence tenantSources;private final JdbcPlatformRoleGrantFence platformSources;
    private final com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofReader;
    private final JdbcPolicyReleaseStore releases;private final OperationRegistry registry;
    private final JdbcAccountSelfServiceFence accountSource;
    private final JdbcAccountBaselineStore baselines;
    private final Consumer<List<PbacExecutionService.AuditRecord>> decisionAudit;
    NativeAvatarAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<List<PbacExecutionService.AuditRecord>> decisionAudit,OperationVerification.Gate verification){
        accountSource=new JdbcAccountSelfServiceFence(source,clock,zone);
        baselines=new JdbcAccountBaselineStore(source,registry);
        riskFacts=new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(freshness,new JdbcOriginalCredentialTransactionFence(source,clock,zone),clock).withOperationVerification(verification);
        jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);jdbc.setQueryTimeout(5);this.zone=Objects.requireNonNull(zone);this.clock=Objects.requireNonNull(clock);this.recentAge=Objects.requireNonNull(recentAge);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.decisionAudit=Objects.requireNonNull(decisionAudit);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Finite MFA freshness required");
        proofReader=new JdbcAuthorizationSourceProofReader(source,zone);tenantSources=new JdbcTenantRoleGrantFence(source,zone,clock);platformSources=new JdbcPlatformRoleGrantFence(source,zone,clock);
        tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(10);
    }
    <T> T execute(Set<String> actions,Function<Context,T> command){
        return execute(actions,false,command);
    }
    <T> T execute(Set<String> actions,boolean ownService,Function<Context,T> command){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Avatar command must own its transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(authentication);
        String type=TenantContext.getActiveScopeType();Long tenant=TenantContext.getActiveTenantId(),scopeId=TenantContext.getActiveScopeId();
        var admitted=VerifiedCredentialContext.current();
        if(authentication==null||!authentication.isAuthenticated()||authentication instanceof AnonymousAuthenticationToken||actor==null||actor<=0
                ||admitted==null||admitted.kind()!=VerifiedCredentialContext.Kind.REQUEST||admitted.subjectId()!=actor
                ||!("PLATFORM".equals(type)?tenant==null&&scopeId==null:"TENANT".equals(type)&&tenant!=null&&tenant>0&&tenant.equals(scopeId))
                ||!type.equals(admitted.scopeType())||!Objects.equals(tenant,admitted.tenantId())||!Objects.equals(scopeId,admitted.scopeId()))throw denied();
        var scope=new PolicyModel.Scope("PLATFORM".equals(type)?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,tenant==null?"platform":tenant.toString());
        try{return tx.execute(status->{
            if(ownService){
                var published=releases.readActiveForExecution();
                var baseline=baselines.read("SELF_SERVICE",scope.kind());
                if(actions.isEmpty()||!baseline.select(type,actions).equals(actions))throw denied();
                if(tenant!=null&&actions.stream().anyMatch(a->a.equals(((registry).requireExecutionPoints(Set.of("avatar.write")).action()))||a.equals(((registry).requireExecutionPoints(Set.of("avatar.delete")).action())))&&jdbc.queryForList("SELECT id FROM tenant WHERE id=? FOR UPDATE",Long.class,tenant).size()!=1)throw denied();
                Instant until=accountSource.lock(actor,type,tenant);
                var release=baseline.effectiveRelease(published,scope,actions);
                var grants=baseline.grants(actor,scope,actions,clock.instant(),until);
                var context=new Context(actor,tenant,type,scope,release,release.compile(registry,Set.of()),grants,until);
                context.accountSelfService=true;
                return executeHeld(context,command);
            }
            if(tenant!=null&&actions.stream().anyMatch(a->a.equals(((registry).requireExecutionPoints(Set.of("avatar.write")).action()))||a.equals(((registry).requireExecutionPoints(Set.of("avatar.delete")).action())))&&jdbc.queryForList("SELECT id FROM tenant WHERE id=? FOR UPDATE",Long.class,tenant).size()!=1)throw denied();
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            if("PLATFORM".equals(type))return platformSources.executeActions(actor,actions,sources->{
                var grants=sources.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":permission:"+g.permissionId(),"assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("scoped-user-avatar"),GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                return executeHeld(new Context(actor,tenant,type,scope,release,bundle,grants,sources.validUntil()),command);
            });
            return tenantSources.executeActions(actor,tenant,actions,sources->{
                var grants=sources.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":permission:"+g.permissionId(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("scoped-user-avatar"),GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                return executeHeld(new Context(actor,tenant,type,scope,release,bundle,grants,sources.validUntil()),command);
            });
        });}catch(JdbcTenantRoleGrantFence.SourceRejected|JdbcPlatformRoleGrantFence.SourceRejected missing){throw new AccessDeniedException("Explicit native scoped avatar capability source required",missing);}
    }
    private <T> T executeHeld(Context context,Function<Context,T> command){try(var risk=TrustedRiskFactsPip.bind(riskFacts)){T value=command.apply(context);decisionAudit.accept(List.copyOf(context.decisions));return value;}}
    final class Context {
        boolean accountSelfService;
        final long actor;final Long tenant;final String scopeType;final PolicyModel.Scope scope;final PolicyRelease release;final PolicyBundle bundle;
        final List<PolicyModel.Grant> grants;final Instant deadline;final List<PbacExecutionService.AuditRecord> decisions=new ArrayList<>();
        Context(long actor,Long tenant,String scopeType,PolicyModel.Scope scope,PolicyRelease release,PolicyBundle bundle,List<PolicyModel.Grant> grants,Instant sourceDeadline){
            this.actor=actor;this.tenant=tenant;this.scopeType=scopeType;this.scope=scope;this.release=release;this.bundle=bundle;this.grants=List.copyOf(grants);
            var request=VerifiedCredentialContext.current();deadline=sourceDeadline.isBefore(request.authorityUntil())?sourceDeadline:request.authorityUntil();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(deadline))throw denied();}});
        }
        List<com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Proof> sourceProofs(String action){return proofReader.read(actor,scopeType,tenant,action,clock.instant());}
        String selfAction(String tenantAction,String platformAction){return "PLATFORM".equals(scopeType)?platformAction:tenantAction;}
        void requireTenant(){if(!"TENANT".equals(scopeType))throw denied();}
        void requirePlatform(){if(!"PLATFORM".equals(scopeType))throw denied();}
        RecentAuthenticationFacts.Evidence recent(){return RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,clock.instant(),recentAge);}
        void decide(String action,String target,Map<PolicyModel.Attribute,PolicyModel.Value> rowFacts){
            var facts=new HashMap<>(rowFacts);facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),new PolicyModel.Text(scopeType));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text(tenant==null?"PLATFORM":tenant.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(recent().state().name()));
            var operation=registry.requireAction(action);
            var now=clock.instant();var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,("scoped-user-avatar"),true,facts,now);
            var snapshot=new PbacExecutionService.Snapshot(target,request,grants,bundle,release.epoch(),now,deadline);
            new PbacExecutionService(registry,ignored->snapshot,clock,record->{if(decisions.size()>=16)throw denied();decisions.add(record);},Map.of()).execute(new PbacExecutionService.Invocation(operation.executionPoints().iterator().next(),target),()->true);
        }
    }
    static AccessDeniedException denied(){return new AccessDeniedException("Current native avatar authority required");}
    OperationRegistry operationRegistry(){return registry;}
}
