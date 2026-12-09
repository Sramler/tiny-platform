package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.workflow.api.WorkflowDeploymentCommand;
import com.tiny.platform.workflow.api.WorkflowDeploymentReceipt;
import com.tiny.platform.workflow.core.BpmnValidationHelper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import org.camunda.bpm.engine.RepositoryService;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Authorizes the exact normalized content inside the engine/model transaction. */
public final class WorkflowDeploymentCreationExecutor {
    private final JdbcPolicyReleaseStore releases;
    private final JdbcTenantRoleGrantFence tenants;
    private final JdbcPlatformRoleGrantFence platform;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private final RepositoryService repository;
    private final BpmnValidationHelper bpmn;

    public WorkflowDeploymentCreationExecutor(PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            JdbcTenantRoleGrantFence tenants, JdbcPlatformRoleGrantFence platform, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, RepositoryService repository,
            BpmnValidationHelper bpmn) {
        this.releases=Objects.requireNonNull(releases); this.tenants=Objects.requireNonNull(tenants);
        this.platform=Objects.requireNonNull(platform); this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock); this.audit=Objects.requireNonNull(audit);
        this.repository=Objects.requireNonNull(repository); this.bpmn=Objects.requireNonNull(bpmn);
        transaction=new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
    }

    public WorkflowDeploymentReceipt create(WorkflowDeploymentCommand command) {
        Objects.requireNonNull(command);
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        Long actor=CurrentActorResolver.resolveUserId(authentication);
        Long tenant=CurrentActorResolver.resolveActiveTenantId(authentication);
        boolean platformScope="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(authentication==null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken
                || actor==null || actor<=0 || (platformScope
                    ? tenant!=null || TenantContext.getActiveTenantId()!=null || TenantContext.getActiveScopeId()!=null
                    : !"TENANT".equals(TenantContext.getActiveScopeType()) || tenant==null || tenant<=0
                        || !tenant.equals(TenantContext.getActiveTenantId()) || !tenant.equals(TenantContext.getActiveScopeId()))) {
            throw new AccessDeniedException("Authenticated deployment scope required");
        }
        if(TransactionSynchronizationManager.isActualTransactionActive()
                && (TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(
                        TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()))) {
            throw new IllegalStateException("Deployment and model require writable repeatable-read transaction");
        }
        String normalized=bpmn.fixBpmnValidationErrors(command.bpmnXml());
        byte[] bytes=normalized.getBytes(StandardCharsets.UTF_8);
        if(bytes.length>4*1024*1024) throw new IllegalArgumentException("Normalized BPMN exceeds 4 MiB");
        String digest;
        try { digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        var scope=new PolicyModel.Scope(platformScope?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,
            platformScope?"platform":tenant.toString());
        var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of(
            (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),new PolicyModel.Text(command.name()),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"source")),new PolicyModel.Text(command.source().name()),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"contentSha256")),new PolicyModel.Text(digest));
        try {
            return transaction.execute(status->{
                var release=releases.readActiveForExecution();
                var bundle=release.compile(registry,Set.of());
                if(platformScope) return platform.execute(actor,((registry).requireExecutionPoints(Set.of("workflow-deployment.create")).action()),current->{
                    var grants=current.grants().stream().map(g->new PolicyModel.Grant(
                        "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                        "platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("workflow-deployment"),
                        com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                    return execute(command,bytes,digest,actor,scope,facts,grants,bundle,release.epoch(),current.validUntil());
                });
                return tenants.execute(actor,tenant,((registry).requireExecutionPoints(Set.of("workflow-deployment.create")).action()),current->{
                    var grants=current.grants().stream().map(g->new PolicyModel.Grant(
                        "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                        "tenant-membership:"+g.membershipId()+":assignment:"+g.assignmentId(),actor.toString(),scope,
                        g.action(),("workflow-deployment"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                    return execute(command,bytes,digest,actor,scope,facts,grants,bundle,release.epoch(),current.validUntil());
                });
            });
        } catch(JdbcTenantRoleGrantFence.SourceRejected | JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Deployment creation requires a current authority source",denied);
        }
    }

    private WorkflowDeploymentReceipt execute(WorkflowDeploymentCommand command,byte[] bytes,String digest,Long actor,PolicyModel.Scope scope,
            Map<PolicyModel.Attribute,PolicyModel.Value> facts,List<PolicyModel.Grant> grants,
            com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle bundle,long epoch,Instant deadline) {
        var now=clock.instant();
        var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("workflow-deployment.create")).action()),
            ("workflow-deployment"),true,facts,now);
        var snapshot=new PbacExecutionService.Snapshot(digest,request,grants,bundle,epoch,now,deadline);
        var pep=new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of());
        return pep.execute(new PbacExecutionService.Invocation(("workflow-deployment.create"),digest),()->{
            var builder=repository.createDeployment().name(command.name()).source(command.source().name())
                .addInputStream("process.bpmn",new java.io.ByteArrayInputStream(bytes));
            if(scope.kind()==PolicyModel.ScopeKind.TENANT) builder.tenantId(scope.id());
            var deployment=builder.deploy();
            var definitions=repository.createProcessDefinitionQuery().deploymentId(deployment.getId()).list();
            var first=definitions.isEmpty()?null:definitions.get(0);
            return new WorkflowDeploymentReceipt(deployment.getId(),
                first==null?null:first.getId(),first==null?null:first.getVersion(),
                first==null?null:first.getKey());
        });
    }
}
