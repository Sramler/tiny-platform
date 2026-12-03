package com.tiny.platform.infrastructure.menu.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.adapter.web.dto.*;
import java.util.*;
import java.util.function.BiConsumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;
final class MenuQueries {
    private static final String SOURCE="(SELECT menu.*,TRUE AS row_exists,'MENU' AS projection_kind,COALESCE(q.requirement_count,0) AS requirement_count,COALESCE(q.group_count,0) AS group_count,COALESCE(q.has_negated,0) AS has_negated FROM menu LEFT JOIN (SELECT menu_id,COUNT(*) AS requirement_count,COUNT(DISTINCT requirement_group) AS group_count,MAX(negated) AS has_negated FROM menu_permission_requirement WHERE tenant_id <=> :owner GROUP BY menu_id) q ON q.menu_id=menu.id) m";
    private static final String COLUMNS="m.presentation,m.id,m.tenant_id,m.resource_level,m.name,m.title,m.path,m.icon,m.show_icon,m.sort,m.component,m.redirect,m.hidden,m.keep_alive,m.type,m.parent_id,m.enabled,m.created_by";
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final MenuTransaction authorization;
    private final ObjectMapper mapper;
    MenuQueries(DataSource source,MenuTransaction authorization,ObjectMapper mapper){jdbc=new JdbcTemplate(source);named=new NamedParameterJdbcTemplate(source);this.authorization=authorization;this.mapper=mapper;}
    List<MenuView> list(MenuQuery query,String point){Objects.requireNonNull(query);return authorization.execute("carrier","list",context->read(context,query,point));}
    List<MenuView> apiDependents(MenuTransaction.Context context,long endpoint) {return read(context,new MenuQuery(null,null,null,null,null,200,0),"api-dependents",1001,endpoint,null);}
    List<MenuView> readableParents(MenuTransaction.Context context,Set<Long> ids){return ids.isEmpty()?List.of():read(context,new MenuQuery(null,null,null,null,null,200,0),"api-dependents",1001,null,ids);}
    Map<Long,String> referencePageTitles(Set<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        if (ids.size() > 200) throw new IllegalArgumentException("Bounded reference page IDs required");
        return authorization.readCatalogInTransaction(context -> {
            var pages = read(context, CONTENT_QUERY, "list", ids.size(), null, ids, null, false);
            var labels = new HashMap<Long,String>();
            for (var page : pages) if (page.type() == 1) labels.put(page.id(), page.title());
            return labels;
        });
    }
    record NavigationRows(List<MenuView> pages, Map<Long,Long> contentLinks, Set<Long> declaredRequirements) {
        NavigationRows {
            pages = List.copyOf(pages);
            contentLinks = Map.copyOf(contentLinks);
            declaredRequirements = Set.copyOf(declaredRequirements);
        }
    }

