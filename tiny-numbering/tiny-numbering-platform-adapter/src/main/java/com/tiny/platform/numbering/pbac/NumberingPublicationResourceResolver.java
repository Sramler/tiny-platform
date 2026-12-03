package com.tiny.platform.numbering.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Original submission binds the exact version definition and finite publication intent. */
public final class NumberingPublicationResourceResolver implements DelegationResourceResolver {
    static String ACTION(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){return ((registry).requireExecutionPoints(switch(String.valueOf(("rule")) + "|" + String.valueOf(("publish"))){case "audit|","audit|.","audit|action","audit|actorId","audit|audit","audit|code","audit|copy","audit|create","audit|currentVersion","audit|delete","audit|detailed-preview","audit|duplicatePolicy","audit|encodingMode","audit|entryPoint","audit|exists","audit|gapPolicy","audit|id","audit|identifier","audit|initialValue","audit|list","audit|lockVersion","audit|maxValue","audit|numbering-rule","audit|numbering-rule-audit","audit|numbering.","audit|ownerTenantId","audit|pattern","audit|preview","audit|proposed","audit|publish","audit|publishAt","audit|read","audit|reason","audit|requestedBy","audit|resetCycle","audit|retire","audit|rule","audit|ruleStatus","audit|sampleSequence","audit|save","audit|save-structured","audit|schedule","audit|scheduled-publish","audit|status","audit|step","audit|structured","audit|synchronizationPolicy","audit|timezone","audit|update","audit|update-structured","audit|version","audit|versionLock","audit|versions" -> Set.of("numbering.audit.list"); case "rule|retire" -> Set.of("numbering.rule.retire"); case "rule|publish" -> Set.of("numbering.rule.publish","numbering.rule.schedule","numbering.rule.scheduled-publish"); case "rule|read" -> Set.of("numbering.rule.list","numbering.rule.structured","numbering.rule.versions"); case "rule|delete" -> Set.of("numbering.rule.delete"); case "rule|preview" -> Set.of("numbering.rule.detailed-preview","numbering.rule.preview"); case "rule|update" -> Set.of("numbering.rule.update-structured"); case "rule|create" -> Set.of("numbering.rule.copy","numbering.rule.save","numbering.rule.save-structured"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());}
    private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;
    private final JdbcTemplate jdbc;
    private final ZoneId zone;
    public NumberingPublicationResourceResolver(DataSource source,ZoneId zone,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(5);this.zone=Objects.requireNonNull(zone);}
    @Override public Set<String> actions(){return Set.of(ACTION(registry));}
    public DelegationAuthority.Binding binding(long schedule,long actor,long tenant){var actual=current(schedule,actor,tenant);return new DelegationAuthority.Binding(actor,"TENANT",tenant,ACTION(registry),"numbering-rule","publication:"+schedule,"0",actual.inputHash());}
    @Override public Resource resolve(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage){
        if(!ACTION(registry).equals(binding.action())||!"numbering-rule".equals(binding.resourceType())||!"TENANT".equals(binding.scopeType())||!binding.resourceId().matches("publication:[1-9][0-9]{0,18}"))throw denied();
        return current(Long.parseLong(binding.resourceId().substring(12)),binding.subjectId(),binding.scopeId());
    }
    private Resource current(long schedule,long actor,long tenant){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Publication facts require owning transaction");
        var rows=jdbc.queryForList("SELECT id,tenant_id,requested_by_user_id,rule_code,version_no,expected_lock_version,publish_at,status FROM numbering_rule_publication_schedule WHERE id=? FOR UPDATE",schedule);
        if(rows.size()!=1)throw denied();var intent=rows.getFirst();
        if(!Long.toString(tenant).equals(Objects.toString(intent.get("tenant_id")))||!(intent.get("requested_by_user_id") instanceof Number owner)||owner.longValue()!=actor||!Set.of("PENDING","RUNNING").contains(intent.get("status")))throw denied();
        String code=Objects.toString(intent.get("rule_code"));int version=((Number)intent.get("version_no")).intValue();
        var definitions=jdbc.queryForList("SELECT r.id rule_id,r.lock_version rule_lock,r.status rule_status,v.* FROM document_number_rule r JOIN document_number_rule_version v ON v.rule_id=r.id AND v.tenant_id <=> r.tenant_id WHERE r.tenant_id=? AND BINARY r.rule_code=BINARY ? AND v.version_no=? FOR UPDATE",Long.toString(tenant),code,version);
        if(definitions.size()!=1)throw denied();var definition=definitions.getFirst();
        if(!"DRAFT".equals(definition.get("status"))||((Number)definition.get("rule_lock")).longValue()!=((Number)intent.get("expected_lock_version")).longValue())throw denied();
        var elements=jdbc.queryForList("SELECT * FROM document_number_rule_element WHERE rule_version_id=? ORDER BY order_no,id LIMIT 1025 FOR UPDATE",definition.get("id"));
        if(elements.size()>1024)throw denied();
        var original=new TreeMap<>(intent);original.remove("status");
        String document=canonical(List.of(original,new TreeMap<>(definition),elements));if(document.getBytes(StandardCharsets.UTF_8).length>262144)throw denied();
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("version:"+code+":"+version));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("code"))),new PolicyModel.Text(code));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("ownerTenantId"))),new PolicyModel.Text(Long.toString(tenant)));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("version"))),new PolicyModel.IntegerValue(version));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("exists"))),new PolicyModel.Flag(true));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("status"))),new PolicyModel.Text("DRAFT"));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("lockVersion"))),new PolicyModel.IntegerValue(((Number)definition.get("rule_lock")).longValue()));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("requestedBy"))),new PolicyModel.Text(Long.toString(actor)));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedStatus"))),new PolicyModel.Text("PUBLISHED"));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedRuleStatus"))),new PolicyModel.Text("ENABLED"));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedLockVersion"))),new PolicyModel.IntegerValue(Math.addExact(((Number)definition.get("rule_lock")).longValue(),1)));
        var names=Map.ofEntries(Map.entry("pattern","pattern"),Map.entry("resetCycle","reset_cycle"),Map.entry("timezone","timezone"),Map.entry("encodingMode","encoding_mode"),Map.entry("duplicatePolicy","duplicate_policy"),Map.entry("gapPolicy","gap_policy"),Map.entry("synchronizationPolicy","synchronization_policy"),Map.entry("versionLock","version_lock"),Map.entry("initialValue","initial_value"),Map.entry("step","step_value"),Map.entry("maxValue","max_value"));
        for(var name:names.entrySet()){Object value=definition.get(name.getValue());if(value==null)continue;var type=com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("numbering.audit.list").attributeSchema().attributes().get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(name.getKey()))));PolicyModel.Value fact=type==com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema.Type.INTEGER?new PolicyModel.IntegerValue(((Number)value).longValue()):new PolicyModel.Text(value.toString());facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(name.getKey()))),fact);facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposed"+Character.toUpperCase(name.getKey().charAt(0))+name.getKey().substring(1)))),fact);}
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("ruleStatus"))),new PolicyModel.Text(Objects.toString(definition.get("rule_status"))));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedId"))),facts.get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id")))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedCode"))),facts.get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("code")))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedOwnerTenantId"))),facts.get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("ownerTenantId")))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedVersion"))),facts.get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("version")))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedExists"))),new PolicyModel.Flag(true));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"entryPoint")),new PolicyModel.Text("SCHEDULED"));
        return new Resource(("numbering."+("rule")+"."+("scheduled-publish")),"publication:"+schedule,"0",sha(document),facts);
    }
    static String sha(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private String canonical(Object value){
        if(value==null)return "null";if(value instanceof Map<?,?> map){var sorted=new TreeMap<String,Object>();map.forEach((key,item)->sorted.put(key.toString(),item));return sorted.entrySet().stream().map(entry->canonical(entry.getKey())+":"+canonical(entry.getValue())).collect(java.util.stream.Collectors.joining(",","{","}"));}
        if(value instanceof List<?> list)return list.stream().map(this::canonical).collect(java.util.stream.Collectors.joining(",","[","]"));
        String text=value instanceof java.sql.Timestamp timestamp?timestamp.toLocalDateTime().atZone(zone).toInstant().toString():value instanceof LocalDateTime local?local.atZone(zone).toInstant().toString():value instanceof byte[] bytes?HexFormat.of().formatHex(bytes):value.toString();return text.length()+":"+text;
    }
    private static AccessDeniedException denied(){return new AccessDeniedException("Exact original numbering publication definition required");}
}
