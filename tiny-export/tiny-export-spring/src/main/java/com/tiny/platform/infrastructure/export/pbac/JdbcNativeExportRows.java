package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Package-private data kernel; the native coordinator owns all source/lease/PDP fencing around calls. */
final class JdbcNativeExportRows {
    record Row(long id,long revision,Instant validUntil,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Map<String,Object> selected) {
        Row(long id,long revision,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Map<String,Object> selected){this(id,revision,Instant.MAX,facts,selected);}
        Row {Objects.requireNonNull(validUntil);facts=Map.copyOf(facts);selected=Collections.unmodifiableMap(new LinkedHashMap<>(selected));}
    }
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;private final ZoneId storedZone;
    JdbcNativeExportRows(DataSource source,Clock clock,ZoneId storedZone){jdbc=new NamedParameterJdbcTemplate(source);jdbc.getJdbcTemplate().setQueryTimeout(10);this.clock=clock;this.storedZone=storedZone;}
    long countForBudget(NativeExportDatasetCatalog.Definition definition, NativeExportRequest.Sheet sheet, Long scope,
            SqlPolicyQueryCompiler.Plan plan, int requestedPageSize) {
        return budgetCounts().countForSheet(definition, sheet, scope, plan, requestedPageSize);
    }

    BudgetCounts budgetCounts() {
        transaction();
        return new BudgetCounts();
    }

    private record CountQuery(String sql, Map<String, Object> parameters) {}

    /** Reuse the locked cardinality when worksheet page windows share the same authorized row query. */
    final class BudgetCounts {
        private final TransactionSynchronization owner = new TransactionSynchronization() {};
        private final Map<CountQuery, Long> counts = new HashMap<>();

        private BudgetCounts() {
            TransactionSynchronizationManager.registerSynchronization(owner);
        }