    NavigationRows navigationRows(MenuTransaction.Context context) {
        var heldPages = new HashMap<Long,Long>();
        var declared = new HashSet<Long>();
        var rows = read(context, new MenuQuery(null,null,null,null,true,200,0), "tree", 1001, null, null, null, false,
            (row, definition) -> {
                if (row.type() != 1) return;
                if (definition.get("content_page_id") instanceof Number contentPage)
                    heldPages.put(row.id(), contentPage.longValue());
                if (definition.get("required_permission_id") != null
                        || definition.get("permission") instanceof String text && !text.isBlank())
                    declared.add(row.id());
            });
        if (rows.size() > 1000) throw new AccessDeniedException("Navigation projection exceeds budget");
        return new NavigationRows(rows.stream().filter(row -> row.type() == 1).toList(), heldPages, declared);
    }
    List<MenuView> heldStructuralDirectories(MenuTransaction.Context context) {
        var parameters=new HashMap<String,Object>();parameters.put("owner",context.tenant());parameters.put("level",context.tenant()==null?"PLATFORM":"TENANT");
        var rows=named.query("SELECT "+COLUMNS+" FROM menu m WHERE m.tenant_id <=> :owner AND m.resource_level=:level AND m.type=0 AND m.enabled=TRUE ORDER BY m.id LIMIT 1001 FOR SHARE",parameters,
            (rs,index)->new MenuView(rs.getLong("id"),nullable(rs,"tenant_id"),rs.getString("resource_level"),rs.getString("name"),rs.getString("title"),rs.getString("path"),rs.getString("icon"),flag(rs,"show_icon"),rs.getInt("sort"),rs.getString("component"),rs.getString("redirect"),flag(rs,"hidden"),flag(rs,"keep_alive"),rs.getInt("type"),nullable(rs,"parent_id"),flag(rs,"enabled"),nullable(rs,"created_by"),false,List.of(),MenuView.ProjectionKind.MENU,rs.getString("presentation")));
        if(rows.size()>1000)throw new AccessDeniedException("Structural directory budget exceeded");
        bounded(rows);return rows;
    }
    Map<Long,Map<String,Object>> heldStructuralRequirementFacts(MenuTransaction.Context context,List<MenuView> directories){
        if(directories.isEmpty())return Map.of();
        var parameters=new HashMap<String,Object>();parameters.put("owner",context.tenant());parameters.put("ids",directories.stream().map(MenuView::id).toList());
        var rows=named.queryForList("SELECT menu_id,requirement_group,negated FROM menu_permission_requirement WHERE tenant_id <=> :owner AND menu_id IN(:ids) ORDER BY menu_id,id LIMIT 64001 FOR SHARE",parameters);
        if(rows.size()>64000)throw new AccessDeniedException("Structural requirement facts budget exceeded");
        var byId=new HashMap<Long,List<Map<String,Object>>>();for(var row:rows)byId.computeIfAbsent(((Number)row.get("menu_id")).longValue(),ignored->new ArrayList<>()).add(row);
        var result=new HashMap<Long,Map<String,Object>>();
        for(var directory:directories){var values=byId.getOrDefault(directory.id(),List.of());if(values.size()>64)throw new AccessDeniedException("Structural requirement facts budget exceeded");
            var groups=new HashSet<Integer>();boolean negated=false;
            for(var value:values){int group=((Number)value.get("requirement_group")).intValue();if(group<0||group>15)throw new AccessDeniedException("Invalid structural requirement group");groups.add(group);Object flag=value.get("negated");if(flag instanceof Boolean b)negated|=b;else if(flag instanceof Number n&&(n.longValue()==0||n.longValue()==1))negated|=n.longValue()==1;else throw new AccessDeniedException("Invalid structural negation fact");}
            result.put(directory.id(),Map.of("requirementCount",values.size(),"groupCount",groups.size(),"hasNegated",negated));
        }return Map.copyOf(result);
    }
    List<MenuView> tree(){return authorization.execute("carrier","list",context->{
        var rows=read(context,new MenuQuery(null,null,null,null,null,200,0),"tree-all",1001);if(rows.size()>1000)throw new AccessDeniedException("Menu tree exceeds budget");
        var byId=new HashMap<Long,MenuView>();rows.forEach(row->byId.put(row.id(),row));for(var row:rows){var path=new HashSet<Long>();var next=row;int depth=0;while(next!=null){if(!path.add(next.id())||++depth>64)throw new AccessDeniedException("Invalid menu graph");next=next.parentId()==null?null:byId.get(next.parentId());}}var children=new HashMap<Long,List<MenuView>>();var roots=new ArrayList<MenuView>();
        for(var row:rows){if(row.parentId()==null)roots.add(row);else if(byId.containsKey(row.parentId()))children.computeIfAbsent(row.parentId(),id->new ArrayList<>()).add(row);}
        var result=roots.stream().map(row->tree(row,children,new HashSet<>(),0)).toList();bounded(result);return result;
    });}
    boolean exists(String field,String value,Long exclude){if(!Set.of("name","url").contains(field)||value==null||value.isBlank()||value.length()>200||exclude!=null&&exclude<=0)throw new IllegalArgumentException("Invalid menu existence query");
        return authorization.execute("carrier","list",context->{var plan=authorization.plan(context,bindings());var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("owner",context.tenant());parameters.put("value",value);parameters.put("exclude",exclude);parameters.put("level",context.tenant()==null?"PLATFORM":"TENANT");
            var result=named.queryForObject("SELECT COUNT(*) FROM "+SOURCE+" WHERE m.tenant_id <=> :owner AND m.type IN(0,1) AND m.resource_level=:level AND "+(field.equals("url")?"m.path":"m.name")+"=:value AND (:exclude IS NULL OR m.id<>:exclude) AND ("+plan.predicate()+")",parameters,Long.class);authorization.queryAudit(context,"check-"+field,"query");return result!=null&&result>0;});
    }
    private List<MenuView> read(MenuTransaction.Context context,MenuQuery query,String point){return read(context,query,point,query.limit()==null?200:query.limit());}
    private List<MenuView> read(MenuTransaction.Context context,MenuQuery query,String point,int limit){
        return read(context,query,point,limit,null,null);
    }
    private List<MenuView> read(MenuTransaction.Context context,MenuQuery query,String point,int limit,Long endpoint,Set<Long> ids){
        return read(context,query,point,limit,endpoint,ids,null,true);
    }
    private List<MenuView> read(MenuTransaction.Context context,MenuQuery query,String point,int limit,Long endpoint,Set<Long> ids,Long referencing,boolean decorate) {
        return read(context, query, point, limit, endpoint, ids, referencing, decorate, (row, definition) -> {});
    }
    private List<MenuView> read(MenuTransaction.Context context, MenuQuery query, String point, int limit, Long endpoint,
                                Set<Long> ids, Long referencing, boolean decorate,
                                BiConsumer<MenuView,Map<String,Object>> onAuthorized) {
        var plan=authorization.plan(context,bindings());var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("owner",context.tenant());parameters.put("limit",limit);parameters.put("offset",query.offset()==null?0:query.offset());
        var clauses=new ArrayList<String>();clauses.add("m.tenant_id <=> :owner");clauses.add("m.type IN(0,1)");clauses.add("m.resource_level=:level");parameters.put("level",context.tenant()==null?"PLATFORM":"TENANT");clauses.add("("+plan.predicate()+")");
        var searchFields = Map.of("name", Objects.toString(query.name(), ""), "title", Objects.toString(query.title(), ""),
            "path", Objects.toString(query.url(), ""));
        boolean searching = searchFields.values().stream().anyMatch(value -> !value.isBlank());
        if (query.parentId() != null) {
            clauses.add("m.parent_id=:parent");
            parameters.put("parent", query.parentId());
        } else if (!searching && ids==null && referencing==null && "list".equals(point)) {
            clauses.add("m.parent_id IS NULL");
        }
        if (query.enabled() != null) {
            clauses.add("m.enabled=:enabled");
            parameters.put("enabled", query.enabled());
        }
        searchFields.forEach((column, value) -> {
            if (!value.isBlank()) {
                clauses.add("m." + column + " LIKE :" + column);
                parameters.put(column, "%" + value + "%");
            }
        });
        if(endpoint!=null){clauses.add("EXISTS(SELECT 1 FROM menu_api_dependency d WHERE d.menu_id=m.id AND d.api_endpoint_id=:endpoint)");parameters.put("endpoint",endpoint);}
        if(referencing!=null){clauses.add("m.content_page_id=:referencing");parameters.put("referencing",referencing);}
        if(ids!=null){clauses.add("m.id IN(:ids)");parameters.put("ids",ids);}
        String childSource=SOURCE.substring(0,SOURCE.length()-1)+"child";
        String leaf="NOT EXISTS(SELECT 1 FROM "+childSource+" WHERE child.tenant_id <=> :owner AND child.type IN(0,1) AND child.resource_level=:level AND child.parent_id=m.id AND ("+plan.predicate().replace("m.","child.")+")) AS leaf";

        var selectedRequirements=new HashMap<Long,List<Long>>();
        var rows=named.query("SELECT "+COLUMNS+",m.requirement_count,m.group_count,m.has_negated,"+leaf+" FROM "+SOURCE+" WHERE "+String.join(" AND ",clauses)+" ORDER BY m.sort,m.id LIMIT :limit OFFSET :offset",parameters,(rs,index)->{selectedRequirements.put(rs.getLong("id"),List.of(rs.getLong("requirement_count"),rs.getLong("group_count"),rs.getLong("has_negated")));return new MenuView(rs.getLong("id"),nullable(rs,"tenant_id"),rs.getString("resource_level"),rs.getString("name"),rs.getString("title"),rs.getString("path"),rs.getString("icon"),flag(rs,"show_icon"),rs.getInt("sort"),rs.getString("component"),rs.getString("redirect"),flag(rs,"hidden"),flag(rs,"keep_alive"),rs.getInt("type"),nullable(rs,"parent_id"),flag(rs,"enabled"),nullable(rs,"created_by"),flag(rs,"leaf"),List.of(),MenuView.ProjectionKind.MENU,rs.getString("presentation"));});
        bounded(rows);
        authorizeRows(context, point, rows, selectedRequirements, onAuthorized);
        // The resource catalog decorates authorized rows only. Navigation and dependency reads
        // have separate projection contracts and do not require this descriptive metadata.
        if (decorate && "carrier".equals(context.kind()) && !"api-dependents".equals(point)) {
            var catalogRows = withPageContents(context, rows, point, false);
            if (catalogRows != rows) bounded(catalogRows);
            rows = catalogRows;
        }
        authorization.queryAudit(context,point,"query");return rows;
    }
    private static final int SELECTION_BATCH_SIZE = 64;
    private static final int MAX_REQUIREMENTS = 64;

