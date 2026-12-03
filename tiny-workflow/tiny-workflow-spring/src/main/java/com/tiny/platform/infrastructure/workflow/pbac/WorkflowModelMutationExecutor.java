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

/** Locks the current model and authority through a mutation transaction. */
public final class WorkflowModelMutationExecutor implements com.tiny.platform.workflow.api.WorkflowModelMutations {
    private final JdbcPolicyReleaseStore releases;
    private final JdbcTenantRoleGrantFence tenants;
    private final JdbcPlatformRoleGrantFence platform;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public WorkflowModelMutationExecutor(javax.sql.DataSource dataSource, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            JdbcTenantRoleGrantFence tenants, JdbcPlatformRoleGrantFence platform, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit) {
        this.releases=Objects.requireNonNull(releases); this.tenants=Objects.requireNonNull(tenants);
        this.platform=Objects.requireNonNull(platform); this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock); this.audit=Objects.requireNonNull(audit);
        jdbc=new org.springframework.jdbc.core.JdbcTemplate(Objects.requireNonNull(dataSource));jdbc.setQueryTimeout(5);
        transaction=new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
    }

    public <T> T execute(String executionPoint,Long modelId,java.util.function.Supplier<T> operation) {
        if(!Set.of(("workflow-model.delete"),("workflow-model.validate"),("workflow-model.deploy")).contains(executionPoint)) throw new IllegalArgumentException("Draft writes require typed intent");
        return run(executionPoint,modelId,null,operation);
    }

    public <T> T save(Long modelId,com.tiny.platform.workflow.api.WorkflowModelDraft draft,java.util.function.Supplier<T> operation) {
        Objects.requireNonNull(draft);
        if(modelId!=null && draft.lockVersion()==null) throw new IllegalArgumentException("Expected lockVersion required");
        return run(modelId==null?("workflow-model.create"):("workflow-model.update"),modelId,draft,operation);
    }

    private <T> T run(String executionPoint,Long modelId,com.tiny.platform.workflow.api.WorkflowModelDraft draft,java.util.function.Supplier<T> operation) {
        Objects.requireNonNull(operation);
        if(!("workflow-model.create").equals(executionPoint) && (modelId==null || modelId<=0)) throw new IllegalArgumentException("Positive model id required");
        if(!Set.of(("workflow-model.delete"),("workflow-model.validate"),("workflow-model.deploy"),("workflow-model.create"),("workflow-model.update")).contains(executionPoint)) {
            throw new IllegalArgumentException("Unsupported model mutation");
        }
        String action=registry.requireExecutionPoint(executionPoint).action();
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Model mutation must own its transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        Long actor=CurrentActorResolver.resolveUserId(authentication);
        Long tenant=CurrentActorResolver.resolveActiveTenantId(authentication);
        boolean platformScope="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(authentication==null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken
                || actor==null || actor<=0 || (platformScope
                    ? tenant!=null || TenantContext.getActiveTenantId()!=null || TenantContext.getActiveScopeId()!=null
                    : !"TENANT".equals(TenantContext.getActiveScopeType()) || tenant==null || tenant<=0
                        || !tenant.equals(TenantContext.getActiveTenantId()) || !tenant.equals(TenantContext.getActiveScopeId()))) {
            throw new AccessDeniedException("Authenticated model scope required");
        }
        var scope=new PolicyModel.Scope(platformScope?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,
            platformScope?"platform":tenant.toString());
        try {
            return transaction.execute(status->{
                var release=releases.readActiveForExecution();
                var bundle=release.compile(registry,Set.of());
                if(platformScope) return platform.execute(actor,action,current->{
                    var grants=current.grants().stream().map(g->new PolicyModel.Grant(
                        "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                        "platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("workflow-model"),
                        com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                    return decide(executionPoint,modelId,actor,scope,grants,bundle,release.epoch(),current.validUntil(),draft,operation);
                });
                return tenants.execute(actor,tenant,action,current->{
                    var grants=current.grants().stream().map(g->new PolicyModel.Grant(
                        "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                        "tenant-membership:"+g.membershipId()+":assignment:"+g.assignmentId(),actor.toString(),scope,
                        g.action(),("workflow-model"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                    return decide(executionPoint,modelId,actor,scope,grants,bundle,release.epoch(),current.validUntil(),draft,operation);
                });
            });
        } catch(JdbcTenantRoleGrantFence.SourceRejected | JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Model mutation requires a current authority source",denied);
        }
    }

    private <T> T decide(String point,Long modelId,Long actor,PolicyModel.Scope scope,List<PolicyModel.Grant> grants,
            com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle bundle,long epoch,Instant deadline,com.tiny.platform.workflow.api.WorkflowModelDraft draft,java.util.function.Supplier<T> operation) {
        ModelFacts model;
        if(modelId==null) {
            model=new ModelFacts(scope.kind().name(),scope.kind()==PolicyModel.ScopeKind.TENANT?Long.valueOf(scope.id()):null,
                draft.modelKey(),"DRAFT",null,null,draft.name());
        } else {
        var rows=jdbc.query("SELECT scope_type,tenant_id,model_key,status,deployment_id,process_definition_id,name FROM process_model WHERE id=? FOR UPDATE",
            (rs,row)->new ModelFacts(rs.getString(1),rs.getObject(2,Long.class),rs.getString(3),rs.getString(4),
                rs.getString(5),rs.getString(6),rs.getString(7)),modelId);
        if(rows.size()!=1) throw new AccessDeniedException("Model is absent or outside active scope");
        model=rows.getFirst();
        if(!scope.kind().name().equals(model.scope()) || (scope.kind()==PolicyModel.ScopeKind.PLATFORM
                ? model.tenant()!=null : !Long.valueOf(scope.id()).equals(model.tenant()))) {
            throw new AccessDeniedException("Model is absent or outside active scope");
        }
        if(("workflow-model.deploy").equals(point) && (!Set.of("DRAFT","VALIDATED").contains(model.status())
                || model.deployment()!=null && !model.deployment().isBlank() || model.definition()!=null && !model.definition().isBlank()))
            throw new AccessDeniedException("Only undeployed drafts may be deployed");
        if(draft!=null) {
            if(!draft.modelKey().equals(model.key()) || !Set.of("DRAFT","VALIDATED").contains(model.status())
                    || model.deployment()!=null && !model.deployment().isBlank() || model.definition()!=null && !model.definition().isBlank())
                throw new AccessDeniedException("Only an undeployed draft with the same model key may be edited");
            Long lock=jdbc.queryForObject("SELECT lock_version FROM process_model WHERE id=?",Long.class,modelId);
            if(!draft.lockVersion().equals(lock)) throw new org.springframework.dao.OptimisticLockingFailureException("Model version changed");
        }
        }
        var facts=new java.util.HashMap<PolicyModel.Attribute,PolicyModel.Value>();
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));
        if(modelId!=null) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelId")),new PolicyModel.Text(modelId.toString()));
        if(model.key()!=null && !model.key().isBlank()) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelKey")),new PolicyModel.Text(model.key()));
        if(model.status()!=null && !model.status().isBlank()) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")),new PolicyModel.Text(model.status()));
        if(model.name()!=null && !model.name().isBlank()) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),new PolicyModel.Text(model.name()));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deployed")),new PolicyModel.Flag(
            model.deployment()!=null && !model.deployment().isBlank() || model.definition()!=null && !model.definition().isBlank()));
        if(draft!=null) {
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedName")),new PolicyModel.Text(draft.name()));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedContentSha256")),new PolicyModel.Text(draft.contentDigest()));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDescriptionSha256")),new PolicyModel.Text(draft.descriptionDigest()));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedSvgSha256")),new PolicyModel.Text(draft.svgDigest()));
        }
        String resourceId=modelId==null?"draft:"+draft.modelKey()+":"+draft.contentDigest():modelId.toString();
        var now=clock.instant();
        var request=new PolicyModel.Request(actor.toString(),scope,scope,registry.requireExecutionPoint(point).action(),
            ("workflow-model"),true,facts,now);
        var snapshot=new PbacExecutionService.Snapshot(resourceId,request,grants,bundle,epoch,now,deadline);
        return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(
            new PbacExecutionService.Invocation(point,resourceId),operation);
    }
    private record ModelFacts(String scope,Long tenant,String key,String status,String deployment,String definition,String name) {}
}
