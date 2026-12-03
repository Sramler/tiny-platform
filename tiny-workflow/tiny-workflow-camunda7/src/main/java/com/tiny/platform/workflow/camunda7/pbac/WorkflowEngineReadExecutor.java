package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.workflow.api.WorkflowEngineInfo;
import java.time.Clock;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Platform-only runtime information, with current authority and a fixed safe projection. */
public final class WorkflowEngineReadExecutor {
    private final JdbcPolicyReleaseStore releases;
    private final JdbcPlatformRoleGrantFence sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    public WorkflowEngineReadExecutor(PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,JdbcPlatformRoleGrantFence sources,
            OperationRegistry registry,Clock clock,Consumer<PbacExecutionService.AuditRecord> audit) {
        this.releases=Objects.requireNonNull(releases);this.sources=Objects.requireNonNull(sources);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
        transaction=new TransactionTemplate(Objects.requireNonNull(manager));transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public WorkflowEngineInfo read() {
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Engine read must own its transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        Long actor=CurrentActorResolver.resolveUserId(authentication);
        if(authentication==null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken || actor==null || actor<=0
                || !"PLATFORM".equals(TenantContext.getActiveScopeType()) || TenantContext.getActiveScopeId()!=null
                || TenantContext.getActiveTenantId()!=null || CurrentActorResolver.resolveActiveTenantId(authentication)!=null)
            throw new AccessDeniedException("Authenticated platform scope required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        try { return transaction.execute(status->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            return sources.execute(actor,((registry).requireExecutionPoints(Set.of("workflow-engine.read")).action()),current->{
                var grants=current.grants().stream().map(g->new PolicyModel.Grant(
                    "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                    "platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("workflow-engine"),
                    com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                var now=clock.instant();
                var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("workflow-engine.read")).action()),("workflow-engine"),true,
                    Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"engine")),new PolicyModel.Text("camunda")),now);
                var snapshot=new PbacExecutionService.Snapshot("camunda",request,grants,bundle,release.epoch(),now,current.validUntil());
                return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(
                    new PbacExecutionService.Invocation(("workflow-engine.read"),"camunda"),()->new WorkflowEngineInfo("camunda",org.camunda.bpm.engine.ProcessEngine.VERSION));
            });
        }); } catch(JdbcPlatformRoleGrantFence.SourceRejected denied) { throw new AccessDeniedException("Current engine read authority required",denied); }
    }
}
