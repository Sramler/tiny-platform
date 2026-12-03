package com.tiny.platform.infrastructure.menu.pbac;

import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.util.function.Consumer;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit carrier selections only; caller must still enforce current account and business PBAC. */
public final class ExplicitNavigationSelections {
    private static final int ROLE_BATCH = 64;
    private static final int MAX_EDGES = 10000;
    private static final String EDGE_SQL = """
        SELECT child_role_id,parent_role_id FROM role_hierarchy FORCE INDEX (idx_role_hierarchy_tenant_child)
        WHERE tenant_id <=> :tenant AND child_role_id IN (:ids)
        ORDER BY child_role_id,parent_role_id LIMIT 10001
        """;
    private final NamedParameterJdbcTemplate jdbc;
    private final ZoneId zone;

    public ExplicitNavigationSelections(DataSource source, ZoneId zone) {
        jdbc = new NamedParameterJdbcTemplate(source);
        jdbc.getJdbcTemplate().setQueryTimeout(5);
        this.zone = zone;
    }

    public Set<String> read(long actor, Long tenant, Instant now) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Owned navigation transaction required");
        String scope = tenant == null ? "PLATFORM" : "TENANT";
        var subject = new HashMap<String,Object>();
        subject.put("tenant", tenant);
        subject.put("actor", actor);
        subject.put("scope", scope);
        String assignmentSql = """
            SELECT role_id,status,start_time,end_time FROM role_assignment FORCE INDEX (idx_role_assignment_scope_subject)
            WHERE tenant_id <=> :tenant AND principal_type='USER' AND BINARY principal_type=BINARY 'USER'
            AND principal_id=:actor AND scope_type=:scope AND BINARY scope_type=BINARY :scope AND scope_id <=> :tenant
            ORDER BY role_id,id LIMIT 10001
            """;
        var discovered = jdbc.queryForList(assignmentSql, subject);
        if (discovered.size() > 10000) throw denied();
        var frontier = new TreeSet<Long>();
        discovered.forEach(row -> frontier.add(id(row.get("role_id"))));
        var closure = new TreeSet<Long>();
        int edgeCount = 0;
        while (!frontier.isEmpty()) {
            var level = List.copyOf(frontier);
            closure.addAll(level);
            if (closure.size() > 10000) throw denied();
            frontier.clear();
            for (int start = 0; start < level.size(); start += ROLE_BATCH) {
                var ids = level.subList(start, Math.min(start + ROLE_BATCH, level.size()));
                var edges = jdbc.queryForList(EDGE_SQL, parameters(tenant, ids));
                edgeCount += edges.size();
                if (edgeCount > MAX_EDGES) throw denied();
                for (var edge : edges) {
                    long parent = id(edge.get("parent_role_id"));
                    if (!closure.contains(parent)) frontier.add(parent);
                }
            }
        }

        var enabled = new HashSet<Long>();
        lockedRows("""
            SELECT id,enabled,role_level,description FROM role FORCE INDEX (PRIMARY)
            WHERE id IN (:ids) AND tenant_id <=> :tenant ORDER BY id FOR SHARE
            """, tenant, closure, ROLE_BATCH, row -> {
            if (scope.equals(row.get("role_level")) && flag(row.get("enabled"))) enabled.add(id(row.get("id")));
        });
        var parents = new HashMap<Long,List<Long>>();
        var discoveredRoles = List.copyOf(closure);
        int lockedEdgeCount = 0;
        for (int start = 0; start < discoveredRoles.size(); start += ROLE_BATCH) {
            var ids = discoveredRoles.subList(start, Math.min(start + ROLE_BATCH, discoveredRoles.size()));
            var edges = jdbc.queryForList(EDGE_SQL + " FOR SHARE", parameters(tenant, ids));
            lockedEdgeCount += edges.size();
            if (lockedEdgeCount > MAX_EDGES) throw denied();
            for (var edge : edges) {
                long child = id(edge.get("child_role_id"));
                long parent = id(edge.get("parent_role_id"));
                if (!closure.contains(parent)) throw denied();
                if (enabled.contains(child) && enabled.contains(parent))
                    parents.computeIfAbsent(child, ignored -> new ArrayList<>()).add(parent);
            }
        }

