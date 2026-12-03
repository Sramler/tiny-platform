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

/** Final definition PEP. Deletion affects one definition and never cascades to instances or sibling definitions. */
public final class WorkflowDefinitionExecutor {
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final WorkflowScopeAuthority sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private final RepositoryService repository;

    public WorkflowDefinitionExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, RepositoryService repository) {
        this(dataSource,manager,releases,sources,null,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,java.time.ZoneOffset.UTC),registry,clock,audit,repository);
    }
    public WorkflowDefinitionExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence tenantSources,
            com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence platformSources,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, RepositoryService repository) {
        jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource)); jdbc.setQueryTimeout(5);
        this.releases = Objects.requireNonNull(releases); this.sources = new WorkflowScopeAuthority(tenantSources,platformSources,proofs,clock,registry);
        this.registry = Objects.requireNonNull(registry); this.clock = Objects.requireNonNull(clock);
        this.audit = Objects.requireNonNull(audit); this.repository = Objects.requireNonNull(repository);
        transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
    }

    public String readXml(String definitionId) { return execute(definitionId, false); }
    public void delete(String definitionId) { execute(definitionId, true); }
    private String execute(String definitionId, boolean delete) {
        if (definitionId==null || definitionId.isBlank() || !definitionId.equals(definitionId.strip()) || definitionId.length()>64) {
            throw new IllegalArgumentException("Canonical definition id required");
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Definition execution must own transaction");
        var subject=WorkflowScopeAuthority.current();
        Long actor=subject.actor();
        String action=delete?((registry).requireExecutionPoints(Set.of("workflow-definition.delete")).action()):((registry).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action());
        String point=delete?("workflow-definition.delete"):("workflow-definition.read-xml");
        String resourceType=delete?("workflow-definition"):("workflow-definition-artifact");
        try {
            return transaction.execute(status -> {
                var release = releases.readActiveForExecution();
                return sources.execute(subject, action, resourceType, current -> {
                    var rows=jdbc.query("SELECT TENANT_ID_,SUSPENSION_STATE_,KEY_,DEPLOYMENT_ID_,RESOURCE_NAME_ FROM ACT_RE_PROCDEF WHERE BINARY ID_=BINARY ? FOR UPDATE",
                        (rs,row)->new Facts(rs.getString(1),rs.getInt(2),rs.getString(3),rs.getString(4),rs.getString(5)),definitionId);
                    if(rows.size()!=1 || !Objects.equals(subject.engineTenant(),rows.getFirst().tenant())) throw new AccessDeniedException("Definition absent or outside active tenant");
                    var definition=rows.getFirst();
                    if(delete && subject.tenant()==null && com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,definition.key()).isPresent())
                        throw new AccessDeniedException("Business-family definition deletion requires its own governance command");
                    if((definition.state()!=1 && definition.state()!=2) || definition.key()==null || definition.deployment()==null || definition.resource()==null) {
                        throw new AccessDeniedException("Definition facts incomplete");
                    }
                    var scope = subject.scope();
                    String resourceId=delete?definitionId:definition.deployment().length()+":"+definition.deployment()+definition.resource();
                    var invocation=new PbacExecutionService.Invocation(point,resourceId);
                    var facts = delete ? Map.<PolicyModel.Attribute, PolicyModel.Value>of(
                        (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(actor.toString()),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), new PolicyModel.Flag(definition.state() == 2),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")), new PolicyModel.Text(definitionId),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")), new PolicyModel.Text(definition.key())) : Map.<PolicyModel.Attribute,PolicyModel.Value>of(
                        (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId")),new PolicyModel.Text(definition.deployment()),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"resourceName")),new PolicyModel.Text(definition.resource()));
                    var now = clock.instant();
                    var grants=current.grants();
                    var request = new PolicyModel.Request(actor.toString(), scope, scope, action,
                        resourceType, true, facts, now);
                    var snapshot = new PbacExecutionService.Snapshot(resourceId, request, grants,
                        release.compile(registry, Set.of()), release.epoch(), now, current.validUntil());
                    var pep = new PbacExecutionService(registry, ignored -> snapshot, clock, audit, Map.of());
                    String result=pep.execute(invocation, () -> {
                        if(delete) {
                            var instances=jdbc.query("SELECT ID_ FROM ACT_RU_EXECUTION WHERE BINARY PROC_DEF_ID_=BINARY ? AND BINARY TENANT_ID_ <=> BINARY ? LIMIT 1 FOR SHARE",
                                (rs,row)->rs.getString(1),definitionId,subject.engineTenant());
                            if(!instances.isEmpty()) throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.conflict("流程定义存在运行实例，不能删除");
                            repository.deleteProcessDefinitions().byIds(definitionId).delete();
                            return "";
                        }
                        try(var input=repository.getResourceAsStream(definition.deployment(),definition.resource())) {
                            if(input==null) throw new IllegalStateException("Definition resource missing");
                            byte[] bytes=input.readNBytes(4*1024*1024+1);
                            if(bytes.length>4*1024*1024) throw new IllegalStateException("Definition resource exceeds response budget");
                            return new String(bytes,java.nio.charset.StandardCharsets.UTF_8);
                        } catch(java.io.IOException failure) { throw new IllegalStateException("Definition resource read failed",failure); }
                    });
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) {
                            if (clock.instant().isBefore(now)) throw new IllegalStateException("Authorization clock regressed");
                        }
                    });
                    return result;
                });
            });
        } catch (JdbcTenantRoleGrantFence.SourceRejected | com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Definition operation requires a current authority source", denied);
        }
    }
    private record Facts(String tenant, int state, String key, String deployment, String resource) {}
}
