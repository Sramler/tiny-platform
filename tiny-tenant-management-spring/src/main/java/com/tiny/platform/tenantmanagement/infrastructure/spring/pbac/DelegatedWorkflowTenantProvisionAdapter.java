package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.identityaccess.application.port.TenantInitialIdentity;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.workflow.api.*;
import java.sql.Statement;
import java.time.*;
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

/** A prospective tenant has its own immutable intent; existing tenant services cannot bypass it. */
@Component
public final class DelegatedWorkflowTenantProvisionAdapter implements WorkflowBusinessDomainAdapter,DelegationResourceResolver {
    private static final String FAMILY="platform_tenant_onboarding";
    private final JdbcTemplate jdbc;
    private final ObjectProvider<DelegationAuthority> authority;
    private final ObjectProvider<WorkflowDelegationInputs> inputs;
    private final NativeTenantBaseline templates;
    private final JdbcTenantBaselineInstantiation baselines;
    private final TenantProvisionCredentialPreparer credentials;
    private final TenantInitialIdentity identities;
    private final JdbcPolicyReleaseStore policies;
    private final AuthorizationAuditService audit;
    private final ObjectMapper mapper;
    private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    private final Clock clock;
    @org.springframework.beans.factory.annotation.Autowired
    public DelegatedWorkflowTenantProvisionAdapter(DataSource source,ObjectProvider<DelegationAuthority> authority,
            ObjectProvider<WorkflowDelegationInputs> inputs,NativeTenantBaseline templates,JdbcTenantBaselineInstantiation baselines,
            TenantProvisionCredentialPreparer credentials,TenantInitialIdentity identities,JdbcPolicyReleaseStore policies,
            AuthorizationAuditService audit,ObjectMapper mapper){
        this(source,authority,inputs,templates,baselines,credentials,identities,policies,audit,mapper,Clock.systemUTC());
    }
    DelegatedWorkflowTenantProvisionAdapter(DataSource source,ObjectProvider<DelegationAuthority> authority,
            ObjectProvider<WorkflowDelegationInputs> inputs,NativeTenantBaseline templates,JdbcTenantBaselineInstantiation baselines,
            TenantProvisionCredentialPreparer credentials,TenantInitialIdentity identities,JdbcPolicyReleaseStore policies,
            AuthorizationAuditService audit,ObjectMapper mapper,Clock clock){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authority=authority;this.inputs=inputs;this.templates=templates;
        this.baselines=baselines;this.credentials=credentials;this.identities=identities;this.policies=policies;this.audit=audit;this.mapper=mapper;this.clock=clock;
    }
    @Override public Set<String> processKeys(){return Set.of(FAMILY);}
    @Override public Set<String> actions(){return Set.of(((templates.operationRegistry()).requireExecutionPoints(Set.of("tenant.provision.create")).action()),((templates.operationRegistry()).requireExecutionPoints(Set.of("tenant.provision.baseline")).action()),((templates.operationRegistry()).requireExecutionPoints(Set.of("tenant.provision.initial-admin")).action()));}
    private static void transaction(){
        if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))
            throw new IllegalStateException("Native onboarding requires owning repeatable-read transaction");
    }
    private static String text(Map<String,Object> input,String name,int limit){
        if(!(input.get(name) instanceof String value)||value.isBlank()||!value.equals(value.strip())||value.length()>limit)
            throw new IllegalArgumentException("Canonical onboarding field required: "+name);
        return value;
    }
    private static long quota(Map<String,Object> input,String key){
        Object value=input.get(key);
        if (!(value instanceof Number number)) {
            throw new IllegalArgumentException("Explicit finite positive quota required: "+key);
        }
        final long exact;
        try {
            exact = new java.math.BigDecimal(number.toString()).longValueExact();
        } catch (NumberFormatException | ArithmeticException invalid) {
            throw new IllegalArgumentException("Exact integral quota required: "+key, invalid);
        }
        if (exact < 1 || exact > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Explicit finite positive quota required: "+key);
        }
        return exact;
    }

    private NativeTenantBaseline.Snapshot template(Map<String,Object> input){
        return templates.lock(text(input,"templateAssetId",19),text(input,"templateVersion",10),text(input,"templateSha256",64));
    }
    private void checkInput(Map<String,Object> input){
        if(!text(input,"tenantCode",32).matches("[a-z0-9][a-z0-9-]{1,31}"))throw new IllegalArgumentException("Canonical new tenant code required");
        text(input,"tenantName",128);text(input,"planCode",64);text(input,"requestId",128);
        if(!text(input,"initialAdminUsername",50).matches("[A-Za-z0-9][A-Za-z0-9_.-]{2,49}"))throw new IllegalArgumentException("Canonical initial administrator username required");
        text(input,"initialAdminCredentialHandle",36);quota(input,"maxUsers");quota(input,"maxStorageGb");
        template(input);
    }
    private List<DelegationAuthority.Binding> claims(long actor,long request,String hash){
        return List.of(((templates.operationRegistry()).requireExecutionPoints(Set.of("tenant.provision.create")).action()),((templates.operationRegistry()).requireExecutionPoints(Set.of("tenant.provision.baseline")).action()),((templates.operationRegistry()).requireExecutionPoints(Set.of("tenant.provision.initial-admin")).action())).stream()
            .map(action->new DelegationAuthority.Binding(actor,"PLATFORM",null,action,("tenant-provision"),Long.toString(request),"0",hash)).toList();
    }
    @Override public List<DelegationAuthority.Binding> bindings(WorkflowBusinessDomainCommands.Submission submission){
        transaction();if(!FAMILY.equals(submission.processKey())||!"PLATFORM".equals(submission.scopeType())||submission.scopeId()!=null)
            throw new AccessDeniedException("Exact platform onboarding family required");
        checkInput(submission.submittedInput());var snapshot=template(submission.submittedInput());
        var original=inputs.getObject().read(claims(submission.actorId(),submission.requestId(),submission.inputHash()).getFirst());
        if(original.requestId()!=submission.requestId()||!FAMILY.equals(original.processKey())||!original.definitionId().equals(submission.definitionId()))
            throw new AccessDeniedException("Persisted onboarding request required");
        var intents=jdbc.queryForList("SELECT request_id FROM pbac_tenant_provision_intent WHERE request_id=? FOR UPDATE",submission.requestId());
        if(intents.isEmpty())jdbc.update("INSERT INTO pbac_tenant_provision_intent(request_id,subject_id,definition_id,input_sha256,tenant_code,template_id,template_version,template_sha256,created_at) VALUES(?,?,?,?,?,?,?,?,UTC_TIMESTAMP(6))",
            submission.requestId(),submission.actorId(),submission.definitionId(),submission.inputHash(),text(original.fields(),"tenantCode",32),Long.parseLong(snapshot.id()),Integer.parseInt(snapshot.version()),snapshot.sha256());
        var result=claims(submission.actorId(),submission.requestId(),submission.inputHash());
        for(var binding:result)resolve(binding,DelegationAuthority.Stage.DISPATCH);
        return result;
    }
    private WorkflowDelegationInputs.Input locked(DelegationAuthority.Binding binding){
        transaction();if(!actions().contains(binding.action())||!"PLATFORM".equals(binding.scopeType())||binding.scopeId()!=null
            ||!("tenant-provision").equals(binding.resourceType())||!"0".equals(binding.resourceRevision()))throw new AccessDeniedException("Exact prospective tenant binding required");
        var input=inputs.getObject().read(binding);
        if(!FAMILY.equals(input.processKey())||!Long.toString(input.requestId()).equals(binding.resourceId()))throw new AccessDeniedException("Exact immutable onboarding request required");
        checkInput(input.fields());var snapshot=template(input.fields());
        var rows=jdbc.queryForList("SELECT * FROM pbac_tenant_provision_intent WHERE request_id=? FOR UPDATE",input.requestId());
        if(rows.size()!=1)throw new AccessDeniedException("Native prospective tenant intent unavailable");
        var row=rows.getFirst();
        if(((Number)row.get("subject_id")).longValue()!=binding.subjectId()||!Objects.equals(row.get("definition_id"),input.definitionId())
            ||!Objects.equals(row.get("input_sha256"),binding.inputHash())||!Objects.equals(row.get("tenant_code"),input.fields().get("tenantCode"))
            ||!Long.toString(((Number)row.get("template_id")).longValue()).equals(snapshot.id())||((Number)row.get("template_version")).intValue()!=Integer.parseInt(snapshot.version())
            ||!Objects.equals(row.get("template_sha256"),snapshot.sha256())||((Number)row.get("revision")).longValue()!=0||row.get("result_tenant_id")!=null)
            throw new AccessDeniedException("Prospective tenant intent changed or already consumed");
        if(!jdbc.queryForList("SELECT id FROM tenant WHERE code=? FOR UPDATE",input.fields().get("tenantCode")).isEmpty())
            throw new AccessDeniedException("Tenant code already exists");
        return input;
    }
    @Override public Resource resolve(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage){
        var input=locked(binding);var fields=input.fields();
        return new Resource(java.util.List.of("tenant.provision.create","tenant.provision.baseline","tenant.provision.initial-admin").stream().filter(p -> templates.operationRegistry().requireExecutionPoint(p).action().equals(binding.action())).findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown provision operation")),binding.resourceId(),"0",binding.inputHash(),Map.ofEntries(
            Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(binding.subjectId()))),
            Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantCode")),new PolicyModel.Text(text(fields,"tenantCode",32))),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"planCode")),new PolicyModel.Text(text(fields,"planCode",64))),
            Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"maxUsers")),new PolicyModel.IntegerValue(quota(fields,"maxUsers"))),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"maxStorageGb")),new PolicyModel.IntegerValue(quota(fields,"maxStorageGb"))),
            Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"templateId")),new PolicyModel.Text(text(fields,"templateAssetId",19))),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"templateVersion")),new PolicyModel.Text(text(fields,"templateVersion",10))),
            Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"templateSha256")),new PolicyModel.Text(text(fields,"templateSha256",64))),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"initialAdminUsername")),new PolicyModel.Text(text(fields,"initialAdminUsername",50))),
            Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"delegatedWorkflowFamily")),new PolicyModel.Text(FAMILY)),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("UNKNOWN"))));
    }
    @SuppressWarnings("unchecked")
    @Override public List<SourceRange> sourceRanges(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage){
        if(!((templates.operationRegistry()).requireExecutionPoints(Set.of("tenant.provision.baseline")).action()).equals(binding.action()))return List.of();
        var snapshot=template(locked(binding).fields());var result=new ArrayList<SourceRange>();
        for(var role:(List<Map<String,Object>>)snapshot.payload().get("roles"))for(var grant:(List<Map<String,Object>>)role.get("grants"))
            result.add(new SourceRange((String)grant.get("action"),codec.decodeCondition(mapper.writeValueAsBytes(grant.get("condition")))));
        for(var policy:(List<Map<String,Object>>)snapshot.payload().get("policies"))if("ALLOW".equals(policy.get("effect")))
            result.add(new SourceRange((String)policy.get("action"),codec.decodeCondition(mapper.writeValueAsBytes(policy.get("condition")))));
        return List.copyOf(result);
    }
    @Override public Map<String,Object> execute(WorkflowBusinessDomainCommands.Command command){
        transaction();var nativeClaims=command.bindings().stream().filter(binding->actions().contains(binding.action())).toList();
        if(nativeClaims.size()!=3)throw new AccessDeniedException("Complete three-action onboarding authority required");
        var binding=nativeClaims.getFirst();var expected=claims(binding.subjectId(),command.requestId(),command.inputHash());
        if(!new HashSet<>(expected).equals(new HashSet<>(nativeClaims)))throw new AccessDeniedException("Onboarding composite authority differs");
        var input=locked(binding);
        if(input.requestId()!=command.requestId()||!FAMILY.equals(command.processKey())||!input.definitionId().equals(command.definitionId())||!input.instanceId().equals(command.instanceId()))
            throw new AccessDeniedException("Exact persisted native onboarding command required");
        var checked=authority.getObject().revalidate(command.delegationId(),command.bindings(),"camunda-engine",DelegationAuthority.Stage.FINAL_COMMIT);
        Runnable stillCurrent=()->{if(!clock.instant().isBefore(checked.evidence().expiresAt()))throw new AccessDeniedException("Original onboarding evidence expired before commit");};
        var fields=input.fields();var snapshot=template(fields);
        var keys=new GeneratedKeyHolder();
        int inserted=jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO tenant(code,name,enabled,plan_code,max_users,max_storage_gb,lifecycle_status,profile_revision,created_at,updated_at) VALUES(?,?,TRUE,?,?,?,'ACTIVE',0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",Statement.RETURN_GENERATED_KEYS);
            statement.setString(1,text(fields,"tenantCode",32));statement.setString(2,text(fields,"tenantName",128));statement.setString(3,text(fields,"planCode",64));statement.setLong(4,quota(fields,"maxUsers"));statement.setLong(5,quota(fields,"maxStorageGb"));return statement;},keys);
        if(inserted!=1||keys.getKey()==null)throw new IllegalStateException("Native tenant insert failed");long tenant=keys.getKey().longValue();
        var baseline=baselines.instantiate(tenant,binding.subjectId(),snapshot,stillCurrent::run);
        String credential=credentials.consume(text(fields,"initialAdminCredentialHandle",36),input.submittedSubjectId(),input.definitionId(),text(fields,"requestId",128),text(fields,"tenantCode",32),input.requestId(),tenant);
        var identity=identities.initialize(new TenantInitialIdentity.Command(tenant,baseline.initialAdministratorRoleId(),binding.subjectId(),text(fields,"initialAdminUsername",50),"Initial administrator",null,null,credential),stillCurrent::run);
        long epoch=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE",Long.class);
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,Long.toString(tenant));
        var publication=policies.instantiateTenantPolicies(epoch,scope,templates.policies(snapshot,tenant).stream().filter(policy->policy.effect()==PolicyModel.Effect.DENY).toList(),Long.toString(binding.subjectId()),(target,digest,now)->{
            if(!scope.equals(target))throw new AccessDeniedException("New tenant policy scope changed");stillCurrent.run();},clock);
        var result=Map.<String,Object>of("resourceType","TENANT","resourceId",Long.toString(tenant),"domainStatus","TENANT_CREATED","revision","0",
            "templateId",snapshot.id(),"templateVersion",snapshot.version(),"templateSha256",snapshot.sha256(),"initialAdministratorId",Long.toString(identity.userId()),"policyEpoch",Long.toString(publication.epoch()));
        if(jdbc.update("UPDATE pbac_tenant_provision_intent SET revision=1,result_tenant_id=?,result_json=? WHERE request_id=? AND revision=0 AND result_tenant_id IS NULL",tenant,mapper.writeValueAsString(result),input.requestId())!=1)
            throw new AccessDeniedException("Native tenant intent CAS failed");
        audit.logDelegatedWorkflowMutation(binding.subjectId(),"tenant-provision",((templates.operationRegistry()).requireExecutionPoints(Set.of("tenant.provision.create")).action()),mapper.writeValueAsString(Map.of("requestId",Long.toString(input.requestId()),"delegationId",command.delegationId().toString(),"inputHash",command.inputHash(),"result",result)));
        return result;
    }
}
