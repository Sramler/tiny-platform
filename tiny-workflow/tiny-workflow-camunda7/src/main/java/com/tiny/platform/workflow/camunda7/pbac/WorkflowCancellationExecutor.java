package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.workflow.api.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.camunda.bpm.engine.RuntimeService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;

/** Typed user cancellation. Current authority and locked object facts guard preview, mutation and replay. */
public final class WorkflowCancellationExecutor {
    private record Root(String definition,long revision,int state,String businessKey){}
    private final JdbcTemplate jdbc;private final JdbcWorkflowCancellationStore store;
    private final WorkflowScopeAuthority sources;private final JdbcPolicyReleaseStore releases;
    private final CredentialAuthenticationAcceptance credentials;private final OperationRegistry registry;
    private final Clock clock;private final RuntimeService runtime;private final WorkflowCancellationAudit mutations;
    private final Consumer<PbacExecutionService.AuditRecord> audit;private final TransactionTemplate transaction;
    public WorkflowCancellationExecutor(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            JdbcTenantRoleGrantFence tenant,JdbcPlatformRoleGrantFence platform,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs,
            CredentialAuthenticationAcceptance credentials,OperationRegistry registry,Clock clock,ZoneId zone,
            RuntimeService runtime,WorkflowCancellationAudit mutations,Consumer<PbacExecutionService.AuditRecord> audit){
        jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(5);
        store=new JdbcWorkflowCancellationStore(source,zone,clock);sources=new WorkflowScopeAuthority(tenant,platform,proofs,clock,registry);
        this.releases=Objects.requireNonNull(releases);this.credentials=Objects.requireNonNull(credentials);
        this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.runtime=Objects.requireNonNull(runtime);
        this.mutations=Objects.requireNonNull(mutations);this.audit=Objects.requireNonNull(audit);
        transaction=new TransactionTemplate(Objects.requireNonNull(manager));transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public WorkflowCancellationPreview preview(String instance){
        entry(instance);var subject=WorkflowScopeAuthority.current();
        return transaction.execute(status->{
            var original=authentication(subject);var release=releases.readActiveForExecution();
            return sources.execute(subject,((registry).requireExecutionPoints(Set.of("workflow-instance.delete")).action()),("workflow-instance"),current->{
                Root root=root(instance,subject);var request=store.request(instance,root.definition(),subject,false);exactBusinessKey(root,request);
                return instancePep(subject,instance,root.definition(),root.state(),release,current,()->sources.business(subject,root.definition(),instance,
                    com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase.MANAGE,jdbc,registry,release.compile(registry,Set.of()),release.epoch(),audit,()->{
                    requireCancellable(request);String stamp=stamp(subject,instance,root,request,original,release.epoch(),current);
                    deadline(original,current.validUntil());Instant until=confirmationUntil(original,current);
                    return new WorkflowCancellationPreview(instance,root.definition(),Long.toString(root.revision()),request==null?null:Long.toString(request.revision()),
                        Long.toString(subject.actor()),subject.scope().kind().name(),subject.tenant()==null?null:subject.tenant().toString(),stamp,until,request==null?null:request.status());
                }));
            });
        });
    }
    public WorkflowCancellationReceipt cancel(String instance,WorkflowCancellationCommand command){
        entry(instance);Objects.requireNonNull(command);var subject=WorkflowScopeAuthority.current();
        return transaction.execute(status->{
            var original=authentication(subject);var release=releases.readActiveForExecution();
            return sources.execute(subject,((registry).requireExecutionPoints(Set.of("workflow-instance.delete")).action()),("workflow-instance"),current->{
                var old=store.command(command.commandId());
                if(old.isPresent())return replay(subject,instance,command,original,release,current,old.get());
                Root root=root(instance,subject);var request=store.request(instance,root.definition(),subject,false);exactBusinessKey(root,request);
                if(!root.definition().equals(command.expectedDefinitionId())||!Long.toString(root.revision()).equals(command.expectedEngineRevision())
                    ||!Objects.equals(request==null?null:Long.toString(request.revision()),command.expectedRequestRevision()))throw denied("Cancellation object revision changed");
                return instancePep(subject,instance,root.definition(),root.state(),release,current,()->sources.business(subject,root.definition(),instance,
                    com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase.MANAGE,jdbc,registry,release.compile(registry,Set.of()),release.epoch(),audit,()->{
                    requireCancellable(request);String stamp=stamp(subject,instance,root,request,original,release.epoch(),current);
                    if(!stamp.equals(command.expectedAuthorityStamp()))throw denied("Cancellation authorization confirmation expired");
                    String input=commandHash(subject,instance,command);deadline(original,current.validUntil());
                    runtime.deleteProcessInstance(instance,"USER_CANCEL command="+command.commandId()+" reason="+command.reason());
                    store.update(request,"USER_CANCEL",subject.actor());
                    var receipt=store.insert(command.commandId(),instance,root.definition(),subject,"USER_CANCEL",root.revision(),request,stamp,input,command.reason());
                    mutations.record(subject.actor(),subject.scope().kind().name(),subject.tenant(),command.commandId(),instance,"USER_CANCEL",
                        "definition="+root.definition()+";request="+receipt.requestId()+";revision="+receipt.requestRevision()+";submittedSubject="+(request==null?"":request.submittedSubject()));
                    return receipt;
                }));
            });
        });
    }
    private WorkflowCancellationReceipt replay(WorkflowScopeAuthority.Subject subject,String instance,WorkflowCancellationCommand command,
            VerifiedCredentialContext.Snapshot original,PolicyRelease release,WorkflowScopeAuthority.Sources current,JdbcWorkflowCancellationStore.Stored stored){
        var receipt=stored.receipt();
        if(!receipt.cause().equals("USER_CANCEL")||!receipt.instanceId().equals(instance)||!receipt.definitionId().equals(command.expectedDefinitionId())
            ||!receipt.subjectId().equals(Long.toString(subject.actor()))||!receipt.scopeType().equals(subject.scope().kind().name())
            ||!Objects.equals(receipt.scopeId(),subject.tenant()==null?null:subject.tenant().toString())
            ||stored.engineRevision()!=Long.parseLong(command.expectedEngineRevision())
            ||!Objects.equals(stored.beforeRevision()==null?null:stored.beforeRevision().toString(),command.expectedRequestRevision())
            ||!stored.authorityStamp().equals(command.expectedAuthorityStamp())||!stored.inputHash().equals(commandHash(subject,instance,command)))throw denied("Cancellation replay binding differs");
        if(!jdbc.queryForList("SELECT ID_ FROM ACT_RU_EXECUTION WHERE BINARY ID_=BINARY ? FOR SHARE",instance).isEmpty())throw denied("Cancelled instance is unexpectedly live");
        var request=store.request(instance,receipt.definitionId(),subject,receipt.requestId()!=null);
        if(request!=null&&(!request.status().equals("CANCELLED")||!Long.toString(request.id()).equals(receipt.requestId())||!Long.toString(request.revision()).equals(receipt.requestRevision())))throw denied("Cancellation terminal receipt drifted");
        deadline(original,current.validUntil());
        // Deleted executions have no current suspended fact. Attribute-dependent policies remain UNKNOWN and deny.
        return instancePep(subject,instance,receipt.definitionId(),null,release,current,()->sources.business(subject,receipt.definitionId(),instance,
            com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase.MANAGE,jdbc,registry,release.compile(registry,Set.of()),release.epoch(),audit,()->receipt));
    }
    private <T>T instancePep(WorkflowScopeAuthority.Subject subject,String instance,String definition,Integer state,
            PolicyRelease release,WorkflowScopeAuthority.Sources current,java.util.function.Supplier<T> operation){
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(subject.actor())));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")),new PolicyModel.Text(definition));if(state!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")),new PolicyModel.Flag(state==2));
        var now=clock.instant();var request=new PolicyModel.Request(Long.toString(subject.actor()),subject.scope(),subject.scope(),((registry).requireExecutionPoints(Set.of("workflow-instance.delete")).action()),("workflow-instance"),true,facts,now);
        var snapshot=new PbacExecutionService.Snapshot(instance,request,current.grants(),release.compile(registry,Set.of()),release.epoch(),now,current.validUntil());
        return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("workflow-instance.delete"),instance),operation);
    }
    private Root root(String instance,WorkflowScopeAuthority.Subject subject){
        var rows=jdbc.queryForList("SELECT TENANT_ID_,PROC_DEF_ID_,REV_,SUSPENSION_STATE_,BUSINESS_KEY_ FROM ACT_RU_EXECUTION WHERE BINARY ID_=BINARY ? AND ID_=PROC_INST_ID_ AND PARENT_ID_ IS NULL FOR UPDATE",instance);
        if(rows.size()!=1||!Objects.equals(subject.engineTenant(),rows.getFirst().get("TENANT_ID_")))throw denied("Cancellation root absent or outside exact scope");
        var row=rows.getFirst();if(!(row.get("PROC_DEF_ID_") instanceof String definition)||definition.isBlank()||!(row.get("REV_") instanceof Number revision)||revision.longValue()<0
            ||!(row.get("SUSPENSION_STATE_") instanceof Number state)||!Set.of(1,2).contains(state.intValue()))throw denied("Canonical root facts required");
        return new Root(definition,revision.longValue(),state.intValue(),row.get("BUSINESS_KEY_") instanceof String key?key:null);
    }
    private VerifiedCredentialContext.Snapshot authentication(WorkflowScopeAuthority.Subject subject){
        var original=VerifiedCredentialContext.current();if(original==null||original.kind()!=VerifiedCredentialContext.Kind.REQUEST||original.subjectId()!=subject.actor()
            ||!original.scopeType().equals(subject.scope().kind().name())||!Objects.equals(original.tenantId(),subject.tenant()))throw denied("Original request credential evidence required");
        credentials.lockOriginalWithinTransaction(original);
        Instant now=clock.instant();var factors=original.originalFactors().stream().filter(f->f.factorAuthority().equals("FACTOR_TOTP")).toList();
        if(factors.size()!=1||factors.getFirst().verifiedAt().isAfter(now)||!now.isBefore(factors.getFirst().verifiedAt().plusSeconds(300)))throw denied("Cancellation requires original recent TOTP verification");
        deadline(original,null);return original;
    }
    private Instant confirmationUntil(VerifiedCredentialContext.Snapshot original,WorkflowScopeAuthority.Sources current){
        // The source fence's one-second transaction lease is not a browser confirmation lifetime.
        // Confirmation remains bound to immutable original credential/TOTP/source expiry and exact source/epoch stamp.
        Instant until=original.authenticationUntil().isBefore(original.authorityUntil())?original.authenticationUntil():original.authorityUntil();
        for(var factor:original.originalFactors())if(factor.factorAuthority().equals("FACTOR_TOTP")&&factor.verifiedAt().plusSeconds(300).isBefore(until))until=factor.verifiedAt().plusSeconds(300);
        for(var grant:current.grants())if(grant.endsAt()!=null&&grant.endsAt().isBefore(until))until=grant.endsAt();
        return until;
    }
    private Instant deadline(VerifiedCredentialContext.Snapshot original,Instant source){
        Instant until=original.authenticationUntil().isBefore(original.authorityUntil())?original.authenticationUntil():original.authorityUntil();
        for(var factor:original.originalFactors())if(factor.factorAuthority().equals("FACTOR_TOTP")&&factor.verifiedAt().plusSeconds(300).isBefore(until))until=factor.verifiedAt().plusSeconds(300);
        if(source!=null&&source.isBefore(until))until=source;if(!clock.instant().isBefore(until))throw denied("Cancellation original authority expired");
        final Instant finalUntil=until;TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(finalUntil))throw denied("Cancellation expired before commit");}});return until;
    }
    private String stamp(WorkflowScopeAuthority.Subject subject,String instance,Root root,JdbcWorkflowCancellationStore.Request request,
            VerifiedCredentialContext.Snapshot original,long epoch,WorkflowScopeAuthority.Sources current){
        var parts=new ArrayList<String>();parts.add("workflow-cancel-confirm-v1");parts.add(instance);parts.add(root.toString());parts.add(request==null?"generic":request.toString());parts.add(original.toString());parts.add(Long.toString(epoch));
        current.grants().stream().map(PolicyModel.Grant::toString).sorted().forEach(parts::add);
        if(request!=null){var family=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,request.processKey());if(family.isPresent())parts.add(sources.authorityStamp(subject,root.definition(),instance,request.processKey(),com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase.MANAGE,epoch,current));}
        return hash(String.join("\n",parts));
    }
    private static void exactBusinessKey(Root root,JdbcWorkflowCancellationStore.Request request){
        if(request!=null&&!Objects.equals(root.businessKey(),"pbac-request:"+request.id()))throw denied("Cancellation root business key differs from exact request");
    }
    private static void requireCancellable(JdbcWorkflowCancellationStore.Request request){if(request!=null&&!Set.of("SUBMITTED","APPROVED_IN_STEP","APPLYING","APPLIED","FAILED","START_FAILED").contains(request.status()))throw denied("Business request cannot be cancelled from this state");}
    private static String commandHash(WorkflowScopeAuthority.Subject subject,String instance,WorkflowCancellationCommand command){return hash(String.join("\n","workflow-cancel-command-v1",Long.toString(subject.actor()),subject.scope().toString(),instance,command.commandId().toString(),command.expectedDefinitionId(),command.expectedEngineRevision(),String.valueOf(command.expectedRequestRevision()),command.expectedAuthorityStamp(),command.reason()));}
    private static String hash(String text){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private static AccessDeniedException denied(String message){return new AccessDeniedException(message);}
    private static void entry(String instance){if(instance==null||instance.isBlank()||!instance.equals(instance.strip())||instance.length()>64)throw new IllegalArgumentException("Canonical instance id required");if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Cancellation must own transaction completion");}
}
