package com.tiny.platform.numbering.pbac;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.numbering.api.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Final governance boundary with explicit template version provenance and atomic derivation. */
public final class PbacNumberingGovernanceOperations implements NumberingSaasGovernanceFacade {
    public record Mutation(long tenant,long actor,String action,long epoch,Map<String,Object> before,Map<String,Object> after) {}
    private record Context(long actor,long tenant,String operation,PolicyRelease release,PolicyModel.Scope scope,List<PolicyModel.Grant> grants,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Instant started,Instant until) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcTenantRoleGrantFence sources;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Duration recentAge;
    private final ZoneId zone;
    private final tools.jackson.databind.ObjectMapper mapper;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    public PbacNumberingGovernanceOperations(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,Duration recentAge,tools.jackson.databind.ObjectMapper mapper,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations){
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.sources=new JdbcTenantRoleGrantFence(source,zone,clock);this.releases=releases;this.registry=registry;this.clock=clock;this.recentAge=recentAge;this.zone=zone;this.mapper=mapper;this.audit=audit;this.mutations=mutations;
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication age required");
        transaction=new TransactionTemplate(manager);transaction.setTimeout(10);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }



    private static final List<String> VERSION_FIELDS=List.of("pattern","reset_cycle","timezone","initial_value","step_value","max_value","allowed_variables","encoding_mode","duplicate_policy","gap_policy","synchronization_policy","identifier_flag");
    private static final List<String> ELEMENT_FIELDS=List.of("element_key","order_no","element_type","literal_value","source_ref","format_pattern","element_length","separator_before","separator_after","padding_direction","padding_char","overflow_policy","default_value","sequence_partition_flag");
    private record Definition(Map<String,Object> rule,Map<String,Object> version,List<Map<String,Object>> elements,String digest) {
        long id(){return ((Number)rule.get("id")).longValue();}
        String code(){return rule.get("rule_code").toString();}
        Long versionId(){return version.isEmpty()?null:((Number)version.get("id")).longValue();}
        Integer versionNo(){return version.isEmpty()?null:((Number)version.get("version_no")).intValue();}
        boolean template(){return rule.get("tenant_id")==null&&"ENABLED".equals(rule.get("status"))&&"PUBLISHED".equals(version.get("status"));}
    }
    @Override public NumberingQuotaSnapshot currentQuota(){return execute("quota:read",context->{var quota=quota(context);authorize(context,quotaFacts(context,quota),quotaFacts(context,quota));return quota;});}
    private NumberingQuotaSnapshot quota(Context context){
        String tenant=Long.toString(context.tenant());
        var plans=jdbc.queryForList("SELECT s.plan_code,COALESCE(s.rule_limit_override,p.rule_limit) AS ruleLimit,COALESCE(s.monthly_allocation_limit_override,p.monthly_allocation_limit) AS allocationLimit FROM numbering_tenant_subscription s JOIN numbering_plan_quota p ON p.plan_code=s.plan_code WHERE s.tenant_id=? AND s.enabled=1 AND p.enabled=1 FOR UPDATE",tenant);
        if(plans.size()!=1)throw new AccessDeniedException("Current enabled numbering subscription required");
        var ids=jdbc.queryForList("SELECT id FROM document_number_rule WHERE tenant_id=? ORDER BY id LIMIT 1001 FOR SHARE",tenant);if(ids.size()>1000)throw new AccessDeniedException("Governance rule budget exceeded");
        YearMonth month=YearMonth.from(clock.instant().atZone(ZoneOffset.UTC));var usage=jdbc.queryForList("SELECT allocation_count FROM numbering_monthly_usage WHERE tenant_id=? AND usage_month=? FOR SHARE",tenant,month.toString());if(usage.size()>1)throw new AccessDeniedException("Ambiguous monthly usage");
        long allocated=usage.isEmpty()?0:((Number)usage.getFirst().get("allocation_count")).longValue();if(allocated<0)throw new AccessDeniedException("Invalid monthly usage");
        var plan=plans.getFirst();if(!(plan.get("ruleLimit") instanceof Number ruleLimit)||!(plan.get("allocationLimit") instanceof Number allocationLimit)||ruleLimit.longValue() < -1||allocationLimit.longValue() < -1)throw new AccessDeniedException("Explicit valid numbering quota required");
        return new NumberingQuotaSnapshot(tenant,plan.get("plan_code").toString(),((Number)plan.get("ruleLimit")).intValue(),((Number)plan.get("allocationLimit")).longValue(),ids.size(),allocated,month);
    }
    private Map<String,Object> quotaFacts(Context context,NumberingQuotaSnapshot quota){var row=new HashMap<String,Object>();row.put("id","quota:"+context.tenant());row.put("ownerTenantId",Long.toString(context.tenant()));row.put("recordKind","QUOTA");row.put("planCode",quota.planCode());row.put("ruleLimit",(long)quota.ruleLimit());row.put("allocationLimit",quota.monthlyAllocationLimit());row.put("ruleUsage",quota.ruleUsage());row.put("allocationUsage",quota.monthlyAllocationUsage());return row;}
    private List<Definition> catalog(Context context){
        var rules=jdbc.queryForList("SELECT * FROM document_number_rule WHERE tenant_id IS NULL OR tenant_id=? ORDER BY id LIMIT 1001 FOR UPDATE",Long.toString(context.tenant()));if(rules.size()>1000)throw new AccessDeniedException("Governance catalog budget exceeded");
        var result=new ArrayList<Definition>();int elementCount=0;
        for(var rule:rules){var definition=definition(rule);elementCount+=definition.elements().size();if(elementCount>2000)throw new AccessDeniedException("Governance element budget exceeded");result.add(definition);}
        if(result.stream().filter(Definition::template).count()>200)throw new AccessDeniedException("Template catalog budget exceeded");return result;
    }
    private Definition definition(Map<String,Object> rule){
        Map<String,Object> version=Map.of();List<Map<String,Object>> elements=List.of();
        if(rule.get("current_version_id")!=null){var versions=jdbc.queryForList("SELECT * FROM document_number_rule_version WHERE id=? AND rule_id=? AND tenant_id <=> ? FOR SHARE",rule.get("current_version_id"),rule.get("id"),rule.get("tenant_id"));if(versions.size()!=1)throw new AccessDeniedException("Coherent numbering version required");version=versions.getFirst();
            elements=jdbc.queryForList("SELECT * FROM document_number_rule_element WHERE rule_version_id=? AND tenant_id <=> ? ORDER BY order_no,element_key LIMIT 201 FOR SHARE",version.get("id"),rule.get("tenant_id"));if(elements.size()>200)throw new AccessDeniedException("Template element budget exceeded");
            int all=jdbc.queryForObject("SELECT COUNT(*) FROM document_number_rule_element WHERE rule_version_id=?",Integer.class,version.get("id"));if(all!=elements.size())throw new AccessDeniedException("Coherent element ownership required");
        }
        var content=new TreeMap<String,Object>();content.put("code",rule.get("rule_code"));content.put("status",rule.get("status"));content.put("version",project(version,VERSION_FIELDS));content.put("elements",elements.stream().map(row->project(row,ELEMENT_FIELDS)).toList());
        String digest;try{digest=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(content)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
        return new Definition(rule,version,elements,digest);
    }
    private static Map<String,Object> project(Map<String,Object> values,List<String> fields){var result=new TreeMap<String,Object>();for(String field:fields)result.put(field,values.get(field));return result;}
    private Map<Long,Long> collisions(Context context){var result=new HashMap<Long,Long>();for(var row:jdbc.queryForList("SELECT p.id AS templateId,t.id AS tenantRuleId FROM document_number_rule p JOIN document_number_rule t ON t.rule_code=p.rule_code AND t.tenant_id=? WHERE p.tenant_id IS NULL FOR SHARE",Long.toString(context.tenant())))result.put(((Number)row.get("templateId")).longValue(),((Number)row.get("tenantRuleId")).longValue());return result;}
    private static Long sourceId(Definition definition){Object value=definition.rule().get("source_template_rule_id");return value==null?null:((Number)value).longValue();}
    private static Long sourceVersion(Definition definition){Object value=definition.rule().get("source_template_version_id");return value==null?null:((Number)value).longValue();}
    private Map<String,Object> templateFacts(Context context,Definition template,Definition owned){
        var row=new HashMap<String,Object>();row.put("ownerTenantId",Long.toString(context.tenant()));row.put("recordKind",template==null?"LOCAL":"TEMPLATE");row.put("id",template==null?"local:"+owned.id():"template:"+template.id());row.put("code",template==null?owned.code():template.code());
        if(template!=null){row.put("templateRuleId",Long.toString(template.id()));row.put("templateVersionId",Objects.toString(template.versionId(),null));}
        if(owned!=null){row.put("status",owned.rule().get("status"));row.put("definitionDigest",owned.digest());row.put("sourceTemplateRuleId",Objects.toString(sourceId(owned),null));row.put("sourceTemplateVersionId",Objects.toString(sourceVersion(owned),null));}
        else if(template!=null){row.put("status",template.rule().get("status"));row.put("definitionDigest",template.digest());}
        return row;
    }
    private boolean visible(Context context,Map<String,Object> facts){try{authorize(context,facts,facts);return true;}catch(PbacExecutionService.AuthorizationRejected denied){return false;}}
    @Override public NumberingTemplateDiff currentTemplateDiff(){return execute("template:diff",context->{
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(context.scope(),((registry).requireExecutionPoints(switch(String.valueOf(("template:diff"))){case "template:diff" -> Set.of("numbering.governance.template.diff"); case "template:derive" -> Set.of("numbering.governance.template.derive"); case "quota:read" -> Set.of("numbering.governance.quota.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("numbering-governance"),context.grants(),context.release().policies()))throw new AccessDeniedException("Current template query policy required");
        var catalog=catalog(context);var owned=catalog.stream().filter(row->row.rule().get("tenant_id")!=null).toList();var collisions=collisions(context);var seen=new HashSet<Long>();var visibleTemplates=new HashSet<Long>();var visibleOwned=new HashSet<Long>();var entries=new ArrayList<NumberingTemplateDiff.Entry>();
        for(var template:catalog.stream().filter(Definition::template).toList()){
            var target=owned.stream().filter(row->Objects.equals(sourceId(row),template.id())).findFirst().orElse(null);boolean conflict=false;
            if(target==null&&collisions.containsKey(template.id())){long id=collisions.get(template.id());target=owned.stream().filter(row->row.id()==id).findFirst().orElseThrow();conflict=true;}
            if(target!=null)seen.add(target.id());if(!visible(context,templateFacts(context,template,target)))continue;
            visibleTemplates.add(template.id());if(target!=null)visibleOwned.add(target.id());
            NumberingTemplateDiff.DiffType type=target==null?NumberingTemplateDiff.DiffType.MISSING_IN_TENANT:conflict?NumberingTemplateDiff.DiffType.CONFLICT:(!Objects.equals(sourceVersion(target),template.versionId())||!template.digest().equals(target.digest())||!Objects.equals(target.rule().get("source_template_digest"),template.digest()))?NumberingTemplateDiff.DiffType.CHANGED:null;
            if(type!=null)entries.add(diffEntry(template,target,type));
        }
        for(var target:owned)if(!seen.contains(target.id())&&visible(context,templateFacts(context,null,target))){visibleOwned.add(target.id());entries.add(diffEntry(null,target,sourceId(target)==null?NumberingTemplateDiff.DiffType.EXTRA_IN_TENANT:NumberingTemplateDiff.DiffType.SOURCE_UNAVAILABLE));}
        entries.sort(Comparator.comparing(NumberingTemplateDiff.Entry::entryKey));queryAudit(context);
        return new NumberingTemplateDiff(Long.toString(context.tenant()),visibleTemplates.size(),visibleOwned.size(),count(entries,NumberingTemplateDiff.DiffType.MISSING_IN_TENANT),count(entries,NumberingTemplateDiff.DiffType.CHANGED),count(entries,NumberingTemplateDiff.DiffType.EXTRA_IN_TENANT),count(entries,NumberingTemplateDiff.DiffType.CONFLICT),entries);
    });}
    private static int count(List<NumberingTemplateDiff.Entry> entries,NumberingTemplateDiff.DiffType type){return (int)entries.stream().filter(entry->entry.type()==type).count();}
    private static NumberingTemplateDiff.Entry diffEntry(Definition template,Definition target,NumberingTemplateDiff.DiffType type){return new NumberingTemplateDiff.Entry(template==null?"local:"+target.id():"template:"+template.id(),template==null?target.code():template.code(),type,template==null?null:template.versionNo(),target==null?null:target.versionNo(),template==null?null:Long.toString(template.id()),template==null?null:Objects.toString(template.versionId(),null),target==null?null:Long.toString(target.id()));}
    @Override public NumberingTemplateDerivationResult deriveMissingTemplateRules(DeriveNumberingTemplatesCommand command){Objects.requireNonNull(command);return execute("template:derive",context->{
        var selected=new TreeMap<Long,Long>();for(var selection:command.templates())if(selected.put(Long.valueOf(selection.templateRuleId()),Long.valueOf(selection.templateVersionId()))!=null)throw new IllegalArgumentException("Duplicate template selection");
        var quota=quota(context);var catalog=catalog(context);var collisions=collisions(context);var templates=new LinkedHashMap<Definition,Definition>();
        for(var selection:selected.entrySet()){
            var template=catalog.stream().filter(row->row.id()==selection.getKey()&&row.template()).findFirst().orElseThrow(()->new AccessDeniedException("Published template required"));if(!selection.getValue().equals(template.versionId()))throw new AccessDeniedException("Template version changed; reload before deriving");
            var target=catalog.stream().filter(row->row.rule().get("tenant_id")!=null&&Objects.equals(sourceId(row),template.id())).findFirst().orElse(null);
            if(target==null&&collisions.containsKey(template.id()))throw new AccessDeniedException("Rule code collision requires explicit provenance review");
            if(target!=null&&(!Objects.equals(sourceVersion(target),template.versionId())||!template.digest().equals(target.rule().get("source_template_digest"))||!template.digest().equals(target.digest())))throw new AccessDeniedException("Existing derivation is not the selected immutable template");
            templates.put(template,target);
        }
        long missing=templates.values().stream().filter(Objects::isNull).count();if(quota.ruleLimit()>=0&&quota.ruleUsage()+missing>quota.ruleLimit())throw new AccessDeniedException("Numbering rule quota exceeded");
        for(var entry:templates.entrySet()){
            var template=entry.getKey();var before=entry.getValue()==null?Map.<String,Object>of():templateFacts(context,template,entry.getValue());var after=quotaFacts(context,quota);after.putAll(templateFacts(context,template,null));after.put("ruleUsage",quota.ruleUsage()+missing);after.put("sourceTemplateRuleId",Long.toString(template.id()));after.put("sourceTemplateVersionId",Long.toString(template.versionId()));authorize(context,before,after);
        }
        var created=new ArrayList<String>();var finalTargets=new LinkedHashMap<Definition,Definition>();
        for(var entry:templates.entrySet()){var target=entry.getValue();if(target==null){target=derive(context,entry.getKey());created.add(entry.getKey().code());}finalTargets.put(entry.getKey(),target);}
        var finalQuota=quota(context);
        for(var entry:templates.entrySet()){
            var template=entry.getKey();var before=entry.getValue()==null?Map.<String,Object>of():templateFacts(context,template,entry.getValue());var after=quotaFacts(context,finalQuota);after.putAll(templateFacts(context,template,finalTargets.get(template)));authorize(context,before,after);mutations.accept(new Mutation(context.tenant(),context.actor(),((registry).requireExecutionPoints(switch(String.valueOf((context.operation()))){case "template:diff" -> Set.of("numbering.governance.template.diff"); case "template:derive" -> Set.of("numbering.governance.template.derive"); case "quota:read" -> Set.of("numbering.governance.quota.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),context.release().epoch(),Collections.unmodifiableMap(new HashMap<>(before)),Collections.unmodifiableMap(new HashMap<>(after))));
        }
        return new NumberingTemplateDerivationResult(Long.toString(context.tenant()),created.size(),created);
    });}
    private Definition derive(Context context,Definition template){
        String tenant=Long.toString(context.tenant());var now=java.sql.Timestamp.valueOf(LocalDateTime.ofInstant(clock.instant(),zone));
        jdbc.update("INSERT INTO document_number_rule(tenant_id,rule_code,current_version_id,status,lock_version,created_at,updated_at,source_template_rule_id,source_template_version_id,source_template_digest) VALUES(?,?,NULL,'ENABLED',0,?,?,?,?,?)",tenant,template.code(),now,now,template.id(),template.versionId(),template.digest());
        long id=jdbc.queryForObject("SELECT id FROM document_number_rule WHERE tenant_id=? AND rule_code=? FOR UPDATE",Long.class,tenant,template.code());
        String fields=String.join(",",VERSION_FIELDS);jdbc.update("INSERT INTO document_number_rule_version(tenant_id,rule_id,version_no,"+fields+",status,published_at,created_at,updated_at,version_lock) SELECT ?,?,version_no,"+fields+",'PUBLISHED',?,?,?,0 FROM document_number_rule_version WHERE id=? AND tenant_id IS NULL",tenant,id,now,now,now,template.versionId());
        long version=jdbc.queryForObject("SELECT id FROM document_number_rule_version WHERE tenant_id=? AND rule_id=?",Long.class,tenant,id);String elementFields=String.join(",",ELEMENT_FIELDS);
        jdbc.update("INSERT INTO document_number_rule_element(tenant_id,rule_version_id,"+elementFields+",created_at,updated_at) SELECT ?,?,"+elementFields+",?,? FROM document_number_rule_element WHERE rule_version_id=? AND tenant_id IS NULL",tenant,version,now,now,template.versionId());
        jdbc.update("UPDATE document_number_rule SET current_version_id=? WHERE tenant_id=? AND id=?",version,tenant,id);var result=definition(jdbc.queryForMap("SELECT * FROM document_number_rule WHERE tenant_id=? AND id=? FOR UPDATE",tenant,id));if(!template.digest().equals(result.digest()))throw new AccessDeniedException("Derived definition mismatch");return result;
    }
    private void queryAudit(Context context){audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(("numbering.governance."+(context.operation()).replace(':','.')),"query"),Long.toString(context.actor()),context.scope(),new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),context.release().epoch(),clock.instant()));}

    private void authorize(Context context,Map<String,Object> before,Map<String,Object> after){var facts=new HashMap<>(context.facts());facts(facts,"",before);facts(facts,"proposed",after);String target=Objects.toString(before.get("id"),Objects.toString(after.get("id"),"new"));
        var request=new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),((registry).requireExecutionPoints(switch(String.valueOf((context.operation()))){case "template:diff" -> Set.of("numbering.governance.template.diff"); case "template:derive" -> Set.of("numbering.governance.template.derive"); case "quota:read" -> Set.of("numbering.governance.quota.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("numbering-governance"),true,facts,clock.instant());
        var snapshot=new PbacExecutionService.Snapshot(target,request,context.grants(),context.release().compile(registry,Set.of()),context.release().epoch(),context.started(),context.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("numbering.governance."+(context.operation()).replace(':','.')),target),()->null);
    }
    private static void facts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,Map<String,Object> row){facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?("exists"):(prefix)+Character.toUpperCase(("exists").charAt(0))+("exists").substring(1))))),new PolicyModel.Flag(row.containsKey("id")));row.forEach((key,value)->{var attribute=(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?(key):(prefix)+Character.toUpperCase((key).charAt(0))+(key).substring(1)))));var type=com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("numbering.governance.quota.read").attributeSchema().attributes().get(attribute);if(type==null||value==null||value.toString().isBlank())return;facts.put(attribute,type==AttributeSchema.Type.INTEGER?new PolicyModel.IntegerValue(((Number)value).longValue()):new PolicyModel.Text(value.toString()));});}
    private <T>T execute(String operation,Function<Context,T> work){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Numbering governance operation must own its current transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(authentication),tenant=TenantContext.getActiveTenantId();
        if(authentication==null||!authentication.isAuthenticated()||authentication instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveScopeId())||!tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(authentication)))throw new AccessDeniedException("Current exact numbering governance tenant required");
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();release.compile(registry,Set.of());return sources.execute(actor,tenant,((registry).requireExecutionPoints(switch(String.valueOf((operation))){case "template:diff" -> Set.of("numbering.governance.template.diff"); case "template:derive" -> Set.of("numbering.governance.template.derive"); case "quota:read" -> Set.of("numbering.governance.quota.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),authority->{
            Instant started=clock.instant();var proof=RecentAuthenticationFacts.evaluate(authentication,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,started,recentAge);Instant until=authority.validUntil();
            var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());var grants=authority.grants().stream().map(grant->new PolicyModel.Grant("assignment:"+grant.assignmentId()+":role:"+grant.effectiveRoleId()+":permission:"+grant.permissionId(),"tenant-assignment:"+grant.assignmentId(),actor.toString(),scope,grant.action(),("numbering-governance"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(grant.conditionDocument()),grant.startsAt(),grant.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(grant.authorizationDocument()))).toList();
            var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));var policyRequest=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((operation))){case "template:diff" -> Set.of("numbering.governance.template.diff"); case "template:derive" -> Set.of("numbering.governance.template.derive"); case "quota:read" -> Set.of("numbering.governance.quota.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("numbering-governance"),true,facts,started);
            until=PolicyFactDependencies.constrainDeadline(policyRequest,grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),until);
            var context=new Context(actor,tenant,operation,release,scope,grants,facts,started,until);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});var original=com.tiny.platform.numbering.core.NumberingInvocationContext.current();com.tiny.platform.numbering.core.NumberingInvocationContext.set(invocation(context));try{T result=work.apply(context);fresh(context);return result;}finally{com.tiny.platform.numbering.core.NumberingInvocationContext.set(original);}
        });});}catch(JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current numbering governance source required",rejected);}
    }
    private Invocation invocation(Context context){return new Invocation("PBAC_APPLICATION",Long.toString(context.actor()),null);}
    private void fresh(Context context){if(clock.instant().isBefore(context.started())||!clock.instant().isBefore(context.until()))throw new AccessDeniedException("Numbering governance authority expired");}
    private static void put(Map<String,Object> target,String key,String value,int max){if(value==null||value.isBlank()||value.length()>max||!value.equals(value.trim())||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Canonical bounded "+key+" required");target.put(key,value);}
}
