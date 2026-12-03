package com.tiny.platform.core.dict.pbac;

import com.tiny.platform.core.dict.dto.TenantDictionaryCommands;
import java.sql.Statement;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.AccessDeniedException;

/** Tenant-owned definitions and label-only overlays have independent fixed write entrypoints. */
final class TenantDictionaryMutations {
    interface Audit {void append(long tenant,String action,long epoch,Map<String,Object> before,Map<String,Object> after);}
    private final JdbcTemplate jdbc;
    private final TenantDictionaryTransaction authorization;
    private final Audit audit;
    TenantDictionaryMutations(DataSource source,TenantDictionaryTransaction authorization,Audit audit){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authorization=authorization;this.audit=Objects.requireNonNull(audit);}
    long createType(TenantDictionaryCommands.Type command) {
        Objects.requireNonNull(command);
        return authorization.execute("type","create",context->{var after=typeCommand(command);newObject(after,context,"CUSTOM");after.put("builtin",false);after.put("locked",false);authorization.authorize(context,"create","new",Map.of(),after);
            long id=insert("INSERT INTO dict_type(dict_code,dict_name,description,category_id,enabled,sort_order,tenant_id,is_builtin,builtin_locked,created_at,updated_at,created_by,updated_by,created_by_user_id) VALUES(?,?,?,?,?,?,?,0,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?,?,?)",command.dictCode(),command.dictName(),command.description(),command.categoryId(),command.enabled(),command.sortOrder(),context.tenant(),Long.toString(context.actor()),Long.toString(context.actor()),context.actor());
            after.put("id",Long.toString(id));record(context,Map.of(),after);return id;});
    }
    void updateType(long id,TenantDictionaryCommands.Type command) {
        positive(id);Objects.requireNonNull(command);
        authorization.execute("type","update",context->{var before=type(context,id,true);unlocked(before);var after=new LinkedHashMap<>(before);after.putAll(typeCommand(command));authorization.authorize(context,"update",Long.toString(id),before,after);
            changed(jdbc.update("UPDATE dict_type SET dict_code=?,dict_name=?,description=?,category_id=?,enabled=?,sort_order=?,updated_at=CURRENT_TIMESTAMP,updated_by=? WHERE id=? AND tenant_id=?",command.dictCode(),command.dictName(),command.description(),command.categoryId(),command.enabled(),command.sortOrder(),Long.toString(context.actor()),id,context.tenant()));record(context,before,after);return null;});
    }
    void deleteTypes(List<Long> ids,boolean batch) {
        var targets=new TenantDictionaryCommands.Batch(ids).values();
        authorization.execute("type","delete",context->{var rows=new ArrayList<Map<String,Object>>();for(long id:targets){var row=type(context,id,true);unlocked(row);rows.add(row);}
            for(var row:rows){long id=Long.parseLong(row.get("id").toString());if(!jdbc.queryForList("SELECT id FROM dict_item WHERE dict_type_id=? LIMIT 1 FOR UPDATE",id).isEmpty())throw new IllegalStateException("Dictionary type must be empty before deletion");authorization.authorize(context,batch?"batch-delete":"delete",Long.toString(id),row,Map.of());}
            for(var row:rows){changed(jdbc.update("DELETE FROM dict_type WHERE id=? AND tenant_id=?",row.get("id"),context.tenant()));record(context,row,Map.of());}return null;});
    }
    long createItem(TenantDictionaryCommands.Item command) {
        Objects.requireNonNull(command);
        return authorization.execute("item","create",context->{var parent=type(context,command.dictTypeId(),true);unlocked(parent);var before=parentFacts(parent);var after=new LinkedHashMap<>(before);after.putAll(itemCommand(command));newObject(after,context,"CUSTOM");after.put("builtin",false);authorization.authorize(context,"create","new",before,after);
            long id=insert("INSERT INTO dict_item(dict_type_id,value,label,description,enabled,sort_order,tenant_id,is_builtin,created_at,updated_at,created_by,updated_by,created_by_user_id) VALUES(?,?,?,?,?,?,?,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?,?,?)",command.dictTypeId(),command.value(),command.label(),command.description(),command.enabled(),command.sortOrder(),context.tenant(),Long.toString(context.actor()),Long.toString(context.actor()),context.actor());after.put("id",Long.toString(id));record(context,before,after);return id;});
    }
    void updateItem(long id,TenantDictionaryCommands.Item command) {
        positive(id);Objects.requireNonNull(command);
        authorization.execute("item","update",context->{var parent=type(context,command.dictTypeId(),true);unlocked(parent);var before=item(context,id,parent,false);var after=new LinkedHashMap<>(before);after.putAll(itemCommand(command));authorization.authorize(context,"update",Long.toString(id),before,after);
            changed(jdbc.update("UPDATE dict_item SET value=?,label=?,description=?,enabled=?,sort_order=?,updated_at=CURRENT_TIMESTAMP,updated_by=? WHERE id=? AND tenant_id=? AND dict_type_id=?",command.value(),command.label(),command.description(),command.enabled(),command.sortOrder(),Long.toString(context.actor()),id,context.tenant(),command.dictTypeId()));record(context,before,after);return null;});
    }
    void deleteItems(List<Long> ids,boolean batch) {
        var targets=new TenantDictionaryCommands.Batch(ids).values();
        authorization.execute("item","delete",context->{var discovered=new HashMap<Long,Long>();var parents=new TreeMap<Long,Map<String,Object>>();for(long id:targets){long parent=parentId(context,id);discovered.put(id,parent);parents.put(parent,null);}for(long parent:new ArrayList<>(parents.keySet())){var row=type(context,parent,true);unlocked(row);parents.put(parent,row);}
            var rows=new ArrayList<Map<String,Object>>();for(long id:targets){var row=item(context,id,parents.get(discovered.get(id)),false);authorization.authorize(context,batch?"batch-delete":"delete",Long.toString(id),row,Map.of());rows.add(row);}for(var row:rows){changed(jdbc.update("DELETE FROM dict_item WHERE id=? AND tenant_id=?",row.get("id"),context.tenant()));record(context,row,Map.of());}return null;});
    }
    long createOverlay(TenantDictionaryCommands.OverlayCreate command) {
        Objects.requireNonNull(command);
        return authorization.execute("overlay","create",context->{var discovered=jdbc.queryForList("SELECT dict_type_id FROM dict_item WHERE id=? AND tenant_id IS NULL",Long.class,command.baselineItemId());if(discovered.size()!=1)throw new AccessDeniedException("Current platform baseline required");var parent=type(context,discovered.getFirst(),false);platformParent(parent);var baseline=baseline(command.baselineItemId(),parent);var before=parentFacts(parent);var after=new LinkedHashMap<>(baseline);after.remove("id");newObject(after,context,"OVERLAY");after.put("baselineItemId",baseline.get("id"));after.put("label",command.label());after.put("builtin",false);
            authorization.authorize(context,"create","new",before,after);
            long id=insert("INSERT INTO dict_item(dict_type_id,value,label,description,enabled,sort_order,tenant_id,is_builtin,created_at,updated_at,created_by,updated_by,created_by_user_id,baseline_item_id) VALUES(?,?,?,?,?,?,?,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?,?,?,?)",after.get("typeId"),after.get("value"),command.label(),after.get("description"),after.get("enabled"),after.get("sortOrder"),context.tenant(),Long.toString(context.actor()),Long.toString(context.actor()),context.actor(),command.baselineItemId());after.put("id",Long.toString(id));record(context,before,after);return id;});
    }
    void updateOverlay(long id,TenantDictionaryCommands.OverlayUpdate command) {
        positive(id);Objects.requireNonNull(command);
        authorization.execute("overlay","update",context->{var parent=type(context,parentId(context,id),false);platformParent(parent);var before=item(context,id,parent,true);var baseline=before.get("baselineItemId")==null?null:baseline(Long.parseLong(before.get("baselineItemId").toString()),parent);if(baseline==null)throw new AccessDeniedException("Orphan overlay cannot be updated");var after=new LinkedHashMap<>(before);after.put("label",command.label());after.put("description",baseline.get("description"));after.put("enabled",baseline.get("enabled"));after.put("sortOrder",baseline.get("sortOrder"));
            authorization.authorize(context,"update",Long.toString(id),before,after);changed(jdbc.update("UPDATE dict_item SET label=?,updated_at=CURRENT_TIMESTAMP,updated_by=? WHERE id=? AND tenant_id=? AND dict_type_id=?",command.label(),Long.toString(context.actor()),id,context.tenant(),parent.get("id")));record(context,before,after);return null;});
    }
    void deleteOverlay(long id) {
        positive(id);
        authorization.execute("overlay","delete",context->{var parent=type(context,parentId(context,id),false);platformParent(parent);var before=item(context,id,parent,true);authorization.authorize(context,"delete",Long.toString(id),before,Map.of());changed(jdbc.update("DELETE FROM dict_item WHERE id=? AND tenant_id=?",id,context.tenant()));record(context,before,Map.of());return null;});
    }
    private long parentId(TenantDictionaryTransaction.Context context,long id){var rows=jdbc.queryForList("SELECT dict_type_id FROM dict_item WHERE id=? AND tenant_id=?",Long.class,id,context.tenant());if(rows.size()!=1)throw new AccessDeniedException("Current tenant item required");return rows.getFirst();}
    private Map<String,Object> type(TenantDictionaryTransaction.Context context,long id,boolean tenantOnly){String owner=tenantOnly?"tenant_id=?":"(tenant_id IS NULL OR tenant_id=?)";var rows=jdbc.queryForList("SELECT id,tenant_id,dict_code,dict_name,description,category_id,enabled,is_builtin,builtin_locked,sort_order,created_by_user_id FROM dict_type WHERE id=? AND "+owner+" FOR UPDATE",id,context.tenant());if(rows.size()!=1)throw new AccessDeniedException("Current dictionary type required");var row=rows.getFirst();var facts=new LinkedHashMap<String,Object>();facts.put("id",row.get("id").toString());facts.put("ownerTenantId",row.get("tenant_id"));facts.put("ownerKind",row.get("tenant_id")==null?"BASELINE":"CUSTOM");facts.put("creatorId",creator(row.get("created_by_user_id")));facts.put("code",row.get("dict_code"));facts.put("name",row.get("dict_name"));facts.put("description",row.get("description"));facts.put("categoryId",row.get("category_id"));facts.put("enabled",flag(row.get("enabled")));facts.put("builtin",flag(row.get("is_builtin")));facts.put("locked",flag(row.get("builtin_locked")));facts.put("sortOrder",row.get("sort_order"));return facts;}
    private Map<String,Object> item(TenantDictionaryTransaction.Context context,long id,Map<String,Object> parent,boolean overlay){var rows=jdbc.queryForList("SELECT id,tenant_id,dict_type_id,value,label,description,enabled,is_builtin,sort_order,created_by_user_id,baseline_item_id FROM dict_item WHERE id=? AND tenant_id=? FOR UPDATE",id,context.tenant());if(rows.size()!=1||!rows.getFirst().get("dict_type_id").toString().equals(parent.get("id")))throw new AccessDeniedException("Current item parent required");var facts=itemFacts(rows.getFirst(),parent);if(overlay){var baselineId=rows.getFirst().get("baseline_item_id");var base=baselineId==null?null:baseline(((Number)baselineId).longValue(),parent);facts.put("ownerKind",base==null?"ORPHAN_OVERLAY":"OVERLAY");if(base!=null){facts.put("baselineItemId",base.get("id"));facts.put("value",base.get("value"));facts.put("description",base.get("description"));facts.put("enabled",base.get("enabled"));facts.put("sortOrder",base.get("sortOrder"));}}return facts;}
    private Map<String,Object> baseline(long id,Map<String,Object> parent){var rows=jdbc.queryForList("SELECT id,tenant_id,dict_type_id,value,label,description,enabled,is_builtin,sort_order,created_by_user_id FROM dict_item WHERE id=? AND tenant_id IS NULL AND dict_type_id=? FOR UPDATE",id,parent.get("id"));if(rows.size()!=1)throw new AccessDeniedException("Current baseline required");return itemFacts(rows.getFirst(),parent);}
    private static LinkedHashMap<String,Object> itemFacts(Map<String,Object> row,Map<String,Object> parent){var facts=parentFacts(parent);facts.put("id",row.get("id").toString());facts.put("ownerTenantId",row.get("tenant_id"));facts.put("ownerKind",row.get("tenant_id")==null?"BASELINE":"CUSTOM");facts.put("creatorId",creator(row.get("created_by_user_id")));facts.put("value",row.get("value"));facts.put("label",row.get("label"));facts.put("description",row.get("description"));facts.put("enabled",flag(row.get("enabled")));facts.put("builtin",flag(row.get("is_builtin")));facts.put("sortOrder",row.get("sort_order"));return facts;}
    private static LinkedHashMap<String,Object> parentFacts(Map<String,Object> parent){var facts=new LinkedHashMap<String,Object>();facts.put("typeId",parent.get("id"));facts.put("code",parent.get("code"));facts.put("locked",parent.get("locked"));facts.put("typeEnabled",parent.get("enabled"));facts.put("typeBuiltin",parent.get("builtin"));return facts;}
    private static void newObject(Map<String,Object> facts,TenantDictionaryTransaction.Context context,String kind){facts.put("id","new");facts.put("ownerTenantId",Long.toString(context.tenant()));facts.put("ownerKind",kind);facts.put("creatorId",Long.toString(context.actor()));}
    private static Map<String,Object> typeCommand(TenantDictionaryCommands.Type command){var row=new LinkedHashMap<String,Object>();row.put("code",command.dictCode());row.put("name",command.dictName());row.put("description",command.description());row.put("categoryId",command.categoryId());row.put("enabled",command.enabled());row.put("sortOrder",command.sortOrder());return row;}
    private static Map<String,Object> itemCommand(TenantDictionaryCommands.Item command){var row=new LinkedHashMap<String,Object>();row.put("typeId",command.dictTypeId().toString());row.put("value",command.value());row.put("label",command.label());row.put("description",command.description());row.put("enabled",command.enabled());row.put("sortOrder",command.sortOrder());return row;}
    private void record(TenantDictionaryTransaction.Context context,Map<String,Object> before,Map<String,Object> after){audit.append(context.tenant(),context.action(),context.release().epoch(),before,after);}
    private long insert(String sql,Object... values){var keys=new GeneratedKeyHolder();changed(jdbc.update(connection->{var statement=connection.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);for(int i=0;i<values.length;i++)statement.setObject(i+1,values[i]);return statement;},keys));return Objects.requireNonNull(keys.getKey()).longValue();}
    private static String creator(Object value){return value instanceof Number number&&number.longValue()>0?Long.toString(number.longValue()):null;}
    private static Boolean flag(Object value){if(value instanceof Boolean b)return b;if(value instanceof Number n&&(n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Known dictionary boolean required");}
    private static void platformParent(Map<String,Object> parent){if(parent.get("ownerTenantId")!=null||!"BASELINE".equals(parent.get("ownerKind")))throw new AccessDeniedException("Platform baseline parent required");}
    private static void unlocked(Map<String,Object> row){if(!Boolean.FALSE.equals(row.get("locked")))throw new AccessDeniedException("Locked dictionary is immutable");}
    private static void changed(int count){if(count!=1)throw new IllegalStateException("Dictionary mutation lost current object");}
    private static void positive(long id){if(id<=0)throw new IllegalArgumentException("Positive dictionary ID required");}
}
