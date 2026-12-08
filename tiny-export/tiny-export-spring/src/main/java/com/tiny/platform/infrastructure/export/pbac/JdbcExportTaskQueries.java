package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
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

/** Current source fences and row policy filtering before any task state leaves the application. */
public final class JdbcExportTaskQueries implements ExportTaskQueries {
    private static final PolicyModel.Attribute OWNER_ID = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "ownerId");
    private static final String TASK_PROJECTION = """
        SELECT t.id,t.id AS task_id,t.scope_id AS tenant_id,t.subject_id AS owner_id,t.status AS policy_status,
               CASE WHEN t.delivery_state='DELIVERED' THEN 'DELIVERED' ELSE t.status END AS status,
               CASE WHEN t.delivery_state='DELIVERED' OR t.status='PUBLISHED' THEN 100
                    WHEN t.status='PENDING' THEN 0 END AS progress,
               CASE WHEN t.delivery_state='DELIVERED' OR t.status='PUBLISHED' THEN t.row_count END AS total_rows,
               t.row_count AS processed_rows,JSON_LENGTH(t.request_document,'$.sheets') AS sheet_count,
               t.expires_at AS expire_at,t.created_at,t.updated_at,
               t.dispatch_reason,t.dispatch_next_at,t.retention_reason,t.retention_next_at
        """;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TransactionTemplate transaction;
    private final JdbcPlatformRoleGrantFence platformSources;
    private final JdbcTenantRoleGrantFence tenantSources;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;
    private final Consumer<List<PbacExecutionService.AuditRecord>> audit;
    private record Context(long actor, Long tenant, boolean platform, PolicyModel.Scope scope, String verb,
                           PolicyRelease release, List<PolicyModel.Grant> grants, Instant observed, Instant expires,
                           Map<PolicyModel.Attribute,PolicyModel.Value> facts) {}
    private record Candidate(View view, String policyStatus, long ownerId) {}

    public JdbcExportTaskQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
                                 OperationRegistry registry, Clock clock, ZoneId zone,
                                 Consumer<List<PbacExecutionService.AuditRecord>> audit) {
        jdbc = new JdbcTemplate(source); jdbc.setQueryTimeout(5); named = new NamedParameterJdbcTemplate(jdbc);
        transaction = new TransactionTemplate(manager); transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); transaction.setTimeout(10);
        platformSources = new JdbcPlatformRoleGrantFence(source, zone, clock); tenantSources = new JdbcTenantRoleGrantFence(source, zone, clock);
        this.releases = Objects.requireNonNull(releases); this.registry = Objects.requireNonNull(registry);
        this.freshness=Objects.requireNonNull(freshness);this.clock = Objects.requireNonNull(clock); this.audit = Objects.requireNonNull(audit);
    }
    @Override public List<View> list(boolean platform) { return execute(platform, null); }
    @Override public View read(boolean platform, String taskId) {
        if (taskId == null || !taskId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) throw new IllegalArgumentException("Invalid task reference");
        var rows = execute(platform, taskId);
        if (rows.size() != 1) throw new AccessDeniedException("Task unavailable in current scope");
        return rows.getFirst();
    }
    private List<View> execute(boolean platform, String taskId) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Task query must own its transaction");
        var auth = SecurityContextHolder.getContext().getAuthentication();
        Long actor = CurrentSubjectIdentity.resolveUserId(auth), tenant = TenantContext.getActiveTenantId();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor == null || actor <= 0)
            throw new AccessDeniedException("Current task query identity required");
        boolean exact = platform
            ? "PLATFORM".equals(TenantContext.getActiveScopeType()) && tenant == null && TenantContext.getActiveScopeId() == null && ActiveTenantResponseSupport.resolveActiveTenantId(auth) == null
            : "TENANT".equals(TenantContext.getActiveScopeType()) && tenant != null && tenant > 0 && tenant.equals(TenantContext.getActiveScopeId()) && tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth));
        if (!exact) throw new AccessDeniedException("Exact task query scope required");
        String verb = taskId == null ? "list" : "read", action = ((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.export.task.list"); case "false|read" -> Set.of("tenant.export.task.read"); case "true|list" -> Set.of("platform.export.task.list"); case "true|read" -> Set.of("platform.export.task.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        var scope = new PolicyModel.Scope(platform ? PolicyModel.ScopeKind.PLATFORM : PolicyModel.ScopeKind.TENANT, platform ? "platform" : tenant.toString());
        try { return transaction.execute(tx -> {
            var release = releases.readActiveForExecution(); release.compile(registry, Set.of());
            if (platform) return platformSources.execute(actor, action, sources -> query(context(actor,tenant,platform,scope,verb,release,
                sources.grants().stream().map(g -> grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),sources.validUntil()),taskId));
            return tenantSources.execute(actor,tenant,action,sources -> query(context(actor,tenant,platform,scope,verb,release,
                sources.grants().stream().map(g -> grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),sources.validUntil()),taskId));
        }); } catch (JdbcPlatformRoleGrantFence.SourceRejected | JdbcTenantRoleGrantFence.SourceRejected rejected) {
            throw new AccessDeniedException("Current task query source required", rejected);
        }
    }
    private Context context(long actor, Long tenant, boolean platform, PolicyModel.Scope scope, String verb, PolicyRelease release, List<PolicyModel.Grant> grants, Instant limit) {
        var now=clock.instant(); var proof=RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
        limit=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.export.task.list"); case "false|read" -> Set.of("tenant.export.task.read"); case "true|list" -> Set.of("platform.export.task.list"); case "true|read" -> Set.of("platform.export.task.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("export-task"),true,Map.of(),now),grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),limit);
        var result = new Context(actor,tenant,platform,scope,verb,release,grants,now,limit,Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name())));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){ @Override public void beforeCommit(boolean readOnly){ fresh(result); } });
        return result;
    }
    private List<View> query(Context c, String taskId) {
        String action=((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|list" -> Set.of("tenant.export.task.list"); case "false|read" -> Set.of("tenant.export.task.read"); case "true|list" -> Set.of("platform.export.task.list"); case "true|read" -> Set.of("platform.export.task.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()), point=(((c.platform()) ? "platform." : "tenant.") + "export.task." + (c.verb()));
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(c.scope(),action,("export-task"),c.grants(),c.release().policies())) throw new AccessDeniedException("Current task query policy required");
        var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),action,("export-task"),true,c.facts(),c.observed());
        var columns=Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, ("id"))),"t.id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, ("taskId"))),"t.id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, ("tenantId"))),"t.scope_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, ("status"))),"t.status",OWNER_ID,"t.subject_id");
        var plan=new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),new SqlPolicyQueryCompiler.Bindings("t.scope_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("tenant.export.task.list").attributeSchema()),c.expires());
        var params=new HashMap<String,Object>(plan.parameters());params.put("tenant",c.tenant());params.put("scopeType",c.platform()?"PLATFORM":"TENANT");if(taskId!=null)params.put("task",taskId);
        var candidateIds = named.queryForList("SELECT t.id"
            + " FROM pbac_export_job t WHERE t.scope_type=:scopeType AND t.scope_id <=> :tenant"
            + (taskId == null ? "" : " AND t.id=:task AND BINARY t.id=BINARY :task")
            + " AND (" + plan.predicate() + ") ORDER BY t.created_at DESC,t.id DESC LIMIT 5001",
            params, String.class);
        if (candidateIds.size() > 5000) throw new AccessDeniedException("Task query result budget exceeded");
        var rows = lockCurrentViews(c, candidateIds, plan, params);
        var records=new ArrayList<PbacExecutionService.AuditRecord>();long[] auditBytes={0};
        Consumer<PbacExecutionService.AuditRecord> collect=record->{long chars=record.invocation().resourceId().length()+record.subjectId().length()+record.decision().reason().length();for(String value:record.decision().grantIds())chars+=value.length();for(String value:record.decision().policyIds())chars+=value.length();auditBytes[0]+=2048+chars*6;if(auditBytes[0]>4*1024*1024)throw new AccessDeniedException("Task query audit budget exceeded");records.add(record);};
        var bundle=c.release().compile(registry,Set.of());
        try {
            var result=new ArrayList<View>();
            for(var candidate:rows){var view=candidate.view();var facts=new HashMap<>(c.facts());facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, ("id"))),new PolicyModel.Text(view.id()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, ("taskId"))),new PolicyModel.Text(view.taskId()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, ("status"))),new PolicyModel.Text(candidate.policyStatus()));if(view.tenantId()!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, ("tenantId"))),new PolicyModel.Text(view.tenantId()));
                facts.put(OWNER_ID, new PolicyModel.Text(Long.toString(candidate.ownerId())));
                var snapshot=new PbacExecutionService.Snapshot(view.taskId(),new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),action,("export-task"),true,facts,c.observed()),c.grants(),bundle,c.release().epoch(),c.observed(),c.expires());
                result.add(new PbacExecutionService(registry,ignored->snapshot,clock,collect,Map.of()).execute(new PbacExecutionService.Invocation(point,view.taskId()),()->view));
            }
            collect.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,taskId==null?"query":taskId),Long.toString(c.actor()),c.scope(),new PolicyModel.Decision(taskId!=null&&result.isEmpty()?PolicyModel.Outcome.DENY:PolicyModel.Outcome.ALLOW,taskId!=null&&result.isEmpty()?"OBJECT_NOT_VISIBLE":"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),c.release().epoch(),clock.instant()));
            fresh(c); return List.copyOf(result);
        } finally { if(!records.isEmpty())audit.accept(List.copyOf(records)); }
    }
    private List<Candidate> lockCurrentViews(Context c, List<String> candidateIds,
                                             SqlPolicyQueryCompiler.Plan plan, Map<String, Object> parameters) {
        var ids = candidateIds.stream().sorted().toList();
        var current = new HashMap<String, Candidate>();
        var params = new HashMap<>(parameters);
        for (int offset = 0; offset < ids.size(); offset += 128) {
            fresh(c);
            params.put("jobIds", ids.subList(offset, Math.min(offset + 128, ids.size())));
            // Progress can advance after discovery. Reapply visibility under the lock and project only current values.
            var locked = named.queryForList(TASK_PROJECTION + """
                 FROM pbac_export_job t FORCE INDEX (PRIMARY)
                 WHERE t.id IN (:jobIds) AND t.scope_type=:scopeType AND t.scope_id <=> :tenant
                """ + " AND (" + plan.predicate() + ") ORDER BY t.id FOR SHARE", params);
            for (var row : locked) {
                var candidate = candidate(row);
                current.put(candidate.view().id(), candidate);
            }
        }
        var result = new ArrayList<Candidate>(candidateIds.size());
        for (var id : candidateIds) {
            var locked = current.get(id);
            if (locked == null) {
                throw BusinessException.conflict("导出任务状态已变化，请刷新后重试");
            }
            result.add(locked);
        }
        return result;
    }
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,("export-task"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void fresh(Context c){if(clock.instant().isBefore(c.observed())||!clock.instant().isBefore(c.expires()))throw new AccessDeniedException("Task query authority expired");}
    private static Candidate candidate(Map<String,Object> row) {
        // The displayed delivery state must not change existing policy conditions on task status.
        return new Candidate(view(row), text(row.get("policy_status")), ((Number) row.get("owner_id")).longValue());
    }
    private static View view(Map<String,Object> r){return new View(text(r.get("id")),text(r.get("task_id")),text(r.get("tenant_id")),text(r.get("owner_id")),text(r.get("status")),integer(r.get("progress")),text(r.get("total_rows")),text(r.get("processed_rows")),integer(r.get("sheet_count")),local(r.get("expire_at")),local(r.get("created_at")),local(r.get("updated_at")),text(r.get("dispatch_reason")),local(r.get("dispatch_next_at")),text(r.get("retention_reason")),local(r.get("retention_next_at")));}
    private static String text(Object value){return value==null?null:value.toString();}
    private static Integer integer(Object value){return value==null?null:((Number)value).intValue();}
    private static LocalDateTime local(Object value){return value==null?null:value instanceof LocalDateTime date?date:((java.sql.Timestamp)value).toLocalDateTime();}
}
