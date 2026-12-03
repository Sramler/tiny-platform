package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.sql.Statement;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Instantiates only the fixed native template; carrier requirements never imply role grants. */
@Component
public final class JdbcTenantBaselineInstantiation {
    @FunctionalInterface public interface Authority {void validate();}
    public record Result(long initialAdministratorRoleId,Map<String,String> roles,Map<String,Map<String,String>> carriers){}
    private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;
    private final JdbcTemplate jdbc;
    private final NativeTenantBaseline templates;
    private final ObjectMapper mapper;
    private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    public JdbcTenantBaselineInstantiation(DataSource source,NativeTenantBaseline templates,ObjectMapper mapper,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){
        this.registry=java.util.Objects.requireNonNull(registry);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.templates=templates;this.mapper=mapper;
    }
    @SuppressWarnings("unchecked")
    public Result instantiate(long tenant,long issuer,NativeTenantBaseline.Snapshot supplied,Authority authority){
        Objects.requireNonNull(supplied);Objects.requireNonNull(authority);
        if(tenant<=0 || issuer<=0 || !TransactionSynchronizationManager.isActualTransactionActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))
            throw new IllegalStateException("Native baseline requires owning new-tenant transaction");
        var template=templates.lock(supplied.id(),supplied.version(),supplied.sha256());
        if(jdbc.queryForList("SELECT id FROM tenant WHERE id=? AND deleted_at IS NULL AND lifecycle_status='ACTIVE' FOR UPDATE",tenant).size()!=1)
            throw new AccessDeniedException("Exact active new tenant required");
        for(String table:List.of("role","permission","menu","ui_action","api_endpoint","tenant_user"))
            if(!jdbc.queryForList("SELECT id FROM "+table+" WHERE tenant_id=? LIMIT 1 FOR UPDATE",tenant).isEmpty())
                throw new AccessDeniedException("Baseline can only initialize empty tenant scope");
        if(!jdbc.queryForList("SELECT tenant_id FROM pbac_tenant_baseline WHERE tenant_id=? FOR UPDATE",tenant).isEmpty())
            throw new AccessDeniedException("Native tenant baseline already initialized");
        authority.validate();
        var roleDefinitions=(List<Map<String,Object>>)template.payload().get("roles");
        var carrierDefinitions=(List<Map<String,Object>>)template.payload().get("carriers");
        var actions=new TreeSet<String>();
        for(var role:roleDefinitions)for(var grant:(List<Map<String,Object>>)role.get("grants"))actions.add((String)grant.get("action"));
        for(var carrier:carrierDefinitions)for(var requirement:(List<Map<String,Object>>)carrier.get("requirements"))actions.add((String)requirement.get("action"));
        for(var policy:(List<Map<String,Object>>)template.payload().get("policies"))actions.add((String)policy.get("action"));
        var templatePolicies=templates.policies(template,tenant);
        var scope=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.TENANT,Long.toString(tenant));
        long epoch=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE",Long.class);
        var permissions=new HashMap<String,Long>();
        for(String action:actions)permissions.put(action,insert("INSERT INTO permission(tenant_id,permission_code,permission_name,module_code,action_code,permission_type,description,enabled,built_in_flag,created_at,updated_at) VALUES(?,?,?,?,?,'BUTTON','Native tenant baseline',TRUE,FALSE,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",
            tenant,action,action,action.substring(0,action.indexOf(':')),action.substring(action.lastIndexOf(':')+1)));
        var roles=new LinkedHashMap<String,String>();long administrator=0;
        for(var definition:roleDefinitions){
            long role=insert("INSERT INTO role(tenant_id,role_level,code,name,description,enabled,builtin,risk_level,approval_mode,created_at,updated_at) VALUES(?,'TENANT',?,?,?,TRUE,FALSE,'NORMAL','NONE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",
                tenant,definition.get("code"),definition.get("name"),definition.get("description"));
            roles.put((String)definition.get("code"),Long.toString(role));
            if(Boolean.TRUE.equals(definition.get("initialAdministrator")))administrator=role;
            for(var grant:(List<Map<String,Object>>)definition.get("grants")){
                long binding=insert("INSERT INTO role_permission(tenant_id,role_id,permission_id,created_at,created_by) VALUES(?,?,?,UTC_TIMESTAMP(6),?)",tenant,role,permissions.get(grant.get("action")),Long.toString(issuer));
                var condition=codec.decodeCondition(mapper.writeValueAsBytes(grant.get("condition")));
                jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,0)",binding,new String(codec.encodeCondition(condition),java.nio.charset.StandardCharsets.UTF_8));
                String action=(String)grant.get("action");
                var allows=templatePolicies.stream().filter(p->p.action().equals(action) && p.effect()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Effect.ALLOW).toList();
                if(allows.isEmpty())throw new AccessDeniedException("Template grant has no reviewed allow constraints");
                com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore.activateInherited(jdbc,registry,binding,scope,action,allows.getFirst().resourceType(),allows,
                    "template:"+template.id()+":"+template.version()+":"+template.sha256()+":"+binding,epoch,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC),
                    grant.containsKey("grantLimits")?new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantAuthorityLimitsCodec().decode(mapper.writeValueAsString(grant.get("grantLimits"))):null,
                    grant.containsKey("fieldRules")?new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.FieldRulesCodec().decode(mapper.writeValueAsString(grant.get("fieldRules"))):null);
            }
        }
        var carriers=new LinkedHashMap<String,Map<String,String>>();var pending=new ArrayList<>(carrierDefinitions);
        while(!pending.isEmpty()){
            int before=pending.size();var iterator=pending.iterator();
            while(iterator.hasNext()){
                var carrier=iterator.next();String key=(String)carrier.get("key"),type=(String)carrier.get("type"),parent=(String)carrier.get("parentKey");
                if(!parent.isEmpty() && !carriers.containsKey(parent))continue;
                Long parentId=parent.isEmpty()?null:Long.parseLong(carriers.get(parent).get("id"));
                var definition=(Map<String,Object>)carrier.get("definition");long id;
                if(type.equals("directory") || type.equals("menu"))id=insert("INSERT INTO menu(tenant_id,resource_level,name,title,path,component,redirect,icon,sort,hidden,keep_alive,type,parent_id,enabled,permission,required_permission_id,created_at,created_by,updated_at,updated_by) VALUES(?,'TENANT',?,?,?,?,?,?,?,?,?,?,?,?, '',NULL,UTC_TIMESTAMP(6),?,UTC_TIMESTAMP(6),?)",
                    tenant,definition.get("name"),definition.getOrDefault("title",definition.get("name")),definition.getOrDefault("path",""),definition.getOrDefault("component",""),definition.getOrDefault("redirect",""),definition.getOrDefault("icon",""),definition.getOrDefault("sort",0),definition.getOrDefault("hidden",false),definition.getOrDefault("keepAlive",false),type.equals("directory")?0:1,parentId,definition.get("enabled"),Long.toString(issuer),Long.toString(issuer));
                else if(type.equals("ui_action"))id=insert("INSERT INTO ui_action(tenant_id,resource_level,name,title,action_key,page_path,parent_menu_id,sort,enabled,permission,required_permission_id,created_at,created_by,updated_at,updated_by) VALUES(?,'TENANT',?,?,?,?,?,?,?, '',NULL,UTC_TIMESTAMP(6),?,UTC_TIMESTAMP(6),?)",
                    tenant,definition.get("name"),definition.getOrDefault("title",definition.get("name")),definition.get("code"),definition.get("pagePath"),parentId,definition.getOrDefault("sort",0),definition.get("enabled"),Long.toString(issuer),Long.toString(issuer));
                else id=insert("INSERT INTO api_endpoint(tenant_id,resource_level,name,title,uri,method,enabled,permission,required_permission_id,created_at,created_by,updated_at,updated_by) VALUES(?,'TENANT',?,?,?,?,?, '',NULL,UTC_TIMESTAMP(6),?,UTC_TIMESTAMP(6),?)",
                    tenant,definition.get("name"),definition.getOrDefault("title",definition.get("name")),definition.get("uriTemplate"),definition.get("method"),definition.get("enabled"),Long.toString(issuer),Long.toString(issuer));
                String table=type.equals("directory")?"menu":type;
                int sort=0;for(var requirement:(List<Map<String,Object>>)carrier.get("requirements"))
                    jdbc.update("INSERT INTO "+table+"_permission_requirement(tenant_id,"+table+"_id,requirement_group,sort_order,permission_id,negated,created_at,created_by,updated_at,updated_by) VALUES(?,?,?,?,?,?,UTC_TIMESTAMP(6),?,UTC_TIMESTAMP(6),?)",tenant,id,requirement.get("group"),++sort,permissions.get(requirement.get("action")),requirement.get("negated"),Long.toString(issuer),Long.toString(issuer));
                carriers.put(key,Map.of("type",table,"id",Long.toString(id)));iterator.remove();
            }
            if(pending.size()==before)throw new IllegalStateException("Validated template parent topology cannot be instantiated");
        }
        if(administrator<=0)throw new IllegalStateException("Explicit initial administrator role required");
        var result=new Result(administrator,Map.copyOf(roles),Map.copyOf(carriers));
        jdbc.update("INSERT INTO pbac_tenant_baseline(tenant_id,template_id,template_version,template_sha256,source_snapshot,result_snapshot,issuer_id,created_at) VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(6))",
            tenant,Long.parseLong(template.id()),Integer.parseInt(template.version()),template.sha256(),mapper.writeValueAsString(template.payload()),mapper.writeValueAsString(result),issuer);
        TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){authority.validate();}
        });
        return result;
    }
    private long insert(String sql,Object...arguments){
        var keys=new GeneratedKeyHolder();
        if(jdbc.update(connection->{var statement=connection.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);for(int i=0;i<arguments.length;i++)statement.setObject(i+1,arguments[i]);return statement;},keys)!=1 || keys.getKey()==null)
            throw new IllegalStateException("Native tenant baseline insert failed");
        return keys.getKey().longValue();
    }
}
