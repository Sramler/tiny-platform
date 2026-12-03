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

/** Package-private SQL projections; filtering always precedes counts, pagination and output budgets. */
final class PlatformDictionaryQueries {
    private final JdbcTemplate jdbc;
    private final DictionaryCurrentProjection current;
    private final PlatformDictionaryTransaction authorization;
    private final ObjectMapper mapper;
    private static final String TYPES="(SELECT t.*,1 row_exists,CASE WHEN t.created_by_user_id>0 THEN CAST(t.created_by_user_id AS CHAR) END creator_key,CAST(t.id AS CHAR) resource_id,CAST(t.category_id AS CHAR) category_key FROM dict_type t WHERE t.tenant_id IS NULL) r";
    private static final String ITEMS="(SELECT i.*,1 row_exists,CASE WHEN i.created_by_user_id>0 THEN CAST(i.created_by_user_id AS CHAR) END creator_key,CAST(i.id AS CHAR) resource_id,CAST(i.dict_type_id AS CHAR) type_key,t.dict_code,t.builtin_locked parent_locked,t.enabled parent_enabled,t.is_builtin parent_builtin FROM dict_item i JOIN dict_type t ON t.id=i.dict_type_id WHERE i.tenant_id IS NULL AND t.tenant_id IS NULL) r";
    PlatformDictionaryQueries(DataSource source,DataSource projection,PlatformDictionaryTransaction authorization,ObjectMapper mapper) {
        current=new DictionaryCurrentProjection(source,projection);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authorization=authorization;this.mapper=mapper;
    }
    Page<DictTypeResponseDto> types(DictTypeQueryDto query,Pageable pageable) {
        page(pageable);Objects.requireNonNull(query);
        return authorization.execute("type","read",context->{var plan=authorization.plan(context,bindings(false));var parameters=new HashMap<String,Object>(plan.parameters());String predicate=plan.predicate();
            predicate=contains(predicate,parameters,"r.dict_code","code",query.getDictCode());predicate=contains(predicate,parameters,"r.dict_name","name",query.getDictName());
            if(query.getEnabled()!=null){predicate+=" AND r.enabled=:enabled";parameters.put("enabled",query.getEnabled());}
            var result=page(TYPES,predicate,parameters,pageable,checked(context,"list",false,this::type),"type");authorization.fresh(context);return result;});
    }
    Optional<DictTypeResponseDto> type(Long id,String code) {
        if(id!=null)positive(id);if(code!=null)text(code,64);
        return authorization.execute("type","read",context->{lockTypeSelection(id,code);var plan=authorization.plan(context,bindings(false));var parameters=new HashMap<String,Object>(plan.parameters());
            String predicate=plan.predicate()+(id!=null?" AND r.id=:id":" AND BINARY r.dict_code=BINARY :code");parameters.put("id",id);parameters.put("code",code);
            var rows=current.read("SELECT r.* FROM "+TYPES+" WHERE "+predicate+" LIMIT 2",parameters,candidates->lockRows(candidates,false),checked(context,id!=null?"detail":"code",false,this::type));
            if(rows.size()>1)throw new IllegalStateException("Ambiguous platform dictionary code");authorization.fresh(context);return rows.stream().findFirst();});
    }
    Page<DictItemResponseDto> items(DictItemQueryDto query,Pageable pageable) {
        page(pageable);Objects.requireNonNull(query);if(query.getDictTypeId()!=null)positive(query.getDictTypeId());
        return authorization.execute("item","read",context->{if(query.getDictTypeId()!=null)lockTypeSelection(query.getDictTypeId(),null);var plan=authorization.plan(context,bindings(true));var parameters=new HashMap<String,Object>(plan.parameters());String predicate=plan.predicate();
            if(query.getDictTypeId()!=null){predicate+=" AND r.dict_type_id=:type";parameters.put("type",query.getDictTypeId());}
            predicate=contains(predicate,parameters,"r.value","value",query.getValue());predicate=contains(predicate,parameters,"r.label","label",query.getLabel());
            if(query.getEnabled()!=null){predicate+=" AND r.enabled=:enabled";parameters.put("enabled",query.getEnabled());}
            var result=page(ITEMS,predicate,parameters,pageable,checked(context,"list",true,this::item),"item");authorization.fresh(context);return result;});
    }
    List<DictItemResponseDto> itemRows(String point,Long id,Long type,String code,String value) {
        if(id!=null)positive(id);if(type!=null)positive(type);if(code!=null)text(code,64);if(value!=null)text(value,64);
        return authorization.execute("item","read",context->{if(type!=null||code!=null)lockTypeSelection(type,code);var plan=authorization.plan(context,bindings(true));var parameters=new HashMap<String,Object>(plan.parameters());String predicate=plan.predicate();
            if(id!=null){predicate+=" AND r.id=:id";parameters.put("id",id);}if(type!=null){predicate+=" AND r.dict_type_id=:type";parameters.put("type",type);}
            if(code!=null){predicate+=" AND BINARY r.dict_code=BINARY :code";parameters.put("code",code);}if(value!=null){predicate+=" AND BINARY r.value=BINARY :value";parameters.put("value",value);}
            var rows=current.read("SELECT r.* FROM "+ITEMS+" WHERE "+predicate+" ORDER BY r.sort_order,r.id LIMIT 1001",parameters,candidates->lockRows(candidates,true),checked(context,point,true,this::item));
            bounded(rows);authorization.fresh(context);return List.copyOf(rows);});
    }
    private <T>Page<T> page(String relation,String predicate,Map<String,Object> parameters,Pageable pageable,RowMapper<T> mapping,String kind) {
        var result=current.page(relation,"r",predicate,order(pageable,kind),parameters,pageable,candidates->lockRows(candidates,"item".equals(kind)),mapping);
        bounded(result.getContent());return result;
    }
    private void lockRows(javax.sql.rowset.CachedRowSet rows,boolean item){
        for(long id:DictionaryCurrentProjection.ids(rows,item?"dict_type_id":"id"))lockTypeSelection(id,null);
    }

