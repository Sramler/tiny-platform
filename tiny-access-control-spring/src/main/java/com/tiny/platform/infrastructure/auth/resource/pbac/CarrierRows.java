package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierPage;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierView;
import com.tiny.platform.accesscontrol.adapter.web.dto.RequirementsView;
import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;

/** SQL identifiers only come from fixed carrier kinds and fixed field maps. */
final class CarrierRows {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final ObjectMapper mapper;
    private final java.util.function.Function<Set<Long>,Map<Long,String>> pageLabels;
    CarrierRows(DataSource source,ObjectMapper mapper){this(source,mapper,ids -> Map.of());}
    CarrierRows(DataSource source,ObjectMapper mapper,java.util.function.Function<Set<Long>,Map<Long,String>> pageLabels){
        jdbc=new JdbcTemplate(source);named=new NamedParameterJdbcTemplate(source);this.mapper=mapper;this.pageLabels=pageLabels;
    }
    static String table(CarrierKind kind){return switch(kind){case UI_ACTION->"ui_action";case API_ENDPOINT->"api_endpoint";};}
    static String requirementTable(CarrierKind kind){return table(kind)+"_permission_requirement";}
    static String foreignKey(CarrierKind kind){return table(kind)+"_id";}
    static Map<String,String> columns(CarrierKind kind){
        var fields=new LinkedHashMap<String,String>();
        fields.put("name","name");fields.put("title","title");fields.put("enabled","enabled");
        if(kind==CarrierKind.UI_ACTION){fields.put("presentationKind","presentation_kind");fields.put("actionKey","action_key");fields.put("pagePath","page_path");fields.put("parentMenuId","parent_menu_id");fields.put("parentUiActionId","parent_ui_action_id");fields.put("sortOrder","sort");}
        else{fields.put("uri","uri");fields.put("method","method");}
        return fields;
    }
    Map<String,Object> row(CarrierTransaction.Context context,long id){return lockedRow(context,id,true);}
    Map<String,Object> readRow(CarrierTransaction.Context context,long id){return lockedRow(context,id,false);}
    private Map<String,Object> lockedRow(CarrierTransaction.Context context,long id,boolean write){
        var rows=jdbc.queryForList("SELECT * FROM "+table(context.kind())+" WHERE id=? AND tenant_id <=> ? "+(write?"FOR UPDATE":"FOR SHARE"),id,context.tenant());
        if(rows.size()!=1)throw new AccessDeniedException("Current owner carrier required");
        return aggregate(facts(context,rows.getFirst()),requirements(context,id,write));
    }
    List<Map<String,Object>> requirements(CarrierTransaction.Context context,long id){return requirements(context,id,true);}
    private List<Map<String,Object>> requirements(CarrierTransaction.Context context,long id,boolean write){
        return requirements(context,id,write?" FOR UPDATE":" FOR SHARE");
    }
    private List<Map<String,Object>> requirements(CarrierTransaction.Context context,long id,String lock){
        String metadataLock=lock.isEmpty()?"":" FOR SHARE";
        if(!jdbc.queryForList("SELECT id FROM "+requirementTable(context.kind())+" WHERE "+foreignKey(context.kind())+"=? AND NOT(tenant_id <=> ?) LIMIT 1"+metadataLock,id,context.tenant()).isEmpty())throw new AccessDeniedException("Carrier requirement owner drift");
        var result=jdbc.queryForList("SELECT permission_id,requirement_group,negated FROM "+requirementTable(context.kind())+" WHERE tenant_id <=> ? AND "+foreignKey(context.kind())+"=? ORDER BY requirement_group,sort_order,id LIMIT 65"+lock,context.tenant(),id);
        if(result.size()>64)throw new AccessDeniedException("Carrier requirement budget exceeded");
        var keys=new HashSet<String>();
        for(var value:result){long permission=((Number)value.get("permission_id")).longValue();int group=((Number)value.get("requirement_group")).intValue();flag(value.get("negated"));if(permission<=0||group<0||group>15||!keys.add(group+":"+permission))throw new AccessDeniedException("Invalid carrier requirement metadata");}
        if(result.isEmpty()){
            var primary=jdbc.queryForList("SELECT permission,required_permission_id FROM "+table(context.kind())+" WHERE tenant_id <=> ? AND id=?"+metadataLock,context.tenant(),id);
            if(primary.size()!=1||primary.getFirst().get("required_permission_id")!=null||primary.getFirst().get("permission") instanceof String text&&!text.isBlank())throw new AccessDeniedException("Carrier requirement metadata is missing");
        }
        return result;
    }
    List<CarrierView> query(CarrierTransaction.Context context,CarrierCommands.Query query,CarrierTransaction authorization){
        return query(context,query,authorization,null,null);
    }
    List<CarrierView> query(CarrierTransaction.Context context,CarrierCommands.Query query,CarrierTransaction authorization,Long endpoint,Set<Long> ids){
        return queryPage(context,query,authorization,endpoint,ids,false).content();
    }
    com.tiny.platform.accesscontrol.adapter.web.dto.CarrierPage queryPage(CarrierTransaction.Context context,CarrierCommands.Query query,CarrierTransaction authorization){
        return queryPage(context,query,authorization,null,null,true);
    }
    private record ActionReference(long anchor, String anchorColumn, String resultColumn) {
        static ActionReference from(CarrierCommands.Query query) {
            if (query.referenceSourceId() != null)
                return new ActionReference(query.referenceSourceId(), "source_ui_action_id", "target_ui_action_id");
            if (query.referenceTargetId() != null)
                return new ActionReference(query.referenceTargetId(), "target_ui_action_id", "source_ui_action_id");
            return null;
        }

