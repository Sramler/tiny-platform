package com.tiny.platform.infrastructure.scheduling.pbac;
import java.time.Clock;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
/** Referencing a task or fixed child version requires its own current read policy, never execution permission. */
final class SchedulingChainReferenceAuthorization {
    private final JdbcTemplate jdbc;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    SchedulingChainReferenceAuthorization(JdbcTemplate jdbc,OperationRegistry registry,Clock clock,Consumer<PbacExecutionService.AuditRecord> audit){this.jdbc=jdbc;this.registry=registry;this.clock=clock;this.audit=audit;}
    void authorize(SchedulingChainGraphAuthorization.Authority authority,SchedulingChainGraph graph){
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Reference authorization requires the native command transaction");
        Long tenant=authority.scope().kind()==PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(authority.scope().id());var tasks=new TreeSet<String>();var children=new TreeSet<String>();graph.nodes().forEach(node->{if(node.taskId()!=null)tasks.add(node.taskId());if(node.childVersionId()!=null)children.add(node.childVersionId());});
        for(var row:readRows(tasks,tenant,"SELECT id,tenant_id,code,executor,created_by,type_id,owner,schedule_type,enabled,auto_schedule_enabled FROM scheduling_task WHERE id IN (","id","tenant_id")){
            String id=row.get("id").toString();var facts=common(authority);
            for(String key:List.of("id","code","executor","createdBy","typeId","owner","scheduleType")){Object value=row.get(column(key));if(value!=null)field(facts,key,value);}
            for(String key:List.of("enabled","autoScheduleEnabled"))field(facts,key,truth(row.get(column(key)))?"1":"0");if(tenant!=null)field(facts,"tenantId",tenant);
            execute(authority,(((authority.platform())?"platform.":"tenant.")+"scheduling.task."+("read")),id,facts);
        }
        for(var row:readRows(children,tenant,"SELECT v.id,v.tenant_id,v.chain_id,v.created_by,v.status,v.version_no,v.activated_at,r.code,r.revision chain_revision,r.enabled chain_enabled FROM scheduling_chain_version v JOIN scheduling_chain r ON r.id=v.chain_id AND r.tenant_id <=> v.tenant_id WHERE v.id IN (","v.id","v.tenant_id")){
            String id=row.get("id").toString();if(row.get("activated_at")==null||!Set.of("ACTIVE","ARCHIVED").contains(row.get("status")))throw new AccessDeniedException("Published current-scope fixed child version required");var facts=common(authority);
            for(String key:List.of("id","chainId","createdBy","status","versionNo","code","chainRevision")){Object value=row.get(column(key));if(value!=null)field(facts,key,value);}
            field(facts,"versionId",id);if(row.get("created_by")!=null)field(facts,"versionCreatedBy",row.get("created_by"));field(facts,"chainEnabled",truth(row.get("chain_enabled"))?"1":"0");if(tenant!=null)field(facts,"tenantId",tenant);
            execute(authority,((((authority.platform()))?"platform.":"tenant.")+"scheduling.chain-version."+("read")),id,facts);
        }
    }
    private List<Map<String,Object>> readRows(Set<String> ids,Long tenant,String prefix,String orderColumn,String tenantColumn){
        var requested=new ArrayList<>(ids);requested.sort(Comparator.comparingLong(Long::parseLong));var results=new ArrayList<Map<String,Object>>();
        for(int offset=0;offset<requested.size();offset+=128){var part=requested.subList(offset,Math.min(offset+128,requested.size()));var values=new ArrayList<Object>(part);values.add(tenant);
            var rows=jdbc.queryForList(prefix+String.join(",",Collections.nCopies(part.size(),"?"))+") AND "+tenantColumn+" <=> ? ORDER BY "+orderColumn+" FOR UPDATE",values.toArray());
            if(rows.size()!=part.size())throw new AccessDeniedException("Every referenced object must belong to the current scope");results.addAll(rows);
        }
        return results;
    }
    private HashMap<PolicyModel.Attribute,PolicyModel.Value> common(SchedulingChainGraphAuthorization.Authority authority){var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(authority.actor())));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(authority.recentTotp()));return facts;}
    private void execute(SchedulingChainGraphAuthorization.Authority authority,String point,String id,Map<PolicyModel.Attribute,PolicyModel.Value> facts){var operation=registry.requireExecutionPoint(point);var request=new PolicyModel.Request(Long.toString(authority.actor()),authority.scope(),authority.scope(),operation.action(),operation.resourceType(),true,facts,clock.instant());var snapshot=new PbacExecutionService.Snapshot(id,request,authority.grants(),authority.bundle(),authority.bundle().epoch(),authority.observed(),authority.until());new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,id),()->null);}
    private static void field(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String key,Object value){facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value.toString()));}
    private static String column(String key){return key.replaceAll("([a-z])([A-Z])","$1_$2").toLowerCase(Locale.ROOT);}
    private static boolean truth(Object value){return Boolean.TRUE.equals(value)||value instanceof Number number&&number.intValue()==1;}
}
