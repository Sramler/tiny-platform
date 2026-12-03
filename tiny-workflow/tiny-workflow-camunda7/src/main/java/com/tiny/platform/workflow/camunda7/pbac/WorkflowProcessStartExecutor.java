package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.workflow.api.WorkflowProcessStart;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.sql.DataSource;
import org.camunda.bpm.engine.IdentityService;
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

/** Final creation PEP; process selection, business request and engine startup share commit. */
public final class WorkflowProcessStartExecutor {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcPolicyReleaseStore releases;
    private final WorkflowScopeAuthority sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final RuntimeService runtime;
    private final IdentityService identity;
    public WorkflowProcessStartExecutor(DataSource source, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, RuntimeService runtime, IdentityService identity) {
        this(source,manager,releases,sources,null,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,java.time.ZoneOffset.UTC),registry,clock,audit,runtime,identity);
    }
    public WorkflowProcessStartExecutor(DataSource source, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources,
            com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence platform,com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs,OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, RuntimeService runtime, IdentityService identity) {
        jdbc=new JdbcTemplate(Objects.requireNonNull(source)); jdbc.setQueryTimeout(5);
        transaction=new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); transaction.setTimeout(10);
        this.releases=Objects.requireNonNull(releases); this.sources=new WorkflowScopeAuthority(Objects.requireNonNull(sources),platform,proofs,clock,registry);
        this.registry=Objects.requireNonNull(registry); this.clock=Objects.requireNonNull(clock);
        this.audit=Objects.requireNonNull(audit); this.runtime=Objects.requireNonNull(runtime); this.identity=Objects.requireNonNull(identity);
    }
    public <T> T prepare(String processKey, Function<WorkflowProcessStart.Context,T> operation) {
        Objects.requireNonNull(operation);
        return execute(processKey,command->operation.apply(command.context()),false);
    }
    public <T> T execute(String processKey, Function<WorkflowProcessStart,T> operation) {
        return execute(processKey,operation,true);
    }
    private <T> T execute(String processKey, Function<WorkflowProcessStart,T> operation,boolean commit) {
        Objects.requireNonNull(operation);
        if (processKey==null || processKey.isBlank() || !processKey.equals(processKey.strip()) || processKey.length()>255) {
            throw new IllegalArgumentException("Canonical process key required");
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Process start must own transaction completion");
        var subject=WorkflowScopeAuthority.current();
        Long actor=subject.actor(),tenant=subject.tenant();
        try { return transaction.execute(status->{
            var release=releases.readActiveForExecution();
            return sources.execute(subject,((registry).requireExecutionPoints(Set.of("workflow-definition.start")).action()),("workflow-definition"),current->{
                // Range locking excludes a concurrent new version; engine starts this exact ID, never re-resolves the key.
                var definitions=jdbc.query("SELECT ID_,KEY_,TENANT_ID_,SUSPENSION_STATE_ FROM ACT_RE_PROCDEF WHERE TENANT_ID_ <=> ? AND BINARY KEY_=BINARY ? ORDER BY VERSION_ DESC,ID_ DESC FOR SHARE",
                    (rs,row)->new Definition(rs.getString(1),rs.getString(2),rs.getString(3),rs.getInt(4)),subject.engineTenant(),processKey);
                if (definitions.isEmpty() || definitions.getFirst().state()!=1) throw new AccessDeniedException("Active process definition required");
                var definition=definitions.getFirst();
                var scope=subject.scope();
                var now=clock.instant();
                var grants=current.grants();
                var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of(
                    (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),new PolicyModel.Text(definition.key()),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")),new PolicyModel.Text(definition.id()),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")),new PolicyModel.Flag(false));
                var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("workflow-definition.start")).action()),("workflow-definition"),true,facts,now);
                var invocation=new PbacExecutionService.Invocation(("workflow-definition.start"),definition.id());
                var snapshot=new PbacExecutionService.Snapshot(definition.id(),request,grants,release.compile(registry,Set.of()),release.epoch(),now,current.validUntil());
                var pep=new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of());
                Thread owner=Thread.currentThread();
                class Command implements WorkflowProcessStart {
                    boolean active=true, started, failed;
                    private void requireActive() {
                        if (!active || Thread.currentThread()!=owner || !TransactionSynchronizationManager.isActualTransactionActive()) {
                            throw new IllegalStateException("Start command outside authorized callback");
                        }
                    }
                    public Context context() { requireActive();return new Context(definition.key(),definition.id(),definition.tenant()); }
                    public String start(Map<String,Object> variables) {
                        requireActive();
                        if(!commit) { failed=true;status.setRollbackOnly();throw new IllegalStateException("Preparation cannot start an engine instance"); }
                        if (started) { failed=true;status.setRollbackOnly();throw new IllegalStateException("Start command already consumed"); }
                        started=true;
                        org.camunda.bpm.engine.impl.identity.Authentication previous;
                        try { previous=identity.getCurrentAuthentication(); }
                        catch (RuntimeException | Error failure) { failed=true;status.setRollbackOnly();throw failure; }
                        try {
                            identity.setAuthentication(actor.toString(),List.of(),tenant==null?List.of():List.of(tenant.toString()));
                            var start=runtime.createProcessInstanceById(definition.id());
                            if(com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,definition.key()).isPresent()) {
                                Object requestId=variables==null?null:variables.get("tpBusinessRequestId");
                                if(!(requestId instanceof Long id) || id<=0)throw new AccessDeniedException("Server-created business request required");
                                var rows=jdbc.queryForList("SELECT process_definition_id,submitted_subject_id,scope_type,tenant_id,submission_delegation_id,process_instance_id FROM workflow_business_request WHERE id=? FOR UPDATE",id);
                                if(rows.size()!=1 || !definition.id().equals(rows.getFirst().get("process_definition_id"))
                                    || !(rows.getFirst().get("submitted_subject_id") instanceof Number creator) || creator.longValue()!=actor
                                    || !subject.scope().kind().name().equals(rows.getFirst().get("scope_type"))
                                    || !Objects.equals(tenant,rows.getFirst().get("tenant_id") instanceof Number ownerId?ownerId.longValue():null)
                                    || rows.getFirst().get("submission_delegation_id")==null || rows.getFirst().get("process_instance_id")!=null)
                                    throw new AccessDeniedException("Exact authorized business request required");
                                start.businessKey("pbac-request:"+id);
                            }
                            return start.setVariables(variables==null?Map.of():new HashMap<>(variables)).execute().getId();
                        } catch (RuntimeException | Error failure) { failed=true;status.setRollbackOnly();throw failure; }
                        finally {
                            try { if (previous==null) identity.clearAuthentication(); else identity.setAuthentication(previous); }
                            catch (RuntimeException | Error failure) { failed=true;status.setRollbackOnly();throw failure; }
                        }
                    }
                }
                var command=new Command();
                T result;
                try { result=pep.execute(invocation,()->operation.apply(command)); }
                finally { command.active=false; }
                if (command.failed || commit && !command.started || !commit && command.started) throw new IllegalStateException("Process start command did not complete");
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) { if (clock.instant().isBefore(now)) throw new IllegalStateException("Authorization clock regressed"); }
                });
                return result;
            });
        }); } catch (JdbcTenantRoleGrantFence.SourceRejected | com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected denied) { throw new AccessDeniedException("Process start requires a current authority source",denied); }
    }
    private record Definition(String id,String key,String tenant,int state) {}
}
