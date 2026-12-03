package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.infrastructure.auth.resource.pbac.NavigationRequirementRows.Requirement;
import com.tiny.platform.infrastructure.menu.pbac.ExplicitNavigationSelections;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuNavigation;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Current presentation hints, with correlated sources and policy denial preserved. */
public final class PbacUiActionNavigation {
    public record Item(long id,String actionKey,String title,boolean conditional) {}
    public record Snapshot(long actorId,Long tenantId,long policyEpoch,Instant validUntil,List<Item> items) {
        public Snapshot {items=List.copyOf(items);}
    }
    private final UiActionProjectionTransaction authorization;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final ExplicitNavigationSelections selections;
    private final PbacMenuNavigation menuNavigation;
    public PbacUiActionNavigation(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,Clock clock,ZoneId zone,Duration age,ObjectMapper mapper,PbacMenuNavigation menuNavigation,Consumer<PbacExecutionService.AuditRecord> audit) {
        this.menuNavigation=Objects.requireNonNull(menuNavigation);
        authorization=new UiActionProjectionTransaction(source,manager,releases,registry,clock,zone,age,audit);
        jdbc=new NamedParameterJdbcTemplate(source);this.mapper=mapper;this.clock=clock;selections=new ExplicitNavigationSelections(source,zone);
    }
    public Snapshot read(String pagePath) {
        if(pagePath==null||!pagePath.startsWith("/")||pagePath.contains("//")||pagePath.contains("\\")||pagePath.contains("?")||pagePath.contains("#")||pagePath.contains("%")||pagePath.contains("{")||pagePath.contains("}")||pagePath.length()>200||!pagePath.equals(pagePath.trim())||Arrays.stream(pagePath.split("/",-1)).anyMatch(part->part.equals(".")||part.equals(".."))||pagePath.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Canonical local page path required");
        return authorization.execute("navigation","read",context->{
            var parameters=new HashMap<String,Object>();parameters.put("owner",context.tenant());parameters.put("level",context.tenant()==null?"PLATFORM":"TENANT");parameters.put("page",pagePath);
            var referenceIds = jdbc.queryForList("""
                SELECT id FROM menu WHERE tenant_id <=> :owner AND resource_level=:level
                AND BINARY path=BINARY :page AND content_page_id IS NOT NULL ORDER BY id LIMIT 2 FOR SHARE
                """, parameters, Long.class);
            if (referenceIds.size() > 1) throw new AccessDeniedException("Ambiguous page reference");
            var reference = referenceIds.isEmpty() ? null : menuNavigation.requireReferencedContent(
                referenceIds.getFirst(), pagePath, context.actor(), context.tenant(), context.release().epoch());
            if (reference != null) parameters.put("page", reference.page().url());
            var selected=selections.read(context.actor(),context.tenant(),clock.instant());
            var menuParents=new HashMap<Long,Long>();
            var selectedMenus=selected.stream().filter(key->key.startsWith("MENU:")).map(key->Long.parseLong(key.substring(5))).sorted().toList();
            parameters.put("selectedMenus",selectedMenus);
            var menuRows=selectedMenus.isEmpty()?List.<Map<String,Object>>of():jdbc.queryForList("SELECT m.*,COALESCE(q.requirement_count,0) requirement_count,COALESCE(q.group_count,0) group_count,COALESCE(q.has_negated,0) has_negated FROM menu m LEFT JOIN (SELECT menu_id,COUNT(*) requirement_count,COUNT(DISTINCT requirement_group) group_count,MAX(negated) has_negated FROM menu_permission_requirement WHERE tenant_id <=> :owner GROUP BY menu_id) q ON q.menu_id=m.id WHERE m.tenant_id <=> :owner AND BINARY m.resource_level=BINARY :level AND m.enabled=1 AND m.id IN(:selectedMenus) ORDER BY m.id LIMIT 5001 FOR SHARE",parameters);
            if(menuRows.size()>5000)throw new AccessDeniedException("Selected menu closure budget exceeded");
            for(var menu:menuRows){
                boolean denyFree=true;
                var projections=((Number)menu.get("type")).intValue()==0?List.of("MENU","STRUCTURAL_ANCESTOR"):List.of("MENU");
                for(String projection:projections)if(!authorization.menuDenyFree(context,parentMenuFacts(menu,projection))){denyFree=false;break;}
                if(denyFree)menuParents.put(((Number)menu.get("id")).longValue(),menu.get("parent_id")==null?null:((Number)menu.get("parent_id")).longValue());
            }
            if(jdbc.queryForList("SELECT c.id FROM ui_action c WHERE c.tenant_id <=> :owner AND BINARY c.page_path=BINARY :page ORDER BY c.id LIMIT 1001 FOR SHARE",parameters).size()>1000)throw new AccessDeniedException("UI page budget exceeded");
            String source="(SELECT u.*,TRUE AS row_exists,'CARRIER' AS projection_kind,COALESCE(q.requirement_count,0) AS requirement_count,COALESCE(q.group_count,0) AS group_count,COALESCE(q.has_negated,0) AS has_negated FROM ui_action u LEFT JOIN (SELECT ui_action_id,COUNT(*) AS requirement_count,COUNT(DISTINCT requirement_group) AS group_count,MAX(negated) AS has_negated FROM ui_action_permission_requirement WHERE tenant_id <=> :owner GROUP BY ui_action_id) q ON q.ui_action_id=u.id) c";
            var fields=new LinkedHashMap<PolicyModel.Attribute,String>();
            Map.of("id","id","ownerTenantId","tenant_id","creatorId","created_by","name","name","title","title","actionKey","action_key","pagePath","page_path","parentMenuId","parent_menu_id","sortOrder","sort","enabled","enabled").forEach((key,column)->fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),"c."+column));
            Map.of("exists","row_exists","projectionKind","projection_kind","requirementCount","requirement_count","groupCount","group_count","hasNegated","has_negated").forEach((key,column)->fields.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),"c."+column));
            var plan=authorization.plan(context,new SqlPolicyQueryCompiler.Bindings("c.tenant_id",fields,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("api-endpoint.create").attributeSchema()));parameters.putAll(plan.parameters());
            var rows=jdbc.queryForList("SELECT c.* FROM "+source+" WHERE c.tenant_id <=> :owner AND c.resource_level=:level AND BINARY c.page_path=BINARY :page AND c.enabled=1 AND ("+plan.predicate()+") ORDER BY c.sort,c.id LIMIT 1001 FOR SHARE",parameters);
            if(rows.size()>1000)throw new AccessDeniedException("UI projection budget exceeded");
            var actionParents=new HashMap<Long,Long>();var actionMenus=new HashMap<Long,Long>();
            for(var row:rows){long id=((Number)row.get("id")).longValue();actionParents.put(id,row.get("parent_ui_action_id")==null?null:((Number)row.get("parent_ui_action_id")).longValue());actionMenus.put(id,row.get("parent_menu_id")==null?null:((Number)row.get("parent_menu_id")).longValue());}
            var requirements=requirements(context,rows,parameters);var actions=new LinkedHashSet<String>();requirements.values().forEach(values->values.forEach(value->actions.add(value.action())));
            var pageRequirements=pageRequirements(context,actionMenus.values(),menuParents,menuRows,parameters);
            pageRequirements.values().forEach(values->values.forEach(value->actions.add(value.action())));
            var sources=authorization.navigationSources(context,actions);var projection=new NavigationDependencyProjection();var states=new HashMap<String,NavigationDependencyProjection.State>();
            for(String action:actions){var operation=authorization.navigationOperation(action);states.put(action,projection.assess(new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),action,operation.resourceType(),true,dependencyFacts(context.facts()),clock.instant()),sources.grants(),context.release().policies(),context.release().platformConstraints()));}
            pageRequirements.forEach((id,values)->{if(!NavigationRequirementRows.satisfied(values,states))menuParents.remove(id);});
            var result=new ArrayList<Item>();var keys=new HashSet<String>();
            for(var row:rows){long id=((Number)row.get("id")).longValue();String key=Objects.toString(row.get("action_key"),"");if(!com.tiny.platform.accesscontrol.domain.model.ResourceIdentifier.isValid(key)||!keys.add(key))throw new AccessDeniedException("Invalid UI action identity");
                if (reference == null) {
                    if (!actionChainSelected(id,actionParents,actionMenus,menuParents,selected)) continue;
                } else if (!selectedActionChain(id,reference.page().id(),actionParents,actionMenus,selected)) continue;
                var bindings=requirements.getOrDefault(id,List.of());if(bindings.isEmpty())continue;
                var groups=new HashMap<Integer,Boolean>();boolean conditional=false;
                for(var binding:bindings){var state=states.get(binding.action());groups.merge(binding.group(),NavigationDependencyProjection.navigationRequirementSatisfied(state,binding.negated()),(a,b)->a&&b);conditional|=state==NavigationDependencyProjection.State.CONDITIONAL;}
                if(!groups.containsValue(true))continue;
                var facts=new HashMap<String,Object>();facts.put("id",Long.toString(id));facts.put("ownerTenantId",context.tenant()==null?null:context.tenant().toString());facts.put("projectionKind","CARRIER");facts.put("creatorId",row.get("created_by"));facts.put("name",row.get("name"));facts.put("title",row.get("title"));facts.put("actionKey",key);facts.put("pagePath",row.get("page_path"));facts.put("parentMenuId",row.get("parent_menu_id"));facts.put("sortOrder",row.get("sort"));facts.put("enabled",true);facts.put("requirementCount",bindings.size());facts.put("groupCount",groups.size());facts.put("hasNegated",bindings.stream().anyMatch(Requirement::negated));
                authorization.authorize(context,"read",Long.toString(id),facts,Map.of());result.add(new Item(id,key,Objects.toString(row.get("title"),""),conditional));
            }
            var allowedActions=new HashSet<Long>();for(var item:result)allowedActions.add(item.id());
            result.removeIf(item->!parentActionsAllowed(item.id(),actionParents,allowedActions));
            var until = sources.validUntil();
            if (reference != null && reference.validUntil().isBefore(until)) until = reference.validUntil();
            var snapshot=new Snapshot(context.actor(),context.tenant(),context.release().epoch(),until,result);
            if(mapper.writeValueAsBytes(snapshot).length>1_048_576)throw new AccessDeniedException("UI projection response budget exceeded");
            authorization.queryAudit(context,"read","page");if(!clock.instant().isBefore(until))throw new AccessDeniedException("UI projection expired");return snapshot;
        });
    }
    /** Step-up authentication is acquired when the operation runs, not when its entry is rendered.
     * Keep the original facts for the navigation PEP; only the dependency hint leaves recency unknown. */
    static Map<PolicyModel.Attribute,PolicyModel.Value> dependencyFacts(Map<PolicyModel.Attribute,PolicyModel.Value> current) {
        var facts=new HashMap<>(current);
        facts.remove((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")));
        return Map.copyOf(facts);
    }
    private static Map<String,Object> parentMenuFacts(Map<String,Object> row,String projection){
        var facts=new HashMap<String,Object>();
        Map.ofEntries(Map.entry("id","id"),Map.entry("ownerTenantId","tenant_id"),Map.entry("creatorId","created_by"),Map.entry("name","name"),Map.entry("title","title"),Map.entry("url","path"),Map.entry("icon","icon"),Map.entry("component","component"),Map.entry("redirect","redirect"),Map.entry("presentation","presentation"),Map.entry("parentId","parent_id"),Map.entry("type","type"),Map.entry("sortOrder","sort"),Map.entry("requirementCount","requirement_count"),Map.entry("groupCount","group_count")).forEach((key,column)->facts.put(key,row.get(column)));
        Map.of("showIcon","show_icon","hidden","hidden","keepAlive","keep_alive","enabled","enabled","hasNegated","has_negated").forEach((key,column)->facts.put(key,CarrierRows.flag(row.get(column))));
        facts.put("projectionKind",projection);return facts;
    }
    static boolean actionChainSelected(long id,Map<Long,Long> actionParents,Map<Long,Long> actionMenus,Map<Long,Long> menuParents,Set<String> selected){
        Long owner=actionMenus.get(id);
        if(owner==null || !ExplicitNavigationSelections.menuChainSelected(owner,menuParents,selected))return false;
        return selectedActionChain(id,owner,actionParents,actionMenus,selected);
    }
    static boolean selectedActionChain(long id,Long owner,Map<Long,Long> actionParents,Map<Long,Long> actionMenus,Set<String> selected) {
        if (owner == null) return false;
        var visited=new HashSet<Long>();Long current=id;
        while(current!=null){if(!visited.add(current)||visited.size()>64||!selected.contains("UI_ACTION:"+current)||!actionParents.containsKey(current)||!owner.equals(actionMenus.get(current)))return false;current=actionParents.get(current);}
        return true;
    }
    static boolean parentActionsAllowed(long id,Map<Long,Long> parents,Set<Long> allowed){
        var visited=new HashSet<Long>();Long current=id;
        while(current!=null){if(!visited.add(current)||visited.size()>64||!allowed.contains(current)||!parents.containsKey(current))return false;current=parents.get(current);}
        return true;
    }
    private Map<Long,List<Requirement>> pageRequirements(UiActionProjectionTransaction.Context context,
            Collection<Long> owners,Map<Long,Long> parents,List<Map<String,Object>> menus,Map<String,Object> parameters) {
        var ids=new HashSet<Long>();
        for(Long owner:owners){var seen=new HashSet<Long>();Long id=owner;
            while(id!=null&&parents.containsKey(id)){if(!seen.add(id)||seen.size()>64)throw new AccessDeniedException("Invalid menu hierarchy");ids.add(id);id=parents.get(id);}}
        for(var menu:menus)if(((Number)menu.get("type")).intValue()!=1)ids.remove(((Number)menu.get("id")).longValue());
        if(ids.isEmpty())return Map.of();
        parameters.put("pageIds",ids);
        var rows=jdbc.queryForList("SELECT r.*,p.permission_code,p.enabled AS permission_enabled FROM menu_permission_requirement r LEFT JOIN permission p ON p.id=r.permission_id AND p.normalized_tenant_id=COALESCE(:owner,0) WHERE r.menu_id IN (:pageIds) ORDER BY r.menu_id,r.requirement_group,r.id LIMIT 64001 FOR SHARE",parameters);
        var result=NavigationRequirementRows.parse(rows,context.tenant(),"menu_id","permission_enabled",authorization::registeredAction);
        for(var menu:menus){long id=((Number)menu.get("id")).longValue();
            if(ids.contains(id)&&!result.containsKey(id)&&(menu.get("required_permission_id")!=null||menu.get("permission") instanceof String text&&!text.isBlank()))throw new AccessDeniedException("Missing menu requirement metadata");}
        return result;
    }
    private Map<Long,List<Requirement>> requirements(UiActionProjectionTransaction.Context context,List<Map<String,Object>> carriers,Map<String,Object> parameters){
        if(carriers.isEmpty())return Map.of();parameters.put("ids",carriers.stream().map(row->row.get("id")).toList());
        var rows=jdbc.queryForList("SELECT r.*,p.permission_code,p.enabled AS permission_enabled FROM ui_action_permission_requirement r LEFT JOIN permission p ON p.id=r.permission_id AND p.normalized_tenant_id=COALESCE(:owner,0) WHERE r.ui_action_id IN (:ids) ORDER BY r.ui_action_id,r.requirement_group,r.id LIMIT 64001 FOR SHARE",parameters);
        var result=NavigationRequirementRows.parse(rows,context.tenant(),"ui_action_id","permission_enabled",authorization::registeredAction);
        for(var carrier:carriers)if(!result.containsKey(((Number)carrier.get("id")).longValue())&&(carrier.get("required_permission_id")!=null||carrier.get("permission") instanceof String text&&!text.isBlank()))throw new AccessDeniedException("Missing UI requirement metadata");
        var own=new HashMap<Long,List<com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement>>();
        for(var row:rows)own.computeIfAbsent(((Number)row.get("ui_action_id")).longValue(),ignored->new ArrayList<>()).add(
            new com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement(((Number)row.get("requirement_group")).intValue(),((Number)row.get("permission_id")).longValue(),Boolean.TRUE.equals(row.get("negated"))||row.get("negated") instanceof Number n&&n.intValue()==1));
        var closure=new com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcNavigationBusinessRequirements(jdbc.getJdbcTemplate())
            .read("UI_ACTION",carriers.stream().map(r->((Number)r.get("id")).longValue()).toList(),context.scope().kind().name(),context.tenant(),own);
        var ids=closure.values().stream().flatMap(r->r.requirements().stream()).map(r->r.permissionId()).distinct().toList();
        if(ids.isEmpty())return Map.of();parameters.put("dependencyPermissions",ids);
        var actions=new HashMap<Long,String>();
        jdbc.queryForList("SELECT id,permission_code FROM permission WHERE id IN(:dependencyPermissions) AND normalized_tenant_id=COALESCE(:owner,0) AND enabled=1 FOR SHARE",parameters)
            .forEach(r->{String action=r.get("permission_code").toString();if(authorization.registeredAction(action))actions.put(((Number)r.get("id")).longValue(),action);});
        var resolved=new HashMap<Long,List<Requirement>>();
        closure.forEach((id,value)->{
            if(value.issue().isEmpty()&&value.requirements().stream().allMatch(r->actions.containsKey(r.permissionId())))
                resolved.put(id,value.requirements().stream().map(r->new Requirement(actions.get(r.permissionId()),r.group(),r.negated())).toList());
        });
        return Map.copyOf(resolved);
    }
}