    private <T>RowMapper<T> checked(PlatformDictionaryTransaction.Context context,String point,boolean item,RowMapper<T> mapper){
        return (rs,index)->{
            var facts=DictionaryReadFacts.read(rs,bindings(item));
            authorization.authorizeRead(context,point,Long.toString(rs.getLong("id")),facts);
            return mapper.mapRow(rs,index);
        };
    }
    private static SqlPolicyQueryCompiler.Bindings bindings(boolean item) {
        var columns=new HashMap<PolicyModel.Attribute,String>();
        columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("exists"))),"r.row_exists");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("creatorId"))),"r.creator_key");
        columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),"r.resource_id");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("code"))),"r.dict_code");
        columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("enabled"))),"r.enabled");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("builtin"))),"r.is_builtin");
        columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("sortOrder"))),"r.sort_order");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("description"))),"r.description");
        if(item){columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("typeEnabled"))),"r.parent_enabled");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("typeBuiltin"))),"r.parent_builtin");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("typeId"))),"r.type_key");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("value"))),"r.value");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("label"))),"r.label");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("locked"))),"r.parent_locked");}
        else {columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("name"))),"r.dict_name");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("categoryId"))),"r.category_key");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("locked"))),"r.builtin_locked");}
        return new SqlPolicyQueryCompiler.Bindings("r.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-dict.item.create").attributeSchema());
    }
    private void lockTypeSelection(Long id,String code){
        if(id!=null)jdbc.queryForList("SELECT id FROM dict_type WHERE id=? AND tenant_id IS NULL FOR SHARE",id);
        else jdbc.queryForList("SELECT id FROM dict_type WHERE tenant_id IS NULL AND dict_code=? AND BINARY dict_code=BINARY ? ORDER BY id FOR SHARE",code,code);
    }


    private void bounded(Object value){if(value instanceof Collection<?> rows&&rows.size()>1000||mapper.writeValueAsBytes(value).length>1024*1024)throw new IllegalStateException("Dictionary projection exceeds budget");}
    private DictTypeResponseDto type(ResultSet rs,int index)throws SQLException {
        var dto=new DictTypeResponseDto();dto.setId(rs.getLong("id"));dto.setCreatedByUserId(rs.getObject("created_by_user_id",Long.class));dto.setDictCode(rs.getString("dict_code"));dto.setDictName(rs.getString("dict_name"));dto.setDescription(rs.getString("description"));dto.setRecordTenantId(null);dto.setCategoryId(rs.getObject("category_id",Long.class));
        dto.setEnabled(flag(rs,"enabled"));dto.setIsBuiltin(flag(rs,"is_builtin"));dto.setBuiltinLocked(flag(rs,"builtin_locked"));dto.setSortOrder(rs.getObject("sort_order",Integer.class));dto.setExtAttrs(attributes(rs));dto.setCreatedAt(rs.getObject("created_at",LocalDateTime.class));dto.setUpdatedAt(rs.getObject("updated_at",LocalDateTime.class));dto.setCreatedBy(rs.getString("created_by"));dto.setUpdatedBy(rs.getString("updated_by"));return dto;
    }
    private DictItemResponseDto item(ResultSet rs,int index)throws SQLException {
        var dto=new DictItemResponseDto();dto.setId(rs.getLong("id"));dto.setCreatedByUserId(rs.getObject("created_by_user_id",Long.class));dto.setDictTypeId(rs.getLong("dict_type_id"));dto.setDictCode(rs.getString("dict_code"));dto.setValue(rs.getString("value"));dto.setLabel(rs.getString("label"));dto.setDescription(rs.getString("description"));dto.setRecordTenantId(null);
        dto.setEnabled(flag(rs,"enabled"));dto.setIsBuiltin(flag(rs,"is_builtin"));dto.setSortOrder(rs.getObject("sort_order",Integer.class));dto.setExtAttrs(attributes(rs));dto.setCreatedAt(rs.getObject("created_at",LocalDateTime.class));dto.setUpdatedAt(rs.getObject("updated_at",LocalDateTime.class));dto.setCreatedBy(rs.getString("created_by"));dto.setUpdatedBy(rs.getString("updated_by"));return dto;
    }
    @SuppressWarnings("unchecked") private Map<String,Object> attributes(ResultSet rs)throws SQLException {String raw=rs.getString("ext_attrs");if(raw==null)return null;if(raw.length()>1024*1024)throw new IllegalStateException("Dictionary attributes exceed budget");return mapper.readValue(raw,Map.class);}
    private static Boolean flag(ResultSet rs,String column)throws SQLException {Object value=rs.getObject(column);if(value==null)return null;if(value instanceof Boolean b)return b;if(value instanceof Number n&&(n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Invalid dictionary boolean fact");}
    private static String contains(String predicate,Map<String,Object> parameters,String column,String key,String value){if(value==null||value.isBlank())return predicate;text(value,128);parameters.put(key,value);return predicate+" AND LOCATE(LOWER(:"+key+"),LOWER("+column+"))>0";}
    private static String order(Pageable page,String kind){var columns="type".equals(kind)?Map.of("id","r.id","dictCode","r.dict_code","dictName","r.dict_name","enabled","r.enabled","sortOrder","r.sort_order"):Map.of("id","r.id","value","r.value","label","r.label","enabled","r.enabled","sortOrder","r.sort_order");var result=new ArrayList<String>();for(var item:page.getSort()){String column=columns.get(item.getProperty());if(column==null)throw new IllegalArgumentException("Unsupported dictionary sort");result.add(column+(item.isAscending()?" ASC":" DESC"));}if(result.isEmpty())result.add("r.sort_order ASC");result.add("r.id ASC");return String.join(",",result);}
    private static void page(Pageable page){if(page==null||page.isUnpaged()||page.getPageNumber()<0||page.getPageNumber()>10000||page.getPageSize()<1||page.getPageSize()>100)throw new IllegalArgumentException("Invalid dictionary pagination");}
    private static void positive(long id){if(id<=0)throw new IllegalArgumentException("Positive dictionary ID required");}
    private static void text(String value,int max){if(value==null||value.isBlank()||value.length()>max||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value))throw new IllegalArgumentException("Invalid dictionary text");}
}
