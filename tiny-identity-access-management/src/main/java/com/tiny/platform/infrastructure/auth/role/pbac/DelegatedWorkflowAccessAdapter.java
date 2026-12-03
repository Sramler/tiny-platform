package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto;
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

/** Native access mutations use persisted original actor and independent per-target PEPs. */
@Component
public final class DelegatedWorkflowAccessAdapter implements WorkflowBusinessDomainAdapter,DelegationResourceResolver {
    private static final String ROLE_FAMILY="platform_role_baseline_change",PERMISSION_FAMILY="platform_permission_publish";
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;private final OperationRegistry registry;
    private final ObjectProvider<DelegationAuthority> authorities;private final ObjectProvider<WorkflowDelegationInputs> inputs;
    private final AuthorizationAuditService audit;private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    public DelegatedWorkflowAccessAdapter(DataSource source,ObjectMapper mapper,OperationRegistry registry,ObjectProvider<DelegationAuthority> authorities,
            ObjectProvider<WorkflowDelegationInputs> inputs,AuthorizationAuditService audit){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.mapper=mapper;this.registry=registry;this.authorities=authorities;this.inputs=inputs;this.audit=audit;}
    @Override public Set<String> processKeys(){return Set.of(ROLE_FAMILY,PERMISSION_FAMILY);}
    @Override public Set<String> actions(){return Set.of(((registry).requireExecutionPoints(Set.of("role.create")).action()),((registry).requireExecutionPoints(Set.of("role.update")).action()),((registry).requireExecutionPoints(Set.of("role.permissions.change")).action()),
        ((registry).requireExecutionPoints(Set.of("role.permission.grant")).action()),((registry).requireExecutionPoints(Set.of("role.permission.revoke")).action()),((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),((registry).requireExecutionPoints(Set.of("permission.definition.create")).action()),((registry).requireExecutionPoints(Set.of("permission.definition.update")).action()));}
    private record Role(String ref,long revision,Map<String,Object> before,Map<String,Object> after){}
    private record Permission(String ref,long revision,Map<String,Object> before,Map<String,Object> after){}
    private record Delta(Role role,Permission permission,boolean add,String expectedCondition,long generation,String document,PolicyModel.Condition condition){}
    private record Intent(String family,Role definition,Permission permission,List<Delta> deltas){}
    private void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
        ||!Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()))throw new IllegalStateException("Native access mutation requires writable repeatable-read transaction");}
    private Role role(String ref,long revision,Map<String,Object> proposed,String expectedBindings) {
        Map<String,Object> before=Map.of();
        if(ref.startsWith("new:")) {
            if(revision!=0||proposed.isEmpty()||!ref.equals("new:"+proposed.get("code")))throw new IllegalArgumentException("Exact new role definition required");
        } else {
            long id=id(ref);ManagedGovernanceRoles.rejectOrdinaryMutation(jdbc,id);var rows=jdbc.queryForList(JdbcRoleDefinitions.COLUMNS+" WHERE id=? AND tenant_id IS NULL AND role_level='PLATFORM' FOR UPDATE",id);
            if(rows.size()!=1||definitionRevision("ROLE",id)!=revision)throw new AccessDeniedException("Role scope/revision changed");before=rows.getFirst();
            if(!proposed.isEmpty()&&!Objects.equals(before.get("code"),proposed.get("code")))throw new IllegalArgumentException("Role code is immutable");
        }
        Map<String,Object> after=proposed.isEmpty()?before:proposed;
        var conflicts=jdbc.queryForList("SELECT id FROM role WHERE tenant_id IS NULL AND (BINARY code=BINARY ? OR BINARY name=BINARY ?) AND (? IS NULL OR id<>?) LIMIT 1 FOR UPDATE",
            after.get("code"),after.get("name"),ref.startsWith("new:")?null:id(ref),ref.startsWith("new:")?null:id(ref));
        if(!conflicts.isEmpty())throw new AccessDeniedException("Role identity conflict");
        if(expectedBindings!=null) {
            var rows=ref.startsWith("new:")?List.<Map<String,Object>>of():jdbc.queryForList("SELECT rp.id,rp.permission_id,c.condition_document,c.revision,r.generation FROM role_permission rp "
                +"LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id LEFT JOIN pbac_authorization_source_revision r ON r.source_kind='ROLE_PERMISSION' AND r.source_id=rp.id "
                +"WHERE rp.role_id=? AND rp.tenant_id IS NULL ORDER BY rp.permission_id LIMIT 10001 FOR UPDATE",id(ref));
            if(rows.size()>10000||!hash(mapper.writeValueAsString(rows)).equals(expectedBindings))throw new AccessDeniedException("Complete role binding snapshot changed");
        }
        return new Role(ref,revision,before,after);
    }
    private Permission permission(String ref,long revision,Map<String,Object> proposed) {
        Map<String,Object> before=Map.of();if(ref.startsWith("new:")) {
            if(revision!=0||proposed.isEmpty()||!ref.equals("new:"+proposed.get("permission_code")))throw new IllegalArgumentException("Exact new permission definition required");
        } else {
            long id=id(ref);var rows=jdbc.queryForList("SELECT id,permission_code,permission_name,module_code,action_code,permission_type,description,CAST(enabled AS SIGNED) enabled,CAST(built_in_flag AS SIGNED) built_in_flag FROM permission WHERE id=? AND tenant_id IS NULL FOR UPDATE",id);
            if(rows.size()!=1||definitionRevision("PERMISSION",id)!=revision)throw new AccessDeniedException("Permission scope/revision changed");before=rows.getFirst();
            if(!proposed.isEmpty()&&!Objects.equals(before.get("permission_code"),proposed.get("permission_code")))throw new IllegalArgumentException("Permission action is immutable");
        }
        var after=proposed.isEmpty()?before:proposed;registry.requireAction((String)after.get("permission_code"));
        if(!jdbc.queryForList("SELECT id FROM permission WHERE tenant_id IS NULL AND BINARY permission_code=BINARY ? AND (? IS NULL OR id<>?) LIMIT 1 FOR UPDATE",
            after.get("permission_code"),ref.startsWith("new:")?null:id(ref),ref.startsWith("new:")?null:id(ref)).isEmpty())throw new AccessDeniedException("Permission identity conflict");
        return new Permission(ref,revision,before,after);
    }
    private Intent intent(String family,Map<String,Object> fields) {
        if(fields.containsKey("roleIds")||fields.containsKey("permissionIds")||fields.containsKey("addPermissionIds"))throw new IllegalArgumentException("Explicit deltas with native predicates required");
        var deltas=new ArrayList<Delta>();Role definition=null;Permission publish=null;
        if(ROLE_FAMILY.equals(family)) {
            Map<String,Object> proposed=fields.containsKey("roleDefinition")?roleDefinition(object(fields.get("roleDefinition"))):Map.of();
            String ref=fields.containsKey("roleId")?text(fields,"roleId",30):"new:"+proposed.get("code");
            definition=role(ref,revision(fields,"expectedRevision"),proposed,text(fields,"expectedBindingsSha256",64));
            for(var item:objects(fields,"addPermissionGrants")) {
                var permission=permission(text(item,"permissionId",30),revision(item,"expectedPermissionRevision"),Map.of());
                deltas.add(delta(definition,permission,true,item));
            }
            for(var item:objects(fields,"removePermissionGrants")) {
                var permission=permission(text(item,"permissionId",30),revision(item,"expectedPermissionRevision"),Map.of());
                deltas.add(delta(definition,permission,false,item));
            }
        } else if(PERMISSION_FAMILY.equals(family)) {
            var proposed=permissionDefinition(object(fields.get("permissionDefinition")));
            String ref=fields.containsKey("permissionId")?text(fields,"permissionId",128):"new:"+proposed.get("permission_code");
            publish=permission(ref,revision(fields,"expectedRevision"),proposed);
            for(var item:objects(fields,"roleChanges")) {
                var role=role(text(item,"roleId",30),revision(item,"expectedRoleRevision"),Map.of(),text(item,"expectedBindingsSha256",64));
                if(!(item.get("add") instanceof Boolean adding))throw new IllegalArgumentException("Explicit role binding add boolean required");
                deltas.add(delta(role,publish,adding,item));
            }
        } else throw new AccessDeniedException("Registered access workflow required");
        if(deltas.size()>20)throw new IllegalArgumentException("Access compound command target budget exceeded");
        var unique=new HashSet<String>();for(var delta:deltas)if(!unique.add(delta.role().ref()+":"+delta.permission().ref()))throw new IllegalArgumentException("Duplicate or contradictory role/permission target");
        if(definition!=null&&definition.before().equals(definition.after())&&deltas.isEmpty())throw new IllegalArgumentException("Role baseline has no mutation");
        return new Intent(family,definition,publish,List.copyOf(deltas));
    }
    private Delta delta(Role role,Permission permission,boolean add,Map<String,Object> item) {
        String expected=text(item,"expectedConditionRevision",20);if(!expected.equals("ABSENT")&&!expected.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Explicit condition revision required");
        long generation=revision(item,"expectedBindingGeneration");String document=null;PolicyModel.Condition condition=null;
        if(add) {
            if(!flag(role.after().get("enabled"))||!flag(permission.after().get("enabled")))throw new AccessDeniedException("Disabled target cannot receive grants");
            document=text(item,"conditionDocument",65536);condition=codec.decodeCondition(document.getBytes(StandardCharsets.UTF_8));
            registry.requireAction((String)permission.after().get("permission_code")).attributeSchema().validate(condition);
            document=new String(codec.encodeCondition(condition),StandardCharsets.UTF_8);
        }
        var value=new Delta(role,permission,add,expected,generation,document,condition);conditionState(value);return value;
    }
    private Map<String,Object> conditionState(Delta delta) {
        var rows=delta.role().ref().startsWith("new:")||delta.permission().ref().startsWith("new:")?List.<Map<String,Object>>of():jdbc.queryForList(
            "SELECT rp.id,c.condition_document,c.revision,r.generation FROM role_permission rp LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id "
            +"LEFT JOIN pbac_authorization_source_revision r ON r.source_kind='ROLE_PERMISSION' AND r.source_id=rp.id WHERE rp.role_id=? AND rp.permission_id=? AND rp.tenant_id IS NULL FOR UPDATE",id(delta.role().ref()),id(delta.permission().ref()));
        if(rows.size()>1)throw new AccessDeniedException("Ambiguous source binding");var row=rows.isEmpty()?Map.<String,Object>of():rows.getFirst();
        String revision=row.isEmpty()?"ABSENT":row.get("revision")==null?"MISSING":row.get("revision").toString();long generation=row.isEmpty()?0:((Number)Objects.requireNonNull(row.get("generation"))).longValue();
        if(!revision.equals(delta.expectedCondition())||generation!=delta.generation()||!delta.add()&&row.isEmpty())throw new AccessDeniedException("Native grant condition/binding generation changed");return row;
    }
    private List<DelegationAuthority.Binding> claims(long actor,String hash,Intent intent) {
        var result=new ArrayList<DelegationAuthority.Binding>();
        if(intent.definition()!=null&&!intent.definition().before().equals(intent.definition().after()))result.add(binding(actor,intent.definition().before().isEmpty()?((registry).requireExecutionPoints(Set.of("role.create")).action()):((registry).requireExecutionPoints(Set.of("role.update")).action()),("managed-role"),intent.definition().ref(),intent.definition().revision(),hash));
        if(intent.permission()!=null)result.add(binding(actor,intent.permission().before().isEmpty()?((registry).requireExecutionPoints(Set.of("permission.definition.create")).action()):((registry).requireExecutionPoints(Set.of("permission.definition.update")).action()),("permission-definition"),intent.permission().ref(),intent.permission().revision(),hash));
        var roles=new LinkedHashMap<String,Role>();for(var delta:intent.deltas())roles.put(delta.role().ref(),delta.role());
        for(var role:roles.values())result.add(binding(actor,((registry).requireExecutionPoints(Set.of("role.permissions.change")).action()),"managed-role",role.ref(),role.revision(),hash));
        for(var delta:intent.deltas()) {
            String ref=pair(delta);result.add(binding(actor,delta.add()?((registry).requireExecutionPoints(Set.of("role.permission.grant")).action()):((registry).requireExecutionPoints(Set.of("role.permission.revoke")).action()),"permission",ref,delta.permission().revision(),hash));
            result.add(binding(actor,((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),ref,delta.generation(),hash));
        }
        return List.copyOf(result);
    }
    @Override public List<DelegationAuthority.Binding> bindings(WorkflowBusinessDomainCommands.Submission submission) {
        transaction();if(!"PLATFORM".equals(submission.scopeType())||submission.scopeId()!=null)throw new AccessDeniedException("Exact platform access scope required");
        return claims(submission.actorId(),submission.inputHash(),intent(submission.processKey(),submission.submittedInput()));
    }
    @Override public Resource resolve(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage) {
        transaction();if(!"PLATFORM".equals(binding.scopeType())||binding.scopeId()!=null)throw new AccessDeniedException("Exact access mutation scope required");
        var input=inputs.getObject().read(binding);var intent=intent(input.processKey(),input.fields());
        if(!claims(binding.subjectId(),binding.inputHash(),intent).contains(binding))throw new AccessDeniedException("Native mutation claim differs from immutable request");
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(binding.subjectId())));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"delegatedWorkflowFamily")),new PolicyModel.Text(input.processKey()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("UNKNOWN"));String point;
        if(binding.action().equals(((registry).requireExecutionPoints(Set.of("role.create")).action()))||binding.action().equals(((registry).requireExecutionPoints(Set.of("role.update")).action()))) {
            Role role=intent.definition();JdbcRoleDefinitions.addFacts(facts,role.before(),false);JdbcRoleDefinitions.addFacts(facts,role.after(),true);
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(role.ref().startsWith("new:")?"NEW":role.ref()));point=role.before().isEmpty()?"role.create":"role.update";
        } else if(binding.action().equals(((registry).requireExecutionPoints(Set.of("permission.definition.create")).action()))||binding.action().equals(((registry).requireExecutionPoints(Set.of("permission.definition.update")).action()))) {
            Permission permission=intent.permission();permissionFacts(facts,permission);point=permission.before().isEmpty()?"permission.definition.create":"permission.definition.update";
        } else if(binding.action().equals(((registry).requireExecutionPoints(Set.of("role.permissions.change")).action()))) {
            Role role=intent.deltas().stream().map(Delta::role).filter(r->r.ref().equals(binding.resourceId())).findFirst().orElseThrow();
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(role.ref()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),new PolicyModel.Flag(flag(role.after().get("enabled"))));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleBuiltin")),new PolicyModel.Flag(flag(role.after().get("builtin"))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),new PolicyModel.Text((String)role.after().get("risk_level")));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"approvalMode")),new PolicyModel.Text((String)role.after().get("approval_mode")));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"addPermissionIdsSha256")),new PolicyModel.Text(hash(mapper.writeValueAsString(intent.deltas().stream().filter(d->d.role().ref().equals(role.ref())&&d.add()).map(d->d.permission().ref()).sorted().toList()))));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"removePermissionIdsSha256")),new PolicyModel.Text(hash(mapper.writeValueAsString(intent.deltas().stream().filter(d->d.role().ref().equals(role.ref())&&!d.add()).map(d->d.permission().ref()).sorted().toList()))));point="role.permissions.change";
        } else {
            Delta delta=intent.deltas().stream().filter(d->pair(d).equals(binding.resourceId())).findFirst().orElseThrow();
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(delta.role().ref()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),new PolicyModel.Text(delta.permission().ref().startsWith("new:")?"NEW":delta.permission().ref()));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),new PolicyModel.Text((String)delta.permission().after().get("permission_code")));
            if(binding.action().equals(((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()))) {
                var current=conditionState(delta);String prior=(String)current.get("condition_document");
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"currentConditionSha256")),new PolicyModel.Text(prior==null?"ABSENT":hash(prior)));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedConditionSha256")),new PolicyModel.Text(delta.add()?hash(delta.document()):hash("{\"kind\":\"constant\",\"value\":false}")));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(delta.expectedCondition()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedUnrestricted")),new PolicyModel.Flag(delta.add()&&com.tiny.platform.accesscontrol.domain.pbac.GrantConditionContainment.mayBeUnrestricted(delta.condition())));point="role.grant-condition.write";
            } else {facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled")),new PolicyModel.Flag(flag(delta.permission().after().get("enabled"))));point=delta.add()?"role.permission.grant":"role.permission.revoke";}
        }
        return new Resource(point,binding.resourceId(),binding.resourceRevision(),binding.inputHash(),facts);
    }
    @Override public List<SourceRange> sourceRanges(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage) {
        if(!binding.action().equals(((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action())))return List.of();
        resolve(binding,stage);var trusted=inputs.getObject().read(binding);var intent=intent(trusted.processKey(),trusted.fields());
        Delta delta=intent.deltas().stream().filter(d->pair(d).equals(binding.resourceId())).findFirst().orElseThrow();
        return delta.add()?List.of(new SourceRange((String)delta.permission().after().get("permission_code"),delta.condition())):List.of();
    }
    @Override public Map<String,Object> execute(WorkflowBusinessDomainCommands.Command command) {
        transaction();var nativeClaims=command.bindings().stream().filter(b->actions().contains(b.action())).toList();if(nativeClaims.isEmpty())throw new AccessDeniedException("Native access claims required");
        var binding=nativeClaims.getFirst();var trusted=inputs.getObject().read(binding);
        if(trusted.requestId()!=command.requestId()||!trusted.processKey().equals(command.processKey())||!java.util.Objects.equals(trusted.definitionId(),command.definitionId())||!java.util.Objects.equals(trusted.instanceId(),command.instanceId())||!trusted.hash().equals(command.inputHash()))throw new AccessDeniedException("Exact persisted native access request required");
        var intent=intent(trusted.processKey(),trusted.fields());var expected=claims(binding.subjectId(),binding.inputHash(),intent);
        if(!new HashSet<>(expected).equals(new HashSet<>(nativeClaims))||expected.size()!=nativeClaims.size())throw new AccessDeniedException("Complete native compound claims required");
        for(var claim:expected)resolve(claim,DelegationAuthority.Stage.FINAL_COMMIT);
        authorities.getObject().revalidate(command.delegationId(),command.bindings(),"camunda-engine",DelegationAuthority.Stage.FINAL_COMMIT);
        long activationEpoch=Objects.requireNonNull(jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR SHARE",Long.class));
        var activationTime=Objects.requireNonNull(jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(6)",java.sql.Timestamp.class)).toLocalDateTime();
        var activationScope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        Long changedRole=null,changedPermission=null;
        if(intent.definition()!=null&&!intent.definition().before().equals(intent.definition().after()))changedRole=mutateRole(intent.definition());
        if(intent.permission()!=null)changedPermission=mutatePermission(intent.permission());
        for(var delta:intent.deltas()) {
            long role=delta.role().ref().startsWith("new:")?Objects.requireNonNull(changedRole):id(delta.role().ref());
            long permission=delta.permission().ref().startsWith("new:")?Objects.requireNonNull(changedPermission):id(delta.permission().ref());
            var state=conditionState(delta);
            String action=(String)delta.permission().after().get("permission_code");
            String resource=registry.requireAction(action).resourceType();
            var prior=delta.add()&&!state.isEmpty()?com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore.current(
                jdbc,((Number)state.get("id")).longValue(),activationScope,action,resource):null;
            Long activationTarget=null;
            if(!delta.add()) {
                if(jdbc.update("DELETE FROM role_permission WHERE id=? AND role_id=? AND permission_id=? AND tenant_id IS NULL",state.get("id"),role,permission)!=1)
                    throw new AccessDeniedException("Native revoke target changed");
            } else if(state.isEmpty()) {
                jdbc.update("INSERT INTO role_permission(tenant_id,role_id,permission_id,created_at,created_by) VALUES(NULL,?,?,CURRENT_TIMESTAMP,?)",role,permission,Long.toString(binding.subjectId()));
                Long target=jdbc.queryForObject("SELECT id FROM role_permission WHERE tenant_id IS NULL AND role_id=? AND permission_id=? FOR UPDATE",Long.class,role,permission);
                activationTarget=target;
                if(jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,0)",target,delta.document())!=1)throw new IllegalStateException("Native source predicate insert failed");
            } else {
                activationTarget=((Number)state.get("id")).longValue();
                long next=Math.addExact(Long.parseLong(delta.expectedCondition()),1);
                if(jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=? WHERE role_permission_id=? AND revision=?",delta.document(),next,state.get("id"),Long.parseLong(delta.expectedCondition()))!=1)
                    throw new AccessDeniedException("Native source predicate CAS failed");
            }
            if(activationTarget!=null)com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore.activate(
                jdbc,registry,activationTarget,activationScope,action,resource,prior,
                "workflow:"+command.requestId()+":"+activationTarget,activationEpoch,activationTime);
        }
        String type=intent.permission()==null?"ROLE":"PERMISSION";
        String id=intent.permission()==null?changedRole==null?intent.definition().ref():changedRole.toString():Objects.requireNonNull(changedPermission).toString();
        var result=Map.<String,Object>of("resourceType",type,"resourceId",id,"status","APPLIED","grantCount",intent.deltas().stream().filter(Delta::add).count(),"revokeCount",intent.deltas().stream().filter(d->!d.add()).count());
        audit.logDelegatedWorkflowMutation(binding.subjectId(),"workflow-access",intent.family(),mapper.writeValueAsString(Map.of("requestId",command.requestId(),
            "subjectId",Long.toString(binding.subjectId()),"delegationId",command.delegationId().toString(),"inputHash",command.inputHash(),"result",result)));
        return result;
    }
    private long mutateRole(Role role) {
        var value=role.after();
        if(role.before().isEmpty()) {
            var key=new GeneratedKeyHolder();jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO role "
                +"(tenant_id,role_level,code,name,description,enabled,builtin,risk_level,approval_mode,created_at,updated_at) VALUES(NULL,'PLATFORM',?,?,?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",java.sql.Statement.RETURN_GENERATED_KEYS);
                statement.setObject(1,value.get("code"));statement.setObject(2,value.get("name"));statement.setObject(3,value.get("description"));statement.setObject(4,value.get("enabled"));
                statement.setObject(5,value.get("builtin"));statement.setObject(6,value.get("risk_level"));statement.setObject(7,value.get("approval_mode"));return statement;},key);
            return Objects.requireNonNull(key.getKey()).longValue();
        }
        long id=id(role.ref());if(definitionRevision("ROLE",id)!=role.revision()||jdbc.update("UPDATE role SET name=?,description=?,enabled=?,builtin=?,risk_level=?,approval_mode=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND tenant_id IS NULL AND role_level='PLATFORM' AND definition_revision=?",
            value.get("name"),value.get("description"),value.get("enabled"),value.get("builtin"),value.get("risk_level"),value.get("approval_mode"),id,role.revision())!=1)throw new AccessDeniedException("Native role CAS failed");return id;
    }
    private long mutatePermission(Permission permission) {
        var value=permission.after();
        if(permission.before().isEmpty()) {
            var key=new GeneratedKeyHolder();jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO permission "
                +"(tenant_id,permission_code,permission_name,module_code,action_code,permission_type,description,enabled,built_in_flag,created_at,updated_at) VALUES(NULL,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",java.sql.Statement.RETURN_GENERATED_KEYS);
                for(int index=0;index<8;index++)statement.setObject(index+1,value.get(List.of("permission_code","permission_name","module_code","action_code","permission_type","description","enabled","built_in_flag").get(index)));return statement;},key);
            return Objects.requireNonNull(key.getKey()).longValue();
        }
        long id=id(permission.ref());if(definitionRevision("PERMISSION",id)!=permission.revision()||jdbc.update("UPDATE permission SET permission_name=?,module_code=?,action_code=?,permission_type=?,description=?,enabled=?,built_in_flag=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND tenant_id IS NULL AND definition_revision=?",
            value.get("permission_name"),value.get("module_code"),value.get("action_code"),value.get("permission_type"),value.get("description"),value.get("enabled"),value.get("built_in_flag"),id,permission.revision())!=1)throw new AccessDeniedException("Native permission CAS failed");return id;
    }
    private Map<String,Object> roleDefinition(Map<String,Object> values) {
        if(!Set.of("code","name","description","enabled","builtin","riskLevel","approvalMode").containsAll(values.keySet()))throw new IllegalArgumentException("Only role definition attributes accepted");
        var dto=new RoleCreateUpdateDto();dto.setCode(text(values,"code",50));dto.setName(text(values,"name",50));dto.setDescription(optional(values,"description",100));
        dto.setEnabled(bool(values,"enabled"));dto.setBuiltin(bool(values,"builtin"));dto.setRiskLevel(text(values,"riskLevel",10));dto.setApprovalMode(text(values,"approvalMode",16));
        var nativeInput=JdbcRoleDefinitions.Input.capture(dto);var result=new LinkedHashMap<String,Object>();result.put("code",nativeInput.code());result.put("name",nativeInput.name());result.put("description",nativeInput.description());
        result.put("enabled",nativeInput.enabled()?1:0);result.put("builtin",nativeInput.builtin()?1:0);result.put("risk_level",nativeInput.risk());result.put("approval_mode",nativeInput.approval());return result;
    }
    private Map<String,Object> permissionDefinition(Map<String,Object> values) {
        if(!Set.of("action","name","moduleCode","actionCode","permissionType","description","enabled","builtin").containsAll(values.keySet()))throw new IllegalArgumentException("Only native permission definition attributes accepted");
        String action=text(values,"action",100);registry.requireAction(action);String module=text(values,"moduleCode",64),verb=text(values,"actionCode",64),type=text(values,"permissionType",32);
        if(!Set.of("MENU","BUTTON","API","DATA","OTHER").contains(type))throw new IllegalArgumentException("Registered permission classification required");
        var result=new LinkedHashMap<String,Object>();result.put("permission_code",action);result.put("permission_name",text(values,"name",200));result.put("module_code",module);result.put("action_code",verb);
        result.put("permission_type",type);result.put("description",optional(values,"description",255));result.put("enabled",bool(values,"enabled")?1:0);result.put("built_in_flag",bool(values,"builtin")?1:0);return result;
    }
    private void permissionFacts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,Permission permission) {
        var before=permission.before();var after=permission.after();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),new PolicyModel.Text(permission.ref().startsWith("new:")?"NEW":permission.ref()));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),new PolicyModel.Text((String)after.get("permission_code")));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"exists")),new PolicyModel.Flag(!before.isEmpty()));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionName")),new PolicyModel.Text(before.isEmpty()?"ABSENT":(String)before.get("permission_name")));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"moduleCode")),new PolicyModel.Text(before.isEmpty()?"ABSENT":Objects.toString(before.get("module_code"),"ABSENT")));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled")),new PolicyModel.Flag(!before.isEmpty()&&flag(before.get("enabled"))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionBuiltin")),new PolicyModel.Flag(!before.isEmpty()&&flag(before.get("built_in_flag"))));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedPermissionName")),new PolicyModel.Text((String)after.get("permission_name")));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedModule")),new PolicyModel.Text((String)after.get("module_code")));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedEnabled")),new PolicyModel.Flag(flag(after.get("enabled"))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedBuiltin")),new PolicyModel.Flag(flag(after.get("built_in_flag"))));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"descriptionSha256")),new PolicyModel.Text(hash(Objects.toString(before.get("description"),"ABSENT"))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDescriptionSha256")),new PolicyModel.Text(hash(Objects.toString(after.get("description"),"ABSENT"))));
    }
    private long definitionRevision(String kind,long id){String table=switch(kind){case "ROLE"->"role";case "PERMISSION"->"permission";default->throw new IllegalArgumentException("Native definition kind required");};
        var values=jdbc.queryForList("SELECT definition_revision FROM "+table+" WHERE id=? FOR SHARE",Long.class,id);if(values.size()!=1||values.getFirst()<=0)throw new AccessDeniedException("Native business definition revision required");return values.getFirst();}
    private static DelegationAuthority.Binding binding(long actor,String action,String resource,String id,long revision,String hash){return new DelegationAuthority.Binding(actor,"PLATFORM",null,action,resource,id,Long.toString(revision),hash);}
    private static String pair(Delta delta){return delta.role().ref()+"/"+delta.permission().ref();}
    private static Map<String,Object> object(Object value){if(!(value instanceof Map<?,?> source))throw new IllegalArgumentException("Typed native object required");var result=new LinkedHashMap<String,Object>();for(var field:source.entrySet()){if(!(field.getKey() instanceof String key))throw new IllegalArgumentException("Text field key required");result.put(key,field.getValue());}return result;}
    private static List<Map<String,Object>> objects(Map<String,Object> source,String key){Object value=source.get(key);if(value==null)return List.of();if(!(value instanceof List<?> list)||list.size()>20)throw new IllegalArgumentException("Bounded explicit native target list required");return list.stream().map(DelegatedWorkflowAccessAdapter::object).toList();}
    private static boolean bool(Map<String,Object> values,String key){Object value=values.get(key);if(!(value instanceof Boolean flag))throw new IllegalArgumentException("Explicit "+key+" boolean required");return flag;}
    private static String text(Map<String,Object> values,String key,int max){Object value=values.get(key);if(!(value instanceof String s)||s.isBlank()||s.length()>max||!s.equals(s.strip()))throw new IllegalArgumentException("Canonical "+key+" text required");return s;}
    private static String optional(Map<String,Object> values,String key,int max){if(values.get(key)==null)return null;return text(values,key,max);}
    private static long revision(Map<String,Object> values,String key){String value=text(values,key,19);if(!value.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical revision string required");return Long.parseLong(value);}
    private static long id(String value){if(!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Stable native ID required");return Long.parseLong(value);}
    private static boolean flag(Object value){if(value instanceof Number n&&(n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Invalid native boolean fact");}
    private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