        long countForSheet(NativeExportDatasetCatalog.Definition definition, NativeExportRequest.Sheet sheet, Long scope,
                SqlPolicyQueryCompiler.Plan plan, int requestedPageSize) {
            transaction();
            if (!TransactionSynchronizationManager.getSynchronizations().contains(owner)) {
                throw new IllegalStateException("Export counts require their owning transaction");
            }
            definition.validate(sheet);
            Instant now = clock.instant();
            plan.requireFresh(now);
            var parameters = new HashMap<>(plan.parameters());
            parameters.put("nativeScopeId", scope);
            var where = new StringBuilder("(").append(plan.predicate()).append(")");
            applyFilters(definition, sheet, where, parameters);
            String sql = "SELECT COUNT(*) FROM " + definition.from() + " WHERE " + where + " FOR SHARE";
            if (sql.contains(":nativeObserved")) {
                parameters.put("nativeObserved", LocalDateTime.ofInstant(now, storedZone));
            }
            long count = counts.computeIfAbsent(new CountQuery(sql, Collections.unmodifiableMap(parameters)), query -> {
                Long actual = jdbc.queryForObject(query.sql(), query.parameters(), Long.class);
                if (actual == null || actual < 0) throw new IllegalStateException("Actual export selection count required");
                return actual;
            });
            plan.requireFresh(clock.instant());
            if (!"page".equals(sheet.filters().get("__mode"))) return count;
            long page = exactInteger(sheet.filters().get("__page"), 1);
            long size = exactInteger(sheet.filters().get("__pageSize"), requestedPageSize);
            if (page < 1 || size < 1 || size > 10000) {
                throw new IllegalArgumentException("Bounded exact page selection required");
            }
            long offset = Math.multiplyExact(page - 1, size);
            return Math.min(size, Math.max(0, count - offset));
        }
    }
    private static long exactInteger(Object value,long fallback){if(value==null)return fallback;if(!(value instanceof Number number))throw new IllegalArgumentException("Exact integer page selection required");return new java.math.BigDecimal(number.toString()).longValueExact();}
    List<Row> page(NativeExportDatasetCatalog.Definition definition,NativeExportRequest.Sheet sheet,Long scope,
            SqlPolicyQueryCompiler.Plan plan,Long after,int count,long offset){
        transaction();definition.validate(sheet);plan.requireFresh(clock.instant());
        if(count<1 || count>NativeExportRowIterator.GENERATION_BATCH_ROWS || offset<0 || offset>1000000)throw new IllegalArgumentException("Bounded export chunk required");
        var parameters=new HashMap<>(plan.parameters());parameters.put("nativeScopeId",scope);parameters.put("nativeObserved",LocalDateTime.ofInstant(clock.instant(),storedZone));parameters.put("nativeLimit",count);parameters.put("nativeOffset",offset);
        StringBuilder where=new StringBuilder("(").append(plan.predicate()).append(")");
        if(after!=null){if(after<1)throw new IllegalArgumentException("Canonical row cursor required");where.append(" AND ").append(definition.rowIdColumn()).append("<:nativeAfter");parameters.put("nativeAfter",after);}
        applyFilters(definition,sheet,where,parameters);
        var attributes=definition.factColumns().keySet().stream().sorted(Comparator.comparing(a->a.namespace()+":"+a.name())).toList();
        String projection=projection(definition,sheet,attributes);
        String sql="SELECT "+projection+" FROM "+definition.from()+" WHERE "+where+" ORDER BY "+definition.rowIdColumn()+" DESC LIMIT :nativeLimit OFFSET :nativeOffset FOR SHARE";
        var result=jdbc.query(sql,parameters,(rs,n)->map(rs,definition,sheet,attributes,((LocalDateTime)parameters.get("nativeObserved")).atZone(storedZone).toInstant()));plan.requireFresh(clock.instant());return revisions(definition,scope,result);
    }
    List<Row> exact(NativeExportDatasetCatalog.Definition definition,NativeExportRequest.Sheet sheet,Long scope,
            SqlPolicyQueryCompiler.Plan plan,List<Long> ids){
        transaction();definition.validate(sheet);plan.requireFresh(clock.instant());
        if(ids.isEmpty() || ids.size()>256 || ids.stream().anyMatch(id->id==null || id<1) || new HashSet<>(ids).size()!=ids.size())throw new IllegalArgumentException("Bounded unique manifest references required");
        var parameters=new HashMap<>(plan.parameters());parameters.put("nativeScopeId",scope);parameters.put("nativeObserved",LocalDateTime.ofInstant(clock.instant(),storedZone));parameters.put("nativeIds",List.copyOf(ids));
        var attributes=definition.factColumns().keySet().stream().sorted(Comparator.comparing(a->a.namespace()+":"+a.name())).toList();
        String sql="SELECT "+projection(definition,sheet,attributes)+" FROM "+definition.from()+" WHERE ("+plan.predicate()+") AND "+definition.rowIdColumn()+" IN (:nativeIds) ORDER BY "+definition.rowIdColumn()+" DESC FOR SHARE";
        var result=jdbc.query(sql,parameters,(rs,n)->map(rs,definition,sheet,attributes,((LocalDateTime)parameters.get("nativeObserved")).atZone(storedZone).toInstant()));plan.requireFresh(clock.instant());return revisions(definition,scope,result);
    }
    record CapturedAggregate(long rows,Instant validUntil) {}
    /** Aggregate current-row PEP over immutable captured references; unchanged epochs preserve already-validated typed facts/digests. */
    CapturedAggregate authorizedUnchangedManifestAggregate(NativeExportDatasetCatalog.Definition definition,NativeExportRequest.Sheet sheet,Long scope,SqlPolicyQueryCompiler.Plan plan,UUID job,int sheetNumber){
        transaction();definition.validate(sheet);plan.requireFresh(clock.instant());if(sheetNumber<0||sheetNumber>=32)throw new IllegalArgumentException("Exact captured sheet required");
        var parameters=new HashMap<>(plan.parameters());parameters.put("nativeScopeId",scope);parameters.put("nativeObserved",LocalDateTime.ofInstant(clock.instant(),storedZone));parameters.put("nativeJob",job.toString());parameters.put("nativeSheet",sheetNumber);parameters.put("nativeDataset",definition.key());parameters.put("nativeScopeKey",scope==null?"PLATFORM":"TENANT:"+scope);
        var where=new StringBuilder("(").append(plan.predicate()).append(")");applyFilters(definition,sheet,where,parameters);
        String sql="SELECT COUNT(*),MIN(captured.row_valid_until) FROM "+definition.from()+" JOIN pbac_export_manifest captured ON captured.job_id=:nativeJob AND captured.sheet_no=:nativeSheet AND captured.row_id="+definition.rowIdColumn()+" JOIN pbac_export_row_revision generation ON generation.dataset=:nativeDataset AND generation.scope_key=:nativeScopeKey AND generation.row_id=captured.row_id AND generation.revision=captured.row_revision AND generation.present=TRUE WHERE "+where;
        var aggregate=jdbc.query(sql,parameters,(rs,n)->{long count=rs.getLong(1);LocalDateTime bound=rs.getObject(2,LocalDateTime.class);return new CapturedAggregate(count,bound==null?Instant.MAX:bound.atZone(storedZone).toInstant());});plan.requireFresh(clock.instant());if(aggregate.size()!=1||aggregate.getFirst().rows()<0)throw new IllegalStateException("Exact current captured-row count required");
        if(!clock.instant().isBefore(aggregate.getFirst().validUntil()))throw new IllegalStateException("Captured row time boundary reached");return aggregate.getFirst();
    }
    long authorizedUnchangedManifestRows(NativeExportDatasetCatalog.Definition definition,NativeExportRequest.Sheet sheet,Long scope,SqlPolicyQueryCompiler.Plan plan,UUID job,int sheetNumber){
        return authorizedUnchangedManifestAggregate(definition,sheet,scope,plan,job,sheetNumber).rows();
    }
    private static String projection(NativeExportDatasetCatalog.Definition definition,NativeExportRequest.Sheet sheet,List<PolicyModel.Attribute> attributes){
        var columns=new ArrayList<String>();columns.add(definition.rowIdColumn()+" AS native_row_id");
        if(definition.key().equals("user")){columns.add("p.user_id AS native_profile_id");if(definition.fields().containsKey("membershipId")){columns.add("m.joined_at AS native_joined_at");columns.add("m.left_at AS native_left_at");}}
        for(int n=0;n<attributes.size();n++)columns.add(definition.factColumns().get(attributes.get(n))+" AS native_fact_"+n);
        for(int n=0;n<sheet.fields().size();n++)columns.add(definition.fields().get(sheet.fields().get(n))+" AS native_value_"+n);
        return String.join(",",columns);
    }
    private Row map(ResultSet rs,NativeExportDatasetCatalog.Definition definition,NativeExportRequest.Sheet sheet,List<PolicyModel.Attribute> attributes,Instant observed)throws SQLException{
        long id=rs.getLong("native_row_id");if(rs.wasNull() || id<1)throw new IllegalArgumentException("Stable export row identity required");
        var facts=new LinkedHashMap<PolicyModel.Attribute,PolicyModel.Value>();
        for(int n=0;n<attributes.size();n++){
            var attribute=attributes.get(n);Object raw=rs.getObject("native_fact_"+n);if(raw==null)continue;
            var type=definition.schema().attributes().get(attribute);PolicyModel.Value value;
            if(type==AttributeSchema.Type.FLAG){
                if(raw instanceof Boolean flag)value=new PolicyModel.Flag(flag);
                else if(raw instanceof Number number && binary(number))value=new PolicyModel.Flag(new BigDecimal(number.toString()).intValueExact()==1);
                else throw new IllegalArgumentException("Canonical Boolean dataset fact required");
            }else if(type==AttributeSchema.Type.INTEGER)value=new PolicyModel.IntegerValue(new BigDecimal(raw.toString()).longValueExact());
            else{String text=raw.toString();if(text.isBlank() || !text.equals(text.strip()))continue;value=new PolicyModel.Text(text);}
            facts.put(attribute,value);
        }
        if(definition.key().equals("user") && (definition.fields().containsKey("membershipId") || sheet.fields().stream().anyMatch(Set.of("displayName","email","phone")::contains))) {
            rs.getLong("native_profile_id");if(rs.wasNull())throw new IllegalStateException("Selected native scope profile is absent");
        }
        var selected=new LinkedHashMap<String,Object>();long bytes=0;
        for(int n=0;n<sheet.fields().size();n++){
            Object entry=value(definition.key(),sheet.fields().get(n),selectedValue(rs,"native_value_"+n));
            bytes+=entry==null?4:entry.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            if(bytes>131072)throw new IllegalArgumentException("Export row byte budget exceeded");
            selected.put(sheet.fields().get(n),entry);
        }
        Instant validUntil=Instant.MAX;
        if(definition.key().equals("user") && definition.fields().containsKey("membershipId"))for(String name:List.of("native_joined_at","native_left_at")){
            LocalDateTime boundary=rs.getObject(name,LocalDateTime.class);if(boundary!=null){Instant end=boundary.atZone(storedZone).toInstant();if(end.isAfter(observed) && end.isBefore(validUntil))validUntil=end;}
        }
        return new Row(id,0,validUntil,facts,selected);
    }
    /** Data rows are locked before epochs, matching native mutation/trigger lock order. */
    private List<Row> revisions(NativeExportDatasetCatalog.Definition definition,Long scope,List<Row> rows){
        if(rows.isEmpty())return List.of();
        var epochs=jdbc.query("SELECT row_id,revision,present FROM pbac_export_row_revision WHERE dataset=:dataset AND scope_key=:scope AND row_id IN (:ids) ORDER BY row_id FOR SHARE",
            Map.of("dataset",definition.key(),"scope",scope==null?"PLATFORM":"TENANT:"+scope,"ids",rows.stream().map(Row::id).toList()),
            (rs,n)->new long[]{rs.getLong(1),rs.getLong(2),rs.getBoolean(3)?1:0});
        var byId=new HashMap<Long,Long>();for(var epoch:epochs){if(epoch[1]<1 || epoch[2]!=1 || byId.put(epoch[0],epoch[1])!=null)throw new IllegalStateException("Native row generation absent or ambiguous");}
        var result=new ArrayList<Row>();for(var row:rows){Long revision=byId.get(row.id());if(revision==null)throw new IllegalStateException("Native row generation missing");result.add(new Row(row.id(),revision,row.validUntil(),row.facts(),row.selected()));}
        return List.copyOf(result);
    }
    /** Called only after each transfer chunk's original-source and current-policy fences. */
    void requireRevisions(String dataset,Long scope,Map<Long,Long> expected){
        transaction();if(expected.isEmpty() || expected.size()>256 || expected.entrySet().stream().anyMatch(e->e.getKey()<1 || e.getValue()<1))throw new IllegalArgumentException("Bounded manifest revision batch required");
        var current=jdbc.query("SELECT row_id,revision,present FROM pbac_export_row_revision WHERE dataset=:dataset AND scope_key=:scope AND row_id IN (:ids) ORDER BY row_id FOR SHARE",
            Map.of("dataset",dataset,"scope",scope==null?"PLATFORM":"TENANT:"+scope,"ids",List.copyOf(expected.keySet())),
            (rs,n)->new long[]{rs.getLong(1),rs.getLong(2),rs.getBoolean(3)?1:0});
        if(current.size()!=expected.size())throw new IllegalStateException("Export manifest row disappeared");
        for(var row:current)if(row[2]!=1 || !Objects.equals(expected.get(row[0]),row[1]))throw new IllegalStateException("Export manifest row changed");
    }
    private static Object selectedValue(ResultSet rs,String name)throws SQLException{
        int type=rs.getMetaData().getColumnType(rs.findColumn(name));
        return switch(type){case Types.TIMESTAMP->rs.getObject(name,LocalDateTime.class);case Types.DATE->rs.getObject(name,LocalDate.class);case Types.TIME->rs.getObject(name,LocalTime.class);default->rs.getObject(name);};
    }
    private static boolean binary(Number value){try{int exact=new BigDecimal(value.toString()).intValueExact();return exact==0 || exact==1;}catch(NumberFormatException|ArithmeticException invalid){return false;}}
    private static Object value(String dataset,String field,Object value){
        if(value!=null&&Set.of("id","membershipId","recordTenantId").contains(field)){long stable;try{stable=new BigDecimal(value.toString()).longValueExact();}catch(RuntimeException invalid){throw new IllegalArgumentException("Canonical selected export identifier required",invalid);}if(stable<1)throw new IllegalArgumentException("Positive selected export identifier required");return Long.toString(stable);}
        if(value!=null && (dataset.equals("user") && Set.of("effectiveActive","enabled","accountNonExpired","accountNonLocked","credentialsNonExpired").contains(field) || dataset.equals("demo_export_usage") && field.equals("billable"))){if(value instanceof Boolean)return value;if(value instanceof Number number && binary(number))return new BigDecimal(number.toString()).intValueExact()==1;throw new IllegalArgumentException("Canonical export Boolean field required");}
        if ("demo_export_usage".equals(dataset) && "documentStatus".equals(field)) {
            return com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Status.valueOf((String)value).label();
        }
        if(value instanceof Timestamp stamp)return stamp.toLocalDateTime();
        if(value instanceof java.sql.Date date)return date.toLocalDate();
        if(value instanceof Time time)return time.toLocalTime();
        if(value instanceof byte[])throw new IllegalArgumentException("Binary export fields require an explicitly registered projection");
        if(value instanceof String text && (text.length()>32767 || text.codePoints().anyMatch(cp->cp<32 && cp!=9 && cp!=10 && cp!=13 || cp>=0xD800 && cp<=0xDFFF || cp==0xFFFE || cp==0xFFFF)))throw new IllegalArgumentException("Export row value budget exceeded");
        return value;
    }
    private static void applyFilters(NativeExportDatasetCatalog.Definition definition,NativeExportRequest.Sheet sheet,StringBuilder where,Map<String,Object> parameters){
        Object billable=sheet.filters().get("billable");if(billable!=null){if(!(billable instanceof Boolean value)||!definition.filters().contains("billable"))throw new IllegalArgumentException("Registered boolean billable filter required");where.append(" AND r.is_billable=:nativeBillable");parameters.put("nativeBillable",value?1:0);}
        Object recordTenant=sheet.filters().get("recordTenantId");if(recordTenant!=null){long target;try{target=new java.math.BigDecimal(recordTenant.toString()).longValueExact();}catch(RuntimeException invalid){throw new IllegalArgumentException("Exact positive record tenant filter required",invalid);}if(target<1||!definition.filters().contains("recordTenantId"))throw new IllegalArgumentException("Record tenant selection is restricted to the platform dataset");where.append(" AND r.tenant_id=:nativeRecordTenant");parameters.put("nativeRecordTenant",target);}
        for(String field:List.of("username","displayName","productCode","status","documentStatus")){
            String text = "documentStatus".equals(field) && sheet.filters().containsKey(field)
                    ? com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Status
                            .valueOf(Objects.toString(sheet.filters().get(field))).name()
                    : exactTextFilter(sheet, field);
            if (text == null) continue;
            String column=definition.fields().get(field);if(column==null)throw new IllegalArgumentException("Unsupported dataset filter");
            String key="nativeFilter"+field;where.append(" AND BINARY ").append(column).append("=BINARY :").append(key);parameters.put(key,text);
        }
    }
    static String exactTextFilter(NativeExportRequest.Sheet sheet, String field) {
        Object raw = sheet.filters().get(field);
        if (raw == null) return null;
        if (!(raw instanceof String text) || text.length() > 128)
            throw new IllegalArgumentException("Bounded dataset text filter required");
        return text.isBlank() ? null : text.strip();
    }
    private static void transaction(){
        if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))throw new IllegalStateException("Native row query requires owning fenced repeatable-read write transaction");
    }
}
