package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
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

/** Current source fences and row policy filtering before any chain state leaves the application. */
public final class JdbcSchedulingChainVersionQueries implements SchedulingChainVersionQueries {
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

    public JdbcSchedulingChainVersionQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
                                 OperationRegistry registry, Clock clock, ZoneId zone,
                                 Consumer<List<PbacExecutionService.AuditRecord>> audit) {
        jdbc = new JdbcTemplate(source); jdbc.setQueryTimeout(5); named = new NamedParameterJdbcTemplate(jdbc);
        transaction = new TransactionTemplate(manager); transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); transaction.setTimeout(10);
        platformSources = new JdbcPlatformRoleGrantFence(source, zone, clock); tenantSources = new JdbcTenantRoleGrantFence(source, zone, clock);
        this.releases = Objects.requireNonNull(releases); this.registry = Objects.requireNonNull(registry);
        this.freshness=Objects.requireNonNull(freshness);this.clock= Objects.requireNonNull(clock); this.audit = Objects.requireNonNull(audit);
    }
    @Override public Page list(boolean platform,String chainId,int page,int size) {
        canonicalId(chainId);
        if(page<0||size<1||size>200||(long)page*size>100000)throw new IllegalArgumentException("Version page exceeds budget");
        return execute(platform,"list",c->query(c,chainId,page,size));
    }
    @Override public Detail read(boolean platform,String chainId,String versionId) {
        canonicalId(chainId);canonicalId(versionId);
        return execute(platform,"read",c->detail(c,chainId,versionId));
    }
    private <T>T execute(boolean platform,String verb,java.util.function.Function<Context,T> operation) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Chain query must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current chain identity required");
        boolean exact=platform?"PLATFORM".equals(TenantContext.getActiveScopeType())&&tenant==null&&TenantContext.getActiveScopeId()==null&&ActiveTenantResponseSupport.resolveActiveTenantId(auth)==null:
            "TENANT".equals(TenantContext.getActiveScopeType())&&tenant!=null&&tenant>0&&tenant.equals(TenantContext.getActiveScopeId())&&tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth));
        if(!exact)throw new AccessDeniedException("Exact chain query scope required");
        String action=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.chain-version.list"); case "false|publish" -> Set.of("tenant.scheduling.chain-version.publish"); case "false|read" -> Set.of("tenant.scheduling.chain-version.read"); case "false|delete" -> Set.of("tenant.scheduling.chain-version.delete"); case "false|update" -> Set.of("tenant.scheduling.chain-version.update"); case "false|create" -> Set.of("tenant.scheduling.chain-version.create"); case "false|archive" -> Set.of("tenant.scheduling.chain-version.archive"); case "true|list" -> Set.of("platform.scheduling.chain-version.list"); case "true|publish" -> Set.of("platform.scheduling.chain-version.publish"); case "true|read" -> Set.of("platform.scheduling.chain-version.read"); case "true|delete" -> Set.of("platform.scheduling.chain-version.delete"); case "true|update" -> Set.of("platform.scheduling.chain-version.update"); case "true|create" -> Set.of("platform.scheduling.chain-version.create"); case "true|archive" -> Set.of("platform.scheduling.chain-version.archive"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            if(platform)return platformSources.execute(actor,action,s->finish(context(actor,tenant,platform,scope,verb,release,s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil()),operation));
            return tenantSources.execute(actor,tenant,action,s->finish(context(actor,tenant,platform,scope,verb,release,s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil()),operation));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current chain source required",denied);}
    }
    private <T>T finish(Context c,java.util.function.Function<Context,T> operation){
        String action=((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|list" -> Set.of("tenant.scheduling.chain-version.list"); case "false|publish" -> Set.of("tenant.scheduling.chain-version.publish"); case "false|read" -> Set.of("tenant.scheduling.chain-version.read"); case "false|delete" -> Set.of("tenant.scheduling.chain-version.delete"); case "false|update" -> Set.of("tenant.scheduling.chain-version.update"); case "false|create" -> Set.of("tenant.scheduling.chain-version.create"); case "false|archive" -> Set.of("tenant.scheduling.chain-version.archive"); case "true|list" -> Set.of("platform.scheduling.chain-version.list"); case "true|publish" -> Set.of("platform.scheduling.chain-version.publish"); case "true|read" -> Set.of("platform.scheduling.chain-version.read"); case "true|delete" -> Set.of("platform.scheduling.chain-version.delete"); case "true|update" -> Set.of("platform.scheduling.chain-version.update"); case "true|create" -> Set.of("platform.scheduling.chain-version.create"); case "true|archive" -> Set.of("platform.scheduling.chain-version.archive"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(c.scope(),action,("scheduling-chain-version"),c.grants(),c.release().policies()))throw new AccessDeniedException("Current chain policy required");
        T result=operation.apply(c);fresh(c);return result;
    }
    private Context context(long actor, Long tenant, boolean platform, PolicyModel.Scope scope, String verb, PolicyRelease release, List<PolicyModel.Grant> grants, Instant limit) {
        var now=clock.instant(); var proof=RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
        var policyRequest=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.chain-version.list"); case "false|publish" -> Set.of("tenant.scheduling.chain-version.publish"); case "false|read" -> Set.of("tenant.scheduling.chain-version.read"); case "false|delete" -> Set.of("tenant.scheduling.chain-version.delete"); case "false|update" -> Set.of("tenant.scheduling.chain-version.update"); case "false|create" -> Set.of("tenant.scheduling.chain-version.create"); case "false|archive" -> Set.of("tenant.scheduling.chain-version.archive"); case "true|list" -> Set.of("platform.scheduling.chain-version.list"); case "true|publish" -> Set.of("platform.scheduling.chain-version.publish"); case "true|read" -> Set.of("platform.scheduling.chain-version.read"); case "true|delete" -> Set.of("platform.scheduling.chain-version.delete"); case "true|update" -> Set.of("platform.scheduling.chain-version.update"); case "true|create" -> Set.of("platform.scheduling.chain-version.create"); case "true|archive" -> Set.of("platform.scheduling.chain-version.archive"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-chain-version"),true,Map.of(),now);
        limit=PolicyFactDependencies.constrainDeadline(policyRequest,grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),limit);
        var result = new Context(actor,tenant,platform,scope,verb,release,grants,now,limit,Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name())));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){ @Override public void beforeCommit(boolean readOnly){ fresh(result); } });
        return result;
    }
    private record Filter(String predicate,Map<String,Object> parameters) {}
    private Filter filter(Context c,String chainId){
        var columns=new HashMap<PolicyModel.Attribute,String>();Map.ofEntries(Map.entry("id","a.id"),Map.entry("tenantId","a.tenant_id"),Map.entry("chainId","a.chain_id"),Map.entry("versionId","a.id"),Map.entry("versionCreatedBy","a.created_by"),Map.entry("chainRevision","r.revision"),Map.entry("code","r.code"),Map.entry("createdBy","a.created_by"),Map.entry("status","a.status"),Map.entry("versionNo","a.version_no"),Map.entry("chainEnabled","r.enabled")).forEach((key,value)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),value));
        var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|list" -> Set.of("tenant.scheduling.chain-version.list"); case "false|publish" -> Set.of("tenant.scheduling.chain-version.publish"); case "false|read" -> Set.of("tenant.scheduling.chain-version.read"); case "false|delete" -> Set.of("tenant.scheduling.chain-version.delete"); case "false|update" -> Set.of("tenant.scheduling.chain-version.update"); case "false|create" -> Set.of("tenant.scheduling.chain-version.create"); case "false|archive" -> Set.of("tenant.scheduling.chain-version.archive"); case "true|list" -> Set.of("platform.scheduling.chain-version.list"); case "true|publish" -> Set.of("platform.scheduling.chain-version.publish"); case "true|read" -> Set.of("platform.scheduling.chain-version.read"); case "true|delete" -> Set.of("platform.scheduling.chain-version.delete"); case "true|update" -> Set.of("platform.scheduling.chain-version.update"); case "true|create" -> Set.of("platform.scheduling.chain-version.create"); case "true|archive" -> Set.of("platform.scheduling.chain-version.archive"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-chain-version"),true,c.facts(),c.observed());
        var plan=new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),new SqlPolicyQueryCompiler.Bindings("a.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("tenant.scheduling.chain-version.list").attributeSchema()),c.expires());
        var params=new HashMap<String,Object>(plan.parameters());params.put("tenant",c.tenant());params.put("chain",chainId);
        return new Filter("a.tenant_id <=> :tenant AND a.chain_id=:chain AND ("+plan.predicate()+")",params);
    }
    private static final String FROM=" FROM scheduling_chain_version a JOIN scheduling_chain r ON r.id=a.chain_id AND r.tenant_id <=> a.tenant_id ";
    private static final String SUMMARY="a.id,a.lock_version,a.published_body_revision,a.tenant_id,a.chain_id,a.version_no,a.status,a.created_by,a.created_at,a.activated_at,r.code,r.revision chain_revision,r.enabled chain_enabled";
    private Page query(Context c,String chainId,int page,int size){
        var filter=filter(c,chainId);var params=new HashMap<>(filter.parameters());params.put("limit",size);params.put("offset",(long)page*size);
        long count=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*)"+FROM+" WHERE "+filter.predicate(),params,Long.class));
        var rows=named.queryForList("SELECT "+SUMMARY+FROM+" WHERE "+filter.predicate()+" ORDER BY a.version_no DESC,a.id DESC LIMIT :limit OFFSET :offset",params);
        var records=new ArrayList<PbacExecutionService.AuditRecord>();records.add(queryRecord(c,"query",false));var content=new ArrayList<Map<String,Object>>();
        try{for(var row:rows){var value=view(row);authorize(c,value,records);content.add(value.fields());}fresh(c);audit.accept(List.copyOf(records));return new Page(content,Long.toString(count),page,size);}
        catch(RuntimeException error){audit.accept(List.copyOf(records));throw error;}
    }
    private Detail detail(Context c,String chainId,String versionId){
        var filter=filter(c,chainId);var params=new HashMap<>(filter.parameters());params.put("id",versionId);
        var rows=named.queryForList("SELECT "+SUMMARY+",COALESCE(OCTET_LENGTH(a.definition),0) detail_bytes"+FROM+" WHERE "+filter.predicate()+" AND a.id=:id",params);
        var records=new ArrayList<PbacExecutionService.AuditRecord>();
        if(rows.size()!=1){records.add(queryRecord(c,versionId,true));audit.accept(List.copyOf(records));throw new AccessDeniedException("Version is not visible");}
        var row=rows.getFirst();
        try{
            var value=view(row);authorize(c,value,records);
            long nodeCount=jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_node WHERE chain_version_id=?",Long.class,versionId);
            long edgeCount=jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_edge WHERE chain_version_id=?",Long.class,versionId);
            var budget=jdbc.queryForMap("SELECT COUNT(*) n,COALESCE(SUM(COALESCE(OCTET_LENGTH(override_params),0)+COALESCE(OCTET_LENGTH(control_config),0)+COALESCE(OCTET_LENGTH(meta),0)+COALESCE(OCTET_LENGTH(node_code),0)+COALESCE(OCTET_LENGTH(name),0)+COALESCE(OCTET_LENGTH(parallel_group),0)),0) bytes FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ?",versionId,c.tenant());
            var edgeBudget=jdbc.queryForMap("SELECT COUNT(*) n,COALESCE(SUM(COALESCE(OCTET_LENGTH(`condition`),0)+COALESCE(OCTET_LENGTH(from_node_code),0)+COALESCE(OCTET_LENGTH(to_node_code),0)),0) bytes FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ?",versionId,c.tenant());
            if(nodeCount>514||edgeCount>5120||nodeCount!=((Number)budget.get("n")).longValue()||edgeCount!=((Number)edgeBudget.get("n")).longValue()||((Number)row.get("detail_bytes")).longValue()+((Number)budget.get("bytes")).longValue()+((Number)edgeBudget.get("bytes")).longValue()>262144)throw new AccessDeniedException("Version graph exceeds its scope/body budget");
            var document=named.queryForMap("SELECT a.definition"+FROM+" WHERE "+filter.predicate()+" AND a.id=:id",params);
            var definition=object(text(document.get("definition")));
            if(definition.size()!=1||!"diagram-js".equals(definition.path("editor").asText()))throw new AccessDeniedException("Version relation storage is not normalized");
            var graphNodes=new ArrayList<Map<String,Object>>();var graphEdges=new ArrayList<Map<String,Object>>();var flow=JSON.createObjectNode().put("version",1).putNull("end");var controlEdges=JSON.createArrayNode();
            for(var node:jdbc.queryForList("SELECT id,node_type,node_code,task_id,child_version_id,name,override_params,timeout_sec,max_retry,parallel_group,meta,control_config FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? ORDER BY id",versionId,c.tenant())){
                String type=text(node.get("node_type"));
                if(Set.of("START","END").contains(type)){String key=type.equals("START")?"start":"end";if(!type.equals(text(node.get("name")))||!text(node.get("node_code")).equals("__chain_"+key+"__")||List.of("task_id","child_version_id","override_params","timeout_sec","max_retry","parallel_group","control_config").stream().anyMatch(field->node.get(field)!=null))throw new AccessDeniedException("Boundary row is not normalized");if(flow.hasNonNull(key))throw new AccessDeniedException("Graph boundary is ambiguous");flow.set(key,object(text(node.get("meta"))));continue;}
                if(!Set.of("TASK","SUBCHAIN","GATEWAY","JOIN").contains(type))throw new AccessDeniedException("Unknown graph node type");
                var output=new LinkedHashMap<String,Object>();for(String pair:List.of("id:id","node_type:nodeType","node_code:nodeCode","task_id:taskId","child_version_id:childVersionId","name:name","override_params:overrideParams","parallel_group:parallelGroup","meta:meta","control_config:controlConfig")){String[] keys=pair.split(":");output.put(keys[1],text(node.get(keys[0])));}output.put("timeoutSec",node.get("timeout_sec"));output.put("maxRetry",node.get("max_retry"));graphNodes.add(output);
            }
            for(var edge:jdbc.queryForList("SELECT id,from_node_code,to_node_code,edge_type,`condition` FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? ORDER BY id",versionId,c.tenant())){
                String type=text(edge.get("edge_type"));if("CONTROL".equals(type)){if(edge.get("condition")!=null)throw new AccessDeniedException("Control edge cannot carry a condition");controlEdges.add(JSON.createObjectNode().put("fromNodeCode",text(edge.get("from_node_code"))).put("toNodeCode",text(edge.get("to_node_code"))));continue;}if(!"TASK".equals(type))throw new AccessDeniedException("Unknown graph edge type");var output=new LinkedHashMap<String,Object>();output.put("id",text(edge.get("id")));output.put("fromNodeCode",text(edge.get("from_node_code")));output.put("toNodeCode",text(edge.get("to_node_code")));output.put("condition",text(edge.get("condition")));graphEdges.add(output);
            }
            if(!flow.hasNonNull("start"))throw new AccessDeniedException("Graph boundary is incomplete");flow.set("edges",controlEdges);definition.set("controlFlow",flow);
            var normalized=JSON.createObjectNode();normalized.set("definition",definition);var typedNodes=JSON.createArrayNode();var typedEdges=JSON.createArrayNode();
            for(var rowNode:graphNodes){var typed=JSON.<tools.jackson.databind.node.ObjectNode>valueToTree(rowNode);typed.remove("id");for(String key:List.of("overrideParams","meta","controlConfig"))typed.set(key,rowNode.get(key)==null?JSON.nullNode():object(text(rowNode.get(key))));typedNodes.add(typed);}
            for(var rowEdge:graphEdges){var typed=JSON.<tools.jackson.databind.node.ObjectNode>valueToTree(rowEdge);typed.remove("id");typed.set("condition",rowEdge.get("condition")==null?JSON.nullNode():object(text(rowEdge.get("condition"))));typedEdges.add(typed);}
            normalized.set("nodes",typedNodes);normalized.set("edges",typedEdges);SchedulingChainGraph.parse(normalized,false);
            var views=jdbc.queryForList("SELECT id,revision,COALESCE(OCTET_LENGTH(viewport),0) bytes FROM scheduling_chain_viewport WHERE chain_version_id=? AND tenant_id <=> ? AND user_id=?",versionId,c.tenant(),Long.toString(c.actor()));if(views.size()>1)throw new AccessDeniedException("Personal viewport is ambiguous");String viewport=null,viewportRevision=views.isEmpty()?"0":text(views.getFirst().get("revision"));if(!views.isEmpty()){var own=views.getFirst();if(((Number)own.get("bytes")).longValue()>65536)throw new AccessDeniedException("Viewport exceeds budget");viewport=jdbc.queryForObject("SELECT CASE WHEN JSON_TYPE(viewport)='NULL' THEN NULL ELSE viewport END FROM scheduling_chain_viewport WHERE id=? AND chain_version_id=? AND tenant_id <=> ? AND user_id=?",String.class,own.get("id"),versionId,c.tenant(),Long.toString(c.actor()));if(viewport!=null)viewport=SchedulingChainViewportCommand.canonicalView(JSON.readTree(viewport),JSON);}
            var result=new Detail(value.fields(),JSON.writeValueAsString(definition),viewport,viewportRevision,graphNodes,graphEdges);if(JSON.writeValueAsString(result).getBytes(java.nio.charset.StandardCharsets.UTF_8).length>262144)throw new AccessDeniedException("Serialized graph exceeds budget");fresh(c);audit.accept(List.copyOf(records));return result;
        }catch(RuntimeException error){audit.accept(List.copyOf(records));throw error;}
    }
    private static final tools.jackson.databind.ObjectMapper JSON=tools.jackson.databind.json.JsonMapper.builder(tools.jackson.core.json.JsonFactory.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).streamReadConstraints(tools.jackson.core.StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(262144).build()).build()).enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static tools.jackson.databind.node.ObjectNode object(String json){var node=JSON.readTree(json==null?"{}":json);if(!(node instanceof tools.jackson.databind.node.ObjectNode value))throw new AccessDeniedException("Graph JSON object required");return value;}
    private void authorize(Context c,View row,List<PbacExecutionService.AuditRecord> records){
        var facts=new HashMap<>(c.facts());
        for(String key:List.of("id","chainId","chainRevision","code","createdBy","status","versionNo")){Object value=row.fields().get(key);if(value!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value.toString()));}
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("versionId"))),new PolicyModel.Text(row.fields().get("id").toString()));
        if(row.fields().get("createdBy")!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("versionCreatedBy"))),new PolicyModel.Text(row.fields().get("createdBy").toString()));
        for(String key:List.of("chainEnabled"))facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(Boolean.TRUE.equals(row.fields().get(key))?"1":"0"));
        if(row.fields().get("recordTenantId")!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("tenantId"))),new PolicyModel.Text(row.fields().get("recordTenantId").toString()));
        var snapshot=new PbacExecutionService.Snapshot(row.fields().get("id").toString(),new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|list" -> Set.of("tenant.scheduling.chain-version.list"); case "false|publish" -> Set.of("tenant.scheduling.chain-version.publish"); case "false|read" -> Set.of("tenant.scheduling.chain-version.read"); case "false|delete" -> Set.of("tenant.scheduling.chain-version.delete"); case "false|update" -> Set.of("tenant.scheduling.chain-version.update"); case "false|create" -> Set.of("tenant.scheduling.chain-version.create"); case "false|archive" -> Set.of("tenant.scheduling.chain-version.archive"); case "true|list" -> Set.of("platform.scheduling.chain-version.list"); case "true|publish" -> Set.of("platform.scheduling.chain-version.publish"); case "true|read" -> Set.of("platform.scheduling.chain-version.read"); case "true|delete" -> Set.of("platform.scheduling.chain-version.delete"); case "true|update" -> Set.of("platform.scheduling.chain-version.update"); case "true|create" -> Set.of("platform.scheduling.chain-version.create"); case "true|archive" -> Set.of("platform.scheduling.chain-version.archive"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-chain-version"),true,facts,c.observed()),c.grants(),c.release().compile(registry,Set.of()),c.release().epoch(),c.observed(),c.expires());
        new PbacExecutionService(registry,ignored->snapshot,clock,records::add,Map.of()).execute(new PbacExecutionService.Invocation(((((c.platform()))?"platform.":"tenant.")+"scheduling.chain-version."+(c.verb())),row.fields().get("id").toString()),()->row);
    }
    private PbacExecutionService.AuditRecord queryRecord(Context c,String id,boolean denied){return new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(((((c.platform()))?"platform.":"tenant.")+"scheduling.chain-version."+(c.verb())),id),Long.toString(c.actor()),c.scope(),new PolicyModel.Decision(denied?PolicyModel.Outcome.DENY:PolicyModel.Outcome.ALLOW,denied?"OBJECT_NOT_VISIBLE":"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),c.release().epoch(),clock.instant());}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,("scheduling-chain-version"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void fresh(Context c){if(clock.instant().isBefore(c.observed())||!clock.instant().isBefore(c.expires()))throw new AccessDeniedException("Chain authority expired");}
    private static View view(Map<String,Object> row){
        var fields=new LinkedHashMap<String,Object>();
        for(String entry:List.of("id:id","lock_version:revision","published_body_revision:publishedBodyRevision","tenant_id:recordTenantId","chain_id:chainId","chain_revision:chainRevision","version_no:versionNo","code:code","status:status","created_by:createdBy")){String[] pair=entry.split(":");fields.put(pair[1],text(row.get(pair[0])));}
        if(!Set.of("DRAFT","ACTIVE","ARCHIVED").contains(Objects.toString(row.get("status"),"")))throw new AccessDeniedException("Unknown version state");
        for(String entry:List.of("created_at:createdAt","activated_at:activatedAt")){String[] pair=entry.split(":");Object value=row.get(pair[0]);fields.put(pair[1],value instanceof java.sql.Timestamp date?date.toLocalDateTime():value);}
        Object enabled=row.get("chain_enabled");fields.put("chainEnabled",enabled instanceof Boolean flag?flag:enabled!=null&&((Number)enabled).intValue()!=0);
        return new View(fields);
    }
    private static String text(Object value){return value==null?null:value.toString();}
    private static void canonicalId(String value){if(value==null||!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical version/chain ID required");Long.parseLong(value);}
}
