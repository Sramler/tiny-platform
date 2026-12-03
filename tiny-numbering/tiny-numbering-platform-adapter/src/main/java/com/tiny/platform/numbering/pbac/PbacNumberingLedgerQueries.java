package com.tiny.platform.numbering.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.numbering.api.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

/** Bounded tenant ledger queries apply the same policy before SQL pagination and row projection. */
public final class PbacNumberingLedgerQueries implements NumberingLedgerFacade {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcTenantRoleGrantFence sources;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ZoneId zone;
    private final ObjectMapper mapper;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    public PbacNumberingLedgerQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,Clock clock,ZoneId zone,ObjectMapper mapper,Consumer<PbacExecutionService.AuditRecord> audit){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        sources=new JdbcTenantRoleGrantFence(source,zone,clock);this.releases=releases;this.registry=registry;this.clock=clock;this.zone=zone;this.mapper=mapper;this.audit=audit;
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    private record Filters(String rule,String status,String number,String businessType,String businessId,Instant from,Instant to) {
        Filters {rule=text(rule,64);status=text(status,32);number=text(number,128);businessType=text(businessType,64);businessId=text(businessId,128);if(from!=null&&to!=null&&!from.isBefore(to))throw new IllegalArgumentException("Ordered time range required");}
    }
    @Override public List<NumberAllocationRecord> listAllocations(String rule,String status,String number,String businessType,String businessId,Instant from,Instant to,int limit,long after){
        return query("list",new Filters(rule,status,number,businessType,businessId,from,to),limit,after,null,rows->rows.stream().map(this::allocation).toList());
    }
    @Override public List<NumberAllocationHistoryRecord> listHistory(long allocation){
        if(allocation<=0)throw new IllegalArgumentException("Positive allocation required");
        return query("history",new Filters(null,null,null,null,null,null,null),10000,0,allocation,rows->rows.stream().map(row->new NumberAllocationHistoryRecord(number(row,"id"),number(row,"allocationId"),string(row,"sourceStatus"),string(row,"targetStatus"),string(row,"requestId"),string(row,"reason"),instant(row,"createdAt"))).toList());
    }
    @Override public List<SequenceStateRecord> listSequenceStates(String rule,int limit,long after){
        return query("sequences",new Filters(rule,null,null,null,null,null,null),limit,after,null,rows->rows.stream().map(row->new SequenceStateRecord(number(row,"id"),string(row,"namespace"),string(row,"ruleCode"),string(row,"periodKey"),string(row,"partitionKey"),number(row,"currentValue"),number(row,"version"),instant(row,"updatedAt"))).toList());
    }
    @Override public String exportAllocations(String rule,String status,String number,String businessType,String businessId,Instant from,Instant to){
        return query("export",new Filters(rule,status,number,businessType,businessId,from,to),10000,0,null,rows->{
            StringBuilder csv=new StringBuilder("allocationId,number,ruleCode,ruleVersion,sequence,status,sourceType,businessType,businessId,requestId,callEntry,actorId,correlationId,nodeId,createdAt,boundAt,terminalAt,terminalReason\n");
            for(var row:rows){var value=allocation(row);appendCsv(csv,value.allocationId(),value.documentNumber(),value.ruleCode(),value.ruleVersion(),value.sequenceValue(),value.status(),value.sourceType(),value.businessType(),value.businessId(),value.requestId(),value.callEntry(),value.actorId(),value.correlationId(),value.nodeId(),value.createdAt(),value.boundAt(),value.terminalAt(),value.terminalReason());}
            return csv.toString();
        });
    }
    private <T>T query(String operation,Filters filters,int limit,long after,Long allocationId,Function<List<Map<String,Object>>,T> projection){
        boolean bulk=operation.equals("history")||operation.equals("export"),sequences=operation.equals("sequences");
        if(limit<1||limit>(bulk?10000:200)||after<0)throw new IllegalArgumentException("Bounded ledger page required");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Ledger query must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=ActiveTenantResponseSupport.resolveActiveTenantId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveTenantId())||!tenant.equals(TenantContext.getActiveScopeId()))throw new AccessDeniedException("Exact tenant ledger scope required");
        String action=((registry).requireExecutionPoints(switch(String.valueOf((operation))){case "export" -> Set.of("numbering.ledger.export"); case "list" -> Set.of("numbering.ledger.list"); case "sequences" -> Set.of("numbering.ledger.sequences"); case "history" -> Set.of("numbering.ledger.history"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),resource=(switch((operation)){case "history"->"numbering-allocation-history";case "sequences"->"numbering-sequence";default->"numbering-allocation";}),point=("numbering.ledger."+(operation));
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();var compiled=release.compile(registry,Set.of());return sources.execute(actor,tenant,action,authority->{
            Instant now=clock.instant(),until=authority.validUntil();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());
            var subject=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));
            var request=new PolicyModel.Request(actor.toString(),scope,scope,action,resource,true,subject,now);
            var grants=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"tenant-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,action,grants,release.policies()))throw new AccessDeniedException("Current ledger policy required");
            lock(sequences?"sequence_state":"document_number_allocation",tenant);
            if(operation.equals("history"))lock("document_number_allocation_history",tenant);
            Runnable fresh=()->{if(clock.instant().isBefore(now)||!clock.instant().isBefore(until))throw new AccessDeniedException("Ledger proof expired");};
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
            var fields=columns(operation);var bindings=new LinkedHashMap<PolicyModel.Attribute,String>();
            fields.keySet().forEach(name->{if(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("numbering.ledger.list").attributeSchema().attributes().containsKey((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(name)))))bindings.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(name))),"r."+name.toLowerCase(Locale.ROOT));});
            var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),new SqlPolicyQueryCompiler.Bindings("r.ownertenantid",bindings,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("numbering.ledger.list").attributeSchema()),until);
            String source=sequences?"sequence_state a":operation.equals("history")?"document_number_allocation_history h JOIN document_number_allocation a ON a.id=h.allocation_id AND a.tenant_id=h.tenant_id":"document_number_allocation a";
            String select=fields.entrySet().stream().map(entry->entry.getValue()+" AS "+entry.getKey().toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.joining(","));
            String where=" FROM (SELECT "+select+" FROM "+source+") r WHERE r.ownerTenantId=:owner AND r.id>:after AND ("+plan.predicate()+") AND (:rule IS NULL OR BINARY r.ruleCode=BINARY :rule)";
            var params=new HashMap<String,Object>(plan.parameters());params.put("owner",tenant.toString());params.put("after",after);params.put("rule",filters.rule());params.put("limit",bulk?limit+1:limit);
            if(operation.equals("history")){where+=" AND r.allocationId=:allocation";params.put("allocation",allocationId);}
            else if(!sequences){
                where+=" AND (:status IS NULL OR BINARY r.status=BINARY :status) AND (:number IS NULL OR LOCATE(:number,r.documentNumber)>0) AND (:businessType IS NULL OR BINARY r.businessType=BINARY :businessType) AND (:businessId IS NULL OR BINARY r.businessId=BINARY :businessId) AND (:fromTime IS NULL OR r.createdAt>=:fromTime) AND (:toTime IS NULL OR r.createdAt<:toTime)";
                params.put("status",filters.status());params.put("number",filters.number());params.put("businessType",filters.businessType());params.put("businessId",filters.businessId());params.put("fromTime",filters.from()==null?null:LocalDateTime.ofInstant(filters.from(),zone));params.put("toTime",filters.to()==null?null:LocalDateTime.ofInstant(filters.to(),zone));
            }
            var rows=named.queryForList("SELECT r.*"+where+" ORDER BY r.id LIMIT :limit",params);if(rows.size()>limit)throw new AccessDeniedException("Ledger response row budget exceeded");
            for(var row:rows){var facts=new HashMap<>(subject);bindings.keySet().forEach(attribute->{Object value=row.get(attribute.name());if(value==null)return;var type=com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("numbering.ledger.list").attributeSchema().attributes().get(attribute);if(type==AttributeSchema.Type.INTEGER)facts.put(attribute,new PolicyModel.IntegerValue(((Number)value).longValue()));else if(!value.toString().isBlank())facts.put(attribute,new PolicyModel.Text(value.toString()));});
                String target=row.get("id").toString();var rowRequest=new PolicyModel.Request(actor.toString(),scope,scope,action,resource,true,facts,clock.instant());var snapshot=new PbacExecutionService.Snapshot(target,rowRequest,grants,compiled,release.epoch(),now,until);
                new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,target),()->null);
            }
            T result=projection.apply(rows);if(mapper.writeValueAsBytes(result).length>1_048_576)throw new AccessDeniedException("Ledger response byte budget exceeded");
            audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,"query"),actor.toString(),scope,new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));fresh.run();return result;
        });});}catch(JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current ledger source required",denied);}
    }
    private void lock(String table,long tenant){if(jdbc.queryForList("SELECT id FROM "+table+" WHERE tenant_id=? ORDER BY id LIMIT 10001 FOR SHARE",Long.toString(tenant)).size()>10000)throw new AccessDeniedException("Ledger fact budget exceeded");}
    private static Map<String,String> columns(String operation){
        var result=new LinkedHashMap<String,String>();result.put("id",operation.equals("history")?"h.id":"a.id");result.put("ownerTenantId","a.tenant_id");
        if(operation.equals("sequences")){Map.of("namespace","namespace","ruleCode","sequence_key","periodKey","period_key","partitionKey","partition_key","currentValue","current_value","version","version","updatedAt","updated_at").forEach((key,column)->result.put(key,"a."+column));return result;}
        Map.ofEntries(Map.entry("ruleCode","rule_code"),Map.entry("ruleVersion","rule_version"),Map.entry("documentNumber","document_number"),Map.entry("sequenceValue","sequence_value"),Map.entry("periodKey","period_key"),Map.entry("partitionKey","partition_key"),Map.entry("sourceType","source_type"),Map.entry("status","status"),Map.entry("businessType","business_type"),Map.entry("businessId","business_id")).forEach((key,column)->result.put(key,"a."+column));
        if(operation.equals("history")){result.put("allocationId","a.id");Map.of("sourceStatus","source_status","targetStatus","target_status","requestId","request_id","reason","reason","createdAt","created_at").forEach((key,column)->result.put(key,"h."+column));}
        else Map.of("requestId","request_id","callEntry","call_entry","actorId","actor_id","correlationId","correlation_id","nodeId","node_id","createdAt","created_at","boundAt","bound_at","terminalAt","terminal_at","terminalReason","terminal_reason").forEach((key,column)->result.put(key,"a."+column));
        return result;
    }
    private NumberAllocationRecord allocation(Map<String,Object> r){return new NumberAllocationRecord(number(r,"id"),string(r,"ruleCode"),Math.toIntExact(number(r,"ruleVersion")),string(r,"documentNumber"),number(r,"sequenceValue"),string(r,"periodKey"),string(r,"partitionKey"),string(r,"sourceType"),string(r,"status"),string(r,"businessType"),string(r,"businessId"),string(r,"requestId"),string(r,"callEntry"),string(r,"actorId"),string(r,"correlationId"),string(r,"nodeId"),instant(r,"createdAt"),instant(r,"boundAt"),instant(r,"terminalAt"),string(r,"terminalReason"));}
    private Instant instant(Map<String,Object> row,String key){Object value=row.get(key);return value==null?null:(value instanceof LocalDateTime time?time:((java.sql.Timestamp)value).toLocalDateTime()).atZone(zone).toInstant();}
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private static String string(Map<String,Object> row,String key){return Objects.toString(row.get(key),null);}
    private static String text(String value,int limit){if(value==null||value.isBlank())return null;if(value.length()>limit||!value.equals(value.trim())||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Canonical bounded ledger filter required");return value;}
    private static void appendCsv(StringBuilder out,Object... values){for(int i=0;i<values.length;i++){if(i>0)out.append(',');String value=Objects.toString(values[i],"");if(!value.isEmpty()&&"=+-@\t\r".indexOf(value.charAt(0))>=0)value="'"+value;out.append('"').append(value.replace("\"","\"\"")).append('"');}out.append('\n');}
}
