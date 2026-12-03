package com.tiny.platform.infrastructure.auth.user.pbac;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Current protection of only a policy-filtered user page, in stable identity order. */
final class TenantUserPageRows {
    static final String PROJECTION="u.id,u.username,u.user_code,sp.display_name AS nickname,u.enabled,u.account_non_expired,u.account_non_locked,u.credentials_non_expired,tu.id AS membership_id,tu.status AS membership_status,tu.joined_at,tu.left_at";
    static final String PLATFORM_PROJECTION = PROJECTION + ",tu.revision AS membership_revision";
    private TenantUserPageRows() {}
    static void lock(JdbcTemplate jdbc,long tenant,List<Map<String,Object>> page){
        lock(jdbc, tenant, page, PROJECTION);
    }
    static void lock(JdbcTemplate jdbc,long tenant,List<Map<String,Object>> page,String projection){
        for(var row:page.stream().sorted(Comparator.comparingLong(value->((Number)value.get("id")).longValue())).toList()){
            var current=jdbc.queryForList("SELECT "+projection+" FROM `user` u JOIN tenant_user tu ON tu.user_id=u.id JOIN user_scope_profile sp ON sp.user_id=tu.user_id AND sp.tenant_id=tu.tenant_id AND BINARY sp.scope_type=BINARY 'TENANT' WHERE u.id=? AND tu.tenant_id=? AND u.deleted_at IS NULL FOR SHARE",row.get("id"),tenant);
            if(current.size()!=1||!row.equals(current.getFirst()))throw new ResponseStatusException(HttpStatus.CONFLICT,"User membership changed during query; retry required");
        }
    }
}
