package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Checks the immutable server plan before visibility changes, with CREATE checks for legacy and tenant tasks. */
final class JdbcNativeDemoGenerationPublication {
    private static final int VERIFY_PAGE_SIZE = 512;
    private final NamedParameterJdbcTemplate jdbc;
    private final JdbcNativeDemoUsageRows usageRows;
    JdbcNativeDemoGenerationPublication(DataSource source, JdbcNativeDemoUsageRows usageRows) {
        jdbc = new NamedParameterJdbcTemplate(Objects.requireNonNull(source));
        jdbc.getJdbcTemplate().setQueryTimeout(10);
        this.usageRows = Objects.requireNonNull(usageRows);
    }
    void verifyHeld(NativeDemoUsageAuthority.Context context,JdbcNativeDemoGenerationStore.State state){
        if(!state.status().equals("RUNNING")||state.staged()!=state.plan().expectedRows()||state.epoch()<1||context.actor!=state.actor()||!Objects.equals(context.tenant,state.scopeId()))throw rejected();
        var values = new LinkedHashMap<String,Object>();
        values.put("generation",state.id().toString());
        values.put("epoch",state.epoch());
        var fields = state.generateOnly() ? null : verifyCreatePolicy(context,state,values);
        if(state.generateOnly()){
            Long total = jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=:generation FOR SHARE",
                    values, Long.class);
            if(total==null||total!=state.plan().expectedRows())throw rejected();
        }
        long[] inspected = {0};
        // MySQL can buffer a whole result set. Bound the full-width reads while the
        // aggregate and every page remain fenced in the same publication transaction.
        String pageSql = "SELECT " + JdbcNativeDemoUsageRows.SELECT + ",d.pbac_generation_hash"
                + " FROM demo_export_usage d WHERE generation_id=:generation AND generation_lease_token=:epoch"
                + " AND id BETWEEN :pageFirst AND :pageLast ORDER BY id FOR SHARE";
        while (inspected[0] < state.plan().expectedRows()) {
            long end = Math.min(inspected[0] + VERIFY_PAGE_SIZE, state.plan().expectedRows());
            values.put("pageFirst", state.plan().rowId(inspected[0]));
            values.put("pageLast", state.plan().rowId(end - 1));
            jdbc.query(pageSql, values, (RowCallbackHandler) row -> {
                long position = inspected[0];
                if (position >= end) throw rejected();
                var current = usageRows.readRow(row);
                if (current.id() != state.plan().rowId(position) || !Objects.equals(current.tenant(), context.tenant)
                        || current.revision() != 1 || !state.id().equals(current.generationId())
                        || !Objects.equals(current.leaseToken(), state.epoch())
                        || !current.definition().values().equals(state.plan().definition(position).values())
                        || !current.sourceHash().equals(row.getString("pbac_generation_hash"))) throw rejected();
                if(fields!=null)fields.accept(phases(current));
                inspected[0]++;
            });
            if (inspected[0] != end) throw rejected();
        }
    }
    void clearPreviousHeld(NativeDemoUsageAuthority.Context context, JdbcNativeDemoGenerationStore.State state) {
        if (!state.plan().clearExisting()) return;
        if (!context.platformScope || !state.generateOnly() || context.actor != state.actor()) throw rejected();
        jdbc.update("""
                DELETE d FROM demo_export_usage d
                JOIN native_demo_usage_generation g ON g.id = d.generation_id
                WHERE g.scope_key = 'PLATFORM' AND g.subject_id = :actor
                  AND g.status = 'PUBLISHED' AND g.definition_hash = :definition
                  AND g.last_row_id < :firstNewRow AND d.id BETWEEN g.first_row_id AND g.last_row_id
                  AND d.tenant_id IS NULL AND d.pbac_revision = 1
                  AND d.generation_lease_token = g.lease_token
                """, Map.of("actor", state.actor(), "definition", NativeDemoGenerationPlan.GENERATE_ONLY_DEFINITION_HASH,
                "firstNewRow", state.plan().rowId(0)));
    }
    private java.util.function.Consumer<List<Map<PolicyModel.Attribute,PolicyModel.Value>>> verifyCreatePolicy(
            NativeDemoUsageAuthority.Context context,JdbcNativeDemoGenerationStore.State state,Map<String,Object> values) {
        var columns=new HashMap<PolicyModel.Attribute,String>();for(String name:List.of("id","departmentId","productCode","status","billable","afterHash"))columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(name))),switch(name){case "id"->"d.id";case "departmentId"->"d.department_id";case "productCode"->"d.product_code";case "status"->"d.status";case "billable"->"d.is_billable";case "afterHash"->"d.pbac_generation_hash";default->throw new IllegalStateException();});columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("tenantId"))),"d.generation_scope_fact");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedRevision"))),"d.generation_proposed_revision");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("beforeHash"))),"d.generation_before_hash");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("selectedCount"))),"d.generation_selected_count");
        var proposed=context.generationCreatePlan(columns,false);var actual=context.generationCreatePlan(columns,true);
        values.putAll(proposed.parameters());String actualPredicate=actual.predicate();int parameterIndex=0;for(var entry:actual.parameters().entrySet()){String next="actualGeneration_"+(parameterIndex++);actualPredicate=actualPredicate.replaceAll(java.util.regex.Pattern.quote(":"+entry.getKey())+"(?![A-Za-z0-9_])",":"+next);values.put(next,entry.getValue());}
        values.put("generation",state.id().toString());values.put("epoch",state.epoch());values.put("firstId",state.plan().rowId(0));values.put("lastId",state.plan().lastId());if(!context.platformScope)values.put("ownedTenant",context.tenant);
        String scope=context.platformScope?"d.tenant_id IS NULL":"d.tenant_id=:ownedTenant";
        String sql="SELECT COUNT(*) total,MIN(d.id) first_id,MAX(d.id) last_id,COALESCE(SUM(CASE WHEN d.generation_lease_token=:epoch AND d.id BETWEEN :firstId AND :lastId AND d.pbac_revision=1 AND d.pbac_generation_hash IS NOT NULL AND "+scope+" AND ("+proposed.predicate()+") AND ("+actualPredicate+") THEN 1 ELSE 0 END),0) eligible FROM (SELECT r.*,CAST(0 AS CHAR) generation_initial_revision,CAST(1 AS CHAR) generation_proposed_revision,'ABSENT' generation_before_hash,1 generation_selected_count,CASE WHEN r.tenant_id IS NULL THEN 'PLATFORM' ELSE CAST(r.tenant_id AS CHAR) END generation_scope_fact FROM demo_export_usage r WHERE r.generation_id=:generation FOR SHARE) d FOR SHARE";
        var rows=jdbc.queryForList(sql,values);if(rows.size()!=1)throw rejected();var proof=rows.getFirst();if(number(proof,"total")!=state.plan().expectedRows()||number(proof,"eligible")!=state.plan().expectedRows()||number(proof,"first_id")!=state.plan().rowId(0)||number(proof,"last_id")!=state.plan().lastId())throw rejected();context.guard(proposed.validUntil());context.guard(actual.validUntil());
        return context.generationFieldCheck();
    }
    private static List<Map<PolicyModel.Attribute,PolicyModel.Value>> phases(JdbcNativeDemoUsageRows.RowState row){
        var proposed=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
        text(proposed,"id",Long.toString(row.id()));Long tenant=row.tenant();
        text(proposed,"tenantId",tenant==null?"PLATFORM":tenant.toString());
        text(proposed,"revision","0");text(proposed,"proposedRevision","1");text(proposed,"beforeHash","ABSENT");
        text(proposed,"afterHash",row.sourceHash());
        var values = row.definition().values();
        for (String name : List.of("departmentId", "productCode", "status")) {
            if (values.get(name) instanceof String value) text(proposed, name, value);
        }
        if (!(values.get("billable") instanceof Boolean billable)) throw rejected();
        proposed.put(attribute("billable"),new PolicyModel.Flag(billable));
        proposed.put(attribute("selectedCount"),new PolicyModel.IntegerValue(1));
        var actual=new HashMap<>(proposed);text(actual,"revision",Long.toString(row.revision()));
        return List.of(Map.copyOf(proposed),Map.copyOf(actual));
    }
    private static PolicyModel.Attribute attribute(String name){return new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,name);}
    private static void text(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String name,String value){facts.put(attribute(name),new PolicyModel.Text(value));}
    private static long number(Map<String,Object> row,String name){Object value=row.get(name);if(!(value instanceof Number number))throw rejected();return number.longValue();}
    private static AccessDeniedException rejected(){return new AccessDeniedException("Every original generated row requires current proposed and actual CREATE authority");}
}
