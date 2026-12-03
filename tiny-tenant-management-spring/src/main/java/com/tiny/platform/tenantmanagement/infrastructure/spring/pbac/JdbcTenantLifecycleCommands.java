package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.tenantmanagement.application.TenantLifecycleCommands;

import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Aggregate authorization and current scoped facts share a bounded owning transaction. */
public final class JdbcTenantLifecycleCommands implements TenantLifecycleCommands {
    private final JdbcTemplate jdbc;
    private final JdbcPlatformRoleGrantFence sources;
    private final JdbcPolicyReleaseStore policies;
    private final OperationRegistry registry;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    private final Duration recentAge;
    private final ZoneId zone;
    public JdbcTenantLifecycleCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,OperationRegistry registry,Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations){
        this.zone=zone;this.recentAge=Objects.requireNonNull(recentAge);if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication age required");this.mutations=Objects.requireNonNull(mutations);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);sources=new JdbcPlatformRoleGrantFence(source,zone,clock);this.policies=policies;this.registry=registry;this.clock=clock;this.audit=audit;
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public record Mutation(long targetTenantId,String action,long epoch,String before,String after,boolean deleted) {}
    @Override public void execute(Long tenant,String command){if(tenant==null)throw new IllegalArgumentException("Target required");executeTargets(List.of(tenant),command);}
    @Override public void deleteBatch(List<Long> targets){executeTargets(targets,"delete");}
    private void executeTargets(List<Long> targets,String command){
        if(targets==null||targets.isEmpty()||targets.size()>100||targets.stream().anyMatch(id->id==null||id<=0)||new HashSet<>(targets).size()!=targets.size())throw new IllegalArgumentException("One to 100 distinct positive targets required");
        var ordered=targets.stream().sorted().toList();
        String action=((registry).requireExecutionPoints(switch(String.valueOf((command))){case "decommission" -> Set.of("platform-tenant.lifecycle.decommission"); case "delete" -> Set.of("platform-tenant.lifecycle.delete"); case "freeze" -> Set.of("platform-tenant.lifecycle.freeze"); case "unfreeze" -> Set.of("platform-tenant.lifecycle.unfreeze"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());String proposed=switch(command){case "freeze"->"FROZEN";case "unfreeze"->"ACTIVE";default->"DECOMMISSIONED";};
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Tenant lifecycle must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||CurrentActorResolver.resolveActiveTenantId(auth)!=null||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null)throw new AccessDeniedException("Exact platform lifecycle scope required");
        try{transaction.execute(tx->{var release=policies.readActiveForExecution();var compiled=release.compile(registry,Set.of());return sources.execute(actor,action,authority->{
            Instant now=clock.instant();var recency=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,recentAge);var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
            var writes=new ArrayList<Runnable>();
            for(Long tenant:ordered){
            var target=jdbc.queryForList("SELECT lifecycle_status,deleted_at,enabled FROM tenant WHERE id=? FOR UPDATE",tenant);
            if(target.size()!=1||target.getFirst().get("deleted_at")!=null)throw new AccessDeniedException("Current target tenant required");
            String previous=String.valueOf(target.getFirst().get("lifecycle_status"));
            if(!Set.of("ACTIVE","FROZEN","DECOMMISSIONED").contains(previous))throw new AccessDeniedException("Unknown lifecycle fact");
            boolean enabled=flag(target.getFirst().get("enabled"));boolean deleted=command.equals("delete");
            var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text(tenant.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"beforeStatus")),new PolicyModel.Text(previous),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"afterStatus")),new PolicyModel.Text(proposed),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"beforeEnabled")),new PolicyModel.Flag(enabled),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"afterDeleted")),new PolicyModel.Flag(deleted),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(recency.state().name()));
            var request=new PolicyModel.Request(actor.toString(),scope,scope,action,("tenant-lifecycle"),true,facts,now);
            var grants=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("tenant-lifecycle"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            Instant until=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,compiled,recency.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),recency.validUntil()):Map.of(),authority.validUntil());
            Runnable fresh=()->{if(clock.instant().isBefore(now)||!clock.instant().isBefore(until))throw new AccessDeniedException("Tenant lifecycle proof expired");};TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
            var snapshot=new PbacExecutionService.Snapshot(tenant.toString(),request,grants,compiled,release.epoch(),now,until);
            new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("platform-tenant.lifecycle."+(command)),tenant.toString()),()->{
                boolean valid=deleted||previous.equals(proposed)||previous.equals("ACTIVE")&&Set.of("FROZEN","DECOMMISSIONED").contains(proposed)||previous.equals("FROZEN")&&Set.of("ACTIVE","DECOMMISSIONED").contains(proposed);
                if(!valid)throw new AccessDeniedException("Terminal tenant state cannot be restored");
                writes.add(()->{
                var changedAt=LocalDateTime.ofInstant(now,zone);
                if(jdbc.update("UPDATE tenant SET profile_revision=profile_revision+1,lifecycle_status=?,enabled=?,deleted_at=?,updated_at=? WHERE id=? AND deleted_at IS NULL",proposed,proposed.equals("DECOMMISSIONED")?false:enabled,deleted?changedAt:null,changedAt,tenant)!=1)throw new AccessDeniedException("Tenant changed concurrently");
                mutations.accept(new Mutation(tenant,action,release.epoch(),previous,proposed,deleted));
                });
                return null;
            });fresh.run();
            }
            writes.forEach(Runnable::run);return null;
        });});}catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current lifecycle source required",denied);}
    }
    private static boolean flag(Object value){if(value instanceof Boolean flag)return flag;if(value instanceof Number number&&(number.longValue()==0||number.longValue()==1))return number.longValue()==1;throw new AccessDeniedException("Invalid tenant enabled fact");}
}
