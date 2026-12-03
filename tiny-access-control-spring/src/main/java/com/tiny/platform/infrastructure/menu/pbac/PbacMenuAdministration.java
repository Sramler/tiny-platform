package com.tiny.platform.infrastructure.menu.pbac;
import com.tiny.platform.infrastructure.auth.resource.pbac.ApiDependencyStore;
import com.tiny.platform.infrastructure.auth.resource.pbac.RequirementsRevisionStore;
import com.tiny.platform.infrastructure.auth.resource.pbac.RequirementPermissionFacts;
import com.tiny.platform.infrastructure.auth.resource.pbac.ExplicitNavigationReferenceGuard;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.adapter.web.dto.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
/** Final menu namespace PEP. Every affected menu and requirement is authorized before commit. */
public final class PbacMenuAdministration {
    @FunctionalInterface public interface MutationAudit {void append(Long tenant,long actor,String action,long epoch,Map<String,Object> before,Map<String,Object> after);}
    @FunctionalInterface public interface VersionBump {void bump(Long tenant,long actor,String reason);}
    private final com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration carriers;
    private final JdbcTemplate jdbc;
    private final MenuTransaction authorization;
    private final MenuQueries queries;
    private final MenuPageContentReferences pageContents;
    private final MutationAudit audit;
    private final VersionBump version;
    private final Clock clock;
    private final ZoneId zone;
    public PbacMenuAdministration(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,Duration recentAge,ObjectMapper mapper,Consumer<PbacExecutionService.AuditRecord> decisions,MutationAudit audit,VersionBump version,com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration carriers) {
        this.carriers=Objects.requireNonNull(carriers);
        jdbc=new JdbcTemplate(source);pageContents=new MenuPageContentReferences(jdbc);authorization=new MenuTransaction(source,manager,releases,registry,clock,zone,recentAge,decisions);queries=new MenuQueries(source,authorization,mapper);this.audit=Objects.requireNonNull(audit);this.version=Objects.requireNonNull(version);this.clock=clock;this.zone=zone;
    }
    public ApiDependencies.View dependencies(long id) {
        positive(id);return authorization.execute("carrier","view",context->{
            var menu=row(context,id);requirePage(menu);authorization.authorize(context,"api-dependents",Long.toString(id),menu,Map.of());
            var state=new com.tiny.platform.infrastructure.auth.resource.pbac.ApiDependencyStore(jdbc).read(com.tiny.platform.infrastructure.auth.resource.pbac.ApiDependencyStore.Owner.MENU,id,context.tenant());
            return carriers.dependencyView(ApiDependencyStore.Owner.MENU,id,context.tenant(),state,carriers.dependencyEndpoints(state.ids()));
        });
    }
    public void dependencies(long id,ApiDependencies.Change command) {
        positive(id);Objects.requireNonNull(command);authorization.execute("carrier","update",context->{
            var menu=row(context,id);requirePage(menu);authorization.authorize(context,"update",Long.toString(id),menu,menu);
            MenuPageContentReferences.requireOwnContent(menu);
            var store=new com.tiny.platform.infrastructure.auth.resource.pbac.ApiDependencyStore(jdbc);
            var state=store.read(com.tiny.platform.infrastructure.auth.resource.pbac.ApiDependencyStore.Owner.MENU,id,context.tenant());
            var all=new ArrayList<>(state.ids());all.addAll(command.apiEndpointIds());var endpoints=carriers.dependencyEndpoints(all);
            carriers.validateDependencies(ApiDependencyStore.Owner.MENU,id,context.tenant(),command,state,endpoints);
            store.change(com.tiny.platform.infrastructure.auth.resource.pbac.ApiDependencyStore.Owner.MENU,id,context.tenant(),command,state);
            var before=new HashMap<>(menu);before.put("apiDependencies",state);
            var after=new HashMap<>(menu);after.put("apiDependencies",command);
            audit.append(context.tenant(),context.actor(),context.action(),context.release().epoch(),before,after);
            version.bump(context.tenant(),context.actor(),"pbac-menu-api-dependencies");return null;
        });
    }
    public MenuUsageReferences.View usageReferences(long id) {
        positive(id);
        return authorization.execute("carrier","view",context->{
            var source=row(context,id);requirePage(source);
            authorization.authorize(context,"api-dependents",Long.toString(id),source,Map.of());
            var store=new com.tiny.platform.infrastructure.auth.resource.pbac.MenuUsageReferenceStore(jdbc);
            var state=store.read(id,context.tenant());var incoming=store.incoming(id,context.tenant());
            var available=store.availableContracts(context.tenant(),context.tenant()==null?"PLATFORM":"TENANT").stream().filter(reference->reference.targetMenuId()!=id).toList();
            var targetIds=new HashSet<Long>();state.references().forEach(reference->targetIds.add(reference.targetMenuId()));available.forEach(reference->targetIds.add(reference.targetMenuId()));
            var targets=queries.readableParents(context,targetIds);
            var existingTargetIds=state.references().stream().map(MenuUsageReferences.Reference::targetMenuId).collect(java.util.stream.Collectors.toSet());
            if(!targets.stream().map(MenuView::id).collect(java.util.stream.Collectors.toSet()).containsAll(existingTargetIds))
                throw new AccessDeniedException("Complete existing reference targets must be readable before editing");
            var sources=queries.readableParents(context,incoming.stream().map(MenuUsageReferences.Incoming::sourceMenuId).collect(java.util.stream.Collectors.toSet()));
            var readable=sources.stream().map(MenuView::id).collect(java.util.stream.Collectors.toSet());
            var visibleIncoming=incoming.stream().filter(value->readable.contains(value.sourceMenuId())).toList();
            var readableTargets=targets.stream().map(MenuView::id).collect(java.util.stream.Collectors.toSet());
            available=available.stream().filter(reference->readableTargets.contains(reference.targetMenuId())).toList();
            var projectedEndpointIds=available.stream().map(MenuUsageReferences.Reference::apiEndpointId).collect(java.util.stream.Collectors.toSet());
            visibleIncoming.forEach(reference->projectedEndpointIds.add(reference.apiEndpointId()));
            var options=carriers.readableDependencyEndpoints(projectedEndpointIds);
            var readableEndpoints=options.stream().map(CarrierView::id).collect(java.util.stream.Collectors.toSet());
            var candidates=available.stream().filter(reference->readableEndpoints.contains(reference.apiEndpointId())).toList();
            visibleIncoming=visibleIncoming.stream().filter(reference->readableEndpoints.contains(reference.apiEndpointId())).toList();
            var endpointIds=new ArrayList<Long>();
            state.references().forEach(value->endpointIds.add(value.apiEndpointId()));
            visibleIncoming.forEach(value->endpointIds.add(value.apiEndpointId()));
            var endpoints=new LinkedHashMap<Long,CarrierView>();
            carriers.dependencyEndpoints(endpointIds).forEach(value->endpoints.put(value.id(),value));options.forEach(value->endpoints.put(value.id(),value));
            return new MenuUsageReferences.View(state.revision(),state.references(),targets,List.copyOf(endpoints.values()),visibleIncoming,sources,candidates);
        });
    }
    public void usageReferences(long id,MenuUsageReferences.Change command) {
        positive(id);Objects.requireNonNull(command);
        authorization.execute("carrier","update",context->{
            var source=row(context,id);requirePage(source);
            authorization.authorize(context,"update",Long.toString(id),source,source);
            MenuPageContentReferences.requireOwnContent(source);
            if(command.references().stream().anyMatch(reference->reference.targetMenuId()==id))throw new IllegalArgumentException("A cross-module reference requires a different target page");
            var store=new com.tiny.platform.infrastructure.auth.resource.pbac.MenuUsageReferenceStore(jdbc);
            var before=store.read(id,context.tenant());
            var desiredTargets=command.references().stream().map(MenuUsageReferences.Reference::targetMenuId).collect(java.util.stream.Collectors.toSet());
            var targetIds=new HashSet<>(desiredTargets);before.references().forEach(reference->targetIds.add(reference.targetMenuId()));
            authorization.withAction(context,"carrier","view",read->{
                var targets=queries.readableParents(read,targetIds);
                if(targets.size()!=targetIds.size()||targets.stream().anyMatch(target->target.type()!=1||(desiredTargets.contains(target.id())&&!target.enabled())))
                    throw new AccessDeniedException("Every target must be a current readable enabled page in the same scope");
                return null;
            });
            var endpointIds=new ArrayList<Long>();before.references().forEach(reference->endpointIds.add(reference.apiEndpointId()));command.references().forEach(reference->endpointIds.add(reference.apiEndpointId()));
            carriers.dependencyEndpoints(endpointIds);
            store.validateEndpoints(context.tenant(),context.tenant()==null?"PLATFORM":"TENANT",command.references());
            store.change(id,context.tenant(),context.actor(),command,before);
            var old=new HashMap<>(source);old.put("usageReferences",before);
            var after=new HashMap<>(source);after.put("usageReferences",command.references());
            audit.append(context.tenant(),context.actor(),context.action(),context.release().epoch(),old,after);
            version.bump(context.tenant(),context.actor(),"pbac-menu-usage-references");return null;
        });
    }
    private static void requirePage(Map<String,Object> menu) {
        if(!(menu.get("type") instanceof Number type)||type.intValue()!=1)throw new IllegalArgumentException("API dependencies belong to a page, not a directory");
    }
    /** Reverse explicit dependencies; all carrier namespaces retain current PBAC in one transaction. */
    public ApiDependents apiDependents(long endpoint){positive(endpoint);return authorization.execute("carrier","view",context->{
        carriers.requireDependencyEndpoint(endpoint);
        var result=new ArrayList<ApiDependents.Owner>();
        var menus=queries.apiDependents(context,endpoint);
        if(menus.size()>1000)throw new AccessDeniedException("Dependency owner budget exceeded");
        var actions=carriers.apiDependents(endpoint);
        var parentPages=new HashSet<Long>();var parentTabs=new HashSet<Long>();
        for(var action:actions){if(action.parentMenuId()!=null)parentPages.add(action.parentMenuId());if(action.parentUiActionId()!=null)parentTabs.add(action.parentUiActionId());}
        var pages=new HashMap<Long,MenuView>();queries.readableParents(context,parentPages).forEach(value->pages.put(value.id(),value));
        var tabs=new HashMap<Long,CarrierView>();carriers.readableDependencyParents(parentTabs).stream().filter(value->"TAB".equals(value.presentationKind())).forEach(value->tabs.put(value.id(),value));
        var menuIds=new HashSet<>(jdbc.queryForList("SELECT d.menu_id FROM menu_api_dependency d JOIN menu m ON m.id=d.menu_id WHERE d.api_endpoint_id=? AND m.tenant_id <=> ? AND m.resource_level=?",Long.class,endpoint,context.tenant(),context.tenant()==null?"PLATFORM":"TENANT"));
        var actionUsages=new HashMap<Long,String>();
        jdbc.query("SELECT d.ui_action_id,d.dependency_usage FROM ui_action_api_dependency d JOIN ui_action u ON u.id=d.ui_action_id WHERE d.api_endpoint_id=? AND u.tenant_id <=> ? AND u.resource_level=?",
            (org.springframework.jdbc.core.RowCallbackHandler) rs -> actionUsages.put(rs.getLong(1),rs.getString(2)),endpoint,context.tenant(),context.tenant()==null?"PLATFORM":"TENANT");
        for(var menu:menus)if(menuIds.contains(menu.id()))result.add(new ApiDependents.Owner("MENU",menu.id(),menu.title(),menu.name(),"PAGE",menu.id(),null,menu.title(),null,menu.enabled(),"REQUIRED"));
        for(var action:actions)if(actionUsages.containsKey(action.id())){
            var page=pages.get(action.parentMenuId());var tab=tabs.get(action.parentUiActionId());
            if(tab!=null&&!Objects.equals(tab.parentMenuId(),action.parentMenuId()))tab=null;
            result.add(new ApiDependents.Owner("UI_ACTION",action.id(),action.title(),action.name(),action.presentationKind(),action.parentMenuId(),action.parentUiActionId(),page==null?null:page.title(),tab==null?null:tab.title(),action.enabled(),actionUsages.get(action.id())));
        }
        var view=new ApiDependents(result,false);queries.bounded(view);return view;
    });}
    public List<MenuView> list(MenuQuery query){return queries.list(query,"list");}
    public List<MenuView> treeAll(){return queries.tree();}
    public MenuView detail(long id) { return detail(id, "view", "api-dependents"); }
    public MenuView editDetail(long id) { return detail(id, "edit-read", "edit-read"); }
    private MenuView detail(long id, String access, String point) {positive(id);return authorization.execute("carrier",access,context->{
        var current=row(context,id);
        if ("edit-read".equals(access)) requireNotAccountPage(current);
        authorization.authorize(context,point,Long.toString(id),current,Map.of());
        var view=new MenuView(id,context.tenant(),context.tenant()==null?"PLATFORM":"TENANT",(String)current.get("name"),(String)current.get("title"),(String)current.get("url"),(String)current.get("icon"),
            flag(current.get("showIcon")),((Number)current.get("sortOrder")).intValue(),(String)current.get("component"),(String)current.get("redirect"),flag(current.get("hidden")),flag(current.get("keepAlive")),
            ((Number)current.get("type")).intValue(),current.get("parentId")==null?null:Long.valueOf(current.get("parentId").toString()),flag(current.get("enabled")),current.get("creatorId")==null?null:Long.valueOf(current.get("creatorId").toString()),true,List.of(),MenuView.ProjectionKind.MENU,(String)current.get("presentation"));
        var result = queries.withPageContents(context, List.of(view), point, true).getFirst();
        queries.bounded(result);return result;
    });}
    public List<MenuView> children(long parent){positive(parent);return queries.list(new MenuQuery(null,null,null,parent,null,200,0),"parent");}
    public boolean nameExists(String value,Long exclude){return queries.exists("name",value,exclude);}
    public boolean urlExists(String value,Long exclude){return queries.exists("url",value,exclude);}
    public long create(MenuCommands.Mutation command){Objects.requireNonNull(command);return authorization.execute("carrier","create",context->{
        var rows=lockTopology(context,null,command.definition().parentId(),command.definition().contentPageId());var desired=List.<Map<String,Object>>of();var after=aggregate(definition(context,command.definition()),desired);requireNotAccountPage(after);after.put("id","new-menu");after.put("requiredPermissionId",primary(desired));validateParent(rows,null,command.definition().parentId());validatePresentation(rows,null,command.definition());authorization.authorize(context,"create","new-menu",Map.of(),after);unique(context,null,command.definition());
        Long contentSource = MenuPageContentReferences.desiredSource(null,command.definition());
        pageContents.protectProductEntry(context.tenant()==null?"PLATFORM":"TENANT",command.definition().url());
        if (contentSource != null) validateSource(context,rows,contentSource,null,command.definition().parentId());
        var keys=new GeneratedKeyHolder();jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO menu(content_page_id,presentation,tenant_id,resource_level,name,title,path,icon,show_icon,sort,component,redirect,hidden,keep_alive,permission,required_permission_id,type,parent_id,enabled,created_at,created_by,updated_at,updated_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,NULL,NULL,?,?,?,?,?,?,?)",java.sql.Statement.RETURN_GENERATED_KEYS);
            Object[] values={contentSource,command.definition().presentation(),context.tenant(),context.tenant()==null?"PLATFORM":"TENANT",after.get("name"),after.get("title"),after.get("url"),after.get("icon"),after.get("showIcon"),after.get("sortOrder"),after.get("component"),after.get("redirect"),after.get("hidden"),after.get("keepAlive"),after.get("type"),after.get("parentId"),after.get("enabled"),now(),context.actor(),now(),context.actor()};for(int i=0;i<values.length;i++)statement.setObject(i+1,values[i]);return statement;},keys);
        long id=Objects.requireNonNull(keys.getKey()).longValue();

        finish(context,"create",id,Map.of(),row(context,id));version.bump(context.tenant(),context.actor(),"pbac-menu-create");return id;
    });}
    public void update(long id,MenuCommands.Mutation command){positive(id);Objects.requireNonNull(command);authorization.execute("carrier","update",context->{
        var rows=lockTopology(context,id,command.definition().parentId(),command.definition().contentPageId());var before=row(context,id);requireNotAccountPage(before);var intended=requirementRows(context,id);var after=aggregate(definition(context,command.definition()),intended);requireNotAccountPage(after);after.put("id",Long.toString(id));after.put("creatorId",before.get("creatorId"));after.put("requiredPermissionId",primary(intended));validateParent(rows,id,command.definition().parentId());validatePresentation(rows,id,command.definition());authorization.authorize(context,"update",Long.toString(id),before,after);
        Long previous = (Long)before.get("contentPageId");
        Long desiredSource = MenuPageContentReferences.desiredSource(previous,command.definition());
        boolean changedSource = !Objects.equals(previous,desiredSource);
        pageContents.guardUpdate(context,id,before,after,changedSource);
        if (changedSource) {
            new ExplicitNavigationReferenceGuard(jdbc).requireUnreferenced(ExplicitNavigationReferenceGuard.Kind.MENU,id);
            if (!jdbc.queryForList("SELECT id FROM ui_action WHERE parent_menu_id=? LIMIT 1 FOR SHARE",id).isEmpty())
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"请先解除入口自身的按钮和页签关联，再调整内容来源");
            new ApiDependencyStore(jdbc).requireDetached(ApiDependencyStore.Owner.MENU,id);
            if (desiredSource != null) validateSource(context,rows,desiredSource,id,command.definition().parentId());
        }
        if (desiredSource != null && Objects.equals(desiredSource,command.definition().parentId()))
            throw new IllegalArgumentException("页签不能引用所属父页面");
        validateDefinitionReferences(jdbc,id,before,after);
        if(ExplicitNavigationReferenceGuard.topologyChanged(ExplicitNavigationReferenceGuard.Kind.MENU,before,after))new ExplicitNavigationReferenceGuard(jdbc).requireUnreferenced(ExplicitNavigationReferenceGuard.Kind.MENU,id);
        unique(context,id,command.definition());
        if(jdbc.update("UPDATE menu SET content_page_id=?,presentation=?,name=?,title=?,path=?,icon=?,show_icon=?,sort=?,component=?,redirect=?,hidden=?,keep_alive=?,type=?,parent_id=?,enabled=?,updated_at=?,updated_by=? WHERE id=? AND tenant_id <=> ?",desiredSource,command.definition().presentation(),after.get("name"),after.get("title"),after.get("url"),after.get("icon"),after.get("showIcon"),after.get("sortOrder"),after.get("component"),after.get("redirect"),after.get("hidden"),after.get("keepAlive"),after.get("type"),after.get("parentId"),after.get("enabled"),now(),context.actor(),id,context.tenant())!=1)throw new AccessDeniedException("Current menu required");
        finish(context,"update",id,before,row(context,id));version.bump(context.tenant(),context.actor(),"pbac-menu-update");return null;
    });}
    private void validateSource(MenuTransaction.Context context,Map<Long,Map<String,Object>> locked,long sourceId,Long entryId,Long parentId) {
        if (require(locked,sourceId).get("contentPageId") != null)
            throw new AccessDeniedException("需要独立页面，不能串联页面引用");
        authorization.withAction(context,"carrier","list",read -> {
            var source = queries.requireSelectableContent(read,sourceId);
            MenuPageContentReferences.verifySource(source, context.tenant(), entryId, parentId);
            return null;
        });
    }

    static void validateDefinitionReferences(JdbcTemplate jdbc,long id,Map<String,Object> before,Map<String,Object> after){
        boolean typeChanged=((Number)before.get("type")).intValue()!=((Number)after.get("type")).intValue();
        if((typeChanged||!Objects.equals(before.get("url"),after.get("url")))
            && !jdbc.queryForList("SELECT id FROM ui_action WHERE parent_menu_id=? LIMIT 1 FOR SHARE",id).isEmpty())
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"请先解除页签和按钮关联后再修改页面路径或类型");
        if(typeChanged||!Objects.equals(before.get("url"),after.get("url")))
            new com.tiny.platform.infrastructure.auth.resource.pbac.MenuUsageReferenceStore(jdbc).requireMenuDetached(id);
        if(typeChanged)new ApiDependencyStore(jdbc).requireDetached(ApiDependencyStore.Owner.MENU,id);
    }
    public void sort(long id,MenuCommands.Sort command){positive(id);Objects.requireNonNull(command);authorization.execute("carrier","update",context->{var before=row(context,id);var after=new HashMap<>(before);after.put("sortOrder",command.sort());authorization.authorize(context,"sort",Long.toString(id),before,after);if(jdbc.update("UPDATE menu SET sort=?,updated_at=?,updated_by=? WHERE id=? AND tenant_id <=> ?",command.sort(),now(),context.actor(),id,context.tenant())!=1)throw new AccessDeniedException("Current menu required");finish(context,"sort",id,before,row(context,id));version.bump(context.tenant(),context.actor(),"pbac-menu-sort");return null;});}
    public void delete(long id){positive(id);delete(List.of(id),"delete");}
    public void batchDelete(MenuCommands.Batch command){Objects.requireNonNull(command);delete(command.values(),"batch-delete");}
    private void delete(List<Long> roots,String point){authorization.execute("carrier","delete",context->{
        var rows=lockSubtree(context,roots);var all=new LinkedHashSet<Long>();for(long root:roots){require(rows,root);descendants(rows,root,all,new HashSet<>(),0);}
        if(all.size()>1000)throw new AccessDeniedException("Menu deletion exceeds budget");
        for(long id:all){if(!jdbc.queryForList("SELECT id FROM ui_action WHERE parent_menu_id=? LIMIT 1 FOR SHARE",id).isEmpty())throw new AccessDeniedException("Detach related UI actions through their own control plane first");if(!jdbc.queryForList("SELECT id FROM menu WHERE parent_id=? AND NOT (tenant_id <=> ?) LIMIT 1 FOR SHARE",id,context.tenant()).isEmpty())throw new AccessDeniedException("Invalid cross-owner menu relationship");var before=row(context,id);rows.put(id,before);var after=tombstone(context);authorization.authorize(context,point,Long.toString(id),before,after);}
        for(long id:all) {
            var existing=require(rows,id);
            requireNotAccountPage(existing);
            pageContents.protectProductEntry(context.tenant()==null?"PLATFORM":"TENANT",(String)existing.get("url"));
            pageContents.protectSource(id);
        }
        for(long id:all)new ExplicitNavigationReferenceGuard(jdbc).requireUnreferenced(ExplicitNavigationReferenceGuard.Kind.MENU,id);
        for(long id:all)new ApiDependencyStore(jdbc).requireDetached(ApiDependencyStore.Owner.MENU,id);
        for(long id:all)if(((Number)require(rows,id).get("requirementCount")).intValue()>0)authorization.withAction(context,"requirement","change",binding->{changeRequirements(binding,id,new ResourceRequirements(new RequirementsRevisionStore(jdbc).readRevision(RequirementsRevisionStore.Owner.MENU,id,context.tenant()),List.of()),require(rows,id));return null;});
        for(long id:all){var before=require(rows,id);jdbc.update("DELETE FROM menu_permission_requirement WHERE tenant_id <=> ? AND menu_id=?",context.tenant(),id);if(jdbc.update("DELETE FROM menu WHERE id=? AND tenant_id <=> ?",id,context.tenant())!=1)throw new AccessDeniedException("Current menu required");finish(context,point,id,before,tombstone(context));}
        version.bump(context.tenant(),context.actor(),"pbac-menu-delete");return null;
    });}
    public RequirementsView requirements(long id){positive(id);return authorization.execute("requirement","read",context->{
        var menu=row(context,id);var entries=requirementRows(context,id);var facts=requirementAggregate(menu,entries);authorization.authorize(context,"read",Long.toString(id),facts,Map.of());
        var values=new ArrayList<RequirementsView.Value>();
        for(var entry:entries){var resolved=RequirementPermissionFacts.resolve(jdbc,context.tenant(),facts,entry,false,authorization::registeredAction);
            authorization.authorize(context,"read",Long.toString(id),resolved.facts(),Map.of());values.add(resolved.view(entry));
        }
        var result=new RequirementsView(new RequirementsRevisionStore(jdbc).readRevision(RequirementsRevisionStore.Owner.MENU,id,context.tenant()),values);queries.bounded(result);return result;
    });}
    public void requirements(long id,ResourceRequirements command){positive(id);Objects.requireNonNull(command);authorization.execute("requirement","change",context->{changeRequirements(context,id,command);version.bump(context.tenant(),context.actor(),"pbac-menu-requirements");return null;});}
    private void changeRequirements(MenuTransaction.Context context,long id,ResourceRequirements command){changeRequirements(context,id,command,null);}
    private void changeRequirements(MenuTransaction.Context context,long id,ResourceRequirements command,Map<String,Object> original){
        var menu=row(context,id);requireNotAccountPage(menu);var old=requirementRows(context,id);var desired=desired(command);var before=requirementAggregate(original==null?menu:original,old);var after=requirementAggregate(menu,desired);after.put("requiredPermissionId",primary(desired));
        authorization.authorize(context,"change",Long.toString(id),before,after);
        var keys=new LinkedHashMap<String,Map<String,Object>>();old.forEach(entry->keys.put(atomKey(entry),entry));desired.forEach(entry->keys.put(atomKey(entry),entry));
        for(var entry:keys.values()){boolean existed=old.stream().anyMatch(value->atomKey(value).equals(atomKey(entry))),exists=desired.stream().anyMatch(value->atomKey(value).equals(atomKey(entry)));var was=atom(context,before,entry,false);var next=atom(context,after,entry,exists);was.put("exists",existed);next.put("exists",exists);authorization.authorize(context,"change",Long.toString(id),was,next);}
        if(ExplicitNavigationReferenceGuard.requirementsChanged(old,desired))new ExplicitNavigationReferenceGuard(jdbc).requireUnreferenced(ExplicitNavigationReferenceGuard.Kind.MENU,id);
        carriers.validateDependencyRequirements(ApiDependencyStore.Owner.MENU,id,context.tenant(),command);
        new RequirementsRevisionStore(jdbc).compareAndAdvance(RequirementsRevisionStore.Owner.MENU,id,context.tenant(),command.expectedRevision());
        jdbc.update("DELETE FROM menu_permission_requirement WHERE tenant_id <=> ? AND menu_id=?",context.tenant(),id);int order=1;for(var entry:desired)jdbc.update("INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated,fixed_grant_condition,created_at,created_by,updated_at,updated_by) VALUES(?,?,?,?,?,?,?,?,?,?,?)",context.tenant(),id,entry.get("requirement_group"),order++,entry.get("permission_id"),entry.get("negated"),entry.get("fixed_grant_condition"),now(),context.actor(),now(),context.actor());
        Long primary=desired.size()==1&&!flag(desired.getFirst().get("negated"))?((Number)desired.getFirst().get("permission_id")).longValue():null;
        if(jdbc.update("UPDATE menu SET required_permission_id=?,permission=NULL,updated_at=?,updated_by=? WHERE id=? AND tenant_id <=> ?",primary,now(),context.actor(),id,context.tenant())!=1)throw new AccessDeniedException("Current menu required");
        authorization.authorize(context,"change",Long.toString(id),before,requirementAggregate(row(context,id),requirementRows(context,id)));var auditBefore=new HashMap<>(before);auditBefore.put("requirements",old);var auditAfter=new HashMap<>(after);auditAfter.put("requirements",desired);audit.append(context.tenant(),context.actor(),context.action(),context.release().epoch(),auditBefore,auditAfter);
    }
    private Map<String,Object> atom(MenuTransaction.Context context,Map<String,Object> base,Map<String,Object> entry,boolean attaching){
        var resolved=RequirementPermissionFacts.resolve(jdbc,context.tenant(),base,entry,attaching,authorization::registeredAction);
        if(attaching && entry.get("fixed_grant_condition") instanceof String document)
            authorization.operationRegistry().requireAction(Objects.toString(resolved.facts().get("permissionCode"))).attributeSchema()
                .validate(com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(document));
        return resolved.facts();
    }
    private static List<Map<String,Object>> desired(ResourceRequirements command){return command.values().stream().map(value->{var row=new HashMap<String,Object>();row.put("permission_id",value.requiredPermissionId());row.put("requirement_group",value.group());row.put("negated",value.negated());row.put("fixed_grant_condition",value.fixedGrantCondition());if(value.fixedGrantCondition()!=null)com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(value.fixedGrantCondition());return (Map<String,Object>)row;}).toList();}
    private static String primary(List<Map<String,Object>> entries){return entries.size()==1&&!flag(entries.getFirst().get("negated"))?entries.getFirst().get("permission_id").toString():null;}
    private static String atomKey(Map<String,Object> entry){return entry.get("permission_id")+":"+entry.get("requirement_group")+":"+flag(entry.get("negated"));}
    private static Map<String,Object> requirementAggregate(Map<String,Object> menu,List<Map<String,Object>> entries){var result=aggregate(menu,entries);result.put("projectionKind","REQUIREMENT_SET");return result;}
    static Map<String,Object> aggregate(Map<String,Object> menu,List<Map<String,Object>> entries){var facts=new HashMap<>(menu);facts.put("requirementCount",entries.size());facts.put("groupCount",entries.stream().map(entry->entry.get("requirement_group")).distinct().count());facts.put("hasNegated",entries.stream().anyMatch(entry->flag(entry.get("negated"))));return facts;}
    private List<Map<String,Object>> requirementRows(MenuTransaction.Context context,long id){if(!jdbc.queryForList("SELECT id FROM menu_permission_requirement WHERE menu_id=? AND NOT (tenant_id <=> ?) LIMIT 1 FOR SHARE",id,context.tenant()).isEmpty())throw new AccessDeniedException("Cross-owner menu requirement drift");var entries=jdbc.queryForList("SELECT permission_id,requirement_group,negated,fixed_grant_condition FROM menu_permission_requirement WHERE tenant_id <=> ? AND menu_id=? ORDER BY requirement_group,sort_order,id LIMIT 65 FOR UPDATE",context.tenant(),id);if(entries.size()>64)throw new AccessDeniedException("Menu requirements exceed budget");return entries;}
    private void finish(MenuTransaction.Context context,String point,long id,Map<String,Object> before,Map<String,Object> after){authorization.authorize(context,point,Long.toString(id),before,after);audit.append(context.tenant(),context.actor(),context.action(),context.release().epoch(),before,after);}
    // Discover only the affected graph, then lock in stable ID order and reject topology drift.
    private Map<Long,Map<String,Object>> lockTopology(MenuTransaction.Context context,Long target,Long parent,Long contentPage){
        var planned=new TreeMap<Long,Map<String,Object>>();
        discoverAncestors(context,target,planned);discoverAncestors(context,parent,planned);
        if(contentPage!=null)discoverAncestors(context,contentPage,planned);
        if(target!=null)for(var child:childrenRows(context,target,false))planned.put(((Number)child.get("id")).longValue(),child);
        var held=holdGraph(context,planned);
        if(target!=null)verifyChildren(context,target,held);
        return held;
    }
    private void discoverAncestors(MenuTransaction.Context context,Long id,Map<Long,Map<String,Object>> planned){
        var path=new HashSet<Long>();int depth=0;
        while(id!=null){if(!path.add(id)||++depth>64)throw new AccessDeniedException("Invalid menu ancestry");
            var values=jdbc.queryForList("SELECT * FROM menu WHERE id=? AND tenant_id <=> ? AND type IN(0,1)",id,context.tenant());
            if(values.size()!=1)throw new AccessDeniedException("Current owner menu required");
            var value=values.getFirst();planned.put(id,value);id=value.get("parent_id")==null?null:((Number)value.get("parent_id")).longValue();
        }
    }
    private Map<Long,Map<String,Object>> lockSubtree(MenuTransaction.Context context,List<Long> roots){
        var planned=new TreeMap<Long,Map<String,Object>>();var queue=new ArrayDeque<Long>(roots);var visited=new HashSet<Long>();
        while(!queue.isEmpty()){long id=queue.removeFirst();if(!visited.add(id))continue;
            var values=jdbc.queryForList("SELECT * FROM menu WHERE id=? AND tenant_id <=> ? AND type IN(0,1)",id,context.tenant());
            if(values.size()!=1)throw new AccessDeniedException("Current owner menu required");planned.put(id,values.getFirst());
            if(planned.size()>1000)throw new AccessDeniedException("Menu deletion exceeds budget");
            for(var child:childrenRows(context,id,false))queue.addLast(((Number)child.get("id")).longValue());
        }
        var held=holdGraph(context,planned);for(long id:held.keySet())verifyChildren(context,id,held);return held;
    }
    private List<Map<String,Object>> childrenRows(MenuTransaction.Context context,long parent,boolean locking){
        var values=jdbc.queryForList("SELECT * FROM menu FORCE INDEX (idx_menu_tenant_parent_sort) WHERE tenant_id <=> ? AND parent_id=? ORDER BY sort,id LIMIT 1001"+(locking?" FOR UPDATE":""),context.tenant(),parent);
        if(values.size()>1000)throw new AccessDeniedException("Menu child set exceeds budget");return values;
    }
    private Map<Long,Map<String,Object>> holdGraph(MenuTransaction.Context context,Map<Long,Map<String,Object>> planned){
        var held=new LinkedHashMap<Long,Map<String,Object>>();
        for(var entry:planned.entrySet()){
            var current=row(context,entry.getKey());var expected=entry.getValue().get("parent_id");
            if(!Objects.equals(current.get("parentId"),expected==null?null:expected.toString()))throw topologyDrift();
            held.put(entry.getKey(),current);
        }return held;
    }
    private void verifyChildren(MenuTransaction.Context context,long parent,Map<Long,Map<String,Object>> held){
        for(var child:childrenRows(context,parent,true)){
            var value=held.get(((Number)child.get("id")).longValue());
            if(value==null||!Objects.equals(value.get("parentId"),Long.toString(parent)))throw topologyDrift();
        }
    }
    private static org.springframework.web.server.ResponseStatusException topologyDrift(){return new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Menu topology changed; retry required");}
    private Map<String,Object> row(MenuTransaction.Context context,long id){var rows=jdbc.queryForList("SELECT * FROM menu WHERE id=? AND tenant_id <=> ? AND type IN(0,1) FOR UPDATE",id,context.tenant());if(rows.size()!=1)throw new AccessDeniedException("Current owner menu required");return aggregate(facts(context,rows.getFirst()),requirementRows(context,id));}
    private static Map<String,Object> require(Map<Long,Map<String,Object>> rows,long id){var row=rows.get(id);if(row==null)throw new AccessDeniedException("Current owner menu required");return row;}
    static void validatePresentation(Map<Long,Map<String,Object>> rows,Long target,MenuCommands.Definition definition){
        if("TAB".equals(definition.presentation())){
            var parent=require(rows,definition.parentId());
            if(!Integer.valueOf(1).equals(parent.get("type"))||"TAB".equals(parent.get("presentation"))||!flag(parent.get("enabled")))throw new IllegalArgumentException("Route tab requires an enabled standalone parent page");
        }
        if(target!=null&&(definition.type()!=1||"TAB".equals(definition.presentation())))
            for(var row:rows.values())if(Objects.equals(String.valueOf(target),String.valueOf(row.get("parentId")))&&"TAB".equals(row.get("presentation")))throw new IllegalArgumentException("Detach route tabs before changing parent page");
    }
    private static void validateParent(Map<Long,Map<String,Object>> rows,Long target,Long parent){var seen=new HashSet<Long>();int depth=0;while(parent!=null){if(parent.equals(target)||!seen.add(parent)||++depth>64)throw new AccessDeniedException("Invalid menu ancestry");var row=require(rows,parent);Object value=row.get("parentId");parent=value==null?null:Long.valueOf(value.toString());}}
    private static void descendants(Map<Long,Map<String,Object>> rows,long id,Set<Long> all,Set<Long> path,int depth){if(depth>64||!path.add(id)||all.size()>1000)throw new AccessDeniedException("Invalid menu deletion graph");for(var entry:rows.entrySet())if(Long.toString(id).equals(entry.getValue().get("parentId")))descendants(rows,entry.getKey(),all,path,depth+1);path.remove(id);all.add(id);}
    static Map<String,Object> facts(MenuTransaction.Context context,Map<String,Object> row){if(!Objects.equals(row.get("resource_level"),context.tenant()==null?"PLATFORM":"TENANT"))throw new AccessDeniedException("Menu owner level drift");var result=new HashMap<String,Object>();result.put("projectionKind","MENU");result.put("id",row.get("id").toString());
        if(row.get("content_page_id") instanceof Number source)result.put("contentPageId",source.longValue());result.put("ownerTenantId",context.tenant()==null?null:context.tenant().toString());Map<String,String> fields=Map.ofEntries(Map.entry("name","name"),Map.entry("title","title"),Map.entry("url","path"),Map.entry("icon","icon"),Map.entry("component","component"),Map.entry("redirect","redirect"),Map.entry("parentId","parent_id"),Map.entry("creatorId","created_by"),Map.entry("requiredPermissionId","required_permission_id"));fields.forEach((key,column)->result.put(key,row.get(column)==null?null:row.get(column).toString()));result.put("presentation",row.get("presentation"));result.put("type",row.get("type"));result.put("sortOrder",row.get("sort"));for(var key:List.of("showIcon","hidden","keepAlive","enabled"))result.put(key,flag(row.get(switch(key){case "showIcon"->"show_icon";case "keepAlive"->"keep_alive";default->key;})));return result;}
    private static void requireNotAccountPage(Map<String,Object> row) {
        if ("/".equals(row.get("url"))) throw new IllegalArgumentException("Account workbench is managed by the account baseline");
    }
    private static Map<String,Object> definition(MenuTransaction.Context context,MenuCommands.Definition definition){var result=new HashMap<String,Object>();result.put("projectionKind","MENU");result.put("ownerTenantId",context.tenant()==null?null:context.tenant().toString());result.put("name",definition.name());result.put("title",definition.title());result.put("url",definition.url());result.put("icon",Objects.requireNonNullElse(definition.icon(),""));result.put("showIcon",definition.showIcon());result.put("sortOrder",definition.sort());result.put("component",Objects.requireNonNullElse(definition.component(),""));result.put("redirect",Objects.requireNonNullElse(definition.redirect(),""));result.put("hidden",definition.hidden());result.put("keepAlive",definition.keepAlive());result.put("enabled",definition.enabled());result.put("presentation",definition.presentation());result.put("type",definition.type());result.put("parentId",definition.parentId()==null?null:definition.parentId().toString());result.put("creatorId",Long.toString(context.actor()));return result;}
    private static Map<String,Object> tombstone(MenuTransaction.Context context){var result=new HashMap<String,Object>();result.put("projectionKind","MENU");result.put("ownerTenantId",context.tenant()==null?null:context.tenant().toString());result.put("requirementCount",0);result.put("groupCount",0);result.put("hasNegated",false);return result;}
    private void unique(MenuTransaction.Context context,Long exclude,MenuCommands.Definition definition){validateUnique(jdbc,context,exclude,definition);}
    static void validateUnique(JdbcTemplate jdbc,MenuTransaction.Context context,Long exclude,MenuCommands.Definition definition){
        // Lock both matching rows and absent-key gaps through dedicated indexes.
        var matches=new ArrayList<Map<String,Object>>();
        matches.addAll(jdbc.queryForList("SELECT id FROM menu FORCE INDEX (idx_menu_owner_name) WHERE tenant_id <=> ? AND name=? AND resource_level=? ORDER BY id FOR UPDATE",context.tenant(),definition.name(),context.tenant()==null?"PLATFORM":"TENANT"));
        matches.addAll(jdbc.queryForList("SELECT id FROM menu FORCE INDEX (idx_menu_owner_path) WHERE tenant_id <=> ? AND path=? AND resource_level=? ORDER BY id FOR UPDATE",context.tenant(),definition.url(),context.tenant()==null?"PLATFORM":"TENANT"));
        if(matches.stream().anyMatch(value->!Objects.equals(exclude,((Number)value.get("id")).longValue())))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"当前作用域内资源标识或导航路由已存在，请核对后修改");
    }
    private java.sql.Timestamp now(){return java.sql.Timestamp.valueOf(LocalDateTime.ofInstant(clock.instant(),zone));}
    private static boolean flag(Object value){if(value instanceof Boolean b)return b;if(value instanceof Number n&&(n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Invalid menu boolean fact");}
    private static void positive(long id){if(id<=0)throw new IllegalArgumentException("Positive menu ID required");}
}
