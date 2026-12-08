package com.tiny.platform.accesscontrol.infrastructure.jpa.navigation;

import java.util.*;
import com.tiny.platform.accesscontrol.domain.navigation.*;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.*;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Same persisted API dependency closure for role composition and runtime presentation. Never grants. */
public final class JdbcNavigationBusinessRequirements {
    public record Resolved(List<Requirement> requirements,String issue,String revision,List<Long> ownPermissionIds,List<Long> independentPermissionIds,List<String> currentExecutionPoints) {
        public Resolved {
            requirements=List.copyOf(requirements);ownPermissionIds=List.copyOf(ownPermissionIds);independentPermissionIds=List.copyOf(independentPermissionIds);
            currentExecutionPoints=List.copyOf(currentExecutionPoints);
        }
    }
    private final NamedParameterJdbcTemplate jdbc;
    public JdbcNavigationBusinessRequirements(JdbcTemplate jdbc){this.jdbc=new NamedParameterJdbcTemplate(jdbc);}
    public Map<Long,Resolved> read(String kind,Collection<Long> owners,String scope,Long tenant,Map<Long,List<Requirement>> own) {
        if(!Set.of("MENU","UI_ACTION").contains(kind)||owners.size()>10000)throw new IllegalArgumentException("Bounded navigation owners required");
        if(owners.isEmpty())return Map.of();
        String table=kind.equals("MENU")?"menu":"ui_action",column=kind.equals("MENU")?"menu_id":"ui_action_id";
        var params=new HashMap<String,Object>();params.put("ids",owners);params.put("tenant",tenant);params.put("scope",scope);params.put("routeVariable","\\{[^{}]+\\}");
        String usageColumn = kind.equals("UI_ACTION") ? "d.dependency_usage" : "'REQUIRED'";
        var rows=jdbc.queryForList("SELECT d."+column+" owner_id,d.api_endpoint_id edge_id,"+usageColumn+" dependency_usage,d.dependency_purpose,d.authorization_relation,d.business_action,d.execution_point selected_execution_point,a.id,a.title,a.method,a.uri,a.enabled,a.tenant_id,a.resource_level,"
            +"b.binding_id,b.scope binding_scope,b.tenant_execution_point,b.platform_execution_point,x.command_key,e.execution_point,f.action,h.revision operation_revision,p.id permission_id,p.enabled permission_enabled "
            +"FROM "+table+"_api_dependency d JOIN "+table+" o ON o.id=d."+column+" LEFT JOIN api_endpoint a ON a.id=d.api_endpoint_id "
            +"LEFT JOIN api_resource_binding b ON b.http_method=CONVERT(a.method USING utf8mb4) COLLATE utf8mb4_bin AND BINARY b.http_method=BINARY a.method AND BINARY REGEXP_REPLACE(b.route_template,:routeVariable,'{}')=BINARY a.uri_shape "
            +"LEFT JOIN api_resource_execution x ON x.binding_row_id=b.id AND (d.execution_point IS NULL OR BINARY d.execution_point=BINARY CASE WHEN :scope='PLATFORM' THEN x.platform_execution_point ELSE x.tenant_execution_point END) "
            +"LEFT JOIN operation_execution_binding e ON e.execution_point=CASE WHEN :scope='PLATFORM' THEN CASE WHEN x.binding_row_id IS NULL THEN b.platform_execution_point ELSE x.platform_execution_point END ELSE CASE WHEN x.binding_row_id IS NULL THEN b.tenant_execution_point ELSE x.tenant_execution_point END END "
            +"AND BINARY e.execution_point=BINARY CASE WHEN :scope='PLATFORM' THEN CASE WHEN x.binding_row_id IS NULL THEN b.platform_execution_point ELSE x.platform_execution_point END ELSE CASE WHEN x.binding_row_id IS NULL THEN b.tenant_execution_point ELSE x.tenant_execution_point END END "
            +"AND (d.execution_point IS NULL AND x.binding_row_id IS NULL AND NOT EXISTS(SELECT 1 FROM api_resource_execution known WHERE known.binding_row_id=b.id) OR BINARY d.execution_point=BINARY e.execution_point AND (x.binding_row_id IS NOT NULL OR NOT EXISTS(SELECT 1 FROM api_resource_execution known WHERE known.binding_row_id=b.id))) "
            +"LEFT JOIN operation_definition f ON f.action=e.action AND BINARY f.action=BINARY e.action AND f.revision=e.revision "
            +"LEFT JOIN operation_configuration_head h ON h.id=1 AND h.enabled=TRUE AND h.revision=f.revision "
            +"LEFT JOIN permission p ON BINARY p.permission_code=BINARY f.action AND p.normalized_tenant_id=COALESCE(:tenant,0) "
            +"WHERE o.tenant_id <=> :tenant AND BINARY o.resource_level=BINARY :scope AND d."+column+" IN(:ids) ORDER BY owner_id,d.api_endpoint_id LIMIT 100001 FOR SHARE",params);
        if(rows.size()>100000)throw new IllegalArgumentException("Navigation API dependency budget exceeded");
        var endpointIds=rows.stream().map(r->r.get("id")).filter(Objects::nonNull).distinct().toList();
        var endpointRequirements=new HashMap<Long,List<Requirement>>();var invalidEndpoints=new HashSet<Long>();
        if(!endpointIds.isEmpty()) {
            params.put("endpoints",endpointIds);
            var requirements=jdbc.queryForList("SELECT r.api_endpoint_id,r.requirement_group,r.permission_id,r.negated,r.tenant_id requirement_tenant,p.enabled permission_enabled,p.tenant_id permission_tenant FROM api_endpoint_permission_requirement r LEFT JOIN permission p ON p.id=r.permission_id WHERE r.api_endpoint_id IN(:endpoints) ORDER BY r.api_endpoint_id,r.requirement_group,r.id LIMIT 100001 FOR SHARE",params);
            if(requirements.size()>100000)throw new IllegalArgumentException("API requirements budget exceeded");
            for(var r:requirements){long id=number(r.get("api_endpoint_id"));
                if(!enabled(r.get("permission_enabled"))||!Objects.equals(tenant,r.get("permission_tenant"))||!Objects.equals(tenant,r.get("requirement_tenant"))) invalidEndpoints.add(id);
                endpointRequirements.computeIfAbsent(id,ignored->new ArrayList<>()).add(new Requirement(((Number)r.get("requirement_group")).intValue(),number(r.get("permission_id")),enabled(r.get("negated"))));
            }
        }
        return resolve(owners,scope,tenant,own,rows,endpointRequirements,invalidEndpoints);
    }
    static Map<Long,Resolved> resolve(Collection<Long> owners,String scope,Long tenant,Map<Long,List<Requirement>> own,
            List<Map<String,Object>> rows,Map<Long,List<Requirement>> endpointRequirements,Set<Long> invalidEndpoints) {
        var components=new HashMap<Long,List<List<Requirement>>>();var issues=new HashMap<Long,String>();var revisions=new HashMap<Long,StringBuilder>();
        var mandatory=new HashMap<Long,Set<Long>>();
        var executionPoints=new HashMap<Long,SortedSet<String>>();
        for(long owner:owners){
            components.put(owner,new ArrayList<>(List.of(own.getOrDefault(owner,List.of()))));revisions.put(owner,new StringBuilder());
            mandatory.put(owner,ApiDependencyRules.mandatoryPositivePermissions(own.getOrDefault(owner,List.of())));
        }
        var seenEndpoints=new HashSet<String>();
        for(var row:rows){long owner=number(row.get("owner_id"));
            if(!seenEndpoints.add(owner+":"+row.get("edge_id")))issues.put(owner,"关联接口执行映射存在歧义");
            revisions.get(owner).append(new TreeMap<>(row)).append(';');
            if(row.get("id")==null||!enabled(row.get("enabled"))||!Objects.equals(tenant,row.get("tenant_id"))||!scope.equals(row.get("resource_level"))
                    ||row.get("permission_id")==null||!enabled(row.get("permission_enabled"))||row.get("operation_revision")==null
                    ||!(scope.equals(row.get("binding_scope"))||"PLATFORM_OR_TENANT".equals(row.get("binding_scope")))) {
                issues.put(owner,"关联接口未启用，或缺少当前作用域的正式业务动作与权限映射");continue;
            }
            long endpoint=number(row.get("id"));
            var additional=endpointRequirements.getOrDefault(endpoint,List.of());
            revisions.get(owner).append(additional).append(';');
            if(invalidEndpoints.contains(endpoint))issues.put(owner,"关联接口包含停用或跨作用域权限");
            // A deployment-managed optional gesture stays reference-checked but does not grant a role prerequisite.
            if("OPTIONAL_GESTURE".equals(row.get("dependency_usage")))continue;
            if(!"REQUIRED".equals(row.get("dependency_usage"))){issues.put(owner,"接口关联用途无效");continue;}
            final Purpose purpose; final AuthorizationRelation relation;
            try {purpose=Purpose.valueOf(Objects.toString(row.get("dependency_purpose"),""));relation=AuthorizationRelation.valueOf(Objects.toString(row.get("authorization_relation"),""));}
            catch(IllegalArgumentException invalid){issues.put(owner,"接口关联用途或授权关系无效");continue;}
            long permission=number(row.get("permission_id"));
            var issue=ApiDependencyRules.issue(purpose,relation,(String)row.get("business_action"),(String)row.get("action"),mandatory.get(owner).contains(permission));
            if(!ApiDependencyRules.permitsMethod(purpose,(String)row.get("method")))issue="读取、参照和刷新用途仅支持 GET 或 HEAD 接口";
            if(issue!=null){issues.put(owner,issue);continue;}
            if(purpose==Purpose.EXECUTE && relation==AuthorizationRelation.CURRENT_ACTION && row.get("execution_point") instanceof String point)
                executionPoints.computeIfAbsent(owner,ignored->new TreeSet<>()).add(point);
            if(relation==AuthorizationRelation.INDEPENDENT_ACTION){
                components.get(owner).add(List.of(new Requirement(0,permission,false)));
            }
            // CURRENT_ACTION is already a mandatory owner atom. API supplemental groups/negations remain intact.
            components.get(owner).add(additional);
        }
        var result=new HashMap<Long,Resolved>();
        for(long owner:owners){var required=NavigationRequirementGroups.conjunction(components.get(owner));
            String issue=issues.getOrDefault(owner,"");if(required.isEmpty()&&components.get(owner).stream().anyMatch(c->!c.isEmpty()))issue="关联接口访问条件相互冲突";
            var ownIds=own.getOrDefault(owner,List.of()).stream().filter(r->!r.negated()).map(Requirement::permissionId).distinct().sorted().toList();
            var independentIds=required.stream().filter(r->!r.negated()&&!mandatory.get(owner).contains(r.permissionId())).map(Requirement::permissionId).distinct().sorted().toList();
            List<String> points=issue.isEmpty()?List.copyOf(executionPoints.getOrDefault(owner,Collections.emptySortedSet())):List.of();
            result.put(owner,new Resolved(required,issue,digest(revisions.get(owner).toString()),ownIds,independentIds,points));
        }
        return Map.copyOf(result);
    }
    private static long number(Object value){return ((Number)value).longValue();}
    private static boolean enabled(Object value){return Boolean.TRUE.equals(value)||value instanceof Number n&&n.intValue()==1;}
    private static String digest(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
