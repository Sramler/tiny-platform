package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Final application boundary. The barrier ledger and durable mutation evidence share this transaction. */
public final class JdbcChainRunControlOperations implements ChainRunControlOperations {
    public record Input(String commandId,String expectedVersion,String reason) {
        public Input {
            if(commandId==null||!UUID.fromString(commandId).toString().equals(commandId))throw new IllegalArgumentException("Canonical command ID required");
            if(expectedVersion==null||!expectedVersion.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical revision string required");
            Long.parseLong(expectedVersion);
            if(reason==null||reason.isBlank()||reason.length()>512)throw new IllegalArgumentException("Bounded reason required");
        }
    }
    public record View(String version,String phase,boolean inheritedPause,long activeExecutions,String runStatus) {}
    public record Mutation(long actorId,Long tenantId,long chainId,long runId,String action,View before,View after,boolean replay) {}
    private record Authority(List<PolicyModel.Grant> grants,Instant until) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;
    private final JdbcPlatformRoleGrantFence platform;
    private final JdbcTenantRoleGrantFence tenant;
    private final ChainRunControlService barrier;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    public JdbcChainRunControlOperations(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.freshness=Objects.requireNonNull(freshness);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);barrier=new ChainRunControlService(jdbc,manager);
    }
    public View read(long chain,long run){return execute(false,chain,run,"read",null);}
    public View command(long chain,long run,String verb,Input input){if(!Set.of("pause","resume").contains(verb)||input==null)throw new IllegalArgumentException("Explicit run control command required");return execute(false,chain,run,verb,input);}
    public View readPlatform(long chain,long run){return execute(true,chain,run,"read",null);}
    public View commandPlatform(long chain,long run,String verb,Input input){if(!Set.of("pause","resume").contains(verb)||input==null)throw new IllegalArgumentException("Explicit run control command required");return execute(true,chain,run,verb,input);}
    private View execute(boolean expectedPlatform,long chain,long run,String verb,Input input) {
        if(chain<=0||run<=0)throw new IllegalArgumentException("Positive chain and run IDs required");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Run control must own transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),owner=TenantContext.getActiveTenantId();
        boolean isPlatform="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(isPlatform!=expectedPlatform||auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0
            ||(isPlatform?(owner!=null||TenantContext.getActiveScopeId()!=null):(!"TENANT".equals(TenantContext.getActiveScopeType())||owner==null||owner<=0||!owner.equals(TenantContext.getActiveScopeId())))
            ||!Objects.equals(owner,com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport.resolveActiveTenantId(auth)))throw new AccessDeniedException("Exact current control scope required");
        String action=((registry).requireExecutionPoints(switch(String.valueOf((isPlatform)) + "|" + String.valueOf((verb))){case "false|resume" -> Set.of("scheduling.run-control.resume"); case "false|read" -> Set.of("scheduling.run-control.read"); case "false|pause" -> Set.of("scheduling.run-control.pause"); case "true|resume" -> Set.of("platform.scheduling.run-control.resume"); case "true|read" -> Set.of("platform.scheduling.run-control.read"); case "true|pause" -> Set.of("platform.scheduling.run-control.pause"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":owner.toString());
        try{return transaction.execute(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            barrier.lockForAuthorization(chain,run,owner);
            return withAuthority(actor,owner,scope,action,current->{
                var before=view(barrier.status(run,owner));var now=clock.instant();
                var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
                String proposed=verb.equals("read")?before.phase():verb.equals("resume")?"RESUMED":before.activeExecutions()==0?"PAUSED":"PAUSING";
                var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name()));
                Map.of("id",Long.toString(run),"chainId",Long.toString(chain),"ownerScope",scope.id(),"runStatus",before.runStatus(),"beforePhase",before.phase(),"afterPhase",proposed,"revision",before.version(),"reasonDigest",digest(input==null?"":input.reason())).forEach((k,v)->facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(k))),new PolicyModel.Text(v)));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("inheritedPause"))),new PolicyModel.Flag(before.inheritedPause()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("activeExecutions"))),new PolicyModel.IntegerValue(Long.toString(before.activeExecutions())));
                var request=new PolicyModel.Request(actor.toString(),scope,scope,action,("scheduling-run-control"),true,facts,now);
                final Instant expires=PolicyFactDependencies.constrainDeadline(request,current.grants(),bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),current.until());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(clock.instant().isBefore(now)||!clock.instant().isBefore(expires))throw new AccessDeniedException("Run control authority expired");}});
                var snapshot=new PbacExecutionService.Snapshot(Long.toString(run),request,current.grants(),bundle,release.epoch(),now,expires);
                return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation((((isPlatform)?"platform.":"")+("scheduling.run-control."+((verb)))),Long.toString(run)),()->{
                    if(input==null)return before;
                    String hash=digest(String.join("\n",actor.toString(),scope.kind().name(),scope.id(),Long.toString(chain),Long.toString(run),verb,input.commandId(),input.expectedVersion(),input.reason()));
                    var receipts=jdbc.queryForList("SELECT chain_run_id,actor_user_id,expected_version,request_sha256 FROM scheduling_run_control WHERE tenant_id <=> ? AND command_id=? FOR UPDATE",owner,input.commandId());
                    boolean replay=!receipts.isEmpty();
                    if(replay){var receipt=receipts.getFirst();if(receipts.size()!=1||receipt.get("actor_user_id")==null||((Number)receipt.get("actor_user_id")).longValue()!=actor||((Number)receipt.get("chain_run_id")).longValue()!=run||!hash.equals(receipt.get("request_sha256")))throw new AccessDeniedException("Historical or different control receipt cannot be claimed");}
                    var result=view(barrier.command(run,owner,new ChainRunControlService.Request(UUID.fromString(input.commandId()),ChainRunControlService.Action.valueOf(verb.toUpperCase(Locale.ROOT)),Long.parseLong(input.expectedVersion()),input.reason()),actor.toString()));
                    if(!replay){int changed=jdbc.update("UPDATE scheduling_run_control SET actor_user_id=?,expected_version=?,request_sha256=? WHERE tenant_id <=> ? AND command_id=? AND actor_user_id IS NULL",actor,Long.parseLong(input.expectedVersion()),hash,owner,input.commandId());if(changed!=1)throw new IllegalStateException("Control receipt identity not persisted");if(!result.phase().equals(proposed))throw new AccessDeniedException("Control outcome differs from authorized state");}
                    mutations.accept(new Mutation(actor,owner,chain,run,action,before,result,replay));return result;
                });
            });
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current run control authority required",denied);}
    }
    private <T>T withAuthority(long actor,Long owner,PolicyModel.Scope scope,String action,Function<Authority,T> operation){
        if(owner==null)return platform.execute(actor,action,s->operation.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
        return tenant.execute(actor,owner,action,s->operation.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
    }
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,"run-control-assignment:"+assignment,Long.toString(actor),scope,action,("scheduling-run-control"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private static View view(ChainRunControlService.Status status){return new View(Long.toString(status.version()),status.phase(),status.inheritedPause(),status.activeExecutions(),status.runStatus());}
    private static String digest(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
