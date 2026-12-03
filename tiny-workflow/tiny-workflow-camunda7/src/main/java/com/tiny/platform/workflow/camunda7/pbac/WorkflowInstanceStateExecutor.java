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
import org.camunda.bpm.engine.RuntimeService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Final tenant instance state PEP. Policy, source and root locks span engine command and commit. */
public final class WorkflowInstanceStateExecutor {
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final WorkflowScopeAuthority sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private final RuntimeService runtime;
    private final WorkflowApprovalRejection rejection;
    private final WorkflowCancellationExecutor cancellation;

    public WorkflowInstanceStateExecutor(DataSource dataSource,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            JdbcTenantRoleGrantFence sources,com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence platform,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs,OperationRegistry registry,
            Clock clock,Consumer<PbacExecutionService.AuditRecord> audit,RuntimeService runtime,java.time.ZoneId businessZone,
            com.tiny.platform.workflow.api.WorkflowCancellationAudit mutations,
            com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance credentials) {
        jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource)); jdbc.setQueryTimeout(5);
        this.releases = Objects.requireNonNull(releases); this.sources = new WorkflowScopeAuthority(Objects.requireNonNull(sources),platform,proofs,clock,registry);
        this.registry = Objects.requireNonNull(registry); this.clock = Objects.requireNonNull(clock);
        this.audit = Objects.requireNonNull(audit); this.runtime = Objects.requireNonNull(runtime);
        rejection=new WorkflowApprovalRejection(dataSource,Objects.requireNonNull(businessZone),clock,runtime,Objects.requireNonNull(mutations),registry);
        cancellation=new WorkflowCancellationExecutor(dataSource,manager,releases,sources,platform,proofs,Objects.requireNonNull(credentials),registry,clock,businessZone,runtime,mutations,audit);
        transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
    }

    private enum Transition { SUSPEND, ACTIVATE }
    public void suspend(String instanceId) { change(instanceId, Transition.SUSPEND, false, null, null); }
    public void activate(String instanceId) { change(instanceId, Transition.ACTIVATE, false, null, null); }
    public com.tiny.platform.workflow.api.WorkflowCancellationPreview cancellationPreview(String instanceId){return cancellation.preview(instanceId);}
    public com.tiny.platform.workflow.api.WorkflowCancellationReceipt cancel(String instanceId,com.tiny.platform.workflow.api.WorkflowCancellationCommand command){return cancellation.cancel(instanceId,command);}

    /** Only the live task completion callback owns rejection termination, under its original APPROVE fences. */
    void rejectFromTask(String taskId,String definition,String instanceId,WorkflowScopeAuthority.Subject subject,String stamp,Runnable requireCallback){
        rejection.terminate(subject,taskId,definition,instanceId,stamp,requireCallback);
    }
    private void change(String instanceId, Transition transition, boolean nested, Long boundActor, Long boundTenant) {
        if (instanceId == null || instanceId.isBlank() || !instanceId.equals(instanceId.strip()) || instanceId.length() > 64) {
            throw new IllegalArgumentException("Canonical engine instance id required");
        }
        if (TransactionSynchronizationManager.isActualTransactionActive() != nested) {
            throw new IllegalStateException("Invalid instance execution transaction boundary");
        }
        var subject=WorkflowScopeAuthority.current();Long actor=subject.actor(),tenant=subject.tenant();
        if(nested && (!actor.equals(boundActor) || !Objects.equals(tenant,boundTenant)))throw new AccessDeniedException("Task-bound instance identity changed");
        String action = switch (transition) {
            case SUSPEND -> ((registry).requireExecutionPoints(Set.of("workflow-instance.suspend")).action());
            case ACTIVATE -> ((registry).requireExecutionPoints(Set.of("workflow-instance.activate")).action());
        };
        String point = switch (transition) {
            case SUSPEND -> ("workflow-instance.suspend");
            case ACTIVATE -> ("workflow-instance.activate");
        };
        var invocation = new PbacExecutionService.Invocation(point, instanceId);
        try {
            transaction.executeWithoutResult(status -> {
                var release = releases.readActiveForExecution();
                sources.execute(subject,action,("workflow-instance"),current -> {
                    // Only the root execution is an instance. Current locking read serializes state transitions.
                    var rows = jdbc.query("SELECT TENANT_ID_,SUSPENSION_STATE_,PROC_DEF_ID_ FROM ACT_RU_EXECUTION WHERE ID_=? AND ID_=PROC_INST_ID_ AND PARENT_ID_ IS NULL FOR UPDATE",
                        (rs, row) -> new Facts(rs.getString(1), rs.getInt(2), rs.getString(3)), instanceId);
                    if (rows.size() != 1 || !Objects.equals(subject.engineTenant(),rows.getFirst().tenant())) {
                        throw new AccessDeniedException("Instance absent or outside active tenant");
                    }
                    var instance = rows.getFirst();
                    if ((instance.state() != 1 && instance.state() != 2) || instance.definition() == null
                            || (transition == Transition.SUSPEND && instance.state() != 1)
                            || (transition == Transition.ACTIVATE && instance.state() != 2)) {
                        throw new AccessDeniedException("Instance is not in the required source state");
                    }
                    var scope = subject.scope();
                    var facts = Map.<PolicyModel.Attribute, PolicyModel.Value>of(
                        (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(actor.toString()),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), new PolicyModel.Flag(instance.state() == 2),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")), new PolicyModel.Text(instance.definition()));
                    var now = clock.instant();
                    var grants = current.grants();
                    var request = new PolicyModel.Request(actor.toString(), scope, scope, action,
                        ("workflow-instance"), true, facts, now);
                    var snapshot = new PbacExecutionService.Snapshot(instanceId, request, grants,
                        release.compile(registry, Set.of()), release.epoch(), now, current.validUntil());
                    var pep = new PbacExecutionService(registry, ignored -> snapshot, clock, audit, Map.of());
                    pep.execute(invocation, () -> sources.business(subject,instance.definition(),instanceId,
                        com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase.MANAGE,jdbc,registry,release.compile(registry,Set.of()),release.epoch(),audit,()->{
                        switch (transition) {
                            case SUSPEND -> runtime.suspendProcessInstanceById(instanceId);
                            case ACTIVATE -> runtime.activateProcessInstanceById(instanceId);
                        }
                        return null;
                    }));
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) {
                            if (clock.instant().isBefore(now)) throw new IllegalStateException("Authorization clock regressed");
                        }
                    });
                    return null;
                });
            });
        } catch (JdbcTenantRoleGrantFence.SourceRejected | com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Instance state change requires a current authority source", denied);
        }
    }
    private record Facts(String tenant, int state, String definition) {}
}
