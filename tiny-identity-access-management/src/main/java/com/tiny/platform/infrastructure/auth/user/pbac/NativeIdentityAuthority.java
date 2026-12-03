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

/** One locked original source set across current/proposed/actual-after decisions and intentional self invalidation. */
final class NativeIdentityAuthority {
    private final JdbcCurrentPlatformRoleGrantReader presentationReader;
    final Clock clock;private final Duration recentAge;private final TransactionTemplate tx;
    private final JdbcTenantRoleGrantFence tenantSources;private final JdbcPlatformRoleGrantFence platformSources;
    private final JdbcAccountSelfServiceFence accountSources;
    private final JdbcAccountBaselineStore baselines;
    private final JdbcPolicyReleaseStore releases;private final OperationRegistry registry;
    private final Consumer<List<PbacExecutionService.AuditRecord>> decisionAudit;
    NativeIdentityAuthority(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<List<PbacExecutionService.AuditRecord>> decisionAudit){
        this.clock=Objects.requireNonNull(clock);this.recentAge=Objects.requireNonNull(recentAge);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.decisionAudit=Objects.requireNonNull(decisionAudit);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Finite MFA freshness required");
        presentationReader=new JdbcCurrentPlatformRoleGrantReader(source,zone);
        tenantSources=new JdbcTenantRoleGrantFence(source,zone,clock);platformSources=new JdbcPlatformRoleGrantFence(source,zone,clock);
        accountSources=new JdbcAccountSelfServiceFence(source,clock,zone);
        baselines=new JdbcAccountBaselineStore(source,registry);
        tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(10);
    }
    <T> T execute(Set<String> actions,Function<Context,T> command){
        TrustedRiskFactsPip.requireBound();
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Identity command must own its transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(authentication);
        String type=TenantContext.getActiveScopeType();Long tenant=TenantContext.getActiveTenantId(),scopeId=TenantContext.getActiveScopeId();
        var admitted=VerifiedCredentialContext.current();
        if(authentication==null||!authentication.isAuthenticated()||authentication instanceof AnonymousAuthenticationToken||actor==null||actor<=0
                ||admitted==null||admitted.kind()!=VerifiedCredentialContext.Kind.REQUEST||admitted.subjectId()!=actor
                ||!("PLATFORM".equals(type)?tenant==null&&scopeId==null:"TENANT".equals(type)&&tenant!=null&&tenant>0&&tenant.equals(scopeId))
                ||!type.equals(admitted.scopeType())||!Objects.equals(tenant,admitted.tenantId())||!Objects.equals(scopeId,admitted.scopeId()))throw denied();
        var scope=new PolicyModel.Scope("PLATFORM".equals(type)?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,tenant==null?"platform":tenant.toString());
        try{return tx.execute(status->{
            var published=releases.readActiveForExecution();
            var baseline=baselines.read("SELF_SERVICE",scope.kind());
            var baselineActions=baseline.select(type,actions);
            var roleActions=new HashSet<>(actions);roleActions.removeAll(baselineActions);
            var release=baseline.effectiveRelease(published,scope,baselineActions);
            var bundle=release.compile(registry,Set.of());
            if(actions.isEmpty())throw denied();
            if(roleActions.isEmpty()){
                var until=accountSources.lock(actor,type,tenant);
                var grants=baseline.grants(actor,scope,baselineActions,clock.instant(),until);
                return executeHeld(new Context(actor,tenant,type,scope,release,bundle,grants,until),command);
            }
            if("PLATFORM".equals(type))return platformSources.executeActions(actor,roleActions,sources->{
                var grants=sources.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":permission:"+g.permissionId(),"assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("native-identity"),GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                return executeHeld(withBaseline(actor,tenant,type,scope,release,bundle,grants,sources.validUntil(),baselineActions,baseline),command);
            });
            return tenantSources.executeActions(actor,tenant,roleActions,sources->{
                var grants=sources.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":permission:"+g.permissionId(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("native-identity"),GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                return executeHeld(withBaseline(actor,tenant,type,scope,release,bundle,grants,sources.validUntil(),baselineActions,baseline),command);
            });
        });}catch(JdbcTenantRoleGrantFence.SourceRejected|JdbcPlatformRoleGrantFence.SourceRejected missing){throw new AccessDeniedException("Explicit native identity capability source required",missing);}
    }
    private Context withBaseline(long actor,Long tenant,String type,PolicyModel.Scope scope,PolicyRelease release,PolicyBundle bundle,List<PolicyModel.Grant> roleGrants,Instant deadline,Set<String> actions,AccountBaselineSnapshot baseline){
        var grants=new ArrayList<>(roleGrants);
        if(!actions.isEmpty()){
            var until=accountSources.lock(actor,type,tenant);
            if(until.isBefore(deadline))deadline=until;
            grants.addAll(baseline.grants(actor,scope,actions,clock.instant(),deadline));
        }
        return new Context(actor,tenant,type,scope,release,bundle,grants,deadline);
    }
    private <T> T executeHeld(Context context,Function<Context,T> command){T value=command.apply(context);decisionAudit.accept(List.copyOf(context.decisions));return value;}
    final class Context {
        final long actor;final Long tenant;final String scopeType;final PolicyModel.Scope scope;final PolicyRelease release;final PolicyBundle bundle;
        final List<PolicyModel.Grant> grants;final Instant deadline;final List<PbacExecutionService.AuditRecord> decisions=new ArrayList<>();
        Context(long actor,Long tenant,String scopeType,PolicyModel.Scope scope,PolicyRelease release,PolicyBundle bundle,List<PolicyModel.Grant> grants,Instant sourceDeadline){
            this.actor=actor;this.tenant=tenant;this.scopeType=scopeType;this.scope=scope;this.release=release;this.bundle=bundle;this.grants=List.copyOf(grants);
            var request=VerifiedCredentialContext.current();deadline=sourceDeadline.isBefore(request.authorityUntil())?sourceDeadline:request.authorityUntil();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(deadline))throw denied();}});
        }
        String authorizationProof(){return JdbcNativeIdentityProfiles.authorizationProof(grants,release.epoch());}
        String selfAction(String tenantAction,String platformAction){return "PLATFORM".equals(scopeType)?platformAction:tenantAction;}
        void requireTenant(){if(!"TENANT".equals(scopeType))throw denied();}
        void requirePlatform(){if(!"PLATFORM".equals(scopeType))throw denied();}
        RecentAuthenticationFacts.Evidence recent(){return RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,clock.instant(),recentAge);}
        com.tiny.platform.identityaccess.application.port.NativeIdentityCommands.EditPresentation editPresentation(
                com.tiny.platform.identityaccess.application.port.NativeIdentityCommands.GlobalView target){
            requirePlatform();
            if(grants.stream().noneMatch(g->registry.requireExecutionPoints(Set.of("identity.global.read")).action().equals(g.action())
                    ||registry.requireExecutionPoints(Set.of("identity.global.update")).action().equals(g.action())))throw denied();
            if(target.deleted())return com.tiny.platform.identityaccess.application.port.NativeIdentityCommands.EditPresentation.unavailable();
            // The current read or edit source fence holds this actor's complete role/source closure.
            // Optional edit sources must not become prerequisites for reading the account.
            var now=clock.instant();var current=presentationReader.readActions(actor,Set.of(((registry).requireExecutionPoints(Set.of("identity.global.update")).action())),now);
            var sources=current.stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":permission:"+g.permissionId(),"assignment:"+g.assignmentId(),Long.toString(actor),scope,g.action(),("native-identity"),GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            Instant until=current.stream().map(g->g.endsAt()).min(Instant::compareTo).orElse(deadline);if(deadline.isBefore(until))until=deadline;
            Instant heldUntil=until;
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(heldUntil))throw denied();}});
            var facts=JdbcNativeGlobalIdentities.presentationFacts(target,actor);
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),new PolicyModel.Text(scopeType));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text("PLATFORM"));
            var request=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(Set.of("identity.global.update")).action()),("native-identity"),true,facts,now);
            var state=new NavigationDependencyProjection().assess(request,sources,release.policies(),release.platformConstraints());
            return JdbcNativeGlobalIdentities.editPresentation(target,state);
        }
        void decide(String action,String target,Map<PolicyModel.Attribute,PolicyModel.Value> rowFacts){decide(action,target,rowFacts,null);}
        void decide(String action,String target,Map<PolicyModel.Attribute,PolicyModel.Value> rowFacts,String executionPoint){
            var snapshot = snapshot(action, target, rowFacts);
            String point = executionPoint == null ? registry.requireAction(action).executionPoints().iterator().next() : executionPoint;
            pep(snapshot).execute(new PbacExecutionService.Invocation(point,target), () -> true);
        }
        boolean canInitiate(String point, String target, Map<PolicyModel.Attribute,PolicyModel.Value> rowFacts) {
            String action = registry.requireExecutionPoint(point).action();
            return pep(snapshot(action, target, rowFacts)).canInitiate(new PbacExecutionService.Invocation(point, target));
        }
        private PbacExecutionService pep(PbacExecutionService.Snapshot snapshot) {
            return new PbacExecutionService(registry, ignored -> snapshot, clock, record -> {
                if(decisions.size() >= 16) throw denied();
                decisions.add(record);
            }, Map.of());
        }
        private PbacExecutionService.Snapshot snapshot(String action, String target, Map<PolicyModel.Attribute,PolicyModel.Value> rowFacts) {
            var facts=new HashMap<>(rowFacts);facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),new PolicyModel.Text(scopeType));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text(tenant==null?"PLATFORM":tenant.toString()));var factor=recent();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(factor.state().name()));
            var now=clock.instant();var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,("native-identity"),true,facts,now);
            Instant until=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,bundle,factor.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),factor.validUntil()):Map.of(),deadline);
            if(!now.isBefore(until))throw denied();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){var current=clock.instant();if(current.isBefore(now)||!current.isBefore(until))throw denied();}});
            return new PbacExecutionService.Snapshot(target,request,grants,bundle,release.epoch(),now,until);
        }
    }
    static AccessDeniedException denied(){return new AccessDeniedException("Current native identity authority required");}

    public com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry operationRegistry(){return registry;}
}
