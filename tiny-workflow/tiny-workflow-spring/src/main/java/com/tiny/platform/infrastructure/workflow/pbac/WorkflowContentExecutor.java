package com.tiny.platform.infrastructure.workflow.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Bounds pure XML work and rechecks current policy/source through the transaction. */
public final class WorkflowContentExecutor implements com.tiny.platform.workflow.api.WorkflowContentOperations {
    public record SourceRejection(long actor, PolicyModel.Scope scope, String action, long policyEpoch,
                                  Instant occurredAt, String sourceReason, boolean objectDecisionStarted) {}
    private final JdbcPolicyReleaseStore releases;
    private final JdbcTenantRoleGrantFence tenants;
    private final JdbcPlatformRoleGrantFence platform;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<SourceRejection> sourceAudit;
    private final TransactionTemplate transaction;
    private final com.tiny.platform.workflow.core.BpmnValidationHelper bpmn;

    public WorkflowContentExecutor(PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            JdbcTenantRoleGrantFence tenants, JdbcPlatformRoleGrantFence platform, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, Consumer<SourceRejection> sourceAudit,
            com.tiny.platform.workflow.core.BpmnValidationHelper bpmn) {
        this.releases=Objects.requireNonNull(releases); this.tenants=Objects.requireNonNull(tenants);
        this.platform=Objects.requireNonNull(platform); this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock); this.audit=Objects.requireNonNull(audit);
        this.sourceAudit=Objects.requireNonNull(sourceAudit);
        this.bpmn=Objects.requireNonNull(bpmn);
        transaction=new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
    }

    public Result validate(String xml) { return run(("workflow-content.validate"),new com.tiny.platform.workflow.api.WorkflowXmlContent(xml)); }
    public Result normalize(String xml) { return run(("workflow-content.normalize"),new com.tiny.platform.workflow.api.WorkflowXmlContent(xml)); }

    private Result run(String executionPoint,com.tiny.platform.workflow.api.WorkflowXmlContent content) {
        String action=registry.requireExecutionPoint(executionPoint).action();
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Content operation must own its transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        Long actor=CurrentActorResolver.resolveUserId(authentication);
        Long tenant=CurrentActorResolver.resolveActiveTenantId(authentication);
        boolean platformScope="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(authentication==null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken
                || actor==null || actor<=0 || (platformScope
                    ? tenant!=null || TenantContext.getActiveTenantId()!=null || TenantContext.getActiveScopeId()!=null
                    : !"TENANT".equals(TenantContext.getActiveScopeType()) || tenant==null || tenant<=0
                        || !tenant.equals(TenantContext.getActiveTenantId()) || !tenant.equals(TenantContext.getActiveScopeId()))) {
            throw new AccessDeniedException("Authenticated content scope required");
        }
        var scope=new PolicyModel.Scope(platformScope?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,
            platformScope?"platform":tenant.toString());
        long[] observedEpoch={0};
        boolean[] objectDecisionStarted={false};
        try {
            return transaction.execute(status->{
                var release=releases.readActiveForExecution();
                observedEpoch[0]=release.epoch();
                var bundle=release.compile(registry,Set.of());
                if(platformScope) return platform.execute(actor,action,current->{
                    var grants=current.grants().stream().map(g->new PolicyModel.Grant(
                        "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                        "platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("workflow-content"),
                        com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                    objectDecisionStarted[0]=true;
                    return decide(executionPoint,content,actor,scope,grants,bundle,release.epoch(),current.validUntil());
                });
                return tenants.execute(actor,tenant,action,current->{
                    var grants=current.grants().stream().map(g->new PolicyModel.Grant(
                        "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                        "tenant-membership:"+g.membershipId()+":assignment:"+g.assignmentId(),actor.toString(),scope,
                        g.action(),("workflow-content"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                    objectDecisionStarted[0]=true;
                    return decide(executionPoint,content,actor,scope,grants,bundle,release.epoch(),current.validUntil());
                });
            });
        } catch(JdbcTenantRoleGrantFence.SourceRejected | JdbcPlatformRoleGrantFence.SourceRejected denied) {
            // Source freshness can also fail after the object decision or at commit. Preserve that
            // stage after rollback without replacing any real PDP evidence with an invented DENY.
            sourceAudit.accept(new SourceRejection(actor,scope,action,observedEpoch[0],clock.instant(),denied.getMessage(),objectDecisionStarted[0]));
            throw new AccessDeniedException("Content operation requires a current authority source",denied);
        }
    }

    private Result decide(String point,com.tiny.platform.workflow.api.WorkflowXmlContent content,Long actor,PolicyModel.Scope scope,
            List<PolicyModel.Grant> grants,com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle bundle,long epoch,Instant deadline) {
        var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"contentSha256")),new PolicyModel.Text(content.digest()));
        var now=clock.instant();
        var request=new PolicyModel.Request(actor.toString(),scope,scope,registry.requireExecutionPoint(point).action(),
            ("workflow-content"),true,facts,now);
        var snapshot=new PbacExecutionService.Snapshot(content.digest(),request,grants,bundle,epoch,now,deadline);
        return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(
            new PbacExecutionService.Invocation(point,content.digest()),()->{
                String normalized=("workflow-content.normalize").equals(point)?bpmn.fixBpmnValidationErrors(content.xml()):null;
                if(normalized!=null) new com.tiny.platform.workflow.api.WorkflowXmlContent(normalized);
                var validation=bpmn.validateBpmnXml(normalized==null?content.xml():normalized);
                return new Result(true,validation.isValid(),bounded(validation.getMessage()),
                    validation.getWarnings().stream().limit(100).map(WorkflowContentExecutor::bounded).toList(),normalized);
            });
    }
    private static String bounded(String value) { return value==null?"":value.substring(0,Math.min(value.length(),512)); }
}