        var assignments = jdbc.queryForList(assignmentSql + " FOR SHARE", subject);
        if (assignments.size() > 10000) throw denied();
        var effective = new TreeSet<Long>();
        for (var row : assignments) {
            long role = id(row.get("role_id"));
            if (!closure.contains(role)) throw denied();
            if (enabled.contains(role) && "ACTIVE".equals(row.get("status"))
                    && !now.isBefore(instant(row.get("start_time")))
                    && (row.get("end_time") == null || now.isBefore(instant(row.get("end_time")))))
                visit(role, parents, effective, new HashSet<>(), 0);
        }
        var selected = new HashSet<String>();
        lockedRows("""
            SELECT carrier_type,carrier_id FROM role_navigation_grant FORCE INDEX (PRIMARY)
            WHERE role_id IN (:ids) ORDER BY role_id,carrier_type,carrier_id LIMIT 5001 FOR SHARE
            """, tenant, effective, 5000, row -> {
            selected.add(row.get("carrier_type") + ":" + id(row.get("carrier_id")));
            if (selected.size() > 5000) throw denied();
        });
        return Set.copyOf(selected);
    }

    private static Map<String,Object> parameters(Long tenant, List<Long> ids) {
        var values = new HashMap<String,Object>();
        values.put("tenant", tenant);
        values.put("ids", ids);
        return values;
    }

    private void lockedRows(String sql, Long tenant, SortedSet<Long> roles, int limit, Consumer<Map<String,Object>> consume) {
        var ids = List.copyOf(roles);
        for (int start = 0; start < ids.size(); start += ROLE_BATCH)
            lockedBatch(sql, tenant, ids.subList(start, Math.min(start + ROLE_BATCH, ids.size())), limit, consume);
    }

    private void lockedBatch(String sql, Long tenant, List<Long> ids, int limit, Consumer<Map<String,Object>> consume) {
        var rows = jdbc.queryForList(sql, parameters(tenant, ids));
        if (rows.size() <= limit) {
            rows.forEach(consume);
            return;
        }
        // Limits apply per role. Several valid roles can exceed one role's limit together.
        if (ids.size() == 1) throw denied();
        int mid = ids.size() / 2;
        lockedBatch(sql, tenant, ids.subList(0, mid), limit, consume);
        lockedBatch(sql, tenant, ids.subList(mid, ids.size()), limit, consume);
    }
    public static boolean menuChainSelected(long id,Map<Long,Long> parents,Set<String> selected){
        var visited=new HashSet<Long>();Long current=id;
        while(current!=null){if(!visited.add(current)||visited.size()>64||!selected.contains("MENU:"+current)||!parents.containsKey(current))return false;current=parents.get(current);}
        return true;
    }
    private static void visit(long id,Map<Long,List<Long>> parents,Set<Long> selected,Set<Long> path,int depth){if(depth>32||!path.add(id))throw denied();if(selected.add(id))for(long parent:parents.getOrDefault(id,List.of()))visit(parent,parents,selected,path,depth+1);path.remove(id);}
    private Instant instant(Object value){if(value instanceof LocalDateTime d)return d.atZone(zone).toInstant();if(value instanceof java.sql.Timestamp d)return d.toLocalDateTime().atZone(zone).toInstant();throw denied();}
    private static boolean flag(Object value){return Boolean.TRUE.equals(value)||value instanceof Number n&&n.intValue()==1;}
    private static long id(Object value){if(!(value instanceof Number n)||n.longValue()<=0)throw denied();return n.longValue();}
    private static AccessDeniedException denied(){return new AccessDeniedException("Invalid explicit navigation source graph");}
}
