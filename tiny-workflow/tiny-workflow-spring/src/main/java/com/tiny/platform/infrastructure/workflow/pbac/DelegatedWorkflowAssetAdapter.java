package com.tiny.platform.infrastructure.workflow.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.workflow.api.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Publish immutable validated native assets and atomically advance the actually consumed head. */
@Component
public final class DelegatedWorkflowAssetAdapter implements WorkflowBusinessDomainAdapter,DelegationResourceResolver {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private static final Map<String,String> TYPES=Map.of("platform_connector_publish","CONNECTOR","platform_template_publish","TEMPLATE","platform_config_change","CONFIG");
    private Map<String,String> configuredActions(){return Map.of("CONNECTOR",((registry).requireExecutionPoints(Set.of("workflow-asset.connector.publish")).action()),"TEMPLATE",((registry).requireExecutionPoints(Set.of("workflow-asset.template.publish")).action()),"CONFIG",((registry).requireExecutionPoints(Set.of("workflow-asset.configuration.publish")).action()));}
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;
    private final ObjectProvider<DelegationAuthority> authorities;private final ObjectProvider<WorkflowDelegationInputs> inputs;
    private final ObjectProvider<WorkflowAssetPayloadValidator> validators;private final AuthorizationAuditService audit;
    public DelegatedWorkflowAssetAdapter(DataSource source,ObjectMapper mapper,ObjectProvider<DelegationAuthority> authorities,
            ObjectProvider<WorkflowDelegationInputs> inputs,ObjectProvider<WorkflowAssetPayloadValidator> validators,AuthorizationAuditService audit,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) {this.registry=java.util.Objects.requireNonNull(registry);
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.mapper=mapper;this.authorities=authorities;this.inputs=inputs;this.validators=validators;this.audit=audit;
    }
    @Override public Set<String> processKeys(){return TYPES.keySet();}
    @Override public Set<String> actions(){return Set.copyOf(configuredActions().values());}
    private record Definition(String type,String key,String name,long revision,int version,Map<String,Object> payload) {}
    private void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
        || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()))
        throw new IllegalStateException("Asset publication requires owned writable repeatable-read transaction");}
    private Definition definition(String family,Map<String,Object> fields) {
        String type=TYPES.get(family);if(type==null)throw new AccessDeniedException("Registered asset family required");
        String key=text(fields,"assetKey",80),name=text(fields,"assetName",200),revision=text(fields,"expectedRevision",19),version=text(fields,"assetVersion",10);
        if(!key.matches("[A-Za-z][A-Za-z0-9_.-]{0,79}")||!revision.matches("0|[1-9][0-9]{0,18}")||!version.matches("[1-9][0-9]{0,9}"))throw new IllegalArgumentException("Canonical asset identity/revision/version required");
        long expected=Long.parseLong(revision);int proposed=Integer.parseInt(version);
        if(!(fields.get("assetPayload") instanceof Map<?,?> raw))throw new IllegalArgumentException("Typed assetPayload object required");
        var payload=new LinkedHashMap<String,Object>();for(var entry:raw.entrySet()){if(!(entry.getKey() instanceof String s))throw new IllegalArgumentException("Asset field key required");payload.put(s,entry.getValue());}
        if(type.equals("CONNECTOR")) {
            if(!WorkflowPublishedAssets.CONNECTORS.contains(key)||!payload.keySet().equals(Set.of("enabled"))||!(payload.get("enabled") instanceof Boolean))
                throw new IllegalArgumentException("Registered connector and exact enabled boolean payload required");
        } else if(type.equals("CONFIG")) {
            Object value=payload.get("value");if(!key.equals(WorkflowPublishedAssets.INPUT_LIMIT)||!payload.keySet().equals(Set.of("value"))
                || !(value instanceof Number n)||n.longValue()<1024||n.longValue()>262144||n.doubleValue()!=n.longValue())
                throw new IllegalArgumentException("Registered typed workflow configuration required");
            payload.put("value",((Number)value).intValue());
        } else {
            var owners=validators.orderedStream().filter(v->type.equals(v.assetType())).toList();
            if(owners.size()!=1)throw new AccessDeniedException("Exactly one native template validator required");
            payload=new LinkedHashMap<>(owners.getFirst().validate(key,Collections.unmodifiableMap(payload)));
        }
        return new Definition(type,key,name,expected,proposed,Collections.unmodifiableMap(payload));
    }
    private long current(Definition definition) {
        var rows=jdbc.queryForList("SELECT h.revision,a.version FROM workflow_governance_asset_head h JOIN workflow_governance_asset a ON a.id=h.asset_id "
            +"WHERE BINARY h.asset_type=BINARY ? AND BINARY h.asset_key=BINARY ? AND a.scope_type='PLATFORM' AND a.tenant_id IS NULL AND a.status='PUBLISHED' FOR UPDATE",definition.type(),definition.key());
        if(rows.size()>1)throw new AccessDeniedException("Ambiguous asset head");
        long revision=rows.isEmpty()?0:((Number)rows.getFirst().get("revision")).longValue();
        int version=rows.isEmpty()?0:((Number)rows.getFirst().get("version")).intValue();
        if(revision!=definition.revision()||definition.version()<=version)throw new AccessDeniedException("Asset revision changed or version is not forward");
        return revision;
    }
    @Override public List<DelegationAuthority.Binding> bindings(WorkflowBusinessDomainCommands.Submission submitted) {
        transaction();if(!"PLATFORM".equals(submitted.scopeType())||submitted.scopeId()!=null)throw new AccessDeniedException("Platform asset publication required");
        var definition=definition(submitted.processKey(),submitted.submittedInput());current(definition);
        return List.of(new DelegationAuthority.Binding(submitted.actorId(),"PLATFORM",null,configuredActions().get(definition.type()),("workflow-governance-publication"),
            definition.type()+":"+definition.key(),Long.toString(definition.revision()),submitted.inputHash()));
    }
    @Override public Resource resolve(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage) {
        transaction();if(!"PLATFORM".equals(binding.scopeType())||binding.scopeId()!=null||!("workflow-governance-publication").equals(binding.resourceType()))
            throw new AccessDeniedException("Exact asset scope/resource required");
        var input=inputs.getObject().read(binding);var definition=definition(input.processKey(),input.fields());current(definition);
        if(!configuredActions().get(definition.type()).equals(binding.action())||!(definition.type()+":"+definition.key()).equals(binding.resourceId())
            ||!Long.toString(definition.revision()).equals(binding.resourceRevision()))throw new AccessDeniedException("Submitted asset target mismatch");
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(binding.subjectId())));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assetType")),new PolicyModel.Text(definition.type()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assetKey")),new PolicyModel.Text(definition.key()));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(binding.resourceRevision()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedVersion")),new PolicyModel.Text(Integer.toString(definition.version())));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"payloadSha256")),new PolicyModel.Text(hash(mapper.writeValueAsString(definition.payload()))));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"delegatedWorkflowFamily")),new PolicyModel.Text(input.processKey()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("UNKNOWN"));
        String point=switch(definition.type()){case "CONNECTOR"->"workflow-asset.connector.publish";case "TEMPLATE"->"workflow-asset.template.publish";default->"workflow-asset.configuration.publish";};
        return new Resource(point,binding.resourceId(),binding.resourceRevision(),binding.inputHash(),facts);
    }
    @Override public List<SourceRange> sourceRanges(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage) {
        if(!binding.action().equals(((registry).requireExecutionPoints(Set.of("workflow-asset.template.publish")).action())))return List.of();
        resolve(binding,stage);
        var trusted=inputs.getObject().read(binding);var definition=definition(trusted.processKey(),trusted.fields());
        if(!(definition.payload().get("roles") instanceof List<?> roles))throw new AccessDeniedException("Validated native template roles required");
        var result=new ArrayList<SourceRange>();var codec=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec();
        for(Object value:roles) {
            if(!(value instanceof Map<?,?> role)||!(role.get("grants") instanceof List<?> grants))throw new AccessDeniedException("Validated native template grant list required");
            for(Object raw:grants) {
                if(!(raw instanceof Map<?,?> grant)||!(grant.get("action") instanceof String action)||!grant.containsKey("condition"))
                    throw new AccessDeniedException("Explicit native template action/predicate required");
                result.add(new SourceRange(action,codec.decodeCondition(mapper.writeValueAsBytes(grant.get("condition")))));
            }
        }
        if(definition.payload().get("policies") instanceof List<?> policies)for(Object raw:policies) {
            if(!(raw instanceof Map<?,?> policy)||!(policy.get("action") instanceof String action)||!policy.containsKey("condition"))
                throw new AccessDeniedException("Validated native template policy required");
            if("ALLOW".equals(policy.get("effect")))result.add(new SourceRange(action,codec.decodeCondition(mapper.writeValueAsBytes(policy.get("condition")))));
        }
        return List.copyOf(result);
    }
    @Override public Map<String,Object> execute(WorkflowBusinessDomainCommands.Command command) {
        transaction();var nativeClaims=command.bindings().stream().filter(b->actions().contains(b.action())).toList();
        if(nativeClaims.size()!=1)throw new AccessDeniedException("Exactly one native publication claim required");var binding=nativeClaims.getFirst();
        var trusted=inputs.getObject().read(binding);if(trusted.requestId()!=command.requestId()||!trusted.processKey().equals(command.processKey())||!java.util.Objects.equals(trusted.definitionId(),command.definitionId())||!java.util.Objects.equals(trusted.instanceId(),command.instanceId())||!trusted.hash().equals(command.inputHash()))
            throw new AccessDeniedException("Exact persisted asset request required");
        var definition=definition(trusted.processKey(),trusted.fields());resolve(binding,DelegationAuthority.Stage.FINAL_COMMIT);
        authorities.getObject().revalidate(command.delegationId(),command.bindings(),"camunda-engine",DelegationAuthority.Stage.FINAL_COMMIT);
        var key=new GeneratedKeyHolder();String payload=mapper.writeValueAsString(definition.payload());String actor=Long.toString(binding.subjectId());
        jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO workflow_governance_asset "
            +"(scope_type,tenant_id,asset_type,asset_key,asset_name,action_code,version,status,payload_json,created_by,updated_by,published_by,published_at) "
            +"VALUES ('PLATFORM',NULL,?,?,?,'PUBLISH',?,'PUBLISHED',?,?,?,?,CURRENT_TIMESTAMP)",java.sql.Statement.RETURN_GENERATED_KEYS);
            statement.setString(1,definition.type());statement.setString(2,definition.key());statement.setString(3,definition.name());statement.setInt(4,definition.version());
            statement.setString(5,payload);statement.setString(6,actor);statement.setString(7,actor);statement.setString(8,actor);return statement;},key);
        long id=Objects.requireNonNull(key.getKey()).longValue();long next=Math.addExact(definition.revision(),1);
        if(definition.revision()==0)jdbc.update("INSERT INTO workflow_governance_asset_head(asset_type,asset_key,asset_id,revision) VALUES (?,?,?,?)",definition.type(),definition.key(),id,next);
        else if(jdbc.update("UPDATE workflow_governance_asset_head SET asset_id=?,revision=? WHERE BINARY asset_type=BINARY ? AND BINARY asset_key=BINARY ? AND revision=?",id,next,definition.type(),definition.key(),definition.revision())!=1)
            throw new AccessDeniedException("Asset publication revision conflict");
        var result=Map.<String,Object>of("resourceType",definition.type(),"resourceId",Long.toString(id),"status","PUBLISHED","assetKey",definition.key(),"assetVersion",Integer.toString(definition.version()),"revision",Long.toString(next));
        audit.logDelegatedWorkflowMutation(binding.subjectId(),"workflow-asset",binding.action(),
            mapper.writeValueAsString(Map.of("requestId",command.requestId(),"subjectId",actor,"delegationId",command.delegationId().toString(),"inputHash",command.inputHash(),"result",result)));
        return result;
    }
    private static String text(Map<String,Object> values,String key,int max){Object value=values.get(key);if(!(value instanceof String s)||s.isBlank()||s.length()>max||!s.equals(s.strip()))throw new IllegalArgumentException("Canonical "+key+" required");return s;}
    private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
