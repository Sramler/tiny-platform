package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Configuration changes commit only inside the independently authorized policy publication transaction. */
public final class JdbcOperationConfigurationPublication {
    private final JdbcTemplate jdbc;
    private final List<ExecutionContract.Module> contracts;
    private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    public JdbcOperationConfigurationPublication(DataSource source){this(new JdbcTemplate(Objects.requireNonNull(source)),OperationContracts.modules());}
    JdbcOperationConfigurationPublication(JdbcTemplate jdbc,List<ExecutionContract.Module> contracts){this.jdbc=Objects.requireNonNull(jdbc);this.contracts=List.copyOf(contracts);}
    public ConfigurationChanges snapshot(){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Authorized configuration read transaction required");
        var head=jdbc.queryForMap("SELECT revision,digest FROM operation_configuration_head WHERE id=1 FOR SHARE");
        var definitions=jdbc.query("SELECT action,resource_type,attribute_document,tenant_template_allowed,field_capabilities_document FROM operation_definition ORDER BY action",(rs,row)->{
            var attrs=new ArrayList<ConfigurationChanges.AttributeDefinition>();
            for(var attr:OperationConfigurationJson.MAPPER.readTree(rs.getString(3)))attrs.add(new ConfigurationChanges.AttributeDefinition(PolicyModel.Namespace.valueOf(attr.path("namespace").asText()),attr.path("name").asText(),AttributeSchema.Type.valueOf(attr.path("type").asText())));
            return new ConfigurationChanges.Definition(rs.getString(1),rs.getString(2),attrs,rs.getBoolean(4),rs.getString(5)==null?null:OperationConfigurationJson.MAPPER.readValue(rs.getString(5),FieldAccess.Capabilities.class));
        });
        var bindings=jdbc.query("SELECT execution_point,action FROM operation_execution_binding ORDER BY execution_point",(rs,row)->new ConfigurationChanges.Binding(rs.getString(1),rs.getString(2)));
        var operations=List.of(new ConfigurationChanges.OperationChange(((Number)head.get("revision")).longValue(),head.get("digest").toString(),definitions,bindings));
        var baselines=new ArrayList<ConfigurationChanges.BaselineChange>();
        for(var group:jdbc.queryForList("SELECT family,scope_type,revision,digest,enabled FROM account_baseline_head ORDER BY family,scope_type FOR SHARE")){
            String family=group.get("family").toString(),scope=group.get("scope_type").toString();
            var rules=baselineRules(family,scope,group.get("digest").toString());
            Object enabled=group.get("enabled");boolean flag=enabled instanceof Boolean b?b:((Number)enabled).intValue()!=0;
            baselines.add(new ConfigurationChanges.BaselineChange(family,scope,((Number)group.get("revision")).longValue(),group.get("digest").toString(),flag,rules));
        }
        return new ConfigurationChanges(operations,baselines);
    }
    public OperationRegistry validate(PolicyRelease candidate,OperationRegistry current,boolean lock){
        var changes=candidate.configurationChanges();if(changes==null)return current;
        if(lock&&!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Owning publication transaction required");
        var proposed=changes.candidateRegistry(current);
        if(!changes.operations().isEmpty()){
            OperationContracts.validateEntryChecks(contracts);
            var change=changes.operations().getFirst();
            var head=jdbc.queryForMap("SELECT revision,digest,enabled FROM operation_configuration_head WHERE id=1"+(lock?" FOR UPDATE":""));
            checkBase(head,change.baseRevision(),change.baseDigest());
            var expected=new HashSet<String>();for(var module:contracts)for(var contract:module.operations()){expected.addAll(contract.executionPoints());var operation=proposed.requireExecutionPoints(contract.executionPoints());if(!operation.resourceType().equals(contract.resourceType())||!operation.attributeSchema().equals(contract.attributeSchema())||!Objects.equals(operation.fieldCapabilities(),contract.fieldCapabilities()))throw new IllegalArgumentException("Configuration disagrees with executable object types");}
            var actual=new HashSet<String>();proposed.operations().forEach(o->actual.addAll(o.executionPoints()));if(!actual.equals(expected))throw new IllegalArgumentException("Unknown or missing executable binding");
            for(var point:List.of("policy-release.propose","policy-release.approve","policy-release.read")){
                var before=current.requireExecutionPoint(point);var after=proposed.requireExecutionPoint(point);
                if(!before.equals(after)||current.allowsTenantTemplate(before.action())!=proposed.allowsTenantTemplate(after.action()))throw new AccessDeniedException("Online publication cannot change its own execution mapping");
            }
            for(var old:current.operations())for(var point:old.executionPoints()){
                var next=proposed.requireExecutionPoint(point);
                if(!current.allowsTenantTemplate(old.action())&&proposed.allowsTenantTemplate(next.action()))
                    throw new AccessDeniedException("Enabling tenant-template eligibility requires verified execution-scope capability and a dedicated reviewed conversion");
                if(next.action().equals(old.action()))continue;
                // A binding rename must not silently reinterpret persisted supplemental requirements.
                // The reviewed conversion must update those declarations together, without granting anything.
                for(String table:List.of("menu_permission_requirement","ui_action_permission_requirement","api_endpoint_permission_requirement")) {
                    Long references=jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" r JOIN permission p ON p.id=r.permission_id WHERE BINARY p.permission_code=BINARY ?",Long.class,old.action());
                    if(references==null||references!=0)throw new AccessDeniedException("Execution mapping is referenced by resource requirements; a reviewed association conversion is required");
                }
                for(String table:List.of("menu_api_dependency","ui_action_api_dependency")) {
                    Long references=jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" d WHERE BINARY d.business_action=BINARY ?",Long.class,old.action());
                    if(references==null||references!=0)throw new AccessDeniedException("Execution mapping is referenced by API dependencies; a reviewed association conversion is required");
                }
                boolean existing=current.operations().stream().anyMatch(o->o.action().equals(next.action()));
                Long bindings=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE BINARY p.permission_code=BINARY ?",Long.class,old.action());
                Long receipts=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_source_authorization_receipt WHERE BINARY action=BINARY ?",Long.class,old.action());
                Long baselineReferences=jdbc.queryForObject("SELECT COUNT(*) FROM account_baseline_rule WHERE BINARY action=BINARY ?",Long.class,old.action());
                Long policyHistory=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_release WHERE JSON_SEARCH(CONVERT(document USING utf8mb4),'one',?,NULL,'$.release.policies[*].action','$.release.platformConstraints[*].action') IS NOT NULL",Long.class,old.action());
                Long workloadReferences=jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM pbac_workload_grant WHERE BINARY action=BINARY ?) + (SELECT COUNT(*) FROM pbac_workload_source_grant WHERE BINARY action=BINARY ?)",Long.class,old.action(),old.action());
                Long verificationReferences=jdbc.queryForObject("SELECT COUNT(*) FROM operation_verification_policy WHERE BINARY action=BINARY ?",Long.class,old.action());
                if(existing||policyHistory==null||policyHistory!=0||bindings==null||bindings!=0||receipts==null||receipts!=0||baselineReferences==null||baselineReferences!=0||workloadReferences==null||workloadReferences!=0||verificationReferences==null||verificationReferences!=0)throw new AccessDeniedException("Execution mapping would reinterpret existing authorization; a separate reviewed source conversion is required");
                Long targetBindings=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE BINARY p.permission_code=BINARY ?",Long.class,next.action());
                Long targetReceipts=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_source_authorization_receipt WHERE BINARY action=BINARY ?",Long.class,next.action());
                Long targetBaselines=jdbc.queryForObject("SELECT COUNT(*) FROM account_baseline_rule WHERE BINARY action=BINARY ?",Long.class,next.action());
                Long targetHistory=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_release WHERE JSON_SEARCH(CONVERT(document USING utf8mb4),'one',?,NULL,'$.release.policies[*].action','$.release.platformConstraints[*].action') IS NOT NULL",Long.class,next.action());
                Long targetWorkloads=jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM pbac_workload_grant WHERE BINARY action=BINARY ?) + (SELECT COUNT(*) FROM pbac_workload_source_grant WHERE BINARY action=BINARY ?)",Long.class,next.action(),next.action());
                Long targetVerification=jdbc.queryForObject("SELECT COUNT(*) FROM operation_verification_policy WHERE BINARY action=BINARY ?",Long.class,next.action());
                if(targetBindings==null||targetBindings!=0||targetReceipts==null||targetReceipts!=0||targetBaselines==null||targetBaselines!=0||targetHistory==null||targetHistory!=0||targetWorkloads==null||targetWorkloads!=0||targetVerification==null||targetVerification!=0)
                    throw new AccessDeniedException("Execution mapping cannot revive pre-existing target authorization; a separate reviewed source conversion is required");
                if(jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE BINARY permission_code=BINARY ? AND enabled=TRUE",Long.class,next.action())==0)throw new IllegalArgumentException("Mapped business permission must be formally registered first");
            }
        }
        for(var change:changes.baselines()){
            var head=jdbc.queryForMap("SELECT revision,digest,enabled FROM account_baseline_head WHERE family=? AND scope_type=?"+(lock?" FOR UPDATE":""),change.family(),change.scopeType());checkBase(head,change.baseRevision(),change.baseDigest());
            var previous=new HashMap<String,PolicyModel.Condition>();for(var rule:baselineRules(change.family(),change.scopeType(),head.get("digest").toString()))previous.put(rule.action(),rule.condition());
            for(var rule:change.rules()){
                var before=previous.get(rule.action());if(before==null||!GrantConditionContainment.conditionContained(rule.condition(),before))throw new AccessDeniedException("Baseline replacement cannot add capabilities or broaden the current object range");
                com.tiny.platform.accesscontrol.application.pbac.OperationVerification.requireResourceConfiguration(rule.condition());
            }
        }
        return proposed;
    }
    private List<ConfigurationChanges.BaselineRule> baselineRules(String family,String scope,String digest){
        var canonical=new StringBuilder();
        var rules=jdbc.query("SELECT action,resource_type,condition_document,revision FROM account_baseline_rule WHERE family=? AND scope_type=? ORDER BY action",(rs,row)->{
            String document=rs.getString(3);long revision=rs.getLong(4);if(revision<1)throw new IllegalStateException("Invalid baseline rule revision");
            canonical.append(rs.getString(1)).append('\t').append(rs.getString(2)).append('\t').append(revision).append('\t').append(document).append('\n');
            return new ConfigurationChanges.BaselineRule(rs.getString(1),rs.getString(2),codec.decodeCondition(document.getBytes(StandardCharsets.UTF_8)));
        },family,scope);
        if(!JdbcOperationConfiguration.sha(canonical.toString()).equals(digest))throw new IllegalStateException("Baseline configuration digest mismatch");
        return rules;
    }
    private static void checkBase(Map<String,Object> head,long revision,String digest){
        if(((Number)head.get("revision")).longValue()!=revision||!Objects.equals(head.get("digest"),digest))throw new JdbcPolicyReleaseStore.PublicationConflictException();
    }
    public void apply(PolicyRelease candidate,String candidateDigest,String proposer,String approver,OperationRegistry current){
        var changes=candidate.configurationChanges();if(changes==null)return;
        var configured=validate(candidate,current,true);
        if(!changes.operations().isEmpty()){
            var change=changes.operations().getFirst();long revision=change.baseRevision()+1;
            jdbc.update("DELETE FROM operation_execution_binding");
            var canonical=new StringBuilder();for(var operation:configured.operations()){
                String attrs=JdbcOperationConfiguration.attributes(operation.attributeSchema());boolean templateAllowed=configured.allowsTenantTemplate(operation.action());jdbc.update("INSERT INTO operation_definition(action,resource_type,attribute_document,tenant_template_allowed,revision,field_capabilities_document) VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE resource_type=VALUES(resource_type),attribute_document=VALUES(attribute_document),tenant_template_allowed=VALUES(tenant_template_allowed),revision=VALUES(revision),field_capabilities_document=VALUES(field_capabilities_document)",operation.action(),operation.resourceType(),attrs,templateAllowed,revision,JdbcOperationConfiguration.fields(operation.fieldCapabilities()));
                canonical.append(operation.action()).append('\t').append(operation.resourceType()).append('\t').append(revision).append('\t').append(templateAllowed).append('\t').append(attrs);if(operation.fieldCapabilities()!=null)canonical.append('\t').append(JdbcOperationConfiguration.fields(operation.fieldCapabilities()));canonical.append('\n');
            }
            var bindings=new TreeMap<String,String>();configured.operations().forEach(o->o.executionPoints().forEach(point->bindings.put(point,o.action())));
            bindings.forEach((point,action)->{jdbc.update("INSERT INTO operation_execution_binding(execution_point,action,revision) VALUES(?,?,?)",point,action,revision);canonical.append(point).append('\t').append(action).append('\t').append(revision).append('\n');});
            var retained=configured.operations().stream().map(OperationRegistry.Operation::action).toList();
            jdbc.update("DELETE FROM operation_definition WHERE action NOT IN ("+String.join(",",java.util.Collections.nCopies(retained.size(),"?"))+")",retained.toArray());
            if(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?",revision,JdbcOperationConfiguration.sha(canonical.toString()),change.baseRevision(),change.baseDigest())!=1)throw new JdbcPolicyReleaseStore.PublicationConflictException();
        }
        for(var change:changes.baselines()){
            long revision=change.baseRevision()+1;var canonical=new StringBuilder();
            jdbc.update("DELETE FROM account_baseline_rule WHERE family=? AND scope_type=?",change.family(),change.scopeType());
            change.rules().stream().sorted(Comparator.comparing(ConfigurationChanges.BaselineRule::action)).forEach(rule->{String condition=new String(codec.encodeCondition(rule.condition()),StandardCharsets.UTF_8);jdbc.update("INSERT INTO account_baseline_rule(family,scope_type,action,resource_type,condition_document,revision) VALUES(?,?,?,?,?,?)",change.family(),change.scopeType(),rule.action(),rule.resourceType(),condition,revision);canonical.append(rule.action()).append('\t').append(rule.resourceType()).append('\t').append(revision).append('\t').append(condition).append('\n');});
            if(jdbc.update("UPDATE account_baseline_head SET revision=?,digest=?,enabled=? WHERE family=? AND scope_type=? AND revision=? AND digest=?",revision,JdbcOperationConfiguration.sha(canonical.toString()),change.enabled(),change.family(),change.scopeType(),change.baseRevision(),change.baseDigest())!=1)throw new JdbcPolicyReleaseStore.PublicationConflictException();
        }
        String document=new String(codec.encode(candidate),StandardCharsets.UTF_8);
        jdbc.update("INSERT INTO operation_configuration_publication_receipt(epoch,document,document_sha256,proposer_id,approver_id) VALUES(?,?,?,?,?)",candidate.epoch(),document,candidateDigest,proposer,approver);
    }
}
