package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Used only inside the owner PEP transaction. Fixed independent table namespaces. */
public final class ApiDependencyStore {
    public enum Owner { MENU, UI_ACTION }
    public record State(String revision, boolean declared, List<ApiDependencies.Link> links, List<Long> optionalGestureIds) {
        public State { links = List.copyOf(links); optionalGestureIds = List.copyOf(optionalGestureIds); }
        public List<Long> ids() { return links.stream().map(ApiDependencies.Link::apiEndpointId).toList(); }
    }
    private final JdbcTemplate jdbc;
    public ApiDependencyStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    /** Called after the owner's delete PEP, while its row is locked. */
    public void requireDetached(Owner owner, long id) {
        requireTransaction();
        String table = table(owner);
        if(owner==Owner.MENU)new MenuUsageReferenceStore(jdbc).requireMenuDetached(id);
        if (!jdbc.queryForList("SELECT api_endpoint_id FROM " + table + "_api_dependency WHERE " + table + "_id=? LIMIT 1 FOR SHARE", id).isEmpty())
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "请先解除接口关联后再删除");
    }
    public void requireEndpointDetached(long id) {
        requireTransaction();
        new MenuUsageReferenceStore(jdbc).requireEndpointDetached(id);
        for (Owner owner : Owner.values()) {
            String table = table(owner);
            if (!jdbc.queryForList("SELECT api_endpoint_id FROM " + table + "_api_dependency WHERE api_endpoint_id=? LIMIT 1 FOR SHARE", id).isEmpty())
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "接口仍被页面或按钮引用，请先解除关联");
        }
    }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Owned transaction required");
    }
    private static String table(Owner owner) { return owner == Owner.MENU ? "menu" : "ui_action"; }
    public State read(Owner owner, long id, Long tenant) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Owned transaction required");
        var table = table(owner);
        var rows = jdbc.queryForList("SELECT dependency_revision,dependency_declared FROM " + table + " WHERE id=? AND tenant_id <=> ? FOR UPDATE", id, tenant);
        if (rows.size() != 1) throw new AccessDeniedException("Current dependency owner required");
        var edges = jdbc.queryForList("SELECT api_endpoint_id," +
            (owner == Owner.MENU ? "'REQUIRED'" : "dependency_usage") + " AS usage_kind,dependency_purpose,authorization_relation,business_action,execution_point FROM " +
            table + "_api_dependency WHERE " + table + "_id=? ORDER BY api_endpoint_id LIMIT 101 FOR UPDATE", id);
        if (edges.size() > 100) throw new AccessDeniedException("Dependency budget exceeded");
        var links = new java.util.ArrayList<ApiDependencies.Link>();
        var optional = new java.util.ArrayList<Long>();
        for (var edge : edges) {
            long endpoint = ((Number) edge.get("api_endpoint_id")).longValue();
            links.add(new ApiDependencies.Link(endpoint,
                com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.Purpose.valueOf(edge.get("dependency_purpose").toString()),
                com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.AuthorizationRelation.valueOf(edge.get("authorization_relation").toString()),
                (String) edge.get("business_action"),(String) edge.get("execution_point")));
            if ("OPTIONAL_GESTURE".equals(edge.get("usage_kind"))) optional.add(endpoint);
            else if (!"REQUIRED".equals(edge.get("usage_kind"))) throw new IllegalStateException("Unknown dependency usage");
        }
        return new State(rows.getFirst().get("dependency_revision").toString(),
            CarrierRows.flag(rows.getFirst().get("dependency_declared")), List.copyOf(links), List.copyOf(optional));
    }
    public void change(Owner owner, long id, Long tenant, ApiDependencies.Change command, State before) {
        requireTransaction();
        if (!before.revision().equals(command.expectedRevision()))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "关联已变化，请重新加载后编辑");
        requirePreservedManagedLinks(command, before);
        String table = table(owner);
        if (jdbc.update("UPDATE " + table + " SET dependency_revision=dependency_revision+1,dependency_declared=? WHERE id=? AND tenant_id <=> ? AND dependency_revision=?", command.declared(), id, tenant, command.expectedRevision()) != 1)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "关联已变化，请重新加载后编辑");
        // Managed edges remain byte-for-byte unchanged; ordinary edits never lower REQUIRED usage.
        for (long endpoint : before.ids())
            if (!command.apiEndpointIds().contains(endpoint))
                jdbc.update("DELETE FROM " + table + "_api_dependency WHERE " + table + "_id=? AND api_endpoint_id=?", id, endpoint);
        for (var link : command.links()) {
            if (before.optionalGestureIds().contains(link.apiEndpointId())) continue;
            if (!before.ids().contains(link.apiEndpointId()))
                jdbc.update("INSERT INTO " + table + "_api_dependency(" + table + "_id,api_endpoint_id,dependency_purpose,authorization_relation,business_action,execution_point) VALUES(?,?,?,?,?,?)",
                    id, link.apiEndpointId(), link.purpose().name(), link.authorizationRelation().name(), link.businessAction(),link.executionPoint());
            else jdbc.update("UPDATE " + table + "_api_dependency SET dependency_purpose=?,authorization_relation=?,business_action=?,execution_point=? WHERE " + table + "_id=? AND api_endpoint_id=?",
                    link.purpose().name(), link.authorizationRelation().name(), link.businessAction(),link.executionPoint(), id, link.apiEndpointId());
        }
    }
    static void requirePreservedManagedLinks(ApiDependencies.Change command, State before) {
        for (var link : command.links()) {
            var prior = before.links().stream().filter(value -> value.apiEndpointId() == link.apiEndpointId()).findFirst().orElse(null);
            if (link.purpose() == com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.Purpose.LEGACY && !link.equals(prior))
                throw new IllegalArgumentException("新增或修改接口关联必须明确用途及业务动作");
        }
        for (long endpoint : before.optionalGestureIds()) {
            var prior = before.links().stream().filter(value -> value.apiEndpointId() == endpoint).findFirst().orElseThrow();
            if (!command.links().contains(prior))
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "受管手势关联须随部署配置变更");
        }
    }
}
