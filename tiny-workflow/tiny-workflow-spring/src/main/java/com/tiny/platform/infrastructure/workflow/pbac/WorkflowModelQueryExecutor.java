package com.tiny.platform.infrastructure.workflow.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.workflow.api.WorkflowModelQuery;
import com.tiny.platform.application.oauth.workflow.model.*;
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

/** Bounded, policy-filtered model summaries and independently authorized content. */
public final class WorkflowModelQueryExecutor implements ProcessModelQueries {
    private final JdbcPolicyReleaseStore releases;
    private final JdbcTenantRoleGrantFence tenants;
    private final JdbcPlatformRoleGrantFence platform;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate named;

    public WorkflowModelQueryExecutor(javax.sql.DataSource dataSource, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            JdbcTenantRoleGrantFence tenants, JdbcPlatformRoleGrantFence platform, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit) {
        this.releases=Objects.requireNonNull(releases); this.tenants=Objects.requireNonNull(tenants);
        this.platform=Objects.requireNonNull(platform); this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock); this.audit=Objects.requireNonNull(audit);
        jdbc=new org.springframework.jdbc.core.JdbcTemplate(Objects.requireNonNull(dataSource));jdbc.setQueryTimeout(5);named=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc);
        transaction=new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
    }

    private record Context(Long actor,PolicyModel.Scope scope,com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease release,
            List<PolicyModel.Grant> grants,Instant deadline,com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle bundle) {}
    private <T> T within(String action,java.util.function.Function<Context,T> operation) {
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Model query must own its snapshot");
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
                    return operation.apply(new Context(actor,scope,release,grants,current.validUntil(),bundle));
                });
                return tenants.execute(actor,tenant,action,current->{
                    var grants=current.grants().stream().map(g->new PolicyModel.Grant(
                        "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                        "tenant-membership:"+g.membershipId()+":assignment:"+g.assignmentId(),actor.toString(),scope,
                        g.action(),("workflow-model"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                    return operation.apply(new Context(actor,scope,release,grants,current.validUntil(),bundle));
                });
            });
        } catch(JdbcTenantRoleGrantFence.SourceRejected | JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Model query requires a current authority source",denied);
        }
    }

    private static final String COLUMNS="id,model_key,name,description,scope_type,tenant_id,status,version,validation_status,"
        +"deployment_id,process_definition_id,process_definition_key,process_definition_version,created_by,created_at,updated_by,updated_at,deployed_by,deployed_at,lock_version";
    // Runtime truth is the engine's ACT_RE_PROCDEF, not process_model.deployed_at. A design
    // row is CURRENT_RUNTIME only when its deployment produced the highest active engine
    // version for that key. Classpath auto-deployments (v5/v6) have no process_model row,
    // so no design row is mislabelled as current; the UI reads engine versions separately.
    private static final String CURRENT_RUNTIME="CASE WHEN COALESCE(m0.deployment_id,'')<>'' AND EXISTS ("
        +"SELECT 1 FROM ACT_RE_PROCDEF p WHERE p.DEPLOYMENT_ID_=m0.deployment_id AND BINARY p.KEY_=BINARY m0.model_key "
        +"AND p.SUSPENSION_STATE_=1 AND p.VERSION_=(SELECT MAX(p2.VERSION_) FROM ACT_RE_PROCDEF p2 "
        +"WHERE BINARY p2.KEY_=BINARY m0.model_key AND p2.TENANT_ID_ <=> p.TENANT_ID_ AND p2.SUSPENSION_STATE_=1)) "
        +"THEN 1 ELSE 0 END";
    private static final String TABLE="(SELECT "+COLUMNS+",CAST(id AS CHAR) AS model_id,"
        +"CASE WHEN COALESCE(deployment_id,'')<>'' OR COALESCE(process_definition_id,'')<>'' THEN 1 ELSE 0 END AS deployed,"+CURRENT_RUNTIME+" AS current_runtime FROM process_model m0 WHERE m0.scope_type=:scope AND m0.normalized_tenant_id=:normalizedTenant) m";
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS=new SqlPolicyQueryCompiler.Bindings("m.tenant_id",Map.of(
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelId")),"m.model_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelKey")),"m.model_key",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),"m.name",
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")),"m.status",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deployed")),"m.deployed"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("workflow-model.list").attributeSchema());
    private record Filter(String sql,Map<String,Object> parameters,SqlPolicyQueryCompiler.Plan plan) {}
    private Filter filter(Context context,WorkflowModelQuery query) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(context.scope(),((registry).requireExecutionPoints(Set.of("workflow-model.groups","workflow-model.list")).action()),context.grants(),context.release().policies())) {
            throw new AccessDeniedException("Model query requires a current policy");
        }
        // Lock a bounded scope before establishing the RR query snapshot; never read arbitrary payloads here.
        var ids=jdbc.queryForList("SELECT id FROM process_model WHERE scope_type=? AND normalized_tenant_id=? AND BINARY scope_type=BINARY ? AND tenant_id <=> ? ORDER BY id LIMIT 10001 FOR SHARE",Long.class,
            context.scope().kind().name(),context.scope().kind()==PolicyModel.ScopeKind.PLATFORM?0L:Long.valueOf(context.scope().id()),
            context.scope().kind().name(),context.scope().kind()==PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(context.scope().id()));
        if(ids.size()>10000) throw new IllegalStateException("Model snapshot lock budget exceeded");
        var request=new PolicyModel.Request(context.actor().toString(),context.scope(),context.scope(),((registry).requireExecutionPoints(Set.of("workflow-model.groups","workflow-model.list")).action()),
            ("workflow-model"),true,Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(context.actor().toString())),clock.instant());
        var plan=new SqlPolicyQueryCompiler().compile(request,context.grants(),context.release().policies(),
            context.release().platformConstraints(),BINDINGS,context.deadline());
        var parameters=new java.util.HashMap<String,Object>(plan.parameters());
        parameters.put("scope",context.scope().kind().name());parameters.put("normalizedTenant",context.scope().kind()==PolicyModel.ScopeKind.PLATFORM?0L:Long.valueOf(context.scope().id()));parameters.put("limit",query.size());parameters.put("offset",(long)query.page()*query.size());
        String predicate=plan.predicate()+" AND BINARY m.scope_type=BINARY :scope";
        if(query.name()!=null) { predicate+=" AND LOCATE(:name,m.name)>0";parameters.put("name",query.name()); }
        if(query.modelKey()!=null) { predicate+=" AND BINARY m.model_key=BINARY :key";parameters.put("key",query.modelKey()); }
        return new Filter(" FROM "+TABLE+" WHERE "+predicate,parameters,plan);
    }
    public ProcessModelPage<ProcessModelSummary> list(WorkflowModelQuery query) {
        Objects.requireNonNull(query);
        return within(((registry).requireExecutionPoints(Set.of("workflow-model.groups","workflow-model.list")).action()),context->{
            var filter=filter(context,query);
            var projection=projectionSources(context);
            long count=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*)"+filter.sql(),filter.parameters(),Long.class));
            var rows=named.query("SELECT m.*"+filter.sql()+" ORDER BY m.version DESC,m.id DESC LIMIT :limit OFFSET :offset",filter.parameters(),
                (rs,row)->project(context,summary(rs,Set.of("view"),rs.getBoolean("current_runtime")),projection));
            queryAudit(context,("workflow-model.list"),filter.plan());
            return new ProcessModelPage<>(rows,count,query.page(),query.size());
        });
    }
    public ProcessModelPage<ProcessModelGroupSummary> groups(WorkflowModelQuery query) {
        Objects.requireNonNull(query);
        return within(((registry).requireExecutionPoints(Set.of("workflow-model.groups","workflow-model.list")).action()),context->{
            var filter=filter(context,query);
            var projection=projectionSources(context);
            long count=Objects.requireNonNull(named.queryForObject("SELECT COUNT(DISTINCT BINARY m.model_key)"+filter.sql(),filter.parameters(),Long.class));
            // Rank only authorized versions. Hidden versions cannot contribute a count, name or runtime hint.
            String ranked="SELECT m.*,ROW_NUMBER() OVER (PARTITION BY BINARY m.model_key ORDER BY m.version DESC,m.id DESC) visible_rank,"
                +"COUNT(*) OVER (PARTITION BY BINARY m.model_key) visible_count,"
                +"MAX(CASE WHEN m.current_runtime=1 THEN m.version ELSE NULL END) OVER (PARTITION BY BINARY m.model_key) visible_runtime"
                +",MAX(CASE WHEN m.current_runtime=1 THEN m.deployment_id ELSE NULL END) OVER (PARTITION BY BINARY m.model_key) visible_deployment"
                +filter.sql();
            var rows=named.query("SELECT * FROM ("+ranked+") visible_models WHERE visible_rank=1 ORDER BY updated_at DESC,id DESC LIMIT :limit OFFSET :offset",
                filter.parameters(),(rs,row)->{
                    var model=project(context,summary(rs,Set.of("view"),rs.getBoolean("current_runtime")),projection);Integer runtime=rs.getObject("visible_runtime",Integer.class);
                    return new ProcessModelGroupSummary(model.modelKey(),model.name(),model.scopeType(),model.recordTenantId(),model.version(),model.version(),
                        model.status(),runtime,rs.getString("visible_deployment"),runtime==null?null:model.version()>runtime,rs.getLong("visible_count"),model.updatedAt(),model.updatedBy(),model,List.of(model));
                });
            queryAudit(context,("workflow-model.groups"),filter.plan());
            return new ProcessModelPage<>(rows,count,query.page(),query.size());
        });
    }
    private Map<String,List<PolicyModel.Grant>> projectionSources(Context context) {
        var result=new java.util.HashMap<String,List<PolicyModel.Grant>>();
        for(String action:List.of(((registry).requireExecutionPoints(Set.of("workflow-model.read-content")).action()),((registry).requireExecutionPoints(Set.of("workflow-model.delete")).action()),((registry).requireExecutionPoints(Set.of("workflow-model.validate")).action()))) {
            try {
                List<PolicyModel.Grant> grants;
                if(context.scope().kind()==PolicyModel.ScopeKind.PLATFORM) grants=platform.execute(context.actor(),action,current->current.grants().stream()
                    .map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                        "platform-assignment:"+g.assignmentId(),context.actor().toString(),context.scope(),g.action(),("workflow-model"),
                        com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList());
                else grants=tenants.execute(context.actor(),Long.valueOf(context.scope().id()),action,current->current.grants().stream()
                    .map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                        "tenant-membership:"+g.membershipId()+":assignment:"+g.assignmentId(),context.actor().toString(),context.scope(),g.action(),("workflow-model"),
                        com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList());
                result.put(action,grants);
            } catch(JdbcTenantRoleGrantFence.SourceRejected | JdbcPlatformRoleGrantFence.SourceRejected unavailable) {
                result.put(action,List.of());
            }
        }
        return Map.copyOf(result);
    }
    private ProcessModelSummary project(Context context,ProcessModelSummary model,Map<String,List<PolicyModel.Grant>> sources) {
        var actions=new java.util.HashSet<String>();actions.add("view");
        var bundle=context.bundle();var facts=facts(model,context.actor());
        for(var entry:sources.entrySet()) {
            if(!entry.getKey().equals(((registry).requireExecutionPoints(Set.of("workflow-model.read-content")).action())) && ((PolicyModel.Flag)facts.get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deployed")))).value()) continue;
            if(!entry.getKey().equals(((registry).requireExecutionPoints(Set.of("workflow-model.read-content")).action())) && !Set.of("DRAFT","VALIDATED").contains(model.status())) continue;
            var request=new PolicyModel.Request(context.actor().toString(),context.scope(),context.scope(),entry.getKey(),("workflow-model"),true,facts,clock.instant());
            var decision=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDecisions.evaluate(request,entry.getValue(),bundle.candidates(request),bundle.platformConstraints(),Set.of(),context.deadline());
            if(decision.outcome()==PolicyModel.Outcome.ALLOW) actions.add(entry.getKey().substring(entry.getKey().lastIndexOf(':')+1));
        }
        return model.withActions(actions);
    }
    public ProcessModelDto content(Long id) {
        if(id==null || id<=0) throw new IllegalArgumentException("Positive model id required");
        return within(((registry).requireExecutionPoints(Set.of("workflow-model.read-content")).action()),context->{
            var rows=jdbc.query("SELECT "+COLUMNS+" FROM process_model WHERE id=? FOR SHARE",(rs,row)->summary(rs,Set.of("read-content"),false),id);
            if(rows.size()!=1) throw new AccessDeniedException("Model absent or outside active scope");
            var model=rows.getFirst();
            if(!context.scope().kind().name().equals(model.scopeType()) || (context.scope().kind()==PolicyModel.ScopeKind.PLATFORM
                    ? model.recordTenantId()!=null : !Long.valueOf(context.scope().id()).equals(model.recordTenantId()))) {
                throw new AccessDeniedException("Model absent or outside active scope");
            }
            var facts=facts(model,context.actor());var now=clock.instant();
            var request=new PolicyModel.Request(context.actor().toString(),context.scope(),context.scope(),((registry).requireExecutionPoints(Set.of("workflow-model.read-content")).action()),
                ("workflow-model"),true,facts,now);
            var snapshot=new PbacExecutionService.Snapshot(id.toString(),request,context.grants(),context.bundle(),
                context.release().epoch(),now,context.deadline());
            return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(
                new PbacExecutionService.Invocation(("workflow-model.read-content"),id.toString()),()->{
                    var lengths=jdbc.queryForMap("SELECT OCTET_LENGTH(bpmn_xml) xml_bytes,COALESCE(OCTET_LENGTH(svg),0) svg_bytes FROM process_model WHERE id=?",id);
                    if(!(lengths.get("xml_bytes") instanceof Number xmlBytes) || xmlBytes.longValue()>4*1024*1024
                            || ((Number)lengths.get("svg_bytes")).longValue()>1024*1024) {
                        throw new IllegalStateException("Model content exceeds response budget");
                    }
                    return jdbc.queryForObject("SELECT bpmn_xml,svg,LEFT(validation_summary,8192) summary FROM process_model WHERE id=?",(rs,row)->
                        new ProcessModelDto(model.id(),model.modelKey(),model.name(),model.description(),model.scopeType(),model.recordTenantId(),model.status(),
                            model.runtimeState(),model.version(),rs.getString(1),rs.getString(2),model.validationStatus(),rs.getString(3),model.deploymentId(),
                            model.processDefinitionId(),model.processDefinitionKey(),model.processDefinitionVersion(),model.createdBy(),model.createdAt(),model.updatedBy(),
                            model.updatedAt(),model.deployedBy(),model.deployedAt(),model.lockVersion()),id);
                });
        });
    }
    private static Map<PolicyModel.Attribute,PolicyModel.Value> facts(ProcessModelSummary model,Long actor) {
        var facts=new java.util.HashMap<PolicyModel.Attribute,PolicyModel.Value>();
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelId")),new PolicyModel.Text(model.id().toString()));
        if(model.modelKey()!=null && !model.modelKey().isBlank()) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelKey")),new PolicyModel.Text(model.modelKey()));
        if(model.name()!=null && !model.name().isBlank()) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),new PolicyModel.Text(model.name()));
        if(model.status()!=null && !model.status().isBlank()) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")),new PolicyModel.Text(model.status()));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deployed")),new PolicyModel.Flag(model.deploymentId()!=null && !model.deploymentId().isBlank()
            || model.processDefinitionId()!=null && !model.processDefinitionId().isBlank()));
        return facts;
    }
    private void queryAudit(Context context,String point,SqlPolicyQueryCompiler.Plan plan) {
        plan.requireFresh(clock.instant());
        audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,"active-scope"),context.actor().toString(),context.scope(),
            new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),context.release().epoch(),clock.instant()));
        plan.requireFresh(clock.instant());
    }
    private static ProcessModelSummary summary(java.sql.ResultSet rs,Set<String> actions,boolean currentRuntime) throws java.sql.SQLException {
        String deployment=rs.getString("deployment_id");
        return new ProcessModelSummary(rs.getLong("id"),rs.getString("model_key"),rs.getString("name"),rs.getString("description"),rs.getString("scope_type"),
            rs.getObject("tenant_id",Long.class),rs.getString("status"),deployment==null||deployment.isBlank()?"NOT_DEPLOYED":currentRuntime?"CURRENT_RUNTIME":"HISTORICAL_DEPLOYED",rs.getInt("version"),
            rs.getString("validation_status"),deployment,rs.getString("process_definition_id"),rs.getString("process_definition_key"),rs.getObject("process_definition_version",Integer.class),
            rs.getString("created_by"),date(rs,"created_at"),rs.getString("updated_by"),date(rs,"updated_at"),rs.getString("deployed_by"),date(rs,"deployed_at"),rs.getLong("lock_version"),actions);
    }
    private static java.time.LocalDateTime date(java.sql.ResultSet rs,String column) throws java.sql.SQLException {
        var value=rs.getTimestamp(column);return value==null?null:value.toLocalDateTime();
    }
}