    void authorizeRows(MenuTransaction.Context context, String point, List<MenuView> rows,
                       Map<Long,List<Long>> selectedRequirements, BiConsumer<MenuView,Map<String,Object>> onAuthorized) {
        var sorted = rows.stream().sorted(Comparator.comparingLong(MenuView::id)).toList();
        for (int start = 0; start < sorted.size(); start += SELECTION_BATCH_SIZE) {
            var batch = sorted.subList(start, Math.min(start + SELECTION_BATCH_SIZE, sorted.size()));
            var params = new HashMap<String,Object>();
            params.put("ids", batch.stream().map(MenuView::id).toList());
            params.put("owner", context.tenant());
            params.put("rowLimit", batch.size() * MAX_REQUIREMENTS + 1);

            // Lock primary records first, then all requirement rows/ranges for these IDs.
            // An owner filter on the second query would hide invalid cross-owner entries.
            var definitions = named.queryForList("SELECT " + COLUMNS + ",m.content_page_id,m.required_permission_id,m.permission"
                + " FROM menu m FORCE INDEX (PRIMARY) WHERE m.id IN (:ids) AND m.tenant_id <=> :owner"
                + " AND m.type IN (0,1) ORDER BY m.id FOR SHARE", params);
            var byId = new HashMap<Long,Map<String,Object>>();
            for (var definition : definitions) byId.put(((Number) definition.get("id")).longValue(), definition);
            if (byId.size() != batch.size()) throw drift();

            var requirements = named.queryForList("""
                SELECT menu_id,tenant_id,requirement_group,negated
                FROM menu_permission_requirement FORCE INDEX (idx_menu_permission_requirement_menu)
                WHERE menu_id IN (:ids) ORDER BY menu_id,id LIMIT :rowLimit FOR SHARE
                """, params);
            var byMenu = new HashMap<Long,List<Map<String,Object>>>();
            for (var requirement : requirements) {
                var owner = (Number) requirement.get("tenant_id");
                if (!Objects.equals(context.tenant(), owner == null ? null : owner.longValue())) {
                    throw new AccessDeniedException("Cross-owner menu requirement drift");
                }
                long menuId = ((Number) requirement.get("menu_id")).longValue();
                var group = byMenu.computeIfAbsent(menuId, ignored -> new ArrayList<>());
                if (group.size() == MAX_REQUIREMENTS) throw new AccessDeniedException("Menu requirements exceed budget");
                group.add(requirement);
            }
            for (var selected : batch) {
                var definition = byId.get(selected.id());
                if (definition == null) throw drift();
                var facts = PbacMenuAdministration.facts(context, definition);
                if (!sameDefinition(selected, facts)) throw drift();
                facts = PbacMenuAdministration.aggregate(facts, byMenu.getOrDefault(selected.id(), List.of()));
                var expected = selectedRequirements.get(selected.id());
                if (((Number) facts.get("requirementCount")).longValue() != expected.get(0)
                        || ((Number) facts.get("groupCount")).longValue() != expected.get(1)
                        || ((Boolean) facts.get("hasNegated") ? 1L : 0L) != expected.get(2)) throw drift();
                authorization.authorize(context, point, Long.toString(selected.id()), facts, Map.of());
                onAuthorized.accept(selected, definition);
            }
        }
    }

