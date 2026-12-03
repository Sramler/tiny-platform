package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.camunda.bpm.engine.RepositoryService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Final deployment deletion PEP; no caller-controlled cascade and no deletion of business history. */
public final class WorkflowDeploymentDeletionExecutor {
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final JdbcTenantRoleGrantFence sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private final RepositoryService repository;

    public WorkflowDeploymentDeletionExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, RepositoryService repository) {
        jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource)); jdbc.setQueryTimeout(5);
        this.releases = Objects.requireNonNull(releases); this.sources = Objects.requireNonNull(sources);
        this.registry = Objects.requireNonNull(registry); this.clock = Objects.requireNonNull(clock);
        this.audit = Objects.requireNonNull(audit); this.repository = Objects.requireNonNull(repository);
        transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
    }

    public void delete(String deploymentId) {
        if (deploymentId==null || deploymentId.isBlank() || !deploymentId.equals(deploymentId.strip()) || deploymentId.length()>64) {
            throw new IllegalArgumentException("Canonical deployment id required");
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Deployment deletion must own its transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        Long actor=CurrentActorResolver.resolveUserId(authentication);
        Long tenant=CurrentActorResolver.resolveActiveTenantId(authentication);
        if(authentication==null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken
                || !"TENANT".equals(TenantContext.getActiveScopeType()) || actor==null || actor<=0 || tenant==null || tenant<=0
                || !tenant.equals(TenantContext.getActiveTenantId()) || !tenant.equals(TenantContext.getActiveScopeId())) {
            throw new AccessDeniedException("Authenticated tenant subject required");
        }
        try {
            transaction.executeWithoutResult(status->{
                var release=releases.readActiveForExecution();
                sources.execute(actor,tenant,((registry).requireExecutionPoints(Set.of("workflow-deployment.delete")).action()),current->{
                    var rows=jdbc.query("SELECT TENANT_ID_,NAME_,SOURCE_ FROM ACT_RE_DEPLOYMENT WHERE BINARY ID_=BINARY ? FOR UPDATE",
                        (rs,row)->new Facts(rs.getString(1),rs.getString(2),rs.getString(3)),deploymentId);
                    if(rows.size()!=1 || !tenant.toString().equals(rows.getFirst().tenant())) {
                        throw new AccessDeniedException("Deployment absent or outside active tenant");
                    }
                    var deployment=rows.getFirst();
                    var facts=new java.util.HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                    facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));
                    facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId")),new PolicyModel.Text(deploymentId));
                    if(deployment.name()!=null) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),new PolicyModel.Text(deployment.name()));
                    if(deployment.source()!=null) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"source")),new PolicyModel.Text(deployment.source()));
                    var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());
                    var now=clock.instant();
                    var grants=current.grants().stream().map(g->new PolicyModel.Grant(
                        "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                        "tenant-membership:"+g.membershipId()+":assignment:"+g.assignmentId(),actor.toString(),scope,
                        g.action(),("workflow-deployment"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                    var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("workflow-deployment.delete")).action()),
                        ("workflow-deployment"),true,facts,now);
                    var snapshot=new PbacExecutionService.Snapshot(deploymentId,request,grants,release.compile(registry,Set.of()),
                        release.epoch(),now,current.validUntil());
                    var pep=new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of());
                    pep.execute(new PbacExecutionService.Invocation(("workflow-deployment.delete"),deploymentId),()->{
                        // A deployment can contain multiple definitions. Any inconsistent ownership blocks the whole mutation.
                        var tenants=jdbc.query("SELECT TENANT_ID_ FROM ACT_RE_PROCDEF WHERE BINARY DEPLOYMENT_ID_=BINARY ? FOR UPDATE",
                            (rs,row)->rs.getString(1),deploymentId);
                        if(tenants.stream().anyMatch(value->!tenant.toString().equals(value))) {
                            throw new AccessDeniedException("Deployment definition ownership is inconsistent");
                        }
                        var instances=jdbc.query("SELECT e.ID_ FROM ACT_RU_EXECUTION e JOIN ACT_RE_PROCDEF d ON d.ID_=e.PROC_DEF_ID_ WHERE BINARY d.DEPLOYMENT_ID_=BINARY ? LIMIT 1 FOR SHARE",
                            (rs,row)->rs.getString(1),deploymentId);
                        var history=jdbc.query("SELECT h.ID_ FROM ACT_HI_PROCINST h JOIN ACT_RE_PROCDEF d ON d.ID_=h.PROC_DEF_ID_ WHERE BINARY d.DEPLOYMENT_ID_=BINARY ? LIMIT 1 FOR SHARE",
                            (rs,row)->rs.getString(1),deploymentId);
                        if(!instances.isEmpty() || !history.isEmpty()) {
                            throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.conflict("部署存在流程实例或业务历史，不能删除");
                        }
                        repository.deleteDeployment(deploymentId,false);
                        return Boolean.TRUE;
                    });
                    return Boolean.TRUE;
                });
            });
        } catch(JdbcTenantRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Deployment deletion requires a current authority source",denied);
        }
    }
    private record Facts(String tenant,String name,String source) {}
}