        String scopedRows() {
            return " FROM ui_action_function_reference ref WHERE ref.owner_scope_id=COALESCE(:owner,0)"
                + " AND ref." + anchorColumn + "=:referenceAnchor";
        }
    }
    private record Selection(String sql, Map<String,Object> parameters, ActionReference reference) {}
    private Selection selection(CarrierTransaction.Context context,CarrierCommands.Query query,CarrierTransaction authorization,Long endpoint,Set<Long> ids){
        if(query.parentMenuId()!=null&&context.kind()!=CarrierKind.UI_ACTION)throw new IllegalArgumentException("Page filter only applies to UI actions");
        if(query.method()!=null&&context.kind()!=CarrierKind.API_ENDPOINT)throw new IllegalArgumentException("HTTP method filter only applies to API endpoints");
        var reference = ActionReference.from(query);
        if (reference != null) {
            if (context.kind() != CarrierKind.UI_ACTION)
                throw new IllegalArgumentException("Function references only apply to tabs and buttons");
            var anchor = readRow(context,reference.anchor());
            authorization.authorize(context,"list",Long.toString(reference.anchor()),anchor,Map.of());
        }
        String table=table(context.kind()),foreign=foreignKey(context.kind());
        String source="(SELECT c.*,TRUE AS row_exists,'CARRIER' AS projection_kind,COALESCE(q.requirement_count,0) AS requirement_count,COALESCE(q.group_count,0) AS group_count,COALESCE(q.has_negated,0) AS has_negated FROM "+table+" c LEFT JOIN (SELECT "+foreign+",COUNT(*) AS requirement_count,COUNT(DISTINCT requirement_group) AS group_count,MAX(negated) AS has_negated FROM "+requirementTable(context.kind())+" WHERE tenant_id <=> :owner GROUP BY "+foreign+") q ON q."+foreign+"=c.id) m";
        var bindings=new LinkedHashMap<PolicyModel.Attribute,String>();
        columns(context.kind()).forEach((key,column)->bindings.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),"m."+column));
        Map.of("id","id","ownerTenantId","tenant_id","creatorId","created_by","projectionKind","projection_kind","exists","row_exists","requirementCount","requirement_count","groupCount","group_count","hasNegated","has_negated").forEach((key,column)->bindings.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),"m."+column));
        var plan=authorization.plan(context,new SqlPolicyQueryCompiler.Bindings("m.tenant_id",bindings,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("api-endpoint.create").attributeSchema()));
        var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("owner",context.tenant());parameters.put("level",context.tenant()==null?"PLATFORM":"TENANT");parameters.put("name",query.name());parameters.put("enabled",query.enabled());parameters.put("limit",query.limit());parameters.put("offset",query.offset());parameters.put("parent",query.parentMenuId());
        String relation="";
        if (reference != null) {
            relation=" AND EXISTS (SELECT 1"+reference.scopedRows()+" AND ref."+reference.resultColumn()+"=m.id)";
            parameters.put("referenceAnchor",reference.anchor());
        }
        if(endpoint!=null){relation+=" AND EXISTS(SELECT 1 FROM ui_action_api_dependency d WHERE d.ui_action_id=m.id AND d.api_endpoint_id=:endpoint)";parameters.put("endpoint",endpoint);}
        if(ids!=null){relation+=" AND m.id IN(:ids)";parameters.put("ids",ids);}
        if(query.keyword()!=null){relation+=" AND (LOCATE(LOWER(:keyword),LOWER(m.name))>0 OR LOCATE(LOWER(:keyword),LOWER(m.title))>0 OR LOCATE(LOWER(:keyword),LOWER(m."+(context.kind()==CarrierKind.API_ENDPOINT?"uri":"action_key")+"))>0)";parameters.put("keyword",query.keyword());}
        if(query.method()!=null){relation+=" AND m.method=:method";parameters.put("method",query.method());}
        String selection=" FROM "+source+" WHERE m.tenant_id <=> :owner AND m.resource_level=:level AND (:name IS NULL OR m.name=:name) AND (:enabled IS NULL OR m.enabled=:enabled)"+(context.kind()==CarrierKind.UI_ACTION?" AND (:parent IS NULL OR m.parent_menu_id=:parent)":"")+relation+" AND ("+plan.predicate()+")";
        return new Selection(selection,parameters,reference);
    }
    private CarrierPage queryPage(CarrierTransaction.Context context,CarrierCommands.Query query,CarrierTransaction authorization,Long endpoint,Set<Long> ids,boolean includeTotal){
        return queryPage(context,query,authorization,endpoint,ids,includeTotal,true);
    }
    private CarrierPage queryPage(CarrierTransaction.Context context,CarrierCommands.Query query,CarrierTransaction authorization,
                                  Long endpoint,Set<Long> ids,boolean includeTotal,boolean decorate){
        var filter=selection(context,query,authorization,endpoint,ids);
        var selection=filter.sql();var parameters=filter.parameters();
        long total=includeTotal?Objects.requireNonNull(named.queryForObject("SELECT COUNT(*)"+selection,parameters,Long.class)):0;
        var rows=named.queryForList("SELECT m.*"+selection+" ORDER BY m.id LIMIT :limit OFFSET :offset",parameters);
        var held=new HashMap<Long,Map<String,Object>>();
        // Lock only the requested page, in stable ID order. Recheck current facts rather than
        // returning an unlocked repeatable-read projection after a concurrent definition change.
        for(var selected:rows.stream().sorted(Comparator.comparingLong(r->((Number)r.get("id")).longValue())).toList()){
            long id=((Number)selected.get("id")).longValue();var current=readRow(context,id);
            requireUnchanged(context,selected,current);
            held.put(id,current);
        }
        var result=new ArrayList<CarrierView>();
        for(var selected:rows){long id=((Number)selected.get("id")).longValue();var current=held.get(id);authorization.authorize(context,"list",Long.toString(id),current,Map.of());result.add(view(context,current));}
        return finishPage(context,authorization,filter,result,total,decorate);
    }
    private CarrierPage finishPage(CarrierTransaction.Context context, CarrierTransaction authorization, Selection filter,
                                   List<CarrierView> page, long total, boolean decorate) {
        verifyPageReferences(filter,page);
        if (decorate) page=withFunctionReferences(context,authorization,page);
        bounded(page);
        authorization.queryAudit(context,"list","query");
        return new CarrierPage(page,total);
    }
    record ReferenceState(long id, Long targetId, boolean incoming) {}
    /** Only display the independently readable target. A protected endpoint may have no readable counterpart. */
    List<CarrierView> withFunctionReferences(CarrierTransaction.Context context, CarrierTransaction authorization,
                                             List<CarrierView> page) {
        if (context.kind()!=CarrierKind.UI_ACTION || page.isEmpty()) return page;
        var parameters=Map.of("ownerScope",Objects.requireNonNullElse(context.tenant(),0L),
            "pageIds",page.stream().map(CarrierView::id).toList());
        var states=named.query("""
            SELECT u.id, outgoing.target_ui_action_id, EXISTS (
                SELECT 1 FROM ui_action_function_reference incoming
                 WHERE incoming.owner_scope_id=:ownerScope AND incoming.target_ui_action_id=u.id) AS referenced
              FROM ui_action u LEFT JOIN ui_action_function_reference outgoing
                ON outgoing.source_ui_action_id=u.id AND outgoing.owner_scope_id=:ownerScope
             WHERE u.tenant_id <=> NULLIF(:ownerScope,0) AND u.resource_level=IF(:ownerScope=0,'PLATFORM','TENANT')
               AND u.id IN (:pageIds)
             ORDER BY u.id FOR SHARE
            """,parameters,(rs,index)->new ReferenceState(rs.getLong("id"),
                rs.getObject("target_ui_action_id",Long.class),rs.getBoolean("referenced")));
        var byId=new HashMap<Long,ReferenceState>();
        var targetIds=new HashSet<Long>();
        for (var state:states) {
            byId.put(state.id(),state);
            if (state.targetId()!=null) targetIds.add(state.targetId());
        }
        var readable=new HashMap<Long,CarrierView>();
        if (!targetIds.isEmpty()) {
            if ("list".equals(context.verb())) {
                for (var row:page) if (targetIds.remove(row.id())) readable.put(row.id(),row);
            }
            if (!targetIds.isEmpty()) {
                var list=context;
                if (!"list".equals(context.verb())) list=authorization.optionalReferenceList(context).orElse(null);
                if (list!=null) {
                    try {
                        var query=new CarrierCommands.Query(null,null,targetIds.size(),0,null);
                        var targets=queryPage(list,query,authorization,null,targetIds,false,false);
                        for (var row:targets.content()) readable.put(row.id(),row);
                    } catch (AccessDeniedException | OperationVerification.Required hidden) {
                        // An unreadable target never prevents an authorized source read.
                    }
                }
            }
        }
        var pages=new HashSet<Long>();
        for (var row:readable.values()) if (row.parentMenuId()!=null) pages.add(row.parentMenuId());
        var titles=pages.isEmpty()?Map.<Long,String>of():pageLabels.apply(pages);
        return page.stream().map(row->{
            var state=byId.get(row.id());
            var target=state==null?null:readable.get(state.targetId());
            var label=target==null?null:new CarrierView.ReferenceTarget(target.id(),target.name(),target.title(),
                target.parentMenuId()==null?null:titles.get(target.parentMenuId()));
            boolean outgoing=state!=null && state.targetId()!=null;
            return row.withFunctionReference(outgoing,outgoing || state!=null && state.incoming(),label);
        }).toList();
    }
    private void verifyPageReferences(Selection filter, List<CarrierView> page) {
        var reference = filter.reference();
        if (reference == null || page.isEmpty()) return;
        var ids = page.stream().map(CarrierView::id).toList();
        var parameters = new HashMap<>(filter.parameters());
        parameters.put("pageIds",ids);
        String counterpart = "ref."+reference.resultColumn();
        var current = named.queryForList("SELECT "+counterpart+reference.scopedRows()
            +" AND "+counterpart+" IN (:pageIds) ORDER BY "+counterpart+" FOR SHARE",parameters,Long.class);
        if (!current.equals(ids))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                "功能引用已变更，请重新查询");
    }
    private static void requireUnchanged(CarrierTransaction.Context context, Map<String,Object> selected, Map<String,Object> current) {
        if(facts(context,selected).entrySet().stream().anyMatch(e->!Objects.equals(e.getValue(),current.get(e.getKey())))
            || ((Number)selected.get("requirement_count")).longValue()!=((Number)current.get("requirementCount")).longValue()
            || ((Number)selected.get("group_count")).longValue()!=((Number)current.get("groupCount")).longValue()
            || flag(selected.get("has_negated"))!=flag(current.get("hasNegated")))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Carrier changed during query; retry required");
    }

    List<RequirementsView.Value> authorizedRequirements(CarrierTransaction.Context context, long id,
            Map<String,Object> current, List<Map<String,Object>> entries, CarrierTransaction authorization, boolean lockPermissions) {
        var set=new HashMap<>(current);
        set.put("projectionKind","REQUIREMENT_SET");
        String target=Long.toString(id);
        authorization.authorize(context,"view",target,set,Map.of());
        var result=new ArrayList<RequirementsView.Value>();
        for(var entry:entries) {
            var resolved=RequirementPermissionFacts.resolve(jdbc,context.tenant(),current,entry,false,authorization::registeredAction,lockPermissions);
            authorization.authorize(context,"view",target,resolved.facts(),Map.of());
            result.add(resolved.view(entry));
        }
        return result;
    }

    CarrierPage findUiActions(CarrierTransaction.Context context, CarrierCommands.Query query, String identifier,
            boolean includeTotal, CarrierTransaction authorization) {
        var filter=selection(context,query,authorization,null,null);
        var parameters=filter.parameters();
        parameters.put("identifier",identifier);
        var requirementsContext=authorization.requirementsReadForSearch(context);
        // Preserve the existing name filter's collation. Permission codes follow their canonical exact spelling.
        String match="m.name=:identifier";
        if(requirementsContext.isPresent()) {
            match+="""
                 OR EXISTS (SELECT 1 FROM permission p JOIN ui_action_permission_requirement r ON r.permission_id=p.id
                    WHERE p.normalized_tenant_id=COALESCE(:owner,0) AND p.permission_code=:identifier
                      AND BINARY p.permission_code=BINARY :identifier AND r.tenant_id <=> :owner AND r.ui_action_id=m.id)
                """;
        }
        String sql="SELECT m.*,m.name=:identifier AS matched_name"+filter.sql()+" AND ("+match+") AND m.id>:afterId ORDER BY m.id LIMIT 64";
        var pageRows=new ArrayList<Map<String,Object>>();
        long visible=0, afterId=0;
        boolean done=false;
        while(!done) {
            parameters.put("afterId",afterId);
            var candidates=named.queryForList(sql,parameters);
            for(var candidate:candidates) {
                afterId=((Number)candidate.get("id")).longValue();
                if(!flag(candidate.get("matched_name"))
                    && !readablePermissionMatch(context,requirementsContext,authorization,identifier,candidate,afterId)) continue;
                if(visible++ >= query.offset() && pageRows.size()<query.limit()) pageRows.add(candidate);
                if(!includeTotal && pageRows.size()==query.limit()) break;
            }
            done=candidates.size()<64 || (!includeTotal && pageRows.size()==query.limit());
        }
        // Count and offset use the same authorized repeatable-read snapshot. Only the returned
        // page takes business row locks and repeats its object/association decisions on current facts.
        var result=new ArrayList<CarrierView>();
        for(var selected:pageRows) {
            long id=((Number)selected.get("id")).longValue();
            var current=readRow(context,id);
            requireUnchanged(context,selected,current);
            authorization.authorize(context,"list",Long.toString(id),current,Map.of());
            if(!flag(selected.get("matched_name"))) {
                var entries=requirements(context,id,false);
                var values=authorizedRequirements(requirementsContext.orElseThrow(),id,current,entries,authorization,true);
                if(values.stream().noneMatch(value->identifier.equals(value.permissionCode())))
                    throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Carrier requirements changed during query; retry required");
            }
            result.add(view(context,current));
        }
        return finishPage(context,authorization,filter,result,includeTotal?visible:0,true);
    }

    private boolean readablePermissionMatch(CarrierTransaction.Context context,
            Optional<CarrierTransaction.Context> requirementsContext, CarrierTransaction authorization,
            String identifier, Map<String,Object> selected, long id) {
        if(requirementsContext.isEmpty()) return false;
        try {
            var entries=requirements(context,id,"");
            var snapshot=aggregate(facts(context,selected),entries);
            authorization.authorize(context,"list",Long.toString(id),snapshot,Map.of());
            var values=authorizedRequirements(requirementsContext.get(),id,snapshot,entries,authorization,false);
            return values.stream().anyMatch(value->identifier.equals(value.permissionCode()));
        } catch(AccessDeniedException | OperationVerification.Required hidden) {
            // A denied set, any denied atom, or missing secondary proof hides the association
            // in both the page and its total, just as in the independently governed summary.
            return false;
        }
    }
    static Map<String,Object> facts(CarrierTransaction.Context context,Map<String,Object> row){
        if(!Objects.equals(row.get("resource_level"),context.tenant()==null?"PLATFORM":"TENANT"))throw new AccessDeniedException("Carrier owner level drift");
        var result=new HashMap<String,Object>();result.put("id",row.get("id").toString());result.put("projectionKind","CARRIER");result.put("ownerTenantId",context.tenant()==null?null:context.tenant().toString());result.put("creatorId",row.get("created_by")==null?null:row.get("created_by").toString());
        columns(context.kind()).forEach((field,column)->result.put(field,field.equals("enabled")?flag(row.get(column)):field.equals("sortOrder")?row.get(column):row.get(column)==null?null:row.get(column).toString()));return result;
    }
    static Map<String,Object> aggregate(Map<String,Object> row,List<Map<String,Object>> requirements){var result=new HashMap<>(row);result.put("requirementCount",requirements.size());result.put("groupCount",requirements.stream().map(value->value.get("requirement_group")).distinct().count());result.put("hasNegated",requirements.stream().anyMatch(value->flag(value.get("negated"))));return result;}
    static CarrierView view(CarrierTransaction.Context context,Map<String,Object> row){return new CarrierView(Long.parseLong(row.get("id").toString()),context.kind(),context.tenant(),text(row,"name"),text(row,"title"),text(row,"actionKey"),text(row,"pagePath"),text(row,"presentationKind"),id(row,"parentMenuId"),id(row,"parentUiActionId"),row.get("sortOrder")==null?null:((Number)row.get("sortOrder")).intValue(),text(row,"uri"),text(row,"method"),flag(row.get("enabled")),id(row,"creatorId"));}
    void bounded(Object result){if(mapper.writeValueAsBytes(result).length>1_048_576)throw new AccessDeniedException("Carrier response budget exceeded");}
    static boolean flag(Object value){if(value instanceof Boolean flag)return flag;if(value instanceof Number number&&(number.longValue()==0||number.longValue()==1))return number.longValue()==1;throw new AccessDeniedException("Invalid carrier flag");}
    private static String text(Map<String,Object> row,String key){return row.get(key)==null?null:row.get(key).toString();}
    private static Long id(Map<String,Object> row,String key){return row.get(key)==null?null:Long.valueOf(row.get(key).toString());}
}