    private static final MenuQuery CONTENT_QUERY = new MenuQuery(null,null,null,null,null,200,0);

    MenuView requireSelectableContent(MenuTransaction.Context context, long targetId) {
        var selected = read(context, CONTENT_QUERY, "tree-all", 1, null, Set.of(targetId), null, false);
        if (selected.size() != 1) throw new AccessDeniedException("当前作用域内需要可读取的内容页面");
        return selected.getFirst();
    }

    Map<Long,Long> contentLinks(MenuTransaction.Context context, List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        var parameters = new HashMap<String,Object>();
        parameters.put("owner", context.tenant()); parameters.put("ids", ids);
        var links = new HashMap<Long,Long>();
        named.query("SELECT id,content_page_id FROM menu WHERE tenant_id <=> :owner AND id IN (:ids) AND content_page_id IS NOT NULL ORDER BY id FOR SHARE",
            parameters, (org.springframework.jdbc.core.RowCallbackHandler) rs -> { links.put(rs.getLong("id"), rs.getLong("content_page_id")); });
        return links;
    }

    List<MenuView> withPageContents(MenuTransaction.Context context, List<MenuView> rows, String point, boolean detail) {
        var ownModules = withFunctionModules(context, rows);
        var ids = ownModules.stream().filter(page -> page.type() == 1 && page.projectionKind() == MenuView.ProjectionKind.MENU)
            .map(MenuView::id).toList();
        if (ids.isEmpty()) return ownModules;
        var links = contentLinks(context, ids);
        var targets = new HashMap<Long,MenuView>();
        ownModules.forEach(page -> targets.put(page.id(), page));
        var relatedIds = new HashSet<>(links.values());
        relatedIds.removeAll(targets.keySet());
        if (!relatedIds.isEmpty()) {
            var related = read(context, CONTENT_QUERY, point, relatedIds.size(), null, relatedIds, null, false);
            withFunctionModules(context, related).forEach(page -> targets.put(page.id(),page));
        }
        return ownModules.stream().map(page -> {
            if (page.type() != 1 || page.projectionKind() != MenuView.ProjectionKind.MENU) return page;
            Long targetId = links.get(page.id());
            var source = targetId == null ? null : targets.get(targetId);
            var link = targetId == null ? null : source == null ? MenuView.PageLink.unavailable() : MenuView.PageLink.to(source);
            List<MenuView.PageLink> incoming = null;
            if (detail) {
                incoming = List.of();
                if (!jdbc.queryForList("SELECT id FROM menu WHERE tenant_id <=> ? AND content_page_id=? LIMIT 1 FOR SHARE",
                        context.tenant(), page.id()).isEmpty()) {
                    var entries = read(context, CONTENT_QUERY, point, 1001, null, null, page.id(), false);
                    if (entries.size() > 1000) throw new AccessDeniedException("Page reference list exceeds budget");
                    incoming = entries.stream().map(MenuView.PageLink::to).toList();
                }
            }
            var decorated = targetId == null ? page : page.withFunctionModule(source == null ? null : source.functionModule());
            return decorated.withPageContent(link, targetId == null && MenuPageContentReferences.reusable(page), incoming);
        }).toList();
    }

