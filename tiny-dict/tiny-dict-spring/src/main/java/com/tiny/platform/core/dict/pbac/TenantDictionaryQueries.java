package com.tiny.platform.core.dict.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.core.dict.dto.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.*;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;

/** Policy eligibility precedes overlay precedence, client filters, counts and pagination. */
final class TenantDictionaryQueries {
    private final JdbcTemplate jdbc;
    private final DictionaryCurrentProjection current;
    private final TenantDictionaryTransaction authorization;
    private final ObjectMapper mapper;
    private static final String TYPES="(SELECT t.id,t.tenant_id record_tenant_id,:tenant tenant_id,t.dict_code,t.dict_name,t.description,t.category_id,t.enabled,t.is_builtin,t.builtin_locked,t.sort_order,t.ext_attrs,t.created_at,t.updated_at,t.created_by,t.updated_by,t.created_by_user_id,1 row_exists,CAST(t.id AS CHAR) resource_id,CAST(t.category_id AS CHAR) category_key,CAST(t.tenant_id AS CHAR) owner_key,CASE WHEN t.created_by_user_id>0 THEN CAST(t.created_by_user_id AS CHAR) END creator_key,CASE WHEN t.tenant_id IS NULL THEN 'BASELINE' ELSE 'CUSTOM' END owner_kind FROM dict_type t WHERE t.tenant_id IS NULL OR t.tenant_id=:tenant) r";
    private static final String ITEMS="(SELECT i.id,i.dict_type_id,i.tenant_id record_tenant_id,:tenant tenant_id,CASE WHEN b.id IS NOT NULL THEN b.value ELSE i.value END value,i.label,CASE WHEN t.tenant_id IS NULL AND i.tenant_id IS NOT NULL AND b.id IS NOT NULL THEN b.description ELSE i.description END description,CASE WHEN t.tenant_id IS NULL AND i.tenant_id IS NOT NULL AND b.id IS NOT NULL THEN b.enabled ELSE i.enabled END enabled,i.is_builtin,CASE WHEN t.tenant_id IS NULL AND i.tenant_id IS NOT NULL AND b.id IS NOT NULL THEN b.sort_order ELSE i.sort_order END sort_order,CASE WHEN t.tenant_id IS NULL AND i.tenant_id IS NOT NULL AND b.id IS NOT NULL THEN b.ext_attrs ELSE i.ext_attrs END ext_attrs,i.created_at,i.updated_at,i.created_by,i.updated_by,i.created_by_user_id,t.dict_code,t.builtin_locked parent_locked,t.enabled parent_enabled,t.is_builtin parent_builtin,1 row_exists,CAST(i.id AS CHAR) resource_id,CAST(t.id AS CHAR) type_key,CAST(i.tenant_id AS CHAR) owner_key,CASE WHEN i.created_by_user_id>0 THEN CAST(i.created_by_user_id AS CHAR) END creator_key,CASE WHEN t.tenant_id IS NOT NULL THEN 'CUSTOM' WHEN i.tenant_id IS NULL THEN 'BASELINE' WHEN b.id IS NULL THEN 'ORPHAN_OVERLAY' ELSE 'OVERLAY' END owner_kind,CASE WHEN t.tenant_id IS NULL THEN COALESCE(b.id,CASE WHEN i.tenant_id IS NULL THEN i.id END) END baseline_item_id,CAST(CASE WHEN t.tenant_id IS NULL THEN COALESCE(b.id,CASE WHEN i.tenant_id IS NULL THEN i.id END) END AS CHAR) baseline_key FROM dict_item i JOIN dict_type t ON t.id=i.dict_type_id LEFT JOIN dict_item b ON t.tenant_id IS NULL AND i.tenant_id IS NOT NULL AND b.id=i.baseline_item_id AND b.dict_type_id=t.id AND b.tenant_id IS NULL WHERE (t.tenant_id=:tenant AND i.tenant_id=:tenant) OR (t.tenant_id IS NULL AND (i.tenant_id IS NULL OR i.tenant_id=:tenant))) r";
    TenantDictionaryQueries(DataSource source,DataSource projection,TenantDictionaryTransaction authorization,ObjectMapper mapper){current=new DictionaryCurrentProjection(source,projection);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authorization=authorization;this.mapper=mapper;}
    Page<DictTypeResponseDto> types(DictTypeQueryDto query,Pageable page) {
        page(page);Objects.requireNonNull(query);
        return authorization.execute("type","read",context->{var plan=authorization.plan(context,bindings(false));var args=args(context,plan);String predicate=plan.predicate();
            predicate=contains(predicate,args,"r.dict_code","code",query.getDictCode());predicate=contains(predicate,args,"r.dict_name","name",query.getDictName());if(query.getEnabled()!=null){predicate+=" AND r.enabled=:enabled";args.put("enabled",query.getEnabled());}
            var result=current.page(TYPES,"r",predicate,order(page,false),args,page,candidates->lockRows(context.tenant(),candidates,false),checked(context,"list",false,this::type));bounded(result.getContent());authorization.fresh(context);return result;});
    }
    Optional<DictTypeResponseDto> type(Long id,String code) {
        if(id!=null)positive(id);else text(code,64);
        return authorization.execute("type","read",context->{lockTypeSelection(context.tenant(),id,code);var plan=authorization.plan(context,bindings(false));var args=args(context,plan);args.put("id",id);args.put("code",code);
            String where=id!=null?"r.id=:id":"BINARY r.dict_code=BINARY :code";
            var rows=current.read("SELECT r.* FROM "+TYPES+" WHERE "+plan.predicate()+" AND "+where+" ORDER BY CASE WHEN r.record_tenant_id IS NULL THEN 1 ELSE 0 END,r.id LIMIT 2",args,candidates->lockRows(context.tenant(),candidates,false),checked(context,id!=null?"detail":"code",false,this::type));
            authorization.fresh(context);return rows.stream().findFirst();});
    }
    List<DictTypeResponseDto> currentTypes() {
        return authorization.execute("type","read",context->{var plan=authorization.plan(context,bindings(false));var rows=current.read("SELECT r.* FROM "+TYPES+" WHERE "+plan.predicate()+" ORDER BY r.sort_order,r.id LIMIT 1001",args(context,plan),candidates->lockRows(context.tenant(),candidates,false),checked(context,"current",false,this::type));bounded(rows);authorization.fresh(context);return List.copyOf(rows);});
    }
    Page<DictItemResponseDto> items(DictItemQueryDto query,Pageable page) {
        page(page);Objects.requireNonNull(query);if(query.getDictTypeId()!=null)positive(query.getDictTypeId());
        return authorization.execute("item","read",context->{if(query.getDictTypeId()!=null)lockTypeSelection(context.tenant(),query.getDictTypeId(),null);var plan=authorization.plan(context,bindings(true));var args=args(context,plan);String predicate="1=1";
            if(query.getDictTypeId()!=null){predicate+=" AND v.dict_type_id=:type";args.put("type",query.getDictTypeId());}predicate=contains(predicate,args,"v.value","value",query.getValue());predicate=contains(predicate,args,"v.label","label",query.getLabel());if(query.getEnabled()!=null){predicate+=" AND v.enabled=:enabled";args.put("enabled",query.getEnabled());}
            String relation=merged(plan.predicate(),false);var result=current.page(relation,"v",predicate,order(page,true),args,page,candidates->lockRows(context.tenant(),candidates,true),checked(context,"list",true,this::item));bounded(result.getContent());authorization.fresh(context);return result;});
    }
    List<DictItemResponseDto> itemRows(String point,Long id,Long type,String code,String value) {
        if(id!=null)positive(id);if(type!=null)positive(type);if(code!=null)text(code,64);if(value!=null)text(value,64);
        return authorization.execute("item","read",context->{if(type!=null||code!=null)lockTypeSelection(context.tenant(),type,code);var plan=authorization.plan(context,bindings(true));var args=args(context,plan);
            boolean direct=id!=null||"overlay-candidates".equals(point);String alias=direct?"r":"v",predicate=direct?plan.predicate():"1=1";
            if(id!=null){predicate+=" AND r.id=:id";args.put("id",id);}if(type!=null){predicate+=" AND "+alias+".dict_type_id=:type";args.put("type",type);}if(code!=null){predicate+=" AND BINARY "+alias+".dict_code=BINARY :code";args.put("code",code);}if(value!=null){predicate+=" AND BINARY "+alias+".value=BINARY :value";args.put("value",value);}
            if("overlay-detail".equals(point))predicate+=" AND r.owner_kind IN ('OVERLAY','ORPHAN_OVERLAY')";
            if("overlay-candidates".equals(point))predicate+=" AND r.owner_kind='BASELINE'";
            if(Set.of("code","map","label").contains(point))predicate+=" AND v.owner_kind<>'ORPHAN_OVERLAY'";
            String relation=direct?ITEMS:merged(plan.predicate(),Set.of("code","map","label").contains(point));var rows=current.read("SELECT "+alias+".* FROM "+relation+" WHERE "+predicate+" ORDER BY "+alias+".sort_order,"+alias+".id LIMIT 1001",args,candidates->lockRows(context.tenant(),candidates,true),checked(context,point,true,this::item));bounded(rows);authorization.fresh(context);return List.copyOf(rows);});
    }
    private <T>RowMapper<T> checked(TenantDictionaryTransaction.Context context,String point,boolean item,RowMapper<T> mapper){
        return (rs,index)->{authorization.authorizeRead(context,point,Long.toString(rs.getLong("id")),DictionaryReadFacts.read(rs,bindings(item)));return mapper.mapRow(rs,index);};
    }
    private static String merged(String predicate,boolean runtimeNamespace){
        String eligible="(SELECT r.* FROM "+ITEMS+" WHERE "+predicate+(runtimeNamespace?" AND r.owner_kind<>'ORPHAN_OVERLAY'":"")+")";
        if(runtimeNamespace)eligible="(SELECT owned.* FROM (SELECT eligible.*,MAX(CASE WHEN owner_kind='CUSTOM' THEN 1 ELSE 0 END) OVER(PARTITION BY BINARY dict_code) own_namespace FROM "+eligible+" eligible) owned WHERE own_namespace=0 OR owner_kind='CUSTOM')";
        return "(SELECT ranked.* FROM (SELECT eligible.*,ROW_NUMBER() OVER(PARTITION BY dict_type_id,BINARY value,CASE WHEN owner_kind='ORPHAN_OVERLAY' THEN id ELSE 0 END ORDER BY CASE WHEN record_tenant_id IS NULL THEN 1 ELSE 0 END,id) visibility_rank FROM "+eligible+" eligible) ranked WHERE visibility_rank=1) v";
    }
    private static Map<String,Object> args(TenantDictionaryTransaction.Context context,SqlPolicyQueryCompiler.Plan plan){var args=new HashMap<String,Object>(plan.parameters());args.put("tenant",context.tenant());return args;}
    private static SqlPolicyQueryCompiler.Bindings bindings(boolean item){var fields=new HashMap<PolicyModel.Attribute,String>();
        fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),"r.resource_id");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("exists"))),"r.row_exists");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("code"))),"r.dict_code");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("creatorId"))),"r.creator_key");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("ownerTenantId"))),"r.owner_key");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("ownerKind"))),"r.owner_kind");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("description"))),"r.description");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("enabled"))),"r.enabled");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("builtin"))),"r.is_builtin");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("sortOrder"))),"r.sort_order");
        if(item){fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("typeId"))),"r.type_key");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("value"))),"r.value");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("label"))),"r.label");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("locked"))),"r.parent_locked");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("typeEnabled"))),"r.parent_enabled");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("typeBuiltin"))),"r.parent_builtin");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("baselineItemId"))),"r.baseline_key");}
        else{fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("name"))),"r.dict_name");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("categoryId"))),"r.category_key");fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("locked"))),"r.builtin_locked");}
        return new SqlPolicyQueryCompiler.Bindings("r.tenant_id",fields,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("tenant-dict.item.create").attributeSchema());}

    private void lockRows(long tenant,javax.sql.rowset.CachedRowSet rows,boolean item){
        for(long id:DictionaryCurrentProjection.ids(rows,item?"dict_type_id":"id"))lockTypeSelection(tenant,id,null);
    }
    private void lockTypeSelection(long tenant,Long id,String code){
        if(id!=null)jdbc.queryForList("SELECT id FROM dict_type WHERE id=? AND (tenant_id IS NULL OR tenant_id=?) FOR SHARE",id,tenant);
        else jdbc.queryForList("SELECT id FROM dict_type WHERE (tenant_id IS NULL OR tenant_id=?) AND dict_code=? AND BINARY dict_code=BINARY ? ORDER BY id FOR SHARE",tenant,code,code);
    }

    private void bounded(List<?> rows){if(rows.size()>1000||mapper.writeValueAsBytes(rows).length>1024*1024)throw new IllegalStateException("Tenant dictionary projection exceeds budget");}
    private DictTypeResponseDto type(ResultSet rs,int index)throws SQLException {
        var dto=new DictTypeResponseDto();dto.setId(rs.getLong("id"));dto.setCreatedByUserId(rs.getObject("created_by_user_id",Long.class));dto.setDictCode(rs.getString("dict_code"));dto.setDictName(rs.getString("dict_name"));dto.setDescription(rs.getString("description"));dto.setRecordTenantId(rs.getObject("record_tenant_id",Long.class));dto.setOwnerKind(rs.getString("owner_kind"));dto.setCategoryId(rs.getObject("category_id",Long.class));
        dto.setEnabled(flag(rs,"enabled"));dto.setIsBuiltin(flag(rs,"is_builtin"));dto.setBuiltinLocked(flag(rs,"builtin_locked"));dto.setSortOrder(rs.getObject("sort_order",Integer.class));dto.setExtAttrs(attributes(rs));dto.setCreatedAt(rs.getObject("created_at",LocalDateTime.class));dto.setUpdatedAt(rs.getObject("updated_at",LocalDateTime.class));dto.setCreatedBy(rs.getString("created_by"));dto.setUpdatedBy(rs.getString("updated_by"));return dto;
    }
    private DictItemResponseDto item(ResultSet rs,int index)throws SQLException {
        var dto=new DictItemResponseDto();dto.setId(rs.getLong("id"));dto.setCreatedByUserId(rs.getObject("created_by_user_id",Long.class));dto.setDictTypeId(rs.getLong("dict_type_id"));dto.setBaselineItemId(rs.getObject("baseline_item_id",Long.class));dto.setDictCode(rs.getString("dict_code"));dto.setValue(rs.getString("value"));dto.setLabel(rs.getString("label"));dto.setDescription(rs.getString("description"));dto.setRecordTenantId(rs.getObject("record_tenant_id",Long.class));dto.setOwnerKind(rs.getString("owner_kind"));
        dto.setEnabled(flag(rs,"enabled"));dto.setIsBuiltin(flag(rs,"is_builtin"));dto.setSortOrder(rs.getObject("sort_order",Integer.class));dto.setExtAttrs(attributes(rs));dto.setCreatedAt(rs.getObject("created_at",LocalDateTime.class));dto.setUpdatedAt(rs.getObject("updated_at",LocalDateTime.class));dto.setCreatedBy(rs.getString("created_by"));dto.setUpdatedBy(rs.getString("updated_by"));return dto;
    }
    @SuppressWarnings("unchecked") private Map<String,Object> attributes(ResultSet rs)throws SQLException {String raw=rs.getString("ext_attrs");if(raw==null)return null;if(raw.length()>1024*1024)throw new IllegalStateException("Dictionary attributes exceed budget");return mapper.readValue(raw,Map.class);}
    private static Boolean flag(ResultSet rs,String column)throws SQLException {Object value=rs.getObject(column);if(value==null)return null;if(value instanceof Boolean b)return b;if(value instanceof Number n&&(n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Invalid dictionary boolean fact");}
    private static String contains(String predicate,Map<String,Object> args,String column,String key,String value){if(value==null||value.isBlank())return predicate;text(value,128);args.put(key,value);return predicate+" AND LOCATE(LOWER(:"+key+"),LOWER("+column+"))>0";}
    private static String order(Pageable page,boolean item){String alias=item?"v":"r";var names=item?Map.of("id","id","value","value","label","label","enabled","enabled","sortOrder","sort_order"):Map.of("id","id","dictCode","dict_code","dictName","dict_name","enabled","enabled","sortOrder","sort_order");var result=new ArrayList<String>();for(var sort:page.getSort()){String column=names.get(sort.getProperty());if(column==null)throw new IllegalArgumentException("Unsupported dictionary sort");result.add(alias+"."+column+(sort.isAscending()?" ASC":" DESC"));}if(result.isEmpty())result.add(alias+".sort_order ASC");result.add(alias+".id ASC");return String.join(",",result);}
    private static void page(Pageable page){if(page==null||page.isUnpaged()||page.getPageNumber()<0||page.getPageNumber()>10000||page.getPageSize()<1||page.getPageSize()>100)throw new IllegalArgumentException("Invalid dictionary page");}
    private static void positive(long id){if(id<=0)throw new IllegalArgumentException("Positive dictionary ID required");}
    private static void text(String value,int max){if(value==null||value.isBlank()||value.length()>max||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value))throw new IllegalArgumentException("Invalid dictionary text");}
}
