package com.tiny.platform.accesscontrol.infrastructure.jpa.navigation;

import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.InvalidConfiguration;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Configuration consistency only. It never grants, executes PDP, or replaces an object's final checks. */
public final class JdbcApiExecutionRequirements {
    private final JdbcTemplate jdbc;
    private final OperationRegistry registry;
    private final List<ExecutionContract.Module> contracts;
    public JdbcApiExecutionRequirements(JdbcTemplate jdbc,OperationRegistry registry) {this(jdbc,registry,OperationContracts.modules());}
    JdbcApiExecutionRequirements(JdbcTemplate jdbc,OperationRegistry registry,List<ExecutionContract.Module> contracts) {
        this.jdbc=Objects.requireNonNull(jdbc);this.registry=Objects.requireNonNull(registry);this.contracts=List.copyOf(contracts);
    }

    public void validateChange(long endpoint,Long tenant,List<Requirement> desired) {
        validate(endpoint,tenant,null,desired);
    }
    public void validateNewLink(long endpoint,Long tenant,String selectedPoint) {
        var desired=jdbc.queryForList("SELECT requirement_group,permission_id,negated FROM api_endpoint_permission_requirement WHERE api_endpoint_id=? AND tenant_id <=> ? ORDER BY requirement_group,id FOR SHARE",endpoint,tenant)
            .stream().map(row->new Requirement(((Number)row.get("requirement_group")).intValue(),((Number)row.get("permission_id")).longValue(),flag(row.get("negated")))).toList();
        validate(endpoint,tenant,selectedPoint,desired);
    }
    private void validate(long endpoint,Long tenant,String selectedPoint,List<Requirement> desired) {
        String scope=tenant==null?"PLATFORM":"TENANT",column=tenant==null?"platform_execution_point":"tenant_execution_point";
        var rows=jdbc.queryForList("SELECT b.id binding_id,x.command_key,CASE WHEN x.binding_row_id IS NULL THEN b."+column+" ELSE x."+column+" END execution_point "
            +"FROM api_endpoint a JOIN api_resource_binding b ON BINARY b.http_method=BINARY a.method AND BINARY REGEXP_REPLACE(b.route_template,'[{][^}]+[}]','{}')=BINARY a.uri_shape "
            +"LEFT JOIN api_resource_execution x ON x.binding_row_id=b.id WHERE a.id=? AND a.tenant_id <=> ? AND a.resource_level=? AND b.scope IN (?,'PLATFORM_OR_TENANT') ORDER BY b.id,x.command_key LIMIT 66 FOR SHARE",endpoint,tenant,scope,scope);
        if(rows.isEmpty()||rows.size()>64||rows.stream().map(row->row.get("binding_id")).distinct().count()!=1)
            throw new IllegalArgumentException("接口缺少当前作用域的唯一部署执行契约");
        var points=rows.stream().map(row->Objects.toString(row.get("execution_point"),"")).toList();
        if(selectedPoint!=null&&!points.contains(selectedPoint))throw new InvalidConfiguration("所选执行点不属于当前作用域接口");
        var selected=selectedPoint==null?points:List.of(selectedPoint);
        // Unknown is intentionally not promoted to a complete primary-only contract. Existing unreviewed
        // entries keep their current behavior until their real composite checks have been reviewed.
        var reviewed=new LinkedHashMap<String,List<Set<String>>>();
        for(String point:selected)OperationContracts.entryChecks(contracts,point,registry).ifPresent(checks->reviewed.put(point,checks));
        if(reviewed.isEmpty())return;
        var requirements=actions(desired,tenant);
        for(var entry:reviewed.entrySet()) {
            String action=registry.requireExecutionPoint(entry.getKey()).action();
            if(!ApiDependencyRules.matchesExecutionChecks(action,entry.getValue(),requirements))
                throw new InvalidConfiguration("接口补充访问要求与实际执行检查不一致（"+entry.getKey()+"）；请保留完整前置条件，不要添加部署未执行的权限条件");
        }
    }
    private List<ApiDependencyRules.ActionRequirement> actions(List<Requirement> desired,Long tenant) {
        if(desired.isEmpty())return List.of();
        if(desired.size()>64||desired.stream().anyMatch(row->row.fixedGrantCondition()!=null))throw new InvalidConfiguration("API 补充要求仅支持有界权限分组和否定条件");
        var ids=desired.stream().map(Requirement::permissionId).distinct().sorted().toList();
        var args=new ArrayList<Object>(ids);args.add(tenant);
        var rows=jdbc.queryForList("SELECT id,permission_code FROM permission WHERE id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+") AND tenant_id <=> ? AND enabled=TRUE FOR SHARE",args.toArray());
        var actions=new HashMap<Long,String>();rows.forEach(row->{String action=Objects.toString(row.get("permission_code"));registry.requireAction(action);actions.put(((Number)row.get("id")).longValue(),action);});
        if(actions.size()!=ids.size())throw new InvalidConfiguration("接口补充要求含停用、未登记或跨作用域权限");
        return desired.stream().map(row->new ApiDependencyRules.ActionRequirement(row.group(),actions.get(row.permissionId()),row.negated())).toList();
    }
    private static boolean flag(Object value){return Boolean.TRUE.equals(value)||value instanceof Number number&&number.intValue()==1;}
}
