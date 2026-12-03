package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.tenantmanagement.application.TenantBaselineDiff;
import com.tiny.platform.tenantmanagement.application.model.PlatformTemplateDiffResult;
import com.tiny.platform.tenantmanagement.application.model.PlatformTemplateDiffResult.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

/** Explicit 398 provenance determines every reference; no carrier/name/permission matching establishes ownership. */
@Component
public final class JdbcTenantBaselineDiff implements TenantBaselineDiff {
    private final JdbcTemplate jdbc;private final TransactionTemplate transaction;private final JdbcPlatformRoleGrantFence fence;
    private final JdbcAuthorizationSourceProofReader proofs;private final JdbcPolicyReleaseStore releases;private final OperationRegistry registry;
    private final NativeTenantBaseline templates;private final AuthorizationAuditService audit;private final ObjectMapper mapper;private final Clock clock=Clock.systemUTC();
    public JdbcTenantBaselineDiff(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,NativeTenantBaseline templates,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
        fence=new JdbcPlatformRoleGrantFence(source,ZoneId.of(zone),clock);proofs=new JdbcAuthorizationSourceProofReader(source,ZoneId.of(zone));this.releases=releases;this.registry=registry;this.templates=templates;this.audit=audit;this.mapper=mapper;
    }
    @Override public PlatformTemplateDiffResult diff(long tenant){
        if(tenant<=0)throw new IllegalArgumentException("Stable tenant identity required");if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Native diff owns its source snapshot");
        return transaction.execute(tx->{var authentication=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(authentication);
            if(authentication==null||!authentication.isAuthenticated()||authentication instanceof AnonymousAuthenticationToken||actor==null||actor<=0||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null||CurrentActorResolver.resolveActiveTenantId(authentication)!=null)throw new AccessDeniedException("Stable exact platform subject required");
            try{return fence.execute(actor,((registry).requireExecutionPoints(Set.of("tenant.baseline.diff")).action()),source->{
                var targets=jdbc.queryForList("SELECT code,lifecycle_status FROM tenant WHERE id=? AND enabled=TRUE AND lifecycle_status='ACTIVE' AND deleted_at IS NULL AND (expires_at IS NULL OR expires_at>UTC_TIMESTAMP(6)) FOR SHARE",tenant);
                var baselines=jdbc.queryForList("SELECT template_id,template_version,template_sha256,source_snapshot,result_snapshot FROM pbac_tenant_baseline WHERE tenant_id=? FOR SHARE",tenant);
                if(targets.size()!=1||baselines.size()!=1)throw new AccessDeniedException("Current active tenant and explicit native baseline required");
                var baseline=baselines.getFirst();String id=baseline.get("template_id").toString(),version=baseline.get("template_version").toString(),sha=baseline.get("template_sha256").toString();
                var now=clock.instant();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");var release=releases.readActiveForExecution();
                var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text(Long.toString(tenant)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantCode")),new PolicyModel.Text(targets.getFirst().get("code").toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"lifecycleStatus")),new PolicyModel.Text("ACTIVE"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"templateId")),new PolicyModel.Text(id),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"templateVersion")),new PolicyModel.Text(version),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"templateSha256")),new PolicyModel.Text(sha));
                var grants=proofs.read(actor,"PLATFORM",null,((registry).requireExecutionPoints(Set.of("tenant.baseline.diff")).action()),now).stream().map(p->new PolicyModel.Grant("source:"+p.assignmentId()+":"+p.effectiveRoleId()+":"+p.permissionId()+":"+p.lineage(),"assignment:"+p.assignmentId(),actor.toString(),scope,((registry).requireExecutionPoints(Set.of("tenant.baseline.diff")).action()),("tenant-native-baseline"),GrantSourceConditions.decode(p.conditionDocument()),p.startsAt(),p.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(p.authorizationDocument()))).toList();
                var snapshot=new PbacExecutionService.Snapshot(Long.toString(tenant),new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("tenant.baseline.diff")).action()),("tenant-native-baseline"),true,facts,now),grants,release.compile(registry,Set.of()),release.epoch(),now,source.validUntil());
                return new PbacExecutionService(registry,ignored->snapshot,clock,record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"tenant-baseline-diff",((registry).requireExecutionPoints(Set.of("tenant.baseline.diff")).action()),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),Map.of()).execute(new PbacExecutionService.Invocation(("tenant.baseline.diff"),Long.toString(tenant)),()->compare(tenant,templates.lock(id,version,sha),baseline));
            });}catch(JdbcPlatformRoleGrantFence.SourceRejected missing){throw new AccessDeniedException("Current native diff source required",missing);}
        });
    }
    @SuppressWarnings("unchecked") private PlatformTemplateDiffResult compare(long tenant,NativeTenantBaseline.Snapshot template,Map<String,Object> baseline){
        Map<String,Object> source=mapper.readValue(baseline.get("source_snapshot").toString(),Map.class),result=mapper.readValue(baseline.get("result_snapshot").toString(),Map.class);
        if(!json(source).equals(json(template.payload()))||!result.keySet().equals(Set.of("initialAdministratorRoleId","roles","carriers")))throw new AccessDeniedException("Native baseline provenance corrupted");
        var roles=object(result.get("roles"));var carriers=object(result.get("carriers"));var diffs=new ArrayList<EntryDiff>();int current=0;
        var definitions=(List<Map<String,Object>>)template.payload().get("roles");var expectedRoles=new HashSet<String>();for(var definition:definitions){String key=definition.get("code").toString();expectedRoles.add(key);long role=id(roles.get(key));var rows=jdbc.queryForList("SELECT code,name,description,enabled FROM role WHERE id=? AND tenant_id=? AND role_level='TENANT' FOR SHARE",role,tenant);
            if(rows.isEmpty()){missing(diffs,"role",key,role);continue;}if(rows.size()!=1)throw new AccessDeniedException("Ambiguous native role provenance");current++;
            var expected=new LinkedHashMap<String,Object>();for(String field:List.of("code","name","description"))expected.put(field,definition.get(field));expected.put("enabled",true);
            var actual=rows.getFirst();var grantRows=jdbc.queryForList("SELECT p.permission_code action,c.condition_document FROM role_permission rp JOIN permission p ON p.id=rp.permission_id AND p.tenant_id=? LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id WHERE rp.role_id=? AND rp.tenant_id=? ORDER BY p.permission_code FOR SHARE",tenant,role,tenant);
            var grants=new ArrayList<Map<String,Object>>();for(var grant:grantRows)grants.add(Map.of("action",grant.get("action"),"condition",grant.get("condition_document")==null?Map.of("missing",true):mapper.readValue(grant.get("condition_document").toString(),Map.class)));
            expected.put("grants",sorted((List<Map<String,Object>>)definition.get("grants")));actual.put("grants",sorted(grants));changed(diffs,"role",key,role,expected,actual);
        }if(!roles.keySet().equals(expectedRoles))throw new AccessDeniedException("Native role receipt does not cover exact template");
        var expectedCarriers=new HashSet<String>();for(var definition:(List<Map<String,Object>>)template.payload().get("carriers")){String key=definition.get("key").toString(),type=definition.get("type").toString(),table=type.equals("directory")?"menu":type;expectedCarriers.add(key);var reference=object(carriers.get(key));if(!reference.keySet().equals(Set.of("type","id"))||!table.equals(reference.get("type")))throw new AccessDeniedException("Native carrier namespace mismatch");long carrier=id(reference.get("id"));var rows=jdbc.queryForList("SELECT * FROM "+table+" WHERE id=? AND tenant_id=? AND resource_level='TENANT' FOR SHARE",carrier,tenant);
            if(rows.isEmpty()){missing(diffs,type,key,carrier);continue;}if(rows.size()!=1)throw new AccessDeniedException("Ambiguous native carrier provenance");current++;
            var expected=new LinkedHashMap<>(object(definition.get("definition")));var actual=new LinkedHashMap<String,Object>();var row=rows.getFirst();for(String field:expected.keySet()){String column=switch(field){case "code"->"action_key";case "pagePath"->"page_path";case "uriTemplate"->"uri";case "keepAlive"->"keep_alive";default->field;};if(field.equals("executionPoint"))continue;actual.put(field,row.get(column));}expected.remove("executionPoint");
            String parent=definition.get("parentKey").toString();Long expectedParent=parent.isEmpty()?null:id(object(carriers.get(parent)).get("id"));if(!table.equals("api_endpoint")){expected.put("parent",expectedParent);actual.put("parent",row.get(table.equals("menu")?"parent_id":"parent_menu_id"));}
            if(table.equals("menu")){expected.put("carrierKind",type);actual.put("carrierKind",((Number)row.get("type")).intValue()==0?"directory":"menu");}
            var requirements=jdbc.queryForList("SELECT r.requirement_group `group`,p.permission_code action,r.negated FROM "+table+"_permission_requirement r JOIN permission p ON p.id=r.permission_id AND p.tenant_id=? WHERE r."+table+"_id=? AND r.tenant_id=? ORDER BY r.requirement_group,p.permission_code,r.negated FOR SHARE",tenant,carrier,tenant);
            expected.put("requirements",sorted((List<Map<String,Object>>)definition.get("requirements")));actual.put("requirements",sorted(requirements));changed(diffs,type,key,carrier,expected,actual);
        }if(!carriers.keySet().equals(expectedCarriers))throw new AccessDeniedException("Native carrier receipt does not cover exact template");
        int missing=(int)diffs.stream().filter(d->d.diffType()==DiffType.MISSING_IN_TENANT).count(),changed=diffs.size()-missing;return new PlatformTemplateDiffResult(tenant,new Summary(expectedRoles.size()+expectedCarriers.size(),current,missing,0,changed),List.copyOf(diffs));
    }
    private Map<String,Object> object(Object value){if(!(value instanceof Map<?,?> map)||map.keySet().stream().anyMatch(k->!(k instanceof String)))throw new AccessDeniedException("Typed native receipt required");var copy=new LinkedHashMap<String,Object>();map.forEach((k,v)->copy.put(k.toString(),v));return copy;}
    private long id(Object value){if(value==null||!value.toString().matches("[1-9][0-9]{0,18}"))throw new AccessDeniedException("Stable native receipt identity required");return Long.parseLong(value.toString());}
    private List<Map<String,Object>> sorted(List<Map<String,Object>> values){return values.stream().sorted(Comparator.comparing(this::json)).toList();}
    private String json(Object value){return mapper.writeValueAsString(normalize(value));}
    private Object normalize(Object value){if(value instanceof Map<?,?> map){var sorted=new TreeMap<String,Object>();map.forEach((k,v)->sorted.put(k.toString(),normalize(v)));return sorted;}if(value instanceof List<?> list)return list.stream().map(this::normalize).toList();if(value instanceof Number number)return new java.math.BigDecimal(number.toString()).stripTrailingZeros();return value;}
    private void changed(List<EntryDiff> changes,String type,String key,long id,Map<String,Object> expected,Map<String,Object> actual){var fields=new TreeMap<String,FieldDiff>();for(String name:expected.keySet())if(!json(expected.get(name)).equals(json(actual.get(name))))fields.put(name,new FieldDiff(json(expected.get(name)),json(actual.get(name))));if(!fields.isEmpty())changes.add(new EntryDiff(type,key,null,id,DiffType.CHANGED,Map.copyOf(fields)));}
    private void missing(List<EntryDiff> changes,String type,String key,long id){changes.add(new EntryDiff(type,key,null,id,DiffType.MISSING_IN_TENANT,Map.of()));}
}
