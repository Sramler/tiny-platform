package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.*;
import com.tiny.platform.identityaccess.application.service.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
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

/** Explicit predicate + binding in one source-fenced audited CAS transaction; never default ALL. */
public final class JdbcGrantConditionCommands implements GrantConditionCommands {
    public record Mutation(long roleId,long permissionId,Long tenantId,long revision) {}
    private record Context(long actor,Long tenant,PolicyModel.Scope scope,org.springframework.security.core.Authentication authentication,RecentAuthenticationFacts.Evidence recentTotp,Map<String,Authority> authorityCache) {}
    private record Authority(List<PolicyModel.Grant> grants,Instant until,Map<Long,String> sourceStates) {}
    private final JdbcTemplate jdbc;
    private final JdbcPlatformRoleGrantFence platform;
    private final JdbcTenantRoleGrantFence tenant;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final TransactionTemplate transaction;
    private final RolePermissionChanges permissionChanges;
    private final Clock clock;
    private final ZoneId zone;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    private final GrantAuthorityLimitsCodec limitCodec=new GrantAuthorityLimitsCodec();
    private record GrantIntent(String action,PolicyModel.Condition proposed,boolean changingAuthority,boolean removal,FieldAccess.Rules fields) {
        GrantIntent(String action,PolicyModel.Condition proposed,boolean changingAuthority,boolean removal){this(action,proposed,changingAuthority,removal,null);}
    }
    private final FieldRulesCodec fieldsCodec=new FieldRulesCodec();
    public JdbcGrantConditionCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            RolePermissionChanges permissionChanges,Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.permissionChanges=Objects.requireNonNull(permissionChanges);this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.recentAge=Objects.requireNonNull(recentAge);
        this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public void verifyExistingNavigationGrants(long role, List<Long> permissions) {
        if(permissions.isEmpty()) return;
        if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()))
            throw new IllegalStateException("Navigation proof requires writable repeatable-read transaction");
        var context=context(role,permissions.getFirst(),true);
        var release=releases.readActiveForExecution();
        ManagedGovernanceRoles.rejectOrdinaryMutation(jdbc,role);
        for(long permission:new TreeSet<>(permissions)) {
            var target=target(context,role,permission);var existing=state(role,permission,context.tenant(),false);
            if(existing==null) throw new AccessDeniedException("Navigation requires an existing business grant");
            String document=(String)existing.get("condition_document");
            String action=(String)target.get("permission_code");
            registry.requireAction(action).attributeSchema().validate(GrantSourceConditions.decode(document));
            // An administrator authorizes a role's scope through the governance policy.
            // Possessing the business action is neither necessary nor sufficient to grant it.
            with(context,((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),authority->{
                var proof=JdbcSourceAuthorizationStore.current(jdbc,((Number)existing.get("id")).longValue(),context.scope(),action,registry.requireAction(action).resourceType());
                var fields=proof.authorization().fieldRules();
                decide(context,((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),"role.grant-condition.write",role+":"+permission,
                    fieldFacts(facts(context,role,permission,action,existing.get("revision").toString(),document,document),fields),authority,release,new GrantIntent(action,GrantSourceConditions.decode(document),JdbcGrantAuthorityLimitsStore.requiresLimits(action,registry),false,fields));
                return null;
            });
        }
    }
    @Override public View read(long role,long permission) {
        var context=context(role,permission);return transaction.execute(tx->{var release=releases.readActiveForExecution();
            return with(context,((registry).requireExecutionPoints(Set.of("role.grant-condition.read")).action()),("permission-grant-condition"),authority->{
                var target=target(context,role,permission,false);var state=state(role,permission,context.tenant(),false);
                String document=state==null?null:(String)state.get("condition_document");
                var facts=facts(context,role,permission,(String)target.get("permission_code"),state==null?"ABSENT":state.get("revision").toString(),document,document);
                decide(context,((registry).requireExecutionPoints(Set.of("role.grant-condition.read")).action()),"role.grant-condition.read",role+":"+permission,facts,authority,release);
                return view(role,permission,state==null?"ABSENT":state.get("revision").toString(),document,(String)target.get("permission_code"),context.tenant());
            });});
    }
    @Override public View write(long role,long permission,GrantConditionCommand command) {
        TrustedRiskFactsPip.requireBound();
        Objects.requireNonNull(command);var context=context(role,permission);
        var proposed=codec.decodeCondition(command.conditionDocument().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        com.tiny.platform.accesscontrol.application.pbac.OperationVerification.requireResourceConfiguration(proposed);
        String document=new String(codec.encodeCondition(proposed),java.nio.charset.StandardCharsets.UTF_8);
        return transaction.execute(tx->writeInternal(context,role,permission,command,proposed,document));
    }
    private View writeInternal(Context context,long role,long permission,GrantConditionCommand command,PolicyModel.Condition proposed,String document) {
        ManagedGovernanceRoles.rejectOrdinaryMutation(jdbc,role);
        var release=releases.readActiveForExecution();
        return with(context,((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),authority->{
                var target=target(context,role,permission);String action=(String)target.get("permission_code");
                registry.requireAction(action).attributeSchema().validate(proposed);
                var before=state(role,permission,context.tenant());String revision=before==null?"ABSENT":before.get("revision").toString();
                String prior=before==null?null:(String)before.get("condition_document");
                var explicitLimits=command.grantLimitsDocument()==null?null:limitCodec.decode(command.grantLimitsDocument());
                if(explicitLimits!=null){if(!JdbcGrantAuthorityLimitsStore.requiresLimits(action,registry))throw new IllegalArgumentException("Only independent grant authority can configure ceilings");limitCodec.validate(explicitLimits,registry);}
                String limitDocument=explicitLimits==null?null:limitCodec.encode(explicitLimits);
                if(JdbcGrantAuthorityLimitsStore.requiresLimits(action,registry)&&before==null&&explicitLimits==null)throw new IllegalArgumentException("New grant authority requires an explicit ceiling selection");
                var sourceAuthorization=before==null?null:JdbcSourceAuthorizationStore.current(jdbc,((Number)before.get("id")).longValue(),context.scope(),action,registry.requireAction(action).resourceType());
                var explicitFields=command.fieldRulesDocument()==null?null:fieldsCodec.decode(command.fieldRulesDocument());
                var fieldRules=explicitFields!=null?explicitFields:sourceAuthorization==null?null:sourceAuthorization.authorization().fieldRules();
                var capabilities=registry.requireAction(action).fieldCapabilities();
                if(explicitFields!=null && capabilities==null)throw new IllegalArgumentException("Action does not support field authorization");
                if(fieldRules!=null && capabilities!=null)capabilities.validate(fieldRules);
                if(before==null && capabilities!=null && fieldRules==null)throw new IllegalArgumentException("New source requires explicit field rules");
                String fieldDocument=explicitFields==null?null:fieldsCodec.encode(explicitFields);
                var intent=new GrantIntent(action,proposed,JdbcGrantAuthorityLimitsStore.requiresLimits(action,registry)||explicitLimits!=null,false,fieldRules);
                var facts=fieldFacts(limitFacts(facts(context,role,permission,action,revision,prior,document),limitDocument),fieldRules);
                decide(context,((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),"role.grant-condition.write",role+":"+permission,facts,authority,release,intent);

                // The independent governance PDP above evaluates target role, permission code,
                // proposed predicate digest and unrestricted flag. The role-change and per-permission
                // grant PDPs below are also mandatory. Business-use sources are not grant authority.
                String payload=hash(role+":"+permission+":"+command.expectedRevision()+":"+document+(limitDocument==null?"":":grant-limits:"+limitDocument.length()+":"+limitDocument)+(fieldDocument==null?"":":field-rules:"+fieldDocument.length()+":"+fieldDocument));
                var receipts=jdbc.queryForList("SELECT subject_id,scope_owner_id,role_id,permission_id,payload_hash,role_permission_id,result_revision,result_generation FROM pbac_grant_condition_receipt WHERE command_id=? FOR UPDATE",command.commandId().toString());
                if(!receipts.isEmpty()) {
                    var receipt=receipts.getFirst();
                    if(((Number)receipt.get("subject_id")).longValue()!=context.actor() || ((Number)receipt.get("scope_owner_id")).longValue()!=(context.tenant()==null?0:context.tenant())
                        || ((Number)receipt.get("role_id")).longValue()!=role || ((Number)receipt.get("permission_id")).longValue()!=permission || !payload.equals(receipt.get("payload_hash"))
                        || before==null || ((Number)before.get("id")).longValue()!=((Number)receipt.get("role_permission_id")).longValue()
                        || !revision.equals(receipt.get("result_revision").toString()) || generation(((Number)before.get("id")).longValue())!=((Number)receipt.get("result_generation")).longValue())
                        throw new AccessDeniedException("Source predicate receipt no longer matches current source");
                    permissionChanges.change(role,new RolePermissionDelta(List.of(permission),List.of()));
                    return view(role,permission,revision,prior,action,context.tenant());
                }
                if(!command.expectedRevision().equals(revision)) throw new AccessDeniedException("Source predicate revision changed");
                long binding;
                long next;
                if(before==null) {
                    if(jdbc.update("INSERT INTO role_permission(tenant_id,role_id,permission_id,created_at,created_by) VALUES(?,?,?,?,?)",context.tenant(),role,permission,LocalDateTime.ofInstant(clock.instant(),zone),Long.toString(context.actor()))!=1) throw new IllegalStateException("Grant binding insert failed");
                    binding=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=? AND permission_id=? AND normalized_tenant_id=? FOR UPDATE",Long.class,role,permission,context.tenant()==null?0:context.tenant());
                    next=0;
                    if(jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,0)",binding,document)!=1) throw new IllegalStateException("Native source condition insert failed");
                } else {
                    binding=((Number)before.get("id")).longValue();next=Math.addExact(((Number)before.get("revision")).longValue(),1);
                    if(jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=? WHERE role_permission_id=? AND revision=?",document,next,binding,next-1)!=1) throw new AccessDeniedException("Source predicate CAS failed");
                }
                // Independent role change and permission grant PEPs, in this same RR transaction.
                permissionChanges.change(role,new RolePermissionDelta(List.of(permission),List.of()));
                var after=state(role,permission,context.tenant());
                decide(context,((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),"role.grant-condition.write",role+":"+permission,fieldFacts(limitFacts(facts(context,role,permission,action,Long.toString(next),prior,document),limitDocument),fieldRules),authority,release,intent);
                jdbc.update("INSERT INTO pbac_grant_condition_receipt(command_id,subject_id,scope_owner_id,role_id,permission_id,payload_hash,role_permission_id,result_revision,result_generation,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    command.commandId().toString(),context.actor(),context.tenant()==null?0:context.tenant(),role,permission,payload,binding,next,generation(binding),LocalDateTime.ofInstant(clock.instant(),zone));
                JdbcSourceAuthorizationStore.activateWithGrantLimitsAndFields(jdbc,registry,binding,context.scope(),action,registry.requireAction(action).resourceType(),sourceAuthorization,command.commandId().toString(),release.epoch(),LocalDateTime.ofInstant(clock.instant(),zone),explicitLimits,fieldRules);
                mutations.accept(new Mutation(role,permission,context.tenant(),next));
                return view(role,permission,Long.toString(next),(String)after.get("condition_document"),action,context.tenant());
            });
    }
    @Override public BatchResult writeBatch(long role,GrantConditionBatchCommand command) {
        return writeBatch(role,command,false);
    }
    @Override public BatchResult writeBatchInTransaction(long role,GrantConditionBatchCommand command) {
        if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()))
            throw new IllegalStateException("Writable repeatable-read composition required");
        return writeBatch(role,command,true);
    }
    private BatchResult writeBatch(long role,GrantConditionBatchCommand command,boolean composed) {
        TrustedRiskFactsPip.requireBound();
        Objects.requireNonNull(command);
        long first=command.additions().isEmpty()?command.removePermissionIds().getFirst():command.additions().getFirst().permissionId();
        var context=context(role,first,composed);
        return transaction.execute(tx->{
            ManagedGovernanceRoles.rejectOrdinaryMutation(jdbc,role);
            var release=releases.readActiveForExecution();
            String payload=batchPayload(command);
            var receipts=jdbc.queryForList("SELECT subject_id,scope_owner_id,role_id,payload_hash FROM pbac_grant_condition_batch_receipt WHERE command_id=? FOR UPDATE",command.commandId().toString());
            if(!receipts.isEmpty()) {
                var receipt=receipts.getFirst();
                if(((Number)receipt.get("subject_id")).longValue()!=context.actor() || ((Number)receipt.get("scope_owner_id")).longValue()!=(context.tenant()==null?0:context.tenant())
                    || ((Number)receipt.get("role_id")).longValue()!=role || !payload.equals(receipt.get("payload_hash"))) throw new AccessDeniedException("Atomic source-condition intent differs");
            }
            var results=new ArrayList<View>();
            for(var addition:command.additions()) {
                var childId=UUID.nameUUIDFromBytes((command.commandId()+":permission:"+addition.permissionId()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                var child=new GrantConditionCommand(childId,addition.expectedRevision(),addition.conditionDocument(),addition.grantLimitsDocument(),addition.fieldRulesDocument());
                var proposed=codec.decodeCondition(child.conditionDocument().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                com.tiny.platform.accesscontrol.application.pbac.OperationVerification.requireResourceConfiguration(proposed);
                String document=new String(codec.encodeCondition(proposed),java.nio.charset.StandardCharsets.UTF_8);
                results.add(writeInternal(context,role,addition.permissionId(),child,proposed,document));
            }
            for(long permission:command.removePermissionIds()) {
                var target=target(context,role,permission);var current=state(role,permission,context.tenant());
                if(!receipts.isEmpty() && current!=null) throw new AccessDeniedException("Previously revoked binding was recreated");
                with(context,((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),authority->{
                    decide(context,((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),"role.grant-condition.write",role+":"+permission,
                        facts(context,role,permission,(String)target.get("permission_code"),current==null?"ABSENT":current.get("revision").toString(),current==null?null:(String)current.get("condition_document"),"{\"kind\":\"constant\",\"value\":false}"),authority,release,new GrantIntent((String)target.get("permission_code"),new PolicyModel.Constant(false),false,true));return null;
                });
            }
            if(!command.removePermissionIds().isEmpty()) permissionChanges.change(role,new RolePermissionDelta(List.of(),command.removePermissionIds()));
            if(receipts.isEmpty()) jdbc.update("INSERT INTO pbac_grant_condition_batch_receipt(command_id,subject_id,scope_owner_id,role_id,payload_hash,created_at) VALUES(?,?,?,?,?,?)",command.commandId().toString(),context.actor(),context.tenant()==null?0:context.tenant(),role,payload,LocalDateTime.ofInstant(clock.instant(),zone));
            return new BatchResult(List.copyOf(results),command.removePermissionIds().stream().map(Object::toString).toList());
        });
    }
    private String batchPayload(GrantConditionBatchCommand command) {
        var payload=new StringBuilder().append(command.additions().size()).append(':');
        for(var addition:command.additions()) {
            String document=new String(codec.encodeCondition(codec.decodeCondition(addition.conditionDocument().getBytes(java.nio.charset.StandardCharsets.UTF_8))),java.nio.charset.StandardCharsets.UTF_8);
            if(addition.grantLimitsDocument()!=null){String limits=limitCodec.encode(limitCodec.decode(addition.grantLimitsDocument()));payload.append("grant-limits:").append(limits.length()).append(':').append(limits);}
            if(addition.fieldRulesDocument()!=null){String fields=fieldsCodec.encode(fieldsCodec.decode(addition.fieldRulesDocument()));payload.append("field-rules:").append(fields.length()).append(':').append(fields);}
            payload.append(addition.permissionId()).append(':').append(addition.expectedRevision()).append(':').append(document.length()).append(':').append(document);
        }
        payload.append(':').append(command.removePermissionIds().size()).append(':');
        for(long removal:command.removePermissionIds())payload.append(removal).append(':');
        return hash(payload.toString());
    }
    private View view(long role,long permission,String revision,String document,String action,Long tenantOwner) {
        var attributes=registry.requireAction(action).attributeSchema().attributes().entrySet().stream()
            .filter(entry->!entry.getKey().equals(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")))
            .map(entry->new AttributeView(entry.getKey().namespace().name(),entry.getKey().name(),entry.getValue().name()))
            .sorted(Comparator.comparing(AttributeView::namespace).thenComparing(AttributeView::name)).toList();
        String limits=null;
        if(JdbcGrantAuthorityLimitsStore.requiresLimits(action,registry)&&!"ABSENT".equals(revision)){
            var activated=jdbc.queryForList("SELECT rp.id,a.receipt_id FROM role_permission rp JOIN pbac_source_authorization a ON a.role_permission_id=rp.id WHERE rp.role_id=? AND rp.permission_id=? AND rp.normalized_tenant_id=? FOR SHARE",role,permission,tenantOwner==null?0:tenantOwner);
            if(activated.size()==1){
                var scope=new PolicyModel.Scope(tenantOwner==null?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,tenantOwner==null?"platform":tenantOwner.toString());
                var proof=JdbcSourceAuthorizationStore.current(jdbc,((Number)activated.getFirst().get("id")).longValue(),scope,action,registry.requireAction(action).resourceType());
                limits=limitCodec.encode(new JdbcGrantAuthorityLimitsStore(jdbc,registry).readForAction(proof.receiptId(),action));
            }
        }
        String fieldDocument=null;
        if(!"ABSENT".equals(revision)) {
            var rows=jdbc.queryForList("SELECT rp.id FROM role_permission rp JOIN pbac_source_authorization a ON a.role_permission_id=rp.id WHERE rp.role_id=? AND rp.permission_id=? AND rp.normalized_tenant_id=? FOR SHARE",role,permission,tenantOwner==null?0:tenantOwner);
            if(rows.size()==1) {
                var scope=new PolicyModel.Scope(tenantOwner==null?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,tenantOwner==null?"platform":tenantOwner.toString());
                var proof=JdbcSourceAuthorizationStore.current(jdbc,((Number)rows.getFirst().get("id")).longValue(),scope,action,registry.requireAction(action).resourceType());
                if(proof.authorization().fieldRules()!=null)fieldDocument=fieldsCodec.encode(proof.authorization().fieldRules());
            }
        }
        var capabilities=registry.requireAction(action).fieldCapabilities();
        return new View(Long.toString(role),Long.toString(permission),revision,document,attributes,limits,registry.requireAction(action).resourceType(),fieldDocument,
            capabilities==null?Set.of():capabilities.readable(),capabilities==null?Set.of():capabilities.writable(),
            capabilities==null?Map.of():fieldLabels(registry.requireAction(action).resourceType(),capabilities),JdbcGrantAuthorityLimitsStore.requiresLimits(action,registry));
    }
    private Map<String,String> fieldLabels(String resourceType,FieldAccess.Capabilities capabilities) {
        var allowed=new HashSet<String>(capabilities.readable());allowed.addAll(capabilities.writable());
        var labels=new TreeMap<String,String>();
        jdbc.query("SELECT field_key,display_name FROM resource_field_display WHERE resource_type=?", rs -> {
            String key=rs.getString("field_key");if(allowed.contains(key))labels.put(key,rs.getString("display_name"));
        },resourceType);
        return Map.copyOf(labels);
    }
    private Map<PolicyModel.Attribute,PolicyModel.Value> fieldFacts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,FieldAccess.Rules rules) {
        if(rules==null)return facts;var result=new HashMap<>(facts);
        var key=new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedConditionSha256");
        var proposed=(PolicyModel.Text)facts.get(key);
        result.put(key,new PolicyModel.Text(hash("field-rules:"+proposed.value()+":"+hash(fieldsCodec.encode(rules)))));return result;
    }
    private static Map<PolicyModel.Attribute,PolicyModel.Value> limitFacts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String document){
        if(document==null)return facts;var result=new HashMap<>(facts);
        var proposed=(PolicyModel.Text)facts.get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedConditionSha256")));
        result.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedConditionSha256")),new PolicyModel.Text(hash("grant-limits:"+proposed.value()+":"+hash(document))));return result;
    }
    private Context context(long role,long permission) { return context(role,permission,false); }
    private Context context(long role,long permission,boolean composed) {
        if(role<=0 || permission<=0) throw new IllegalArgumentException("Positive managed identifiers required");
        if(!composed && TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Source predicate command owns its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);Long tenantId=TenantContext.getActiveTenantId();
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor==null || actor<=0) throw new AccessDeniedException("Current stable actor required");
        boolean isPlatform="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(isPlatform?tenantId!=null || TenantContext.getActiveScopeId()!=null || CurrentActorResolver.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType()) || tenantId==null || !tenantId.equals(TenantContext.getActiveScopeId()) || !tenantId.equals(CurrentActorResolver.resolveActiveTenantId(auth))) throw new AccessDeniedException("Exact current scope required");
        return new Context(actor,tenantId,new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":tenantId.toString()),auth,RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,clock.instant(),recentAge),new HashMap<>());
    }
    private Map<String,Object> target(Context context,long role,long permission) {
        return target(context,role,permission,true);
    }
    private Map<String,Object> target(Context context,long role,long permission,boolean mutation) {
        // Concurrent readers already hold shared authorization-source locks. Do not
        // upgrade those locks to exclusive locks while merely reading a scope.
        var roles=jdbc.queryForList("SELECT id FROM role WHERE id=? AND tenant_id <=> ? AND BINARY role_level=BINARY ? "+(mutation?"FOR UPDATE":"FOR SHARE"),role,context.tenant(),context.tenant()==null?"PLATFORM":"TENANT");
        var permissions=jdbc.queryForList("SELECT permission_code FROM permission WHERE id=? AND normalized_tenant_id=? FOR SHARE",permission,context.tenant()==null?0:context.tenant());
        if(roles.size()!=1 || permissions.size()!=1) throw new AccessDeniedException("Managed role/permission outside scope");return permissions.getFirst();
    }
    private Map<String,Object> state(long role,long permission,Long tenantId) {
        return state(role,permission,tenantId,true);
    }
    private Map<String,Object> state(long role,long permission,Long tenantId,boolean mutation) {
        // Navigation only proves existing predicates. An exclusive lock would block the
        // independent current-source reader when the actor holds this same role.
        var rows=jdbc.queryForList("SELECT rp.id,c.condition_document,c.revision FROM role_permission rp LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id WHERE rp.role_id=? AND rp.permission_id=? AND rp.normalized_tenant_id=? "+(mutation?"FOR UPDATE":"FOR SHARE"),role,permission,tenantId==null?0:tenantId);
        if(rows.isEmpty()) return null;
        if(rows.size()!=1 || rows.getFirst().get("condition_document")==null) throw new AccessDeniedException("Unmigrated source cannot be implicitly adopted");return rows.getFirst();
    }
    private long generation(long binding) {return jdbc.queryForObject("SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='CONDITION' AND source_id=? FOR SHARE",Long.class,binding);}
    private <T>T with(Context c,String action,String resource,Function<Authority,T> callback) {
        try {
        String key=action+":"+resource;var cached=c.authorityCache().get(key);
        if(cached!=null) {validateAuthority(cached);return callback.apply(cached);}
        if(c.tenant()==null) return platform.execute(c.actor(),action,s->{var authority=captureAuthority(s.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":binding:"+g.rolePermissionId(),"assignment:"+g.assignmentId(),Long.toString(c.actor()),c.scope(),g.action(),resource,GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList(),s.validUntil());c.authorityCache().put(key,authority);TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){validateAuthority(authority);}});return callback.apply(authority);});
        return tenant.execute(c.actor(),c.tenant(),action,s->{var authority=captureAuthority(s.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":binding:"+g.rolePermissionId(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),Long.toString(c.actor()),c.scope(),g.action(),resource,GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList(),s.validUntil());c.authorityCache().put(key,authority);TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){validateAuthority(authority);}});return callback.apply(authority);});
        } catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected missing) {
            throw new AccessDeniedException("Current grant-condition authority source required",missing);
        }
    }
    private Authority captureAuthority(List<PolicyModel.Grant> grants,Instant until) {
        var states=new HashMap<Long,String>();
        for(var grant:grants) {
            long binding=Long.parseLong(grant.id().substring(grant.id().lastIndexOf(":binding:")+9));
            String state=currentSourceState(binding);
            String document=jdbc.queryForObject("SELECT condition_document FROM pbac_grant_condition WHERE role_permission_id=? FOR SHARE",String.class,binding);
            if(!GrantSourceConditions.decode(document).equals(grant.condition())) throw new AccessDeniedException("Current source predicate differs from authorization snapshot");
            states.put(binding,state);
        }
        return new Authority(grants,until,Map.copyOf(states));
    }
    private String currentSourceState(long binding) {
        var rows=jdbc.queryForList("SELECT rp.permission_id,c.revision,b.generation binding_generation,g.generation condition_generation,a.receipt_id,a.authorization_sha256 FROM role_permission rp JOIN pbac_source_authorization a ON a.role_permission_id=rp.id JOIN pbac_grant_condition c ON c.role_permission_id=rp.id JOIN pbac_authorization_source_revision b ON b.source_kind='ROLE_PERMISSION' AND b.source_id=rp.id JOIN pbac_authorization_source_revision g ON g.source_kind='CONDITION' AND g.source_id=rp.id WHERE rp.id=? FOR SHARE",binding);
        if(rows.size()!=1) throw new AccessDeniedException("Current source predicate unavailable");
        return rows.getFirst().toString();
    }
    private void validateAuthority(Authority authority) {
        if(!clock.instant().isBefore(authority.until())) throw new AccessDeniedException("Current source condition authority expired");
        authority.sourceStates().forEach((id,state)->{if(!state.equals(currentSourceState(id))) throw new AccessDeniedException("Issuing source changed during atomic command");});
    }
    private Map<PolicyModel.Attribute,PolicyModel.Value> facts(Context c,long role,long permission,String code,String revision,String prior,String proposed) {
        var factor=c.recentTotp();
        return Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(c.actor())),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(Long.toString(role)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),new PolicyModel.Text(Long.toString(permission)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),new PolicyModel.Text(code),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"currentConditionSha256")),new PolicyModel.Text(prior==null?"ABSENT":hash(prior)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedConditionSha256")),new PolicyModel.Text(proposed==null?"ABSENT":hash(proposed)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(revision),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedUnrestricted")),new PolicyModel.Flag(proposed!=null && com.tiny.platform.accesscontrol.domain.pbac.GrantConditionContainment.mayBeUnrestricted(GrantSourceConditions.decode(proposed))),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(factor.state().name()));
    }
    private void decide(Context c,String action,String point,String target,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Authority authority,PolicyRelease release){
        decide(c,action,point,target,facts,authority,release,null);
    }
    private void decide(Context c,String action,String point,String target,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Authority authority,PolicyRelease release,GrantIntent intent) {
        validateAuthority(authority);var now=clock.instant();
        var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),action,("permission-grant-condition"),true,facts,now);
        var bundle=release.compile(registry,Set.of());var factor=c.recentTotp();
        Instant until=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,authority.grants(),bundle,factor.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),factor.validUntil()):Map.of(),authority.until());
        if(!now.isBefore(until))throw new AccessDeniedException("Source predicate policy fact expired");
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){var current=clock.instant();if(current.isBefore(now)||!current.isBefore(until))throw new AccessDeniedException("Source predicate policy fact expired before commit");}});
        var snapshot=new PbacExecutionService.Snapshot(target,request,authority.grants(),bundle,release.epoch(),now,until);
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,target),()->{
            if(((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()).equals(action)){
                if(intent==null)throw new IllegalStateException("Exact grant mutation intent required");
                if(!intent.removal())try{
                    new GrantAuthorityLimitsGuard(jdbc,registry).require(request,authority.grants(),release,intent.action(),intent.proposed(),intent.changingAuthority(),until,intent.fields());
                }catch(AccessDeniedException denied){
                    audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,target),Long.toString(c.actor()),c.scope(),new PolicyModel.Decision(PolicyModel.Outcome.DENY,denied.getMessage()!=null&&denied.getMessage().startsWith("GRANT_RANGE_EXCEEDED")?"GRANT_RANGE_EXCEEDED":"GRANT_LIMIT_PROOF_INVALID",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));throw denied;
                }
            }return null;
        });
    }
    private static String hash(String value) {try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