    List<MenuView> withFunctionModules(MenuTransaction.Context context, List<MenuView> authorizedRows) {
        String level = context.tenant() == null ? "PLATFORM" : "TENANT";
        var paths = new LinkedHashSet<String>();
        for (var row : authorizedRows) {
            if (!Objects.equals(row.tenantId(), context.tenant()) || !level.equals(row.resourceLevel()))
                throw new AccessDeniedException("Invalid resource catalog scope");
            if (row.type() == 1 && row.projectionKind() == MenuView.ProjectionKind.MENU && row.url() != null)
                paths.add(row.url());
        }
        if (paths.isEmpty()) return authorizedRows;
        var bindings = named.queryForList("""
            SELECT b.route_path,b.entry_kind,m.module_code,m.module_name
            FROM menu_function_module_binding b
            JOIN product_function_module m ON m.module_code=b.module_code
            WHERE b.resource_level=:level AND b.route_path IN (:paths)
            """, Map.of("level", level, "paths", paths));
        if (bindings.isEmpty()) return authorizedRows;
        var modules = new HashMap<String,MenuView.FunctionModule>();
        for (var binding : bindings) {
            modules.put((String)binding.get("route_path"), new MenuView.FunctionModule(
                (String)binding.get("module_code"), (String)binding.get("module_name"),
                "REFERENCE".equals(binding.get("entry_kind"))));
        }
        return authorizedRows.stream().map(row -> {
            var module = modules.get(row.url());
            return module == null ? row : row.withFunctionModule(module);
        }).toList();
    }
    private static boolean sameDefinition(MenuView view,Map<String,Object> facts){
        var expected=new HashMap<String,Object>();expected.put("name",view.name());expected.put("title",view.title());expected.put("url",view.url());expected.put("icon",view.icon());expected.put("component",view.component());expected.put("redirect",view.redirect());expected.put("parentId",view.parentId()==null?null:view.parentId().toString());expected.put("creatorId",view.createdBy()==null?null:view.createdBy().toString());expected.put("presentation",view.presentation());expected.put("type",view.type());expected.put("sortOrder",view.sort());expected.put("showIcon",view.showIcon());expected.put("hidden",view.hidden());expected.put("keepAlive",view.keepAlive());expected.put("enabled",view.enabled());
        return expected.entrySet().stream().allMatch(entry->Objects.equals(entry.getValue(),facts.get(entry.getKey())));
    }
    private static org.springframework.web.server.ResponseStatusException drift(){return new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Menu changed during query; retry required");}

    private static MenuView tree(MenuView row,Map<Long,List<MenuView>> children,Set<Long> path,int depth){if(depth>64||!path.add(row.id()))throw new AccessDeniedException("Invalid menu graph");var values=children.getOrDefault(row.id(),List.of()).stream().map(child->tree(child,children,path,depth+1)).toList();path.remove(row.id());return row.withChildren(values);}
    void bounded(Object value){if(mapper.writeValueAsBytes(value).length>1_048_576)throw new AccessDeniedException("Menu response exceeds budget");}
    private static boolean flag(java.sql.ResultSet row,String column)throws java.sql.SQLException{Object value=row.getObject(column);if(value instanceof Boolean b)return b;if(value instanceof Number n&&(n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Invalid menu boolean fact");}
    private static Long nullable(java.sql.ResultSet row,String column)throws java.sql.SQLException{long value=row.getLong(column);return row.wasNull()?null:value;}
    private static SqlPolicyQueryCompiler.Bindings bindings(){var columns=new LinkedHashMap<PolicyModel.Attribute,String>();
        Map<String,String> text=Map.ofEntries(Map.entry("id","m.id"),Map.entry("projectionKind","m.projection_kind"),Map.entry("ownerTenantId","m.tenant_id"),Map.entry("presentation","m.presentation"),Map.entry("name","m.name"),Map.entry("title","m.title"),Map.entry("url","m.path"),Map.entry("icon","m.icon"),Map.entry("component","m.component"),Map.entry("redirect","m.redirect"),Map.entry("parentId","m.parent_id"),Map.entry("creatorId","m.created_by"));
        text.forEach((key,column)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),column));
        for(String key:List.of("showIcon","hidden","keepAlive","enabled"))columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),switch(key){case "showIcon"->"m.show_icon";case "keepAlive"->"m.keep_alive";default->"m."+key;});
        columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("type"))),"m.type");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("sortOrder"))),"m.sort");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("exists"))),"m.row_exists");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("requirementCount"))),"m.requirement_count");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("groupCount"))),"m.group_count");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("hasNegated"))),"m.has_negated");return new SqlPolicyQueryCompiler.Bindings("m.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("menu.carrier.create").attributeSchema());
    }
}
