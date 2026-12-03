package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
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

/** Final constraint mutation policy; writes and mutation evidence share the owned transaction. */
public final class RoleConstraintMutationPolicy {
    public record Command(Long tenantId,RoleConstraintKind kind,Long roleId,Long relatedRoleId,String scopeType,Integer maxAssignments,boolean remove) {
        public Command {
            if(kind==null||roleId==null||roleId<=0||tenantId!=null&&tenantId<=0)invalid("Exact constraint owner and positive role required");
            if(kind==RoleConstraintKind.CARDINALITY) {
                if(relatedRoleId!=null||remove&&maxAssignments!=null)invalid("Unexpected cardinality fields");
                if(!(tenantId==null?"PLATFORM":"TENANT").equals(scopeType)||!remove&&(maxAssignments==null||maxAssignments<=0))invalid("Exact cardinality scope and positive limit required");
            } else {
                if(relatedRoleId==null||relatedRoleId<=0||roleId.equals(relatedRoleId))invalid("Distinct positive related role required");
                if(scopeType!=null||maxAssignments!=null)invalid("Unexpected constraint fields");
                if(kind==RoleConstraintKind.MUTEX&&roleId>relatedRoleId){long first=relatedRoleId;relatedRoleId=roleId;roleId=first;}
            }
        }
        String executionPoint() {
            String scope = tenantId == null ? "platform" : "tenant";
            return scope + "-role-constraint." + kind.key() + "." + (remove ? "delete" : "upsert");
        }
        public String key(){return kind.key()+":"+roleId+":"+(kind==RoleConstraintKind.CARDINALITY?scopeType:relatedRoleId);}
    }
    public record Mutation(Command command,boolean existed,Integer previousMax,long epoch) {}
    private record Authority(List<PolicyModel.Grant> grants, Instant until) {}
    private final JdbcTemplate jdbc;
    private final JdbcRoleConstraintSnapshotReader constraints;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platform;
    private final JdbcTenantRoleGrantFence tenant;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ZoneId zone;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    public RoleConstraintMutationPolicy(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        constraints=new JdbcRoleConstraintSnapshotReader(source);this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.recentAge=Objects.requireNonNull(recentAge);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication freshness required");
        this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public void execute(Command command,Runnable write) {
        Objects.requireNonNull(command);Objects.requireNonNull(write);
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Constraint mutation must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenantId=TenantContext.getActiveTenantId();boolean isPlatform="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(isPlatform?tenantId!=null||TenantContext.getActiveScopeId()!=null||ActiveTenantResponseSupport.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType())||tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveScopeId())||!tenantId.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Exact constraint management scope required");
        if(!Objects.equals(tenantId,command.tenantId()))throw new AccessDeniedException("Constraint owner differs from current scope");
        var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":tenantId.toString());
        try {transaction.executeWithoutResult(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            String point = command.executionPoint();
            String action = registry.requireExecutionPoint(point).action();
            withAuthority(actor,tenantId,scope,action,("role-constraint"),authority->{
                var managedIds=new java.util.TreeSet<Long>();managedIds.add(command.roleId());
                if(command.relatedRoleId()!=null)managedIds.add(command.relatedRoleId());
                var snapshot=constraints.readForMutation(tenantId,managedIds);
                for(Long id:managedIds) {
                    jdbc.queryForList("SELECT id FROM role WHERE id=? FOR UPDATE",Long.class,id);
                    if(!jdbc.queryForList("SELECT command_id FROM pbac_human_policy_governance_receipt WHERE JSON_CONTAINS(JSON_EXTRACT(result_document,'$.entries[*].roleId'), CAST(? AS JSON)) LIMIT 1 FOR SHARE",String.class,id.toString()).isEmpty())
                        throw new AccessDeniedException("Governance source requires its dedicated finite lifecycle command");
                }
                var target=role(command.roleId(),tenantId,isPlatform);
                var related=command.kind()==RoleConstraintKind.CARDINALITY?null:role(command.relatedRoleId(),tenantId,isPlatform);
                List<?> matched=switch(command.kind()) {
                    case HIERARCHY -> snapshot.hierarchy().stream().filter(r->Objects.equals(r.getChildRoleId(),command.roleId())&&Objects.equals(r.getParentRoleId(),command.relatedRoleId())).toList();
                    case MUTEX -> snapshot.mutex().stream().filter(r->Objects.equals(r.getLeftRoleId(),command.roleId())&&Objects.equals(r.getRightRoleId(),command.relatedRoleId())).toList();
                    case PREREQUISITE -> snapshot.prerequisites().stream().filter(r->Objects.equals(r.getRoleId(),command.roleId())&&Objects.equals(r.getRequiredRoleId(),command.relatedRoleId())).toList();
                    case CARDINALITY -> snapshot.cardinality().stream().filter(r->Objects.equals(r.getRoleId(),command.roleId())&&Objects.equals(r.getScopeType(),command.scopeType())).toList();
                };
                if(matched.size()>1)throw new AccessDeniedException("Ambiguous constraint state");
                boolean existed=!matched.isEmpty();Integer previousMax=existed&&command.kind()==RoleConstraintKind.CARDINALITY?((com.tiny.platform.infrastructure.auth.role.domain.RoleCardinality)matched.getFirst()).getMaxAssignments():null;
                var now=clock.instant();var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,now,recentAge);
                Instant deadline=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(new PolicyModel.Request(actor.toString(),scope,scope,action,("role-constraint"),true,Map.of(),now),authority.grants(),bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),authority.until());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(deadline);}});
                var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(command.roleId().toString()));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"kind")),new PolicyModel.Text(command.kind().key()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"exists")),new PolicyModel.Flag(existed));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedExists")),new PolicyModel.Flag(!command.remove()));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleBuiltin")),new PolicyModel.Flag(flag(target.get("builtin"))));
                if(target.get("risk_level")!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleRisk")),new PolicyModel.Text((String)target.get("risk_level")));
                if(related!=null){facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"relatedRoleId")),new PolicyModel.Text(command.relatedRoleId().toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"relatedRoleBuiltin")),new PolicyModel.Flag(flag(related.get("builtin"))));
                    if(related.get("risk_level")!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"relatedRoleRisk")),new PolicyModel.Text((String)related.get("risk_level")));}
                if(command.scopeType()!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),new PolicyModel.Text(command.scopeType()));
                if(previousMax!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"maxAssignments")),new PolicyModel.IntegerValue(previousMax.longValue()));
                if(!command.remove()&&command.maxAssignments()!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedMaxAssignments")),new PolicyModel.IntegerValue(command.maxAssignments().longValue()));
                decide(actor,scope,action,("role-constraint"),point,command.key(),facts,authority,release,bundle,deadline);
                if(command.kind()==RoleConstraintKind.HIERARCHY&&!command.remove())assertAcyclic(snapshot,command);
                write.run();mutations.accept(new Mutation(command,existed,previousMax,release.epoch()));fresh(deadline);return null;
            });
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current constraint mutation authority required",rejected);}
    }
    private Map<String,Object> role(long id,Long owner,boolean platformScope) {
        var rows=jdbc.queryForList("SELECT role_level,CAST(builtin AS SIGNED) builtin,risk_level FROM role WHERE id=? AND tenant_id <=> ? FOR SHARE",id,owner);
        if(rows.size()!=1||!(platformScope?"PLATFORM":"TENANT").equals(rows.getFirst().get("role_level")))throw new AccessDeniedException("Constraint role outside current owner");
        return rows.getFirst();
    }
    private void assertAcyclic(JdbcRoleConstraintSnapshotReader.Snapshot snapshot,Command command) {
        var graph=new HashMap<Long,List<Long>>();
        for(var edge:snapshot.hierarchy())graph.computeIfAbsent(edge.getChildRoleId(),ignored->new ArrayList<>()).add(edge.getParentRoleId());
        record Visit(long node,boolean exit) {}
        var visited=new HashSet<Long>();var active=new HashSet<Long>();
        var stack=new ArrayDeque<Visit>();stack.push(new Visit(command.relatedRoleId(),false));
        while(!stack.isEmpty()) {
            var visit=stack.pop();long node=visit.node();
            if(visit.exit()){active.remove(node);continue;}
            if(node==command.roleId()||active.contains(node))invalid("Role hierarchy cycle");
            if(!visited.add(node))continue;
            if(visited.size()>200)invalid("Role hierarchy exceeds validation budget");
            active.add(node);stack.push(new Visit(node,true));
            for(long parent:graph.getOrDefault(node,List.of()))stack.push(new Visit(parent,false));
        }
    }
    private static void invalid(String message){throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError(message);}
    private void fresh(Instant until){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Constraint authorization expired before commit");}
    private <T>T withAuthority(long actor,Long tenantId,PolicyModel.Scope scope,String action,String resource,Function<Authority,T> operation) {
        if(tenantId==null)return platform.execute(actor,action,s->operation.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
        return tenant.execute(actor,tenantId,action,s->operation.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
    }
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,String resource,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void decide(long actor,PolicyModel.Scope scope,String action,String resource,String point,String target,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Authority authority,PolicyRelease release,PolicyBundle bundle,Instant deadline) {
        var now=clock.instant();var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,resource,true,facts,now);
        var snapshot=new PbacExecutionService.Snapshot(target,request,authority.grants(),bundle,release.epoch(),now,deadline.isBefore(authority.until())?deadline:authority.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,target),()->null);
    }
    private static boolean flag(Object value){if(value instanceof Number n && (n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Invalid boolean fact");}

    public com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry operationRegistry(){return registry;}
}
