package com.tiny.platform.workforce.application.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Direct tenant authority, SQL filtering and visible-node-only hierarchy projection. */
public final class JdbcOrganizationQueries implements OrganizationQueries {

    private final JdbcTemplate jdbc;private final NamedParameterJdbcTemplate named;private final TransactionTemplate tx;
    private final JdbcTenantRoleGrantFence sources;private final JdbcPolicyReleaseStore releases;private final OperationRegistry registry;private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;
    private final Consumer<List<PbacExecutionService.AuditRecord>> audit;
    public JdbcOrganizationQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,Consumer<List<PbacExecutionService.AuditRecord>> audit){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(10);sources=new JdbcTenantRoleGrantFence(source,zone,clock);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.freshness=Objects.requireNonNull(freshness);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
    }
    public List<View> list(){return query(null,false);}
    public List<View> tree(){return query(null,true);}
    public View read(long id){if(id<=0)throw new IllegalArgumentException("Positive organization ID required");var rows=query(id,false);if(rows.size()!=1)throw new AccessDeniedException("Organization unavailable in current scope");return rows.getFirst();}
    private List<View> query(Long id,boolean tree){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Organization query must own transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveScopeId())||!tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth)))throw new AccessDeniedException("Exact tenant query identity required");
        String verb=id==null?"list":"read",action=((registry).requireExecutionPoints(switch(String.valueOf((verb))){case "list" -> Set.of("workforce.organization.list"); case "read" -> Set.of("workforce.organization.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());
        try{return tx.execute(status->{var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());return sources.execute(actor,tenant,action,current->{
            var now=clock.instant();var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
            var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name()));
            var grants=current.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"tenant-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("organization-unit"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            var request=new PolicyModel.Request(actor.toString(),scope,scope,action,("organization-unit"),true,facts,now);
            final Instant deadline=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),current.validUntil());
            Runnable fresh=()->{if(clock.instant().isBefore(now)||!clock.instant().isBefore(deadline))throw new AccessDeniedException("Organization authority expired");};TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
            if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,action,grants,release.policies()))throw new AccessDeniedException("Organization query policy required");
            var columns=new HashMap<PolicyModel.Attribute,String>();Map.of("id","u.id","tenantId","u.tenant_id","parentId","u.parent_id","unitType","u.unit_type","code","u.code","name","u.name","status","u.status","sortOrder","u.sort_order","creatorId","u.creator_id").forEach((k,v)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(k))),v));
            var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),new SqlPolicyQueryCompiler.Bindings("u.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("workforce.organization.list").attributeSchema()),deadline);
            var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("tenant",tenant);if(id!=null)parameters.put("id",id);
            String from=" FROM (SELECT organization_row.*,CAST(organization_row.created_by AS CHAR) AS creator_id FROM organization_unit organization_row WHERE organization_row.tenant_id=:tenant) u WHERE u.tenant_id=:tenant"+(id==null?"":" AND u.id=:id")+" AND ("+plan.predicate()+")";
            var rows=named.queryForList("SELECT u.id,u.tenant_id,u.parent_id,u.unit_type,u.code,u.name,u.sort_order,u.status,u.created_at,u.created_by,u.updated_at"+from+" ORDER BY u.sort_order,u.id LIMIT 5001",parameters);
            if(rows.size()>5000)throw new AccessDeniedException("Organization result budget exceeded");
            // The response belongs to one authorized RR snapshot. Lock only its
            // selected objects and reject changed facts before any object escapes.
            // A newly inserted matching object is observed by the next request.
            for(var selected:rows.stream().sorted(Comparator.comparingLong(row->((Number)row.get("id")).longValue())).toList()){
                var held=jdbc.queryForList("SELECT id,tenant_id,parent_id,unit_type,code,name,sort_order,status,created_at,created_by,updated_at FROM organization_unit WHERE tenant_id=? AND id=? FOR SHARE",tenant,selected.get("id"));
                if(held.size()!=1||!view(selected).equals(view(held.getFirst())))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Organization changed during query; retry complete request");
            }
            var evidence=new ArrayList<PbacExecutionService.AuditRecord>();long[] auditBudget={0};Consumer<PbacExecutionService.AuditRecord> collect=record->{long chars=record.invocation().resourceId().length()+record.subjectId().length()+record.decision().reason().length();for(String value:record.decision().grantIds())chars+=value.length();for(String value:record.decision().policyIds())chars+=value.length();auditBudget[0]+=2048+chars*6;if(auditBudget[0]>4*1024*1024)throw new AccessDeniedException("Organization audit budget exceeded");evidence.add(record);};
            try{var result=new ArrayList<View>();for(var row:rows){var value=view(row);var objectFacts=new HashMap<>(facts);Map.of("id",value.id(),"tenantId",value.tenantId(),"unitType",value.unitType(),"code",value.code(),"name",value.name(),"status",value.status()).forEach((k,v)->objectFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(k))),new PolicyModel.Text(v)));if(value.createdBy()!=null)objectFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("creatorId"))),new PolicyModel.Text(value.createdBy()));if(value.parentId()!=null)objectFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("parentId"))),new PolicyModel.Text(value.parentId()));objectFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("sortOrder"))),new PolicyModel.IntegerValue(value.sortOrder().toString()));
                var snapshot=new PbacExecutionService.Snapshot(value.id(),new PolicyModel.Request(actor.toString(),scope,scope,action,("organization-unit"),true,objectFacts,now),grants,bundle,release.epoch(),now,deadline);result.add(new PbacExecutionService(registry,ignored->snapshot,clock,collect,Map.of()).execute(new PbacExecutionService.Invocation(("workforce.organization."+(verb)),value.id()),()->value));}
                collect.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(("workforce.organization."+(verb)),id==null?"query":id.toString()),actor.toString(),scope,new PolicyModel.Decision(id!=null&&result.isEmpty()?PolicyModel.Outcome.DENY:PolicyModel.Outcome.ALLOW,id!=null&&result.isEmpty()?"OBJECT_NOT_VISIBLE":"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));fresh.run();return tree?tree(result):List.copyOf(result);
            }finally{if(!evidence.isEmpty())audit.accept(List.copyOf(evidence));}
        });});}catch(JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current organization query source required",denied);}
    }
    private static View view(Map<String,Object> row){return new View(text(row.get("id")),text(row.get("tenant_id")),text(row.get("parent_id")),text(row.get("unit_type")),text(row.get("code")),text(row.get("name")),((Number)row.get("sort_order")).intValue(),text(row.get("status")),local(row.get("created_at")),text(row.get("created_by")),local(row.get("updated_at")),List.of());}
    private static String text(Object value){return value==null?null:value.toString();}
    private static LocalDateTime local(Object value){return value==null?null:value instanceof LocalDateTime date?date:((java.sql.Timestamp)value).toLocalDateTime();}
    private static List<View> tree(List<View> rows){var index=new LinkedHashMap<String,View>();rows.forEach(row->index.put(row.id(),row));var children=new HashMap<String,List<View>>();var roots=new ArrayList<View>();for(var row:rows){var seen=new HashSet<String>();var cursor=row;while(cursor!=null){if(!seen.add(cursor.id())||seen.size()>50)throw new AccessDeniedException("Invalid or excessive organization hierarchy");cursor=index.get(cursor.parentId());}if(row.parentId()==null||!index.containsKey(row.parentId()))roots.add(row);else children.computeIfAbsent(row.parentId(),ignored->new ArrayList<>()).add(row);}return roots.stream().map(row->branch(row,children)).toList();}
    private static View branch(View row,Map<String,List<View>> children){return new View(row.id(),row.tenantId(),row.parentId(),row.unitType(),row.code(),row.name(),row.sortOrder(),row.status(),row.createdAt(),row.createdBy(),row.updatedAt(),children.getOrDefault(row.id(),List.of()).stream().map(child->branch(child,children)).toList());}
}
