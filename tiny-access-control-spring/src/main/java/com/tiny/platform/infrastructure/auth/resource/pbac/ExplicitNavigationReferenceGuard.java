package com.tiny.platform.infrastructure.auth.resource.pbac;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** Called after carrier PBAC and its row lock; typed namespaces never overlap. */
public final class ExplicitNavigationReferenceGuard {
    public enum Kind { MENU, UI_ACTION }
    private final JdbcTemplate jdbc;
    public ExplicitNavigationReferenceGuard(JdbcTemplate jdbc){this.jdbc=Objects.requireNonNull(jdbc);}
    public void requireUnreferenced(Kind kind,long id){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Owned carrier mutation transaction required");
        if(id<=0)throw new IllegalArgumentException("Positive carrier ID required");
        if(!jdbc.queryForList("SELECT role_id FROM role_navigation_grant WHERE carrier_type=? AND carrier_id=? ORDER BY role_id LIMIT 1 FOR SHARE",Long.class,Objects.requireNonNull(kind).name(),id).isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"该目录、页面或按钮仍有显式角色授权，请先撤销相关导航授权后再修改关联、权限要求或删除");
    }
    public static boolean topologyChanged(Kind kind,Map<String,Object> before,Map<String,Object> after){
        var fields=kind==Kind.MENU?List.of("parentId","type","url","component","presentation"):List.of("parentMenuId","parentUiActionId","pagePath","actionKey","presentationKind");
        return fields.stream().anyMatch(field->!Objects.equals(canonical(before.get(field)),canonical(after.get(field))));
    }
    private static String canonical(Object value){return value==null?null:value.toString();}
    public static boolean requirementsChanged(List<Map<String,Object>> before,List<Map<String,Object>> after){return !atoms(before).equals(atoms(after));}
    private static Set<String> atoms(List<Map<String,Object>> rows){
        var result=new HashSet<String>();
        for(var row:rows){Object negated=row.get("negated");boolean flag=Boolean.TRUE.equals(negated)||negated instanceof Number n&&n.intValue()==1;result.add(row.get("permission_id")+":"+row.get("requirement_group")+":"+flag+":"+Objects.toString(row.get("fixed_grant_condition"),""));}
        return result;
    }
}
