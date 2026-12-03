package com.tiny.platform.numbering.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.numbering.api.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Policy filtering precedes pagination; only server-owned SQL is used. */
final class NumberingRuleQueries {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final NumberingRuleTransaction authorization;
    private final ObjectMapper mapper;
    static final String RULES="(SELECT r.id,CONCAT('rule:',r.rule_code) resource_id,r.tenant_id,r.rule_code code,r.status,r.status rule_status,r.lock_version,current_version.version_no current_version,r.created_at,r.updated_at,TRUE row_exists FROM document_number_rule r LEFT JOIN document_number_rule_version current_version ON current_version.tenant_id <=> r.tenant_id AND current_version.id=r.current_version_id WHERE r.tenant_id <=> :tenant) r";
    static final String VERSIONS="(SELECT v.*,CONCAT('version:',r.rule_code,':',v.version_no) resource_id,r.rule_code code,r.status rule_status,r.lock_version,TRUE row_exists FROM document_number_rule r JOIN document_number_rule_version v ON v.tenant_id <=> r.tenant_id AND v.rule_id=r.id WHERE r.tenant_id <=> :tenant) r";
    static final String AUDITS="(SELECT a.*,CAST(a.id AS CHAR) resource_id,a.rule_code code,TRUE row_exists FROM numbering_rule_administration_audit a WHERE a.tenant_id <=> :tenant) r";
    NumberingRuleQueries(DataSource source,NumberingRuleTransaction authorization,ObjectMapper mapper){jdbc=new JdbcTemplate(source);named=new NamedParameterJdbcTemplate(source);this.authorization=authorization;this.mapper=mapper;}
    List<NumberingRuleSummary> rules(int offset,int limit){
        page(offset,limit);return authorization.execute("rule","read",context->{
            var plan=authorization.plan(context,bindings("rule"));var args=args(context,plan);args.put("offset",offset);args.put("limit",limit);
            var rows=named.queryForList("SELECT r.* FROM "+RULES+" WHERE "+plan.predicate()+" ORDER BY r.updated_at DESC,r.id DESC LIMIT :limit OFFSET :offset",args);
            verifyRows(context,"rule","list",rows);
            var result=rows.stream().map(row->new NumberingRuleSummary(text(row,"code"),text(row,"status"),integer(row,"current_version"),
                number(row,"lock_version"),instant(row,"created_at"),instant(row,"updated_at"))).toList();
            bounded(result);authorization.queryAudit(context,"list","query");return result;
        });
    }
    List<NumberingRuleVersionSummary> versions(String code){
        code(code);return authorization.execute("rule","read",context->{
            var plan=authorization.plan(context,bindings("version"));var args=args(context,plan);args.put("code",code);
            var rows=named.queryForList("SELECT r.* FROM "+VERSIONS+" WHERE "+plan.predicate()+" AND BINARY r.code=BINARY :code ORDER BY r.version_no DESC LIMIT 1001",args);
            bounded(rows);verifyRows(context,"version","versions",rows);
            var result=rows.stream().map(row->new NumberingRuleVersionSummary(integer(row,"version_no"),text(row,"status"),number(row,"version_lock"),
                text(row,"pattern"),EncodingMode.valueOf(text(row,"encoding_mode")),instant(row,"published_at"),instant(row,"created_at"),instant(row,"updated_at"))).toList();
            bounded(result);authorization.queryAudit(context,"versions",code);return result;
        });
    }
    List<RuleAdministrationAuditRecord> audits(String code,String action,int limit,long afterId){
        page(0,limit);if(afterId<0)throw new IllegalArgumentException("Positive cursor required");if(code!=null)code(code);
        if(action!=null&&(action.isBlank()||action.length()>64))throw new IllegalArgumentException("Invalid audit action");
        return authorization.execute("audit","read",context->{
            var plan=authorization.plan(context,bindings("audit"));var args=args(context,plan);args.put("limit",limit);args.put("after",afterId);
            String predicate=plan.predicate()+" AND r.id>:after";
            if(code!=null){predicate+=" AND BINARY r.code=BINARY :code";args.put("code",code);}
            if(action!=null){predicate+=" AND BINARY r.action=BINARY :action";args.put("action",action);}
            var rows=named.queryForList("SELECT r.* FROM "+AUDITS+" WHERE "+predicate+" ORDER BY r.id LIMIT :limit",args);
            verifyRows(context,"audit","list",rows);
            var result=rows.stream().map(row->new RuleAdministrationAuditRecord(number(row,"id"),text(row,"code"),integer(row,"version_no"),
                text(row,"action"),text(row,"reason"),text(row,"before_snapshot"),text(row,"after_snapshot"),text(row,"call_entry"),
                text(row,"actor_id"),text(row,"correlation_id"),text(row,"node_id"),instant(row,"created_at"))).toList();
            bounded(result);authorization.queryAudit(context,"list","query");return result;
        });
    }
    /** Lock only the selected identities, then compare current facts before allowing any projection. */
    private void verifyRows(NumberingRuleTransaction.Context context,String kind,String point,List<Map<String,Object>> rows){
        if(rows.isEmpty())return;
        var ids=rows.stream().map(row->number(row,"id")).distinct().sorted().toList();
        String slots=String.join(",",Collections.nCopies(ids.size(),"?"));
        var arguments=new ArrayList<Object>();arguments.add(tenant(context));arguments.addAll(ids);
        String query;
        if(kind.equals("rule"))query="SELECT r.id,CONCAT('rule:',r.rule_code) resource_id,r.tenant_id,r.rule_code code,r.status,r.status rule_status,r.lock_version,current_version.version_no current_version,r.created_at,r.updated_at,TRUE row_exists FROM document_number_rule r LEFT JOIN document_number_rule_version current_version ON current_version.tenant_id <=> r.tenant_id AND current_version.id=r.current_version_id WHERE r.tenant_id <=> ? AND r.id IN ("+slots+") ORDER BY r.id FOR SHARE";
        else if(kind.equals("version")) {
            // Writers take the owning rule before its versions. Preserve the same order here.
            var roots=rows.stream().map(row->number(row,"rule_id")).distinct().sorted().toList();
            var rootArguments=new ArrayList<Object>();rootArguments.add(tenant(context));rootArguments.addAll(roots);
            var locked=jdbc.queryForList("SELECT id FROM document_number_rule WHERE tenant_id <=> ? AND id IN ("+String.join(",",Collections.nCopies(roots.size(),"?"))+") ORDER BY id FOR SHARE",rootArguments.toArray());
            if(locked.size()!=roots.size())throw changed();
            query="SELECT v.*,CONCAT('version:',r.rule_code,':',v.version_no) resource_id,r.rule_code code,r.status rule_status,r.lock_version,TRUE row_exists FROM document_number_rule r JOIN document_number_rule_version v ON v.tenant_id <=> r.tenant_id AND v.rule_id=r.id WHERE r.tenant_id <=> ? AND v.id IN ("+slots+") ORDER BY r.id,v.id FOR SHARE";
        } else if(kind.equals("audit"))query="SELECT a.*,CAST(a.id AS CHAR) resource_id,a.rule_code code,TRUE row_exists FROM numbering_rule_administration_audit a WHERE a.tenant_id <=> ? AND a.id IN ("+slots+") ORDER BY a.id FOR SHARE";
        else throw new IllegalArgumentException("Unknown numbering query");
        var current=jdbc.queryForList(query,arguments.toArray());
        var byId=new HashMap<Long,Map<String,Object>>();current.forEach(row->byId.put(number(row,"id"),row));
        if(current.size()!=ids.size())throw changed();
        for(var row:rows){
            var actual=byId.get(number(row,"id"));if(!row.equals(actual))throw changed();
            authorization.authorize(context,point,text(actual,"resource_id"),facts(actual),Map.of());
        }
    }
    private static org.springframework.dao.OptimisticLockingFailureException changed(){return new org.springframework.dao.OptimisticLockingFailureException("Numbering projection changed while locking selected rows");}
    private static Map<String,Object> facts(Map<String,Object> row){
        var result=new HashMap<String,Object>();
        for(var field:Map.ofEntries(Map.entry("id","resource_id"),Map.entry("code","code"),Map.entry("ownerTenantId","tenant_id"),
                Map.entry("version","version_no"),Map.entry("versionLock","version_lock"),Map.entry("status","status"),Map.entry("ruleStatus","rule_status"),
                Map.entry("lockVersion","lock_version"),Map.entry("currentVersion","current_version"),Map.entry("action","action"),Map.entry("actorId","actor_id"),
                Map.entry("reason","reason"),Map.entry("initialValue","initial_value"),Map.entry("step","step_value"),Map.entry("maxValue","max_value"),
                Map.entry("pattern","pattern"),Map.entry("resetCycle","reset_cycle"),Map.entry("timezone","timezone"),Map.entry("encodingMode","encoding_mode"),
                Map.entry("duplicatePolicy","duplicate_policy"),Map.entry("gapPolicy","gap_policy"),Map.entry("synchronizationPolicy","synchronization_policy")).entrySet())
            if(row.get(field.getValue())!=null)result.put(field.getKey(),row.get(field.getValue()));
        Object flag=row.get("identifier_flag");if(flag instanceof Boolean value)result.put("identifier",value);
        else if(flag instanceof Number value&&(value.longValue()==0||value.longValue()==1))result.put("identifier",value.longValue()==1);
        else if(flag!=null)throw new org.springframework.security.access.AccessDeniedException("Invalid numbering identifier fact");
        return result;
    }
    private static String text(Map<String,Object> row,String key){return Objects.toString(row.get(key),null);}
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private static Integer integer(Map<String,Object> row,String key){return row.get(key)==null?null:((Number)row.get(key)).intValue();}
    private static Instant instant(Map<String,Object> row,String key){Object value=row.get(key);if(value==null)return null;if(value instanceof Timestamp timestamp)return timestamp.toInstant();if(value instanceof java.time.LocalDateTime local)return Timestamp.valueOf(local).toInstant();throw new IllegalArgumentException("Unsupported numbering timestamp type");}
    static String tenant(NumberingRuleTransaction.Context context){return context.tenant()==null?null:context.tenant().toString();}
    private static Map<String,Object> args(NumberingRuleTransaction.Context context,SqlPolicyQueryCompiler.Plan plan){var args=new HashMap<String,Object>(plan.parameters());args.put("tenant",tenant(context));return args;}
    private static SqlPolicyQueryCompiler.Bindings bindings(String kind){var fields=new HashMap<PolicyModel.Attribute,String>();fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),"r.resource_id");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("code"))),"r.code");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("ownerTenantId"))),"r.tenant_id");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("exists"))),"r.row_exists");
        if(kind.equals("audit")){fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("version"))),"r.version_no");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("action"))),"r.action");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("actorId"))),"r.actor_id");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("reason"))),"r.reason");}
        else {fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("status"))),"r.status");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("ruleStatus"))),"r.rule_status");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("lockVersion"))),"r.lock_version");if(kind.equals("rule"))fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("currentVersion"))),"r.current_version");
            else {for(var field:Map.ofEntries(Map.entry("version","version_no"),Map.entry("versionLock","version_lock"),Map.entry("initialValue","initial_value"),Map.entry("step","step_value"),Map.entry("maxValue","max_value"),Map.entry("pattern","pattern"),Map.entry("resetCycle","reset_cycle"),Map.entry("timezone","timezone"),Map.entry("identifier","identifier_flag"),Map.entry("encodingMode","encoding_mode"),Map.entry("duplicatePolicy","duplicate_policy"),Map.entry("gapPolicy","gap_policy"),Map.entry("synchronizationPolicy","synchronization_policy")).entrySet())fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(field.getKey()))),"r."+field.getValue());}}
        return new SqlPolicyQueryCompiler.Bindings("r.tenant_id",fields,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("numbering.audit.list").attributeSchema());}
    void bounded(Object rows){if(rows instanceof Collection<?> list&&list.size()>1000||mapper.writeValueAsBytes(rows).length>1024*1024)throw new IllegalStateException("Numbering projection exceeds budget");}
    static void code(String code){if(code==null||code.isBlank()||code.length()>64||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(code))throw new IllegalArgumentException("Invalid rule code");}
    private static void page(int offset,int limit){if(offset<0||limit<1||limit>200)throw new IllegalArgumentException("Invalid bounded page");}
    private static Instant instant(ResultSet rs,String column)throws SQLException{var value=rs.getTimestamp(column);return value==null?null:value.toInstant();}
}
