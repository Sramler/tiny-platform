package com.tiny.platform.infrastructure.scheduling.pbac;

import java.time.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.function.Consumer;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import tools.jackson.databind.ObjectMapper;

/** Aggregate and every changed child receive independent policy decisions from associated grants. */
final class SchedulingChainGraphAuthorization {
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final ObjectMapper json=new ObjectMapper();
    record Authority(long actor,PolicyModel.Scope scope,boolean platform,String recentTotp,PolicyBundle bundle,List<PolicyModel.Grant> grants,Instant observed,Instant until) {
        Authority { grants=List.copyOf(grants);if(actor<=0||scope==null||bundle==null||observed==null||until==null||!until.isAfter(observed)||recentTotp==null)throw new IllegalArgumentException("Current server authority required");
            if(platform!=(scope.kind()==PolicyModel.ScopeKind.PLATFORM)||platform&&!scope.id().equals("platform")||!platform&&!scope.id().matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Exact server scope required");
            com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.State.valueOf(recentTotp);
        }
    }
    record Version(String id,String chainId,String chainRevision,String createdBy,String status,String versionNo,SchedulingChainGraph graph) {}
    SchedulingChainGraphAuthorization(OperationRegistry registry,Clock clock,Consumer<PbacExecutionService.AuditRecord> audit){this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);}
    void version(Authority authority,String verb,Version before,Version after){
        Version target=after==null?before:after;if(target==null)throw new IllegalArgumentException("Version target required");var facts=common(authority,target,target.id());
        for(var entry:List.of(Map.entry("current",Optional.ofNullable(before)),Map.entry("proposed",Optional.ofNullable(after)))){
            var value=entry.getValue().orElse(null);String prefix=entry.getKey();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+"Exists"))),new PolicyModel.Flag(value!=null));
            field(facts,prefix+"Status",value==null?null:value.status());field(facts,prefix+"VersionNo",value==null?null:value.versionNo());field(facts,prefix+"CreatedBy",value==null?null:value.createdBy());
            var graph=value==null?null:value.graph();field(facts,prefix+"DefinitionHash",hash(graph==null?null:graph.definition()));field(facts,prefix+"NodesHash",hash(graph==null?null:json.writeValueAsString(SchedulingChainGraphChanges.nodes(graph))));field(facts,prefix+"EdgesHash",hash(graph==null?null:json.writeValueAsString(SchedulingChainGraphChanges.edges(graph))));
        }
        execute(authority,((((authority.platform()))?"platform.":"tenant.")+"scheduling.chain-version."+(verb)),target.id(),facts);
    }
    void children(Authority authority,Version target,JdbcSchedulingChainGraphStore.Snapshot current,SchedulingChainGraphChanges.Plan plan){
        for(var change:plan.nodes()){
            String id=current==null?"new:"+change.code():current.nodeIds().getOrDefault(change.code(),"new:"+change.code());var facts=common(authority,target,id);
            node(facts,"current",change.current());node(facts,"proposed",change.proposed());execute(authority,(switch (("node")+"|"+(change.verb())) { case "node|create","node|update","node|delete","edge|create","edge|update","edge|delete","viewport|update" -> ((authority.platform()) ? "platform." : "tenant.")+"scheduling.chain-"+("node")+"."+(change.verb()); default -> throw new IllegalArgumentException("Unknown graph child operation"); }),id,facts);
        }
        for(var change:plan.edges()){
            String id=current==null?"new:"+change.key():current.edgeIds().getOrDefault(change.key(),"new:"+change.key());var facts=common(authority,target,id);
            edge(facts,"current",change.current());edge(facts,"proposed",change.proposed());execute(authority,(switch (("edge")+"|"+(change.verb())) { case "node|create","node|update","node|delete","edge|create","edge|update","edge|delete","viewport|update" -> ((authority.platform()) ? "platform." : "tenant.")+"scheduling.chain-"+("edge")+"."+(change.verb()); default -> throw new IllegalArgumentException("Unknown graph child operation"); }),id,facts);
        }
    }
    private HashMap<PolicyModel.Attribute,PolicyModel.Value> common(Authority authority,Version version,String id){
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(authority.actor())));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(authority.recentTotp()));
        field(facts,"id",id);field(facts,"chainId",version.chainId());field(facts,"versionId",version.id());field(facts,"chainRevision",version.chainRevision());field(facts,"versionCreatedBy",version.createdBy());if(authority.scope().kind()==PolicyModel.ScopeKind.TENANT)field(facts,"tenantId",authority.scope().id());return facts;
    }
    private void node(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,SchedulingChainGraph.Node value){
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+"Exists"))),new PolicyModel.Flag(value!=null));
        field(facts,prefix+"NodeCode",value==null?null:value.nodeCode());field(facts,prefix+"NodeType",value==null?null:value.nodeType());field(facts,prefix+"TaskId",value==null?null:value.taskId());field(facts,prefix+"ChildVersionId",value==null?null:value.childVersionId());field(facts,prefix+"Name",value==null?null:value.name());field(facts,prefix+"TimeoutSec",value==null?null:value.timeoutSec());field(facts,prefix+"MaxRetry",value==null?null:value.maxRetry());field(facts,prefix+"ParallelGroup",value==null?null:value.parallelGroup());
        field(facts,prefix+"OverrideParamsHash",hash(value==null?null:value.overrideParams()));field(facts,prefix+"MetaHash",hash(value==null?null:value.meta()));field(facts,prefix+"ControlConfigHash",hash(value==null?null:value.controlConfig()));
    }
    private void edge(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,SchedulingChainGraphChanges.StoredEdge value){
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+"Exists"))),new PolicyModel.Flag(value!=null));field(facts,prefix+"EdgeType",value==null?null:value.type());field(facts,prefix+"FromNodeCode",value==null?null:value.from());field(facts,prefix+"ToNodeCode",value==null?null:value.to());field(facts,prefix+"ConditionHash",hash(value==null?null:value.condition()));
    }
    private void execute(Authority authority,String point,String id,Map<PolicyModel.Attribute,PolicyModel.Value> facts){
        var operation=registry.requireExecutionPoint(point);var request=new PolicyModel.Request(Long.toString(authority.actor()),authority.scope(),authority.scope(),operation.action(),operation.resourceType(),true,facts,clock.instant());
        var snapshot=new PbacExecutionService.Snapshot(id,request,authority.grants(),authority.bundle(),authority.bundle().epoch(),authority.observed(),authority.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,id),()->null);
    }
    private static void field(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String key,Object value){facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value==null?"ABSENT":value.toString()));}
    private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((value==null?"null:":"text:"+value).getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
