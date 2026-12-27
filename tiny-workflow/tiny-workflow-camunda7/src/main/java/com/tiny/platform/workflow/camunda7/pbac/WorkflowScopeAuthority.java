package com.tiny.platform.workflow.camunda7.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Exact authenticated engine scope; null engine tenant is exclusively the platform scope. */
final class WorkflowScopeAuthority {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    record Subject(long actor,Long tenant,PolicyModel.Scope scope) {
        String engineTenant(){return tenant==null?null:tenant.toString();}
    }
    record Sources(List<PolicyModel.Grant> grants,Instant validUntil) {}
    private final JdbcTenantRoleGrantFence tenant;
    private final JdbcPlatformRoleGrantFence platform;
    private final com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs;
    private final java.time.Clock clock;
    private final com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec codec=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec();
    WorkflowScopeAuthority(JdbcTenantRoleGrantFence tenant,JdbcPlatformRoleGrantFence platform,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs,java.time.Clock clock,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);this.tenant=tenant;this.platform=platform;this.proofs=java.util.Objects.requireNonNull(proofs);this.clock=clock;}
    private List<PolicyModel.Grant> grants(Subject subject,String action,String resource) {
        var current=proofs.read(subject.actor(),subject.scope().kind().name(),subject.tenant(),action,clock.instant());
        if(current.isEmpty())throw new AccessDeniedException("Explicit native workflow source predicates required");
        return current.stream().map(g->new PolicyModel.Grant(
            "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId()+":lineage:"+fingerprint(g.lineage()),
            "assignment:"+g.assignmentId()+":lineage:"+fingerprint(g.lineage()),Long.toString(subject.actor()),subject.scope(),g.action(),resource,
            codec.decodeCondition(g.conditionDocument().getBytes(java.nio.charset.StandardCharsets.UTF_8)),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
    }
    private static String fingerprint(Object value) {
        try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    static Subject current(){
        var auth=SecurityContextHolder.getContext().getAuthentication();
        Long actor=CurrentActorResolver.resolveUserId(auth),tenant=CurrentActorResolver.resolveActiveTenantId(auth);
        boolean platform="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor==null || actor<=0
            || (platform ? tenant!=null || TenantContext.getActiveTenantId()!=null || TenantContext.getActiveScopeId()!=null
                : !"TENANT".equals(TenantContext.getActiveScopeType()) || tenant==null || tenant<=0
                    || !tenant.equals(TenantContext.getActiveTenantId()) || !tenant.equals(TenantContext.getActiveScopeId())))
            throw new AccessDeniedException("Exact authenticated workflow scope required");
        return new Subject(actor,tenant,new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString()));
    }
    <T> T execute(Subject subject,String action,String resource,Function<Sources,T> command){
        try {
        if(subject.tenant()==null){
            if(platform==null)throw new AccessDeniedException("Platform workflow authority is unavailable");
            return platform.execute(subject.actor(),action,current->command.apply(new Sources(grants(subject,action,resource),current.validUntil())));
        }
        return tenant.execute(subject.actor(),subject.tenant(),action,current->command.apply(new Sources(grants(subject,action,resource),current.validUntil())));
        } catch (JdbcTenantRoleGrantFence.SourceRejected | JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Current native workflow authority required", denied);
        }
    }

    /**
     * Same fenced sources as {@link #execute} without running a command, so a caller that must
     * merge this authority with an additional source (the shared inbox unions the role-permission
     * pool with the role-candidate pool) can still take the fence verdict on its own.
     * A denial stays a denial: callers may drop these grants, never substitute them.
     */
    Sources sourcesFor(Subject subject,String action,String resource){
        try {
            if(subject.tenant()==null){
                if(platform==null)throw new AccessDeniedException("Platform workflow authority is unavailable");
                return platform.execute(subject.actor(),action,current->new Sources(grants(subject,action,resource),current.validUntil()));
            }
            return tenant.execute(subject.actor(),subject.tenant(),action,current->new Sources(grants(subject,action,resource),current.validUntil()));
        } catch (JdbcTenantRoleGrantFence.SourceRejected | JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Current native workflow authority required", denied);
        }
    }
    <T> T business(Subject subject,String definitionId,String instanceId,
            com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase phase,
            org.springframework.jdbc.core.JdbcTemplate jdbc,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,
            com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle bundle,long epoch,
            java.util.function.Consumer<com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord> audit,
            java.util.function.Supplier<T> command) {
        var definitions=jdbc.queryForList("SELECT KEY_,TENANT_ID_ FROM ACT_RE_PROCDEF WHERE ID_=? FOR SHARE",definitionId);
        if(definitions.size()!=1 || !java.util.Objects.equals(subject.engineTenant(),definitions.getFirst().get("TENANT_ID_")))throw new AccessDeniedException("Exact deployed workflow scope required");
        var family=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,String.valueOf(definitions.getFirst().get("KEY_")));
        if(family.isEmpty())return command.get();
        if(subject.tenant()!=null)throw new AccessDeniedException("Platform business-family scope required");
        var rows=jdbc.queryForList("SELECT id,scope_type,tenant_id,request_id,submitted_input_hash,lock_version,status,submitted_subject_id FROM workflow_business_request WHERE process_instance_id=? AND process_definition_id=? FOR UPDATE",instanceId,definitionId);
        if(rows.size()!=1 || !subject.scope().kind().name().equals(rows.getFirst().get("scope_type"))
                || !java.util.Objects.equals(subject.tenant(),rows.getFirst().get("tenant_id") instanceof Number owner?owner.longValue():null)
                || !(rows.getFirst().get("submitted_input_hash") instanceof String hash) || !hash.matches("[a-f0-9]{64}"))throw new AccessDeniedException("Bound immutable workflow business request required");
        var row=rows.getFirst();
        if(!(row.get("submitted_subject_id") instanceof Number owner)||owner.longValue()<=0
            ||!(row.get("lock_version") instanceof Number revision)||revision.longValue()<0
            ||!(row.get("request_id") instanceof String requestId)||requestId.isBlank()
            ||!(row.get("status") instanceof String status))throw new AccessDeniedException("Original subject, request status and live revision required");
        try{com.tiny.platform.infrastructure.workflow.model.WorkflowBusinessRequestStatus.valueOf(status);}catch(IllegalArgumentException invalid){throw new AccessDeniedException("Native business status required",invalid);}
        String resourceId=String.valueOf(row.get("id"));var metadata=family.get();
        return execute(subject,metadata.action(registry,phase),("workflow-business-request"),authority->{
            var facts=java.util.Map.<PolicyModel.Attribute,PolicyModel.Value>of(
                (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(subject.actor())),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),new PolicyModel.Text(metadata.processKey()),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")),new PolicyModel.Text(definitionId),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestId")),new PolicyModel.Text(String.valueOf(row.get("request_id"))),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(Long.toString(((Number)row.get("lock_version")).longValue())),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")),new PolicyModel.Text(String.valueOf(row.get("status"))),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"submittedSubjectId")),new PolicyModel.Text(Long.toString(((Number)row.get("submitted_subject_id")).longValue())),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"inputHash")),new PolicyModel.Text(String.valueOf(row.get("submitted_input_hash"))));
            var now=clock.instant();var request=new PolicyModel.Request(Long.toString(subject.actor()),subject.scope(),subject.scope(),metadata.action(registry,phase),("workflow-business-request"),true,facts,now);
            var snapshot=new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Snapshot(resourceId,request,authority.grants(),bundle,epoch,now,authority.validUntil());
            return new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService(registry,ignored->snapshot,clock,audit,java.util.Map.of())
                .execute(new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Invocation(metadata.point(phase),resourceId),command);
        });
    }
    /** Receipt provenance digest only: grants continue to be enforced by the enclosing PEP/fences. */
    String authorityStamp(Subject subject,String definition,String instance,String processKey,com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase phase,long epoch,Sources taskSources){
        var family=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,
            processKey);
        if(family.isEmpty())throw new AccessDeniedException("Native rejecting business family required");
        var grants=grants(subject,family.get().action(registry,phase),("workflow-business-request"));
        var evidence=new java.util.ArrayList<String>();
        evidence.add("approval-rejection-v1");evidence.add(Long.toString(subject.actor()));evidence.add(subject.scope().toString());
        evidence.add(definition);evidence.add(instance);evidence.add(Long.toString(epoch));
        taskSources.grants().stream().map(PolicyModel.Grant::toString).sorted().forEach(evidence::add);
        grants.stream().map(PolicyModel.Grant::toString).sorted().forEach(evidence::add);
        return fingerprint(String.join("\n",evidence));
    }


}
