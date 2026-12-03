package com.tiny.platform.core.dict.pbac;

import com.tiny.platform.core.dict.dto.PlatformDictionaryCommands;
import java.sql.Statement;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.AccessDeniedException;

/** Fixed mutations hold parent and object locks through authorization, audit and commit. */
final class PlatformDictionaryMutations {
    interface Audit { void append(String action,long epoch,Map<String,Object> before,Map<String,Object> after); }
    private final JdbcTemplate jdbc;
    private final PlatformDictionaryTransaction authorization;
    private final Audit audit;
    PlatformDictionaryMutations(DataSource source,PlatformDictionaryTransaction authorization,Audit audit) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authorization=authorization;this.audit=Objects.requireNonNull(audit);
    }
    long createType(PlatformDictionaryCommands.Type command) {
        Objects.requireNonNull(command);
        return authorization.execute("type","create",context->{var after=typeCommand(command);after.put("id","new");after.put("creatorId",Long.toString(context.actor()));after.put("builtin",false);after.put("locked",false);
            authorization.authorize(context,"create","new",Map.of(),after);
            long id=insert("INSERT INTO dict_type(dict_code,dict_name,description,category_id,enabled,sort_order,tenant_id,is_builtin,builtin_locked,created_at,updated_at,created_by,updated_by,created_by_user_id) VALUES(?,?,?,?,?,?,NULL,0,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?,?,?)",
                command.dictCode(),command.dictName(),command.description(),command.categoryId(),command.enabled(),command.sortOrder(),Long.toString(context.actor()),Long.toString(context.actor()),context.actor());
            after.put("id",Long.toString(id));audit.append(context.action(),context.release().epoch(),Map.of(),after);return id;});
    }
    void updateType(long id,PlatformDictionaryCommands.Type command) {
        positive(id);Objects.requireNonNull(command);
        authorization.execute("type","update",context->{var before=type(id);unlocked(before);var after=new LinkedHashMap<>(before);after.putAll(typeCommand(command));
            authorization.authorize(context,"update",Long.toString(id),before,after);
            changed(jdbc.update("UPDATE dict_type SET dict_code=?,dict_name=?,description=?,category_id=?,enabled=?,sort_order=?,updated_at=CURRENT_TIMESTAMP,updated_by=? WHERE id=? AND tenant_id IS NULL",
                command.dictCode(),command.dictName(),command.description(),command.categoryId(),command.enabled(),command.sortOrder(),Long.toString(context.actor()),id));
            audit.append(context.action(),context.release().epoch(),before,after);return null;});
    }
    void deleteTypes(List<Long> ids,boolean batch) {
        var targets=new PlatformDictionaryCommands.Batch(ids).values();
        authorization.execute("type","delete",context->{var rows=new ArrayList<Map<String,Object>>();for(long id:targets){var row=type(id);unlocked(row);rows.add(row);}
            for(var row:rows){long id=Long.parseLong(row.get("id").toString());
                if(!jdbc.queryForList("SELECT id FROM dict_item WHERE dict_type_id=? LIMIT 1 FOR UPDATE",id).isEmpty())throw new IllegalStateException("Dictionary type must be empty before deletion");
                authorization.authorize(context,batch?"batch-delete":"delete",Long.toString(id),row,Map.of());}
            for(var row:rows){changed(jdbc.update("DELETE FROM dict_type WHERE id=? AND tenant_id IS NULL",row.get("id")));audit.append(context.action(),context.release().epoch(),row,Map.of());}return null;});
    }
    long createItem(PlatformDictionaryCommands.Item command) {
        Objects.requireNonNull(command);
        return authorization.execute("item","create",context->{var parent=type(command.dictTypeId());unlocked(parent);var before=parentFacts(parent);var after=new LinkedHashMap<>(before);after.putAll(itemCommand(command));after.put("id","new");after.put("creatorId",Long.toString(context.actor()));after.put("builtin",false);
            authorization.authorize(context,"create","new",before,after);
            long id=insert("INSERT INTO dict_item(dict_type_id,value,label,description,enabled,sort_order,tenant_id,is_builtin,created_at,updated_at,created_by,updated_by,created_by_user_id) VALUES(?,?,?,?,?,?,NULL,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?,?,?)",
                command.dictTypeId(),command.value(),command.label(),command.description(),command.enabled(),command.sortOrder(),Long.toString(context.actor()),Long.toString(context.actor()),context.actor());
            after.put("id",Long.toString(id));audit.append(context.action(),context.release().epoch(),before,after);return id;});
    }
    void updateItem(long id,PlatformDictionaryCommands.Item command) {
        positive(id);Objects.requireNonNull(command);
        authorization.execute("item","update",context->{var parent=type(command.dictTypeId());unlocked(parent);var before=item(id,parent);
            var after=new LinkedHashMap<>(before);after.putAll(itemCommand(command));authorization.authorize(context,"update",Long.toString(id),before,after);
            changed(jdbc.update("UPDATE dict_item SET value=?,label=?,description=?,enabled=?,sort_order=?,updated_at=CURRENT_TIMESTAMP,updated_by=? WHERE id=? AND tenant_id IS NULL AND dict_type_id=?",
                command.value(),command.label(),command.description(),command.enabled(),command.sortOrder(),Long.toString(context.actor()),id,command.dictTypeId()));
            audit.append(context.action(),context.release().epoch(),before,after);return null;});
    }
    void deleteItems(List<Long> ids,boolean batch) {
        var targets=new PlatformDictionaryCommands.Batch(ids).values();
        authorization.execute("item","delete",context->{
            // The first read discovers parents only; every object is re-read under locks below.
            var parents=new TreeMap<Long,Map<String,Object>>();var discovered=new HashMap<Long,Long>();
            for(long id:targets){var values=jdbc.queryForList("SELECT dict_type_id FROM dict_item WHERE id=? AND tenant_id IS NULL",Long.class,id);if(values.size()!=1)throw new AccessDeniedException("Current platform item required");discovered.put(id,values.getFirst());parents.put(values.getFirst(),null);}
            for(long parent:new ArrayList<>(parents.keySet())){var row=type(parent);unlocked(row);parents.put(parent,row);}
            var rows=new ArrayList<Map<String,Object>>();for(long id:targets){var row=item(id,parents.get(discovered.get(id)));noOverlay(row);authorization.authorize(context,batch?"batch-delete":"delete",Long.toString(id),row,Map.of());rows.add(row);}
            for(var row:rows){changed(jdbc.update("DELETE FROM dict_item WHERE id=? AND tenant_id IS NULL",row.get("id")));audit.append(context.action(),context.release().epoch(),row,Map.of());}return null;});
    }
    private Map<String,Object> type(long id) {
        var rows=jdbc.queryForList("SELECT id,dict_code,dict_name,description,category_id,enabled,is_builtin,builtin_locked,sort_order,created_by_user_id FROM dict_type WHERE id=? AND tenant_id IS NULL FOR UPDATE",id);
        if(rows.size()!=1)throw new AccessDeniedException("Current platform type required");var row=rows.getFirst();var facts=new LinkedHashMap<String,Object>();
        facts.put("id",row.get("id").toString());facts.put("creatorId",creator(row.get("created_by_user_id")));facts.put("code",row.get("dict_code"));facts.put("name",row.get("dict_name"));facts.put("description",row.get("description"));facts.put("categoryId",row.get("category_id"));facts.put("enabled",flag(row.get("enabled")));facts.put("builtin",flag(row.get("is_builtin")));facts.put("locked",flag(row.get("builtin_locked")));facts.put("sortOrder",row.get("sort_order"));return facts;
    }
    private Map<String,Object> item(long id,Map<String,Object> parent) {
        var rows=jdbc.queryForList("SELECT id,dict_type_id,value,label,description,enabled,is_builtin,sort_order,created_by_user_id FROM dict_item WHERE id=? AND tenant_id IS NULL FOR UPDATE",id);
        if(rows.size()!=1||!rows.getFirst().get("dict_type_id").toString().equals(parent.get("id")))throw new AccessDeniedException("Current item parent required");
        var row=rows.getFirst();var facts=parentFacts(parent);facts.put("id",row.get("id").toString());facts.put("creatorId",creator(row.get("created_by_user_id")));facts.put("value",row.get("value"));facts.put("label",row.get("label"));facts.put("description",row.get("description"));facts.put("enabled",flag(row.get("enabled")));facts.put("builtin",flag(row.get("is_builtin")));facts.put("sortOrder",row.get("sort_order"));return facts;
    }
    private void noOverlay(Map<String,Object> item){if(!jdbc.queryForList("SELECT id FROM dict_item WHERE baseline_item_id=? LIMIT 1 FOR UPDATE",item.get("id")).isEmpty())throw new IllegalStateException("Tenant overlays must be resolved before removing their baseline");}
    private static LinkedHashMap<String,Object> parentFacts(Map<String,Object> parent){var facts=new LinkedHashMap<String,Object>();facts.put("typeId",parent.get("id"));facts.put("code",parent.get("code"));facts.put("locked",parent.get("locked"));facts.put("typeEnabled",parent.get("enabled"));facts.put("typeBuiltin",parent.get("builtin"));return facts;}
    private static Map<String,Object> typeCommand(PlatformDictionaryCommands.Type command){var row=new LinkedHashMap<String,Object>();row.put("code",command.dictCode());row.put("name",command.dictName());row.put("description",command.description());row.put("categoryId",command.categoryId());row.put("enabled",command.enabled());row.put("sortOrder",command.sortOrder());return row;}
    private static Map<String,Object> itemCommand(PlatformDictionaryCommands.Item command){var row=new LinkedHashMap<String,Object>();row.put("typeId",command.dictTypeId().toString());row.put("value",command.value());row.put("label",command.label());row.put("description",command.description());row.put("enabled",command.enabled());row.put("sortOrder",command.sortOrder());return row;}
    private long insert(String sql,Object... values){var keys=new GeneratedKeyHolder();changed(jdbc.update(connection->{var statement=connection.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);for(int i=0;i<values.length;i++)statement.setObject(i+1,values[i]);return statement;},keys));return Objects.requireNonNull(keys.getKey()).longValue();}
    private static String creator(Object value){return value instanceof Number number&&number.longValue()>0?Long.toString(number.longValue()):null;}
    private static Boolean flag(Object value){if(value instanceof Boolean b)return b;if(value instanceof Number n&&(n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Known dictionary boolean required");}
    private static void unlocked(Map<String,Object> row){if(!Boolean.FALSE.equals(row.get("locked")))throw new AccessDeniedException("Locked dictionary is immutable");}
    private static void changed(int count){if(count!=1)throw new IllegalStateException("Dictionary mutation lost current object");}
    private static void positive(long id){if(id<=0)throw new IllegalArgumentException("Positive dictionary ID required");}
}
