package com.tiny.platform.infrastructure.auth.resource.pbac;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;

import com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements;


import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierView;
import com.tiny.platform.accesscontrol.adapter.web.dto.RequirementsView;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Final application PEP for leaf carrier definitions and separately governed requirement sets. */
public final class PbacCarrierAdministration {
    @FunctionalInterface public interface MutationAudit {void append(Long tenant,long actor,CarrierKind kind,String action,long epoch,Map<String,Object> before,Map<String,Object> after);}
    @FunctionalInterface public interface VersionBump {void bump(Long tenant,long actor,String reason);}
    private final JdbcTemplate jdbc;
    private final CarrierTransaction authorization;
    private final CarrierRows rows;
    private final MutationAudit audit;
    private final VersionBump version;
    private final CarrierHttpBindingOwnership httpBindings;
    private final OperationRegistry registry;
    private final Clock clock;
    private final ZoneId zone;
    public PbacCarrierAdministration(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,Duration age,ObjectMapper mapper,Consumer<PbacExecutionService.AuditRecord> decisions,MutationAudit audit,VersionBump version,CarrierHttpBindingOwnership httpBindings){
        this(source,manager,releases,registry,clock,zone,age,mapper,decisions,audit,version,httpBindings,event->{throw new IllegalStateException("Source audit sink required");});
    }
    PbacCarrierAdministration(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,Duration age,ObjectMapper mapper,Consumer<PbacExecutionService.AuditRecord> decisions,MutationAudit audit,VersionBump version,CarrierHttpBindingOwnership httpBindings,Consumer<CarrierTransaction.SourceRejection> sourceAudit){
        this.httpBindings=Objects.requireNonNull(httpBindings);this.registry=Objects.requireNonNull(registry);jdbc=new JdbcTemplate(source);authorization=new CarrierTransaction(source,manager,releases,registry,clock,zone,age,decisions,sourceAudit);rows=new CarrierRows(source,mapper,new com.tiny.platform.infrastructure.menu.pbac.MenuCatalogPageLabels(source,manager,releases,registry,clock,zone,age,mapper,decisions)::read);this.audit=Objects.requireNonNull(audit);this.version=Objects.requireNonNull(version);this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);
    }
    public com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement operationVerification(long id,String action){
        positive(id);return authorization.execute(CarrierKind.API_ENDPOINT,false,"list",context->{
            var row=rows.row(context,id);authorization.authorize(context,"list",Long.toString(id),row,Map.of());requireOperation(context,row,action);
            return new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationVerificationStore(jdbc).read(context.scope(),action);
        });
    }
    public com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement operationVerification(long id,com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement desired){
        positive(id);Objects.requireNonNull(desired);return authorization.execute(CarrierKind.API_ENDPOINT,true,"change",context->{
            lockOperationActions(context,Set.of(desired.action()),true);var row=rows.row(context,id);requireOperation(context,row,desired.action());
            var store=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationVerificationStore(jdbc);
            var old=store.read(context.scope(),desired.action());
            var proposed=new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement(desired.action(),Long.toString(Math.addExact(Long.parseLong(old.revision()),1)),desired.required(),desired.methods(),desired.maxAgeSeconds());
            var before=verificationFacts(row,old);var after=verificationFacts(row,proposed);
            // The setting is shared by an operation, so a grant scoped to one API may not govern its other aliases.
            String pointColumn=context.tenant()==null?"platform_execution_point":"tenant_execution_point";
            var values=new HashMap<String,Object>();values.put("owner",context.tenant());values.put("level",context.tenant()==null?"PLATFORM":"TENANT");values.put("points",authorization.executionPoints(desired.action()));
            var aliases=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).queryForList(
                "SELECT DISTINCT a.id,a.method,a.uri FROM api_resource_binding b FORCE INDEX ("+(context.tenant()==null?"idx_api_binding_platform_point":"idx_api_binding_tenant_point")+") LEFT JOIN api_resource_execution x ON x.binding_row_id=b.id JOIN api_endpoint a FORCE INDEX (idx_api_endpoint_owner_method_shape) ON a.method=b.http_method AND a.uri_shape=REGEXP_REPLACE(b.route_template,'[{][^}]+[}]','{}') WHERE a.tenant_id <=> :owner AND a.resource_level=:level AND (x.binding_row_id IS NULL AND b."+pointColumn+" IN(:points) OR x."+pointColumn+" IN(:points)) ORDER BY a.id LIMIT 1001 FOR SHARE OF a",values);
            if(aliases.size()>1000)throw new AccessDeniedException("Operation alias set exceeds mutation budget");
            for(var alias:aliases){
                if(operationMatches(context,alias,desired.action())){
                    long aliasId=((Number)alias.get("id")).longValue();var aliasRow=rows.row(context,aliasId);
                    authorization.authorize(context,"change",Long.toString(aliasId),verificationFacts(aliasRow,old),verificationFacts(aliasRow,proposed));
                }
            }
            authorization.authorize(context,"change",Long.toString(id),before,after);
            var saved=store.change(context.scope(),desired,context.actor());
            var auditBefore=new HashMap<>(before);auditBefore.put("operationVerification",old);
            var auditAfter=new HashMap<>(after);auditAfter.put("operationVerification",saved);
            audit.append(context.tenant(),context.actor(),CarrierKind.API_ENDPOINT,context.action(),context.release().epoch(),auditBefore,auditAfter);
            return saved;
        });
    }
    private void requireOperation(CarrierTransaction.Context context,Map<String,Object> row,String action){
        if(!authorization.registeredAction(action))throw new IllegalArgumentException("Registered business operation required");
        businessBinding(context,row);
        if(!operationMatches(context,row,action))throw new AccessDeniedException("Exact current-scope registered operation required");
    }
    private boolean operationMatches(CarrierTransaction.Context context,Map<String,Object> row,String action){
        var view=httpBindings.describe(Objects.toString(row.get("method")),Objects.toString(row.get("uri")),context.tenant()==null?"PLATFORM":"TENANT");
        return "REGISTERED".equals(view.status())&&view.variants().stream().flatMap(v->v.operations(context.tenant()==null?"PLATFORM":"TENANT").stream()).anyMatch(o->"REGISTERED".equals(o.status())&&action.equals(o.action()));
    }
    private static Map<String,Object> verificationFacts(Map<String,Object> row,com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement requirement){
        var facts=new HashMap<>(row);facts.put("projectionKind","OPERATION_VERIFICATION");facts.put("verificationAction",requirement.action());facts.put("verificationRequired",requirement.required());facts.put("verificationMethods",requirement.methods().isEmpty()?"NONE":requirement.methods().stream().map(Enum::name).sorted().collect(java.util.stream.Collectors.joining(",")));facts.put("verificationMaxAgeSeconds",requirement.maxAgeSeconds());facts.put("verificationRevision",requirement.revision());return facts;
    }
    /** Rechecks each endpoint with its own current PBAC list projection source in the caller's transaction. */
    public List<CarrierView> dependencyEndpoints(List<Long> ids) {
        if(ids.size()>200)throw new IllegalArgumentException("Bounded dependencies required");
        if(ids.isEmpty())return List.of();
        return authorization.joined(CarrierKind.API_ENDPOINT,"list",context->{
            var result=new ArrayList<CarrierView>();
            for(long id:ids.stream().distinct().sorted().toList()) {
                var row=rows.row(context,id);
                authorization.authorize(context,"list",Long.toString(id),row,Map.of());
                result.add(project(CarrierRows.view(context,row)));
            }
            rows.bounded(result);return List.copyOf(result);
        });
    }
    public com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.View dependencies(long id) {
        positive(id);
        return authorization.execute(CarrierKind.UI_ACTION,false,"list",context->{
            var row=rows.row(context,id);authorization.authorize(context,"list",Long.toString(id),row,Map.of());
            var state=new ApiDependencyStore(jdbc).read(ApiDependencyStore.Owner.UI_ACTION,id,context.tenant());
            return dependencyView(ApiDependencyStore.Owner.UI_ACTION,id,context.tenant(),state,dependencyEndpoints(state.ids()));
        });
    }
    public void dependencies(long id,com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Change command) {
        positive(id);Objects.requireNonNull(command);
        authorization.execute(CarrierKind.UI_ACTION,false,"edit",context->{
            var before=rows.row(context,id);authorization.authorize(context,"edit",Long.toString(id),before,before);
            var store=new ApiDependencyStore(jdbc);var state=store.read(ApiDependencyStore.Owner.UI_ACTION,id,context.tenant());
            var all=new ArrayList<>(state.ids());all.addAll(command.apiEndpointIds());var endpoints=dependencyEndpoints(all);
            validateDependencies(ApiDependencyStore.Owner.UI_ACTION,id,context.tenant(),command,state,endpoints);
            store.change(ApiDependencyStore.Owner.UI_ACTION,id,context.tenant(),command,state);
            var old=new HashMap<>(before);old.put("apiDependencies",state);
            var after=new HashMap<>(before);after.put("apiDependencies",command);
            audit.append(context.tenant(),context.actor(),context.kind(),context.action(),context.release().epoch(),old,after);
            version.bump(context.tenant(),context.actor(),"pbac-ui-action-dependencies");return null;
        });
    }
    public com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.View dependencyView(ApiDependencyStore.Owner owner,long id,Long tenant,ApiDependencyStore.State state,List<CarrierView> endpoints){
        return new ApiDependencyValidation(jdbc,httpBindings,registry).view(owner,id,tenant,state,endpoints);
    }
    public void validateDependencies(ApiDependencyStore.Owner owner,long id,Long tenant,com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies.Change command,ApiDependencyStore.State state,List<CarrierView> endpoints){
        new ApiDependencyValidation(jdbc,httpBindings,registry).validateChange(owner,id,tenant,command,state,endpoints);
    }
    public void validateDependencyRequirements(ApiDependencyStore.Owner owner,long id,Long tenant,ResourceRequirements desired){
        new ApiDependencyValidation(jdbc,httpBindings,registry).validateRequirements(owner,id,tenant,desired);
    }
    /** Validates the selected endpoint under list PBAC; requires the menu-owned read transaction. */
    public void requireDependencyEndpoint(long id){positive(id);authorization.joined(CarrierKind.API_ENDPOINT,"list",context->{var row=rows.row(context,id);authorization.authorize(context,"list",Long.toString(id),row,Map.of());return null;});}
    /** Current readable context used for explicit reverse edges and separately authorized parent names. */
    public List<CarrierView> apiDependents(long endpoint){positive(endpoint);return authorization.joined(CarrierKind.UI_ACTION,"list",context->{var result=new ArrayList<CarrierView>();for(int offset=0;offset<=1000;offset+=200){var page=rows.query(context,new CarrierCommands.Query(null,null,200,offset,null),authorization,endpoint,null);result.addAll(page);if(result.size()>1000)throw new AccessDeniedException("Dependency owner budget exceeded");if(page.size()<200)return List.copyOf(result);}throw new AccessDeniedException("Dependency owner budget exceeded");});}
    public List<CarrierView> readableDependencyEndpoints(Set<Long> ids){
        if(ids.isEmpty())return List.of();
        if(ids.size()>200)throw new IllegalArgumentException("Bounded reference endpoint IDs required");
        return authorization.joined(CarrierKind.API_ENDPOINT,"list",context->rows.query(context,new CarrierCommands.Query(null,null,200,0,null),authorization,null,ids).stream().map(this::project).toList());
    }
    public List<CarrierView> readableDependencyParents(Set<Long> ids){
        if(ids.isEmpty())return List.of();
        if(ids.size()>1000)throw new IllegalArgumentException("Bounded parent IDs required");
        return authorization.joined(CarrierKind.UI_ACTION,"list",context->{var result=new ArrayList<CarrierView>();for(int offset=0;offset<1000;offset+=200){var page=rows.query(context,new CarrierCommands.Query(null,null,200,offset,null),authorization,null,ids);result.addAll(page);if(page.size()<200)break;}return List.copyOf(result);});
    }
    public com.tiny.platform.accesscontrol.adapter.web.dto.CarrierPage page(CarrierKind kind,CarrierCommands.Query query){
        Objects.requireNonNull(query);
        return authorization.execute(kind,false,"list",context->{
            var page=rows.queryPage(context,query,authorization);
            var content=page.content().stream().map(this::project).toList();rows.bounded(content);
            return new com.tiny.platform.accesscontrol.adapter.web.dto.CarrierPage(content,page.totalElements());
        });
    }
    public List<CarrierView> list(CarrierKind kind,CarrierCommands.Query query){Objects.requireNonNull(query);return authorization.execute(kind,false,"list",context->{var result=rows.query(context,query,authorization).stream().map(this::project).toList();rows.bounded(result);return result;});}
    /** Exact match against the UI action name or a business permission in its readable requirement set. */
    public com.tiny.platform.accesscontrol.adapter.web.dto.CarrierPage findUiActions(CarrierCommands.Query query,String identifier,boolean includeTotal) {
        Objects.requireNonNull(query);
        CarrierCommands.requireUiActionIdentifierFilter(identifier);
        return authorization.execute(CarrierKind.UI_ACTION,false,"list",
            context->rows.findUiActions(context,query,identifier,includeTotal,authorization));
    }
    public CarrierView detail(CarrierKind kind,long id){return detail(kind,id,"view");}
    /** Edit preparation uses the configured editing action, never an inferred independent view grant. */
    public CarrierView editDetail(CarrierKind kind,long id){return detail(kind,id,"edit-read");}
    private CarrierView detail(CarrierKind kind,long id,String point){positive(id);return authorization.execute(kind,false,point,context->{var current=rows.row(context,id);authorization.authorize(context,point,Long.toString(id),current,Map.of());var result=project(rows.withFunctionReferences(context,authorization,List.of(CarrierRows.view(context,current))).getFirst());rows.bounded(result);return result;});}
    private CarrierView project(CarrierView view){
        return view.kind()==CarrierKind.API_ENDPOINT?view.withHttpResource(httpBindings.describe(view.method(),view.uri(),view.tenantId()==null?"PLATFORM":"TENANT")):view;
    }
    public long create(CarrierKind kind,CarrierCommands.Definition definition){validate(kind,definition);return authorization.execute(kind,false,"create",context->{
        var after=CarrierRows.aggregate(definition(context,definition),List.of());after.put("id","new-carrier");lockOperationActions(context,endpointActions(context,after),false);businessBinding(context,after);parent(context,after);unique(context,null,after);authorization.authorize(context,"create","new-carrier",Map.of(),after);
        var columns=new ArrayList<>(CarrierRows.columns(kind).values());columns.addAll(List.of("tenant_id","resource_level","permission","required_permission_id","created_at","created_by","updated_at","updated_by"));
        var values=new ArrayList<Object>();CarrierRows.columns(kind).keySet().forEach(field->values.add(after.get(field)));values.addAll(Arrays.asList(context.tenant(),context.tenant()==null?"PLATFORM":"TENANT","",null,now(),context.actor(),now(),context.actor()));
        var keys=new GeneratedKeyHolder();jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO "+CarrierRows.table(kind)+"("+String.join(",",columns)+") VALUES("+String.join(",",Collections.nCopies(values.size(),"?"))+")",java.sql.Statement.RETURN_GENERATED_KEYS);for(int i=0;i<values.size();i++)statement.setObject(i+1,values.get(i));return statement;},keys);
        long id=Objects.requireNonNull(keys.getKey()).longValue();finish(context,"create",id,Map.of(),rows.row(context,id));return id;
    });}
    public void update(CarrierKind kind,long id,CarrierCommands.Definition definition){positive(id);validate(kind,definition);authorization.execute(kind,false,"edit",context->{
        var locked=lockMutation(context,List.of(id),definition);var before=rows.row(context,id);requireLockedActions(context,before,locked);businessBinding(context,before);var after=CarrierRows.aggregate(definition(context,definition),rows.requirements(context,id));after.put("id",Long.toString(id));after.put("creatorId",before.get("creatorId"));businessBinding(context,after);parent(context,after);unique(context,id,after);authorization.authorize(context,"edit",Long.toString(id),before,after);
        boolean executionChanged=kind==CarrierKind.API_ENDPOINT && (!Objects.equals(before.get("method"),after.get("method"))||!Objects.equals(before.get("uri"),after.get("uri")));
        if(executionChanged)new ApiDependencyStore(jdbc).requireEndpointDetached(id);
        if (kind==CarrierKind.UI_ACTION) {
            boolean topologyChanged=ExplicitNavigationReferenceGuard.topologyChanged(ExplicitNavigationReferenceGuard.Kind.UI_ACTION,before,after);
            requireFixedFunctionIdentity(jdbc,context.tenant(),id,before,after);
            if (topologyChanged) new ExplicitNavigationReferenceGuard(jdbc).requireUnreferenced(ExplicitNavigationReferenceGuard.Kind.UI_ACTION,id);
        }
        var set=new ArrayList<String>();var values=new ArrayList<Object>();CarrierRows.columns(kind).forEach((field,column)->{set.add(column+"=?");values.add(after.get(field));});set.add("updated_at=?");values.add(now());set.add("updated_by=?");values.add(context.actor());values.add(id);values.add(context.tenant());
        if(jdbc.update("UPDATE "+CarrierRows.table(kind)+" SET "+String.join(",",set)+" WHERE id=? AND tenant_id <=> ?",values.toArray())!=1)throw new AccessDeniedException("Current carrier required");
        if(executionChanged)new com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcApiExecutionRequirements(jdbc,context.registry()).validateNewLink(id,context.tenant(),null);
        finish(context,"edit",id,before,rows.row(context,id));return null;
    });}
    public void delete(CarrierKind kind,long id){positive(id);authorization.execute(kind,false,"delete",context->{var locked=lockMutation(context,List.of(id),null);delete(context,id,"delete",locked);return null;});}
    public void delete(CarrierKind kind,CarrierCommands.Batch command){Objects.requireNonNull(command);authorization.execute(kind,false,"delete",context->{var locked=lockMutation(context,command.values(),null);for(long id:new TreeSet<>(command.values()))delete(context,id,"batch-delete",locked);return null;});}
    private void delete(CarrierTransaction.Context context,long id,String point,Set<String> locked){
        var kind=context.kind();var before=rows.row(context,id);requireLockedActions(context,before,locked);businessBinding(context,before);var after=new HashMap<String,Object>();after.put("projectionKind","CARRIER");after.put("ownerTenantId",context.tenant()==null?null:context.tenant().toString());authorization.authorize(context,point,Long.toString(id),before,after);
        if(kind==CarrierKind.UI_ACTION)new ExplicitNavigationReferenceGuard(jdbc).requireUnreferenced(ExplicitNavigationReferenceGuard.Kind.UI_ACTION,id);
        var dependencies=new ApiDependencyStore(jdbc);
        if(kind==CarrierKind.UI_ACTION){
            requireFunctionDetached(jdbc,context.tenant(),id);
            dependencies.requireDetached(ApiDependencyStore.Owner.UI_ACTION,id);
            if(!jdbc.queryForList("SELECT id FROM ui_action WHERE parent_ui_action_id=? LIMIT 1 FOR SHARE",Long.class,id).isEmpty())
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"请先解除子操作关联后再删除");
        }else dependencies.requireEndpointDetached(id);
        if(!rows.requirements(context,id).isEmpty())authorization.withAction(context,kind,true,"change",binding->{changeRequirements(binding,id,new ResourceRequirements(new RequirementsRevisionStore(jdbc).readRevision(RequirementsRevisionStore.Owner.valueOf(kind.name()),id,context.tenant()),List.of()),true);return null;});
        if(jdbc.update("DELETE FROM "+CarrierRows.table(kind)+" WHERE id=? AND tenant_id <=> ?",id,context.tenant())!=1)throw new AccessDeniedException("Current carrier required");finish(context,point,id,before,after);
    }
    static void requireFixedFunctionIdentity(JdbcTemplate jdbc,Long owner,long id,Map<String,Object> before,Map<String,Object> after) {
        if (!Objects.equals(before.get("name"),after.get("name"))
                || ExplicitNavigationReferenceGuard.topologyChanged(ExplicitNavigationReferenceGuard.Kind.UI_ACTION,before,after)) {
            requireFunctionDetached(jdbc,owner,id);
        }
    }
    private static void requireFunctionDetached(JdbcTemplate jdbc,Long owner,long id) {
        if (!jdbc.queryForList("SELECT source_ui_action_id FROM ui_action_function_reference WHERE owner_scope_id=COALESCE(?,0)"
                +" AND (source_ui_action_id=? OR target_ui_action_id=?) LIMIT 1 FOR SHARE",Long.class,owner,id,id).isEmpty())
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                "该资源属于固定功能引用，须先同步调整功能实现与引用关系");
    }
    public RequirementsView requirements(CarrierKind kind,long id){positive(id);return authorization.execute(kind,true,"view",context->{
        var current=rows.row(context,id);var entries=rows.requirements(context,id);
        var result=rows.authorizedRequirements(context,id,current,entries,authorization,true);
        return new RequirementsView(new RequirementsRevisionStore(jdbc).readRevision(RequirementsRevisionStore.Owner.valueOf(kind.name()),id,context.tenant()),result);
    });}
    public void requirements(CarrierKind kind,long id,ResourceRequirements desired){positive(id);Objects.requireNonNull(desired);authorization.execute(kind,true,"change",context->{var locked=lockMutation(context,List.of(id),null);requireLockedActions(context,rows.row(context,id),locked);changeRequirements(context,id,desired);version.bump(context.tenant(),context.actor(),"pbac-"+kind.key()+"-requirements");return null;});}
    private void changeRequirements(CarrierTransaction.Context context,long id,ResourceRequirements command){
        changeRequirements(context,id,command,false);
    }
    private void changeRequirements(CarrierTransaction.Context context,long id,ResourceRequirements command,boolean removingOwner){
        if(command.values().stream().anyMatch(value->value.fixedGrantCondition()!=null))throw new IllegalArgumentException("Fixed prerequisites are configured on pages");
        var current=rows.row(context,id);businessBinding(context,current);var old=rows.requirements(context,id);var desired=new ArrayList<Map<String,Object>>();
        for(var entry:command.values()){var value=new HashMap<String,Object>();value.put("permission_id",entry.requiredPermissionId());value.put("requirement_group",entry.group());value.put("negated",entry.negated());desired.add(value);}
        var before=CarrierRows.aggregate(current,old);before.put("projectionKind","REQUIREMENT_SET");var after=CarrierRows.aggregate(current,desired);after.put("projectionKind","REQUIREMENT_SET");authorization.authorize(context,"change",Long.toString(id),before,after);
        var all=new LinkedHashMap<String,Map<String,Object>>();old.forEach(entry->all.put(atomKey(entry),entry));desired.forEach(entry->all.put(atomKey(entry),entry));
        for(var entry:all.values()){
            boolean was=old.stream().anyMatch(value->atomKey(value).equals(atomKey(entry))),will=desired.stream().anyMatch(value->atomKey(value).equals(atomKey(entry)));
            var original=atom(context,current,entry,false);var proposed=atom(context,current,entry,will);original.put("exists",was);proposed.put("exists",will);
            authorization.authorize(context,"change",Long.toString(id),original,proposed);
        }
        if(context.kind()==CarrierKind.UI_ACTION && ExplicitNavigationReferenceGuard.requirementsChanged(old,desired))new ExplicitNavigationReferenceGuard(jdbc).requireUnreferenced(ExplicitNavigationReferenceGuard.Kind.UI_ACTION,id);
        if(context.kind()==CarrierKind.UI_ACTION)validateDependencyRequirements(ApiDependencyStore.Owner.UI_ACTION,id,context.tenant(),command);
        // Only the private, atomic owner-deletion path may clear declarations without retaining a runnable API.
        // Its independent requirements-change and per-permission checks above still apply.
        if(!removingOwner && context.kind()==CarrierKind.API_ENDPOINT && ExplicitNavigationReferenceGuard.requirementsChanged(old,desired))
            new com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcApiExecutionRequirements(jdbc,context.registry()).validateChange(id,context.tenant(),
                command.values().stream().map(value->new com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement(value.group(),value.requiredPermissionId(),value.negated())).toList());
        new RequirementsRevisionStore(jdbc).compareAndAdvance(RequirementsRevisionStore.Owner.valueOf(context.kind().name()),id,context.tenant(),command.expectedRevision());
        jdbc.update("DELETE FROM "+CarrierRows.requirementTable(context.kind())+" WHERE tenant_id <=> ? AND "+CarrierRows.foreignKey(context.kind())+"=?",context.tenant(),id);
        int order=1;for(var entry:desired)jdbc.update("INSERT INTO "+CarrierRows.requirementTable(context.kind())+"(tenant_id,"+CarrierRows.foreignKey(context.kind())+",requirement_group,sort_order,permission_id,negated,created_at,created_by,updated_at,updated_by) VALUES(?,?,?,?,?,?,?,?,?,?)",context.tenant(),id,entry.get("requirement_group"),order++,entry.get("permission_id"),entry.get("negated"),now(),context.actor(),now(),context.actor());
        Long primary=desired.size()==1&&!CarrierRows.flag(desired.getFirst().get("negated"))?((Number)desired.getFirst().get("permission_id")).longValue():null;
        jdbc.update("UPDATE "+CarrierRows.table(context.kind())+" SET required_permission_id=?,permission='',updated_at=?,updated_by=? WHERE id=? AND tenant_id <=> ?",primary,now(),context.actor(),id,context.tenant());
        authorization.authorize(context,"change",Long.toString(id),before,after);var auditedBefore=new HashMap<>(before);auditedBefore.put("requirements",old);var auditedAfter=new HashMap<>(after);auditedAfter.put("requirements",desired);audit.append(context.tenant(),context.actor(),context.kind(),context.action(),context.release().epoch(),auditedBefore,auditedAfter);
    }
    private Map<String,Object> atom(CarrierTransaction.Context context,Map<String,Object> base,Map<String,Object> entry,boolean attaching){
        return RequirementPermissionFacts.resolve(jdbc,context.tenant(),base,entry,attaching,authorization::registeredAction).facts();
    }
    private Set<String> endpointActions(CarrierTransaction.Context context,Map<String,Object> endpoint){
        if(context.kind()!=CarrierKind.API_ENDPOINT)return Set.of();
        var view=httpBindings.describe(Objects.toString(endpoint.get("method")),Objects.toString(endpoint.get("uri")),context.tenant()==null?"PLATFORM":"TENANT");
        if(!"REGISTERED".equals(view.status()))return Set.of();
        return view.variants().stream().flatMap(v->v.operations(context.tenant()==null?"PLATFORM":"TENANT").stream()).filter(o->"REGISTERED".equals(o.status())).map(o->o.action()).collect(java.util.stream.Collectors.toSet());
    }
    private void lockOperationActions(CarrierTransaction.Context context,Set<String> actions,boolean exclusive){
        for(String action:new TreeSet<>(actions)){
            if(!authorization.registeredAction(action))throw new AccessDeniedException("Registered operation lock required");
            long owner=context.tenant()==null?0:context.tenant();
            jdbc.update("INSERT IGNORE INTO resource_operation_lock(scope_owner_id,action) VALUES(?,?)",owner,action);
            jdbc.queryForList("SELECT action FROM resource_operation_lock WHERE scope_owner_id=? AND action=? "+(exclusive?"FOR UPDATE":"FOR SHARE"),String.class,owner,action);
        }
    }
    private Set<String> lockMutation(CarrierTransaction.Context context,Collection<Long> ids,CarrierCommands.Definition proposed){
        if(context.kind()!=CarrierKind.API_ENDPOINT)return Set.of();
        var actions=new TreeSet<String>();
        for(long id:new TreeSet<>(ids)){
            var candidates=jdbc.queryForList("SELECT method,uri FROM api_endpoint WHERE id=? AND tenant_id <=> ?",id,context.tenant());
            if(candidates.size()!=1)throw new AccessDeniedException("Current owner carrier required");
            actions.addAll(endpointActions(context,candidates.getFirst()));
        }
        if(proposed!=null)actions.addAll(endpointActions(context,definition(context,proposed)));
        lockOperationActions(context,actions,false);return Set.copyOf(actions);
    }
    private void requireLockedActions(CarrierTransaction.Context context,Map<String,Object> current,Set<String> locked){
        if(!locked.containsAll(endpointActions(context,current)))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Endpoint changed during operation locking; retry required");
    }
    private void businessBinding(CarrierTransaction.Context context,Map<String,Object> definition){
        if(context.kind()==CarrierKind.API_ENDPOINT)httpBindings.requireBusinessBinding(
            Objects.toString(definition.get("method")),Objects.toString(definition.get("uri")),
            context.tenant()==null?"PLATFORM":"TENANT");
    }
    private static String atomKey(Map<String,Object> entry){return entry.get("permission_id")+":"+entry.get("requirement_group")+":"+CarrierRows.flag(entry.get("negated"));}
    private void finish(CarrierTransaction.Context context,String point,long id,Map<String,Object> before,Map<String,Object> after){authorization.authorize(context,point,Long.toString(id),before,after);audit.append(context.tenant(),context.actor(),context.kind(),context.action(),context.release().epoch(),before,after);version.bump(context.tenant(),context.actor(),"pbac-"+context.kind().key()+"-"+point);}
    private static Map<String,Object> definition(CarrierTransaction.Context context,CarrierCommands.Definition definition){
        var result=new HashMap<String,Object>();result.put("projectionKind","CARRIER");result.put("ownerTenantId",context.tenant()==null?null:context.tenant().toString());result.put("creatorId",Long.toString(context.actor()));
        if(definition instanceof CarrierCommands.UiAction action){result.put("name",action.name());result.put("title",action.title());result.put("presentationKind",action.presentationKind());result.put("actionKey",action.actionKey());result.put("pagePath",action.pagePath());result.put("parentMenuId",action.parentMenuId()==null?null:action.parentMenuId().toString());result.put("parentUiActionId",action.parentUiActionId()==null?null:action.parentUiActionId().toString());result.put("sortOrder",action.sort());result.put("enabled",action.enabled());}
        else if(definition instanceof CarrierCommands.ApiEndpoint endpoint){result.put("name",endpoint.name());result.put("title",endpoint.title());result.put("uri",endpoint.uri());result.put("method",endpoint.method());result.put("enabled",endpoint.enabled());}
        else throw new IllegalArgumentException("Known carrier definition required");return result;
    }
    private void parent(CarrierTransaction.Context context,Map<String,Object> definition){
        if(context.kind()!=CarrierKind.UI_ACTION)return;
        validateParent(jdbc,context,definition);
    }
    static void validateParent(JdbcTemplate jdbc,CarrierTransaction.Context context,Map<String,Object> definition){
        Object owner=definition.get("parentMenuId");
        boolean tab="TAB".equals(definition.get("presentationKind"));
        if(tab&&(owner==null||definition.get("parentUiActionId")!=null))throw new IllegalArgumentException("Tab requires a direct page parent");
        if(owner==null)throw new IllegalArgumentException("Tabs and buttons require an owning page");
        var parent=jdbc.queryForList("SELECT path,content_page_id FROM menu WHERE id=? AND tenant_id <=> ? AND resource_level=? AND type=1 FOR SHARE",owner,context.tenant(),context.tenant()==null?"PLATFORM":"TENANT");
        if(parent.size()!=1||!Objects.equals(parent.getFirst().get("path"),definition.get("pagePath")))throw new AccessDeniedException("UI action requires its exact owner menu and page path");
        if(parent.getFirst().get("content_page_id")!=null)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"引用页签的按钮请在被引用页面维护");
        String id=Objects.toString(definition.get("id"),"new-carrier");
        var seen=new HashSet<String>();if(!"new-carrier".equals(id))seen.add(id);
        Object cursor=definition.get("parentUiActionId");
        while(cursor!=null){
            if(seen.size()>1000 || !seen.add(cursor.toString()))throw new IllegalArgumentException("UI action parent cycle or depth exceeded");
            var ancestors=jdbc.queryForList("SELECT parent_menu_id,parent_ui_action_id,page_path,presentation_kind FROM ui_action WHERE id=? AND tenant_id <=> ? AND resource_level=? FOR SHARE",cursor,context.tenant(),context.tenant()==null?"PLATFORM":"TENANT");
            if(ancestors.size()!=1)throw new AccessDeniedException("Current same-scope parent action required");
            var ancestor=ancestors.getFirst();
            if(!"TAB".equals(ancestor.get("presentation_kind"))||ancestor.get("parent_ui_action_id")!=null)throw new IllegalArgumentException("Only a direct page tab may contain buttons");
            if(!Objects.equals(Objects.toString(ancestor.get("parent_menu_id"),null),owner.toString()) || !Objects.equals(ancestor.get("page_path"),definition.get("pagePath")))
                throw new AccessDeniedException("Parent action must belong to the same menu and page");
            cursor=ancestor.get("parent_ui_action_id");
        }
        if(!"new-carrier".equals(id)){
            var children=jdbc.queryForList("SELECT parent_menu_id,page_path,presentation_kind FROM ui_action WHERE parent_ui_action_id=? FOR SHARE",id);
            if(!tab&&!children.isEmpty())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"按钮不能包含子资源，请先解除子项关联");
            if(children.stream().anyMatch(child->!"UI_ACTION".equals(child.get("presentation_kind")) || !Objects.equals(Objects.toString(child.get("parent_menu_id"),null),owner.toString()) || !Objects.equals(child.get("page_path"),definition.get("pagePath"))))
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"请先调整子操作归属，再移动父操作");
        }
    }
    private void unique(CarrierTransaction.Context context,Long exclude,Map<String,Object> proposed){validateUnique(jdbc,context,exclude,proposed);}
    static void validateUnique(JdbcTemplate jdbc,CarrierTransaction.Context context,Long exclude,Map<String,Object> proposed){
        String table=CarrierRows.table(context.kind());
        var existing=new ArrayList<Map<String,Object>>(jdbc.queryForList("SELECT * FROM "+table+" FORCE INDEX ("+(context.kind()==CarrierKind.UI_ACTION?"idx_ui_action_owner_name":"idx_api_endpoint_owner_name")+") WHERE tenant_id <=> ? AND name=? AND resource_level=? ORDER BY id FOR UPDATE",context.tenant(),proposed.get("name"),context.tenant()==null?"PLATFORM":"TENANT"));
        if(context.kind()==CarrierKind.UI_ACTION)existing.addAll(jdbc.queryForList("SELECT * FROM ui_action FORCE INDEX (idx_ui_action_owner_page_action) WHERE tenant_id <=> ? AND page_path=? AND action_key=? AND resource_level=? ORDER BY id FOR UPDATE",context.tenant(),proposed.get("pagePath"),proposed.get("actionKey"),context.tenant()==null?"PLATFORM":"TENANT"));
        else existing.addAll(jdbc.queryForList("SELECT * FROM api_endpoint FORCE INDEX (idx_api_endpoint_owner_method_shape) WHERE tenant_id <=> ? AND method=? AND uri_shape=? AND resource_level=? ORDER BY id FOR UPDATE",context.tenant(),proposed.get("method"),template(proposed.get("uri").toString()),context.tenant()==null?"PLATFORM":"TENANT"));
        for(var row:existing){if(exclude!=null&&exclude.longValue()==((Number)row.get("id")).longValue())continue;boolean collision=Objects.equals(row.get("name"),proposed.get("name"));
            if(context.kind()==CarrierKind.UI_ACTION)collision|=Objects.equals(row.get("page_path"),proposed.get("pagePath"))&&Objects.equals(row.get("action_key"),proposed.get("actionKey"));
            else collision|=Objects.equals(row.get("method"),proposed.get("method"))&&template(Objects.toString(row.get("uri"))).equals(template(proposed.get("uri").toString()));
            if(collision)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                Objects.equals(row.get("name"),proposed.get("name"))?"当前作用域内资源标识已存在，请使用其他标识":context.kind()==CarrierKind.UI_ACTION?"同一页面内界面操作标识已存在，请使用其他标识":"相同请求方法和接口路径已存在，路径参数改名不能创建重复接口");
        }
    }
    private static String template(String uri){return uri.replaceAll("\\{[^}]+}","{}");}
    private static void validate(CarrierKind kind,CarrierCommands.Definition definition){Objects.requireNonNull(kind);Objects.requireNonNull(definition);if(kind==CarrierKind.UI_ACTION&&!(definition instanceof CarrierCommands.UiAction)||kind==CarrierKind.API_ENDPOINT&&!(definition instanceof CarrierCommands.ApiEndpoint))throw new IllegalArgumentException("Definition must match carrier namespace");}
    private static void positive(long id){if(id<=0)throw new IllegalArgumentException("Positive carrier ID required");}
    private LocalDateTime now(){return LocalDateTime.ofInstant(clock.instant(),zone);}
}
