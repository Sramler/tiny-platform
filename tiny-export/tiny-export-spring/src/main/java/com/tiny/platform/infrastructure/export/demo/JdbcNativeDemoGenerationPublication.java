package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Every current staged row must satisfy current CREATE row and field rules before visibility changes. */
final class JdbcNativeDemoGenerationPublication {
    private final NamedParameterJdbcTemplate jdbc;
    private final JdbcNativeDemoUsageRows usageRows;
    JdbcNativeDemoGenerationPublication(DataSource source, JdbcNativeDemoUsageRows usageRows) {
        jdbc = new NamedParameterJdbcTemplate(Objects.requireNonNull(source));
        jdbc.getJdbcTemplate().setQueryTimeout(10);
        this.usageRows = Objects.requireNonNull(usageRows);
    }
    void verifyHeld(NativeDemoUsageAuthority.Context context,JdbcNativeDemoGenerationStore.State state){
        if(!state.status().equals("RUNNING")||state.staged()!=state.plan().expectedRows()||state.epoch()<1||context.actor!=state.actor()||!Objects.equals(context.tenant,state.scopeId()))throw rejected();
        var columns=new HashMap<PolicyModel.Attribute,String>();for(String name:List.of("id","departmentId","productCode","status","billable","afterHash"))columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(name))),switch(name){case "id"->"d.id";case "departmentId"->"d.department_id";case "productCode"->"d.product_code";case "status"->"d.status";case "billable"->"d.is_billable";case "afterHash"->"d.pbac_generation_hash";default->throw new IllegalStateException();});columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("tenantId"))),"d.generation_scope_fact");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedRevision"))),"d.generation_proposed_revision");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("beforeHash"))),"d.generation_before_hash");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("selectedCount"))),"d.generation_selected_count");
        var proposed=context.generationCreatePlan(columns,false);var actual=context.generationCreatePlan(columns,true);
        var values=new LinkedHashMap<String,Object>(proposed.parameters());String actualPredicate=actual.predicate();int parameterIndex=0;for(var entry:actual.parameters().entrySet()){String next="actualGeneration_"+(parameterIndex++);actualPredicate=actualPredicate.replaceAll(java.util.regex.Pattern.quote(":"+entry.getKey())+"(?![A-Za-z0-9_])",":"+next);values.put(next,entry.getValue());}
        values.put("generation",state.id().toString());values.put("epoch",state.epoch());values.put("firstId",state.plan().rowId(0));values.put("lastId",state.plan().lastId());if(!context.platformScope)values.put("ownedTenant",context.tenant);
        String scope=context.platformScope?"d.tenant_id IS NULL":"d.tenant_id=:ownedTenant";
        String sql="SELECT COUNT(*) total,MIN(d.id) first_id,MAX(d.id) last_id,COALESCE(SUM(CASE WHEN d.generation_lease_token=:epoch AND d.id BETWEEN :firstId AND :lastId AND d.pbac_revision=1 AND d.pbac_generation_hash IS NOT NULL AND "+scope+" AND ("+proposed.predicate()+") AND ("+actualPredicate+") THEN 1 ELSE 0 END),0) eligible FROM (SELECT r.*,CAST(0 AS CHAR) generation_initial_revision,CAST(1 AS CHAR) generation_proposed_revision,'ABSENT' generation_before_hash,1 generation_selected_count,CASE WHEN r.tenant_id IS NULL THEN 'PLATFORM' ELSE CAST(r.tenant_id AS CHAR) END generation_scope_fact FROM demo_export_usage r WHERE r.generation_id=:generation FOR SHARE) d FOR SHARE";
        var rows=jdbc.queryForList(sql,values);if(rows.size()!=1)throw rejected();var proof=rows.getFirst();if(number(proof,"total")!=state.plan().expectedRows()||number(proof,"eligible")!=state.plan().expectedRows()||number(proof,"first_id")!=state.plan().rowId(0)||number(proof,"last_id")!=state.plan().lastId())throw rejected();context.guard(proposed.validUntil());context.guard(actual.validUntil());
        var fields=context.generationFieldCheck();long[] inspected={0};
        // The aggregate above protects structure and row policy. Re-read only this held
        // generation's current facts, streaming one result set rather than issuing per-row SQL.
        // Unchanged original proofs do not imply the same source still contributes its fields.
        jdbc.query("SELECT " + JdbcNativeDemoUsageRows.SELECT + ",d.pbac_generation_hash"
                +" FROM demo_export_usage d WHERE generation_id=:generation ORDER BY id FOR SHARE",values,(RowCallbackHandler)row->{
            long position = inspected[0];
            if (position >= state.plan().expectedRows()) throw rejected();
            var current = usageRows.readRow(row);
            String expectedHash = usageRows.definitionHash(state.plan().definition(position));
            if (current.id() != state.plan().rowId(position) || !Objects.equals(current.tenant(), context.tenant)
                    || current.revision() != 1 || !state.id().equals(current.generationId())
                    || !Objects.equals(current.leaseToken(), state.epoch())
                    || !expectedHash.equals(current.sourceHash())
                    || !expectedHash.equals(row.getString("pbac_generation_hash"))) throw rejected();
            fields.accept(phases(row));inspected[0]++;
        });
        if(inspected[0]!=state.plan().expectedRows())throw rejected();
    }
    private static List<Map<PolicyModel.Attribute,PolicyModel.Value>> phases(ResultSet row)throws SQLException{
        var proposed=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
        text(proposed,"id",Long.toString(row.getLong("id")));Long tenant=row.getObject("tenant_id",Long.class);
        text(proposed,"tenantId",tenant==null?"PLATFORM":tenant.toString());
        text(proposed,"revision","0");text(proposed,"proposedRevision","1");text(proposed,"beforeHash","ABSENT");
        String hash=row.getString("pbac_generation_hash");if(hash==null||!hash.matches("[0-9a-f]{64}"))throw rejected();
        text(proposed,"afterHash",hash);
        for(var column:Map.of("departmentId","department_id","productCode","product_code","status","status").entrySet()){
            String value=row.getString(column.getValue());if(value!=null)text(proposed,column.getKey(),value);
        }
        boolean billable=row.getBoolean("is_billable");if(row.wasNull())throw rejected();
        proposed.put(attribute("billable"),new PolicyModel.Flag(billable));
        proposed.put(attribute("selectedCount"),new PolicyModel.IntegerValue(1));
        var actual=new HashMap<>(proposed);text(actual,"revision",Long.toString(row.getLong("pbac_revision")));
        return List.of(Map.copyOf(proposed),Map.copyOf(actual));
    }
    private static PolicyModel.Attribute attribute(String name){return new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,name);}
    private static void text(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String name,String value){facts.put(attribute(name),new PolicyModel.Text(value));}
    private static long number(Map<String,Object> row,String name){Object value=row.get(name);if(!(value instanceof Number number))throw rejected();return number.longValue();}
    private static AccessDeniedException rejected(){return new AccessDeniedException("Every original generated row requires current proposed and actual CREATE authority");}
}
