package com.tiny.platform.infrastructure.auth.resource.pbac;

import java.util.*;
import com.tiny.platform.accesscontrol.adapter.web.dto.*;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.*;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Proves relation intent against the current deployment; never rewrites an API's global operation. */
public final class ApiDependencyValidation {
    private final JdbcTemplate jdbc;
    private final CarrierHttpBindingOwnership bindings;
    private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;
    public ApiDependencyValidation(JdbcTemplate jdbc, CarrierHttpBindingOwnership bindings,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) {
        this.jdbc = Objects.requireNonNull(jdbc); this.bindings = Objects.requireNonNull(bindings);this.registry=Objects.requireNonNull(registry);
    }
    public ApiDependencies.View view(ApiDependencyStore.Owner owner, long id, Long tenant,
            ApiDependencyStore.State state, List<CarrierView> endpoints) {
        var required = mandatoryActions(owner, id, tenant, null);
        var links = state.links().stream().map(link -> inspect(link, state.optionalGestureIds().contains(link.apiEndpointId()),
            tenant, endpoints.stream().filter(endpoint -> endpoint.id() == link.apiEndpointId()).findFirst().orElse(null), required)).toList();
        return new ApiDependencies.View(state.revision(), state.declared(), endpoints, state.optionalGestureIds(),
            scope(tenant), links, executionProvidedByReference(owner, id, tenant));
    }
    public void validateChange(ApiDependencyStore.Owner owner, long id, Long tenant, ApiDependencies.Change command,
            ApiDependencyStore.State before, List<CarrierView> endpoints) {
        ApiDependencyStore.requirePreservedManagedLinks(command, before);
        if (command.links().stream().anyMatch(link -> link.purpose() == Purpose.EXECUTE && !before.links().contains(link))
                && executionProvidedByReference(owner, id, tenant)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "引用入口的业务执行接口由目标功能维护");
        }
        var required = mandatoryActions(owner, id, tenant, null);
        for (var link : command.links()) {
            // Unclassified historical rows may be retained or removed, never guessed or silently promoted.
            if (before.optionalGestureIds().contains(link.apiEndpointId())
                    || link.purpose() == Purpose.LEGACY && before.links().contains(link)) continue;
            var result = inspect(link, false, tenant,
                endpoints.stream().filter(endpoint -> endpoint.id() == link.apiEndpointId()).findFirst().orElse(null), required);
            if (!"VALID".equals(result.validationStatus()))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, result.issue());
            if(!before.links().contains(link))
                new com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcApiExecutionRequirements(jdbc,registry).validateNewLink(link.apiEndpointId(),tenant,link.executionPoint());
        }
    }
    private boolean executionProvidedByReference(ApiDependencyStore.Owner owner, long id, Long tenant) {
        return owner == ApiDependencyStore.Owner.UI_ACTION && !jdbc.queryForList(
            "SELECT 1 FROM ui_action_function_reference WHERE source_ui_action_id=? AND owner_scope_id=COALESCE(?,0) FOR SHARE",
            Integer.class, id, tenant).isEmpty();
    }
    /** Called by the independently authorized requirements command before it replaces the owner requirements. */
    public void validateRequirements(ApiDependencyStore.Owner owner, long id, Long tenant, ResourceRequirements desired) {
        var state = new ApiDependencyStore(jdbc).read(owner, id, tenant);
        var required = mandatoryActions(owner, id, tenant, desired);
        for (var link : state.links()) {
            if (link.authorizationRelation() != AuthorizationRelation.CURRENT_ACTION) continue;
            var mapping = persistedMapping(link.apiEndpointId(), tenant, link.executionPoint());
            if (mapping == null || !required.contains(link.businessAction()) || !Objects.equals(mapping.action(), link.businessAction()))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "业务权限变更将破坏现有同动作接口关联，请先调整关联");
        }
    }
    private ApiDependencies.LinkView inspect(ApiDependencies.Link link, boolean managed, Long tenant,
            CarrierView endpoint, Set<String> mandatoryActions) {
        Actual actual = endpoint == null ? null : actual(endpoint.httpResource(), scope(tenant), link.executionPoint());
        var persisted = persistedMapping(link.apiEndpointId(), tenant, link.executionPoint());
        String issue = null;
        if (endpoint == null || !endpoint.enabled() || !Objects.equals(endpoint.tenantId(), tenant)) issue = "接口未启用或不属于当前作用域";
        else if (!ApiDependencyRules.permitsMethod(link.purpose(), endpoint.method())) issue = "读取、参照和刷新用途仅支持 GET 或 HEAD 接口";
        else if (actual == null || persisted == null) issue = "接口缺少当前作用域的唯一业务执行映射";
        else if (!actual.equals(persisted)) issue = "部署执行映射已变化，请刷新后重新配置";
        else issue = ApiDependencyRules.issue(link.purpose(), link.authorizationRelation(), link.businessAction(), actual.action(), mandatoryActions.contains(link.businessAction()));
        String status = issue == null ? "VALID" : "INVALID";
        if (issue == null && link.purpose() == Purpose.LEGACY) { status = "UNRESOLVED"; issue = "存量关联用途尚未确认"; }
        else if (link.businessAction() == null && link.purpose() == Purpose.LEGACY) status = "UNRESOLVED";
        return new ApiDependencies.LinkView(link.apiEndpointId(), link.purpose(), link.authorizationRelation(), link.businessAction(),
            managed ? "OPTIONAL_GESTURE" : "REQUIRED", managed, status, issue, actual == null ? null : actual.action(), link.executionPoint());
    }
    record Actual(String action, String point) {}
    static Actual actual(HttpResourceView view, String scope) { return actual(view,scope,null); }
    static Actual actual(HttpResourceView view, String scope,String selectedPoint) {
        if (view == null || !"REGISTERED".equals(view.status())) return null;
        var variants = view.variants().stream().filter(v -> scope.equals(v.scope()) || "PLATFORM_OR_TENANT".equals(v.scope())).toList();
        if (variants.size() != 1) return null;
        var variant=variants.getFirst();
        if(!variant.executionCommands().isEmpty() && selectedPoint==null)return null;
        var operations=variant.operations(scope).stream().filter(o->selectedPoint==null||selectedPoint.equals(o.executionPoint())).toList();
        if(operations.size()!=1)return null;
        var operation=operations.getFirst();
        if ( !"REGISTERED".equals(operation.status()) || operation.action() == null || operation.executionPoint() == null) return null;
        return new Actual(operation.action(), operation.executionPoint());
    }
    private Actual persistedMapping(long endpoint, Long tenant,String selectedPoint) {
        String column=tenant==null?"platform_execution_point":"tenant_execution_point";
        String point="CASE WHEN x.binding_row_id IS NULL THEN b."+column+" ELSE x."+column+" END";
        var values = jdbc.queryForList("SELECT f.action,e.execution_point FROM api_endpoint a "
            + "JOIN api_resource_binding b ON b.http_method=CONVERT(a.method USING utf8mb4) COLLATE utf8mb4_bin AND BINARY b.http_method=BINARY a.method AND BINARY REGEXP_REPLACE(b.route_template,'[{][^}]+[}]','{}')=BINARY a.uri_shape "
            + "LEFT JOIN api_resource_execution x ON x.binding_row_id=b.id "
            + "JOIN operation_execution_binding e ON e.execution_point=" + point + " AND BINARY e.execution_point=BINARY " + point + " "
            + "JOIN operation_definition f ON f.action=e.action AND BINARY f.action=BINARY e.action AND f.revision=e.revision "
            + "JOIN operation_configuration_head h ON h.id=1 AND h.enabled=TRUE AND h.revision=f.revision "
            + "JOIN permission p ON BINARY p.permission_code=BINARY f.action AND p.tenant_id <=> a.tenant_id AND p.enabled=TRUE "
            + "WHERE a.id=? AND a.tenant_id <=> ? AND a.resource_level=? AND a.enabled=TRUE AND b.scope IN (?,'PLATFORM_OR_TENANT') "
            + "AND (? IS NULL AND x.binding_row_id IS NULL OR BINARY e.execution_point=BINARY ?) LIMIT 2 FOR SHARE",
            endpoint, tenant, scope(tenant), scope(tenant),selectedPoint,selectedPoint);
        if (values.size() != 1) return null;
        return new Actual((String) values.getFirst().get("action"), (String) values.getFirst().get("execution_point"));
    }
    private Set<String> mandatoryActions(ApiDependencyStore.Owner owner, long id, Long tenant, ResourceRequirements candidate) {
        List<Requirement> requirements;
        if (candidate != null) requirements = candidate.values().stream().map(r -> new Requirement(r.group(), r.requiredPermissionId(), r.negated(), r.fixedGrantCondition())).toList();
        else {
            String table = owner == ApiDependencyStore.Owner.MENU ? "menu" : "ui_action";
            requirements = jdbc.queryForList("SELECT requirement_group,permission_id,negated FROM " + table + "_permission_requirement WHERE " + table + "_id=? AND tenant_id <=> ? ORDER BY requirement_group,id FOR SHARE", id, tenant)
                .stream().map(row -> new Requirement(((Number) row.get("requirement_group")).intValue(), ((Number) row.get("permission_id")).longValue(), flag(row.get("negated")))).toList();
        }
        var mandatory = ApiDependencyRules.mandatoryPositivePermissions(requirements);
        if (mandatory.isEmpty()) return Set.of();
        var params = new HashMap<String,Object>(); params.put("ids", mandatory); params.put("tenant", tenant);
        return Set.copyOf(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).queryForList(
            "SELECT p.permission_code FROM permission p JOIN operation_definition f ON f.action=CONVERT(p.permission_code USING utf8mb4) COLLATE utf8mb4_bin AND BINARY f.action=BINARY p.permission_code JOIN operation_configuration_head h ON h.id=1 AND h.enabled=TRUE AND h.revision=f.revision WHERE p.id IN(:ids) AND p.enabled=TRUE AND p.tenant_id <=> :tenant FOR SHARE", params, String.class));
    }
    private static boolean flag(Object value) { return Boolean.TRUE.equals(value) || value instanceof Number number && number.intValue() == 1; }
    private static String scope(Long tenant) { return tenant == null ? "PLATFORM" : "TENANT"; }
}
