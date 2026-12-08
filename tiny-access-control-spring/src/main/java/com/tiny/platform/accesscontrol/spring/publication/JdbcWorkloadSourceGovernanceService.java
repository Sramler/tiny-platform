package com.tiny.platform.accesscontrol.spring.publication;

import com.tiny.platform.accesscontrol.adapter.web.api.WorkloadSourceUseCase;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.application.port.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

/** Independently reviewed source creation. No legacy source or principal is modified. */
public final class JdbcWorkloadSourceGovernanceService implements WorkloadSourceUseCase {
    record Definition(JdbcWorkloadSourceStore.Proof proof,List<JdbcWorkloadSourceStore.Grant> grants,long headRevision) {}
    record Stored(String id,long epoch,long proposer,Instant expiry,Definition definition,PolicyProposalOriginalEvidence.Document evidence) {}
    private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final OperationRegistry registry;
    private final JdbcPolicyReleaseStore releases; private final JdbcGrantAuthorityLimitsStore limits;
    private final PolicyProposalOriginalEvidence evidence; private final ObjectMapper mapper; private final Clock clock;
    private final ZoneId zone; private final Duration lifetime; private final RegisteredWorkloadCredentialVerifier workloadCredentials; private final java.util.function.Consumer<PbacExecutionService.AuditRecord> audit;
    private final com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence fence;
    public JdbcWorkloadSourceGovernanceService(DataSource ds,PlatformTransactionManager manager,OperationRegistry registry,
        JdbcPolicyReleaseStore releases,OriginalAuthenticationProof credentials,AuthorizationSourceProofReader sources,
        TrustedRiskFactsPort risk,ObjectMapper mapper,Clock clock,ZoneId zone,Duration lifetime,RegisteredWorkloadCredentialVerifier workloadCredentials,java.util.function.Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc=new JdbcTemplate(ds);jdbc.setQueryTimeout(5);tx=new TransactionTemplate(manager);tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setReadOnly(false);tx.setTimeout(15);
        this.registry=registry;this.releases=releases;this.mapper=mapper;this.clock=clock;this.zone=zone;this.lifetime=lifetime;this.workloadCredentials=Objects.requireNonNull(workloadCredentials);this.audit=Objects.requireNonNull(audit);
        limits=new JdbcGrantAuthorityLimitsStore(jdbc,registry);
        evidence=new PolicyProposalOriginalEvidence(ds,mapper,sources,credentials,risk,registry);
        fence=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(ds,zone,clock);
        if(lifetime.isNegative()||lifetime.isZero()||lifetime.compareTo(Duration.ofDays(1))>0)throw new IllegalArgumentException("Invalid proposal lifetime");
    }
    @Override public List<Proposal> list(){return owned(()->{
        var actor=current();fence.lockSourceRows(List.of(actor.subjectId()));var auth=document(actor,WorkloadSourceGovernance.READ);var release=releases.readActiveForExecution();var result=new ArrayList<Proposal>();
        for(String id:jdbc.queryForList("SELECT proposal_id FROM pbac_workload_source_proposal ORDER BY proposed_at DESC LIMIT 200",String.class)){
            var stored=load(id);try{authorize(stored.definition(),WorkloadSourceGovernance.READ,auth,release,false);result.add(project(stored,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_workload_source_approval_receipt WHERE proposal_id=?",Integer.class,id)>0?"APPROVED":clock.instant().isBefore(stored.expiry())?"PENDING":"EXPIRED"));}catch(AccessDeniedException denied){/* omit unreadable objects */}
        }return List.copyOf(result);
    });}
    @Override public Catalogue workloads(CatalogueScope scope){Objects.requireNonNull(scope,"Explicit catalogue scope required");return owned(()->{
        var actor=current();fence.lockSourceRows(List.of(actor.subjectId()));var auth=document(actor,WorkloadSourceGovernance.READ);var release=releases.readActiveForExecution();var result=new ArrayList<Candidate>();
        for(String principal:jdbc.queryForList("SELECT principal_id FROM pbac_workload_principal ORDER BY principal_id LIMIT 200",String.class)){
            var rows=jdbc.queryForList("SELECT h.revision head_revision,s.* FROM pbac_workload_source_head h JOIN pbac_workload_source s ON s.source_id=h.current_source_id WHERE h.principal_id=?",principal);
            var legacy=jdbc.queryForMap("SELECT enabled,expires_at FROM pbac_workload_principal WHERE principal_id=?",principal);
            boolean legacyActive=rows.isEmpty()&&Boolean.TRUE.equals(legacy.get("enabled"))&&clock.instant().isBefore(instant(legacy.get("expires_at")));
            CurrentSource currentSource=null;long revision=0;Definition d=null;
            if(!rows.isEmpty()) {var r=rows.getFirst();revision=((Number)r.get("head_revision")).longValue();currentSource=new CurrentSource(r.get("source_id").toString(),((Number)r.get("generation")).longValue(),((Number)r.get("revision")).longValue(),r.get("status").toString(),instant(r.get("starts_at")),instant(r.get("ends_at")));d=storedDefinition(new JdbcWorkloadSourceStore.Proof(currentSource.sourceId(),principal,currentSource.generation(),r.get("definition_sha256").toString(),r.get("credential_digest").toString(),currentSource.startsAt(),currentSource.endsAt(),r.get("approval_receipt_id").toString()),revision);}
            try {
                if(d==null)authorizeTargets(List.of(prospectiveTarget(principal,scope)),WorkloadSourceGovernance.READ,auth,release,false);
                else authorize(d,WorkloadSourceGovernance.READ,auth,release,false);
            }catch(AccessDeniedException denied){continue;}
            var allowed=new HashSet<String>();if(d!=null&&!legacyActive&&(!"ACTIVE".equals(currentSource.status())||expired(currentSource.endsAt(),clock.instant()))&&can(d,WorkloadSourceGovernance.PROPOSE,release))allowed.add("propose");
            if(currentSource!=null&&"ACTIVE".equals(currentSource.status())&&can(d,WorkloadSourceGovernance.REVOKE,release))allowed.add("revoke");
            var conditional=new HashSet<String>();
            if(!legacyActive&&!allowed.contains("propose")&&(currentSource==null||!"ACTIVE".equals(currentSource.status())||expired(currentSource.endsAt(),clock.instant()))&&hasBoundedSource(WorkloadSourceGovernance.PROPOSE))conditional.add("propose");
            result.add(new Candidate(principal,revision,currentSource,Set.copyOf(allowed),Set.copyOf(conditional)));
        }
        var actions=result.isEmpty()?List.<Action>of():registry.operations().stream().map(o->new Action(o.action(),o.resourceType(),o.attributeSchema().attributes().entrySet().stream().map(e->new WorkloadSourceUseCase.Attribute(e.getKey().namespace().name(),e.getKey().name(),e.getValue().name())).toList())).toList();
        return new Catalogue(List.copyOf(result),actions);
    });}
    private boolean hasBoundedSource(String point){
        var actor=current();String action=action(point);var current=evidence.current(actor,action,clock.instant());
        return current.sources().stream().anyMatch(s->{try{var authorization=GrantSourceConditions.authorization(s.authorizationDocument());return authorization!=null&&limits.readForAction(authorization.id(),action)!=null;}catch(AccessDeniedException rejected){return false;}});
    }
    private boolean can(Definition d,String point,PolicyRelease release){try{authorize(d,point,document(current(),point),release,false);return true;}catch(OperationVerification.Required required){return true;}catch(AccessDeniedException|SecurityException denied){return false;}}
    @Override public Proposal propose(Propose command) { return owned(()->{
        var original=current();document(original,WorkloadSourceGovernance.PROPOSE);var now=clock.instant();
        fence.lockSourceRows(List.of(original.subjectId()));
        var head=head(command.principalId());
        if(command.expectedHeadRevision()!=head[0])throw denied("Workload head changed");
        if(command.startsAt()==null||command.startsAt().isBefore(now)||command.startsAt().getNano()%1000!=0
            ||command.grants().isEmpty()||command.grants().size()>128)
            throw new IllegalArgumentException("Explicit workload start and grants required");
        if (command.untilRevoked() ? command.endsAt() != null : command.endsAt() == null
                || !command.startsAt().isBefore(command.endsAt()) || command.endsAt().getNano() % 1000 != 0) {
            throw new IllegalArgumentException("Explicit finite workload end required");
        }
        var grants=new ArrayList<JdbcWorkloadSourceStore.Grant>();
        for(var g:command.grants()) {
            var operation=registry.requireAction(g.action());
            if(!operation.resourceType().equals(g.resourceType()))throw new IllegalArgumentException("Target action/resource mismatch");
            var condition=new PolicyReleaseCodec().decodeCondition(g.conditionDocument().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            operation.attributeSchema().validate(condition);OperationVerification.requireResourceConfiguration(condition);
            grants.add(new JdbcWorkloadSourceStore.Grant(grants.size(),g.scopeType(),g.scopeId(),g.action(),g.resourceType(),g.conditionDocument()));
        }
        if (command.untilRevoked() && !JdbcWorkloadSourceStore.supportsStandingSource(command.principalId(), grants)) {
            throw new IllegalArgumentException("Until-revoked source requires supported platform actions");
        }
        String source=UUID.randomUUID().toString(),receipt=UUID.randomUUID().toString();
        // Bind the existing deployment credential only after verifying the actual configured secret.
        String credential=jdbc.queryForObject("SELECT credential_digest FROM pbac_workload_principal WHERE principal_id=?",String.class,command.principalId());
        workloadCredentials.authenticate(command.principalId(),credential);
        var proof=new JdbcWorkloadSourceStore.Proof(source,command.principalId(),head[1]+1,"0".repeat(64),credential,command.startsAt(),command.endsAt(),receipt);
        var digest=JdbcWorkloadSourceStore.definitionSha256(proof,grants);
        if (command.untilRevoked() && "export-worker".equals(command.principalId())) {
            var previous = jdbc.query("""
                    SELECT g.ordinal,g.scope_type,g.scope_id,g.action,g.resource_type,g.condition_document
                    FROM pbac_workload_source_head h
                    JOIN pbac_workload_source_grant g ON g.source_id=h.current_source_id
                    WHERE h.principal_id=? ORDER BY g.ordinal FOR SHARE
                    """, (rs, row) -> new JdbcWorkloadSourceStore.Grant(rs.getInt(1), rs.getString(2),
                    (Long) rs.getObject(3), rs.getString(4), rs.getString(5), rs.getString(6)), command.principalId());
            requireStandingExportTransition(previous, grants);
        }
        proof=new JdbcWorkloadSourceStore.Proof(source,proof.principalId(),proof.generation(),digest,credential,proof.startsAt(),proof.endsAt(),receipt);
        var definition=new Definition(proof,List.copyOf(grants),head[0]);var active=releases.readActiveForExecution();
        var held=evidence.current(original,action(WorkloadSourceGovernance.PROPOSE),now);
        var originalDocument=new PolicyProposalOriginalEvidence.Document(1,original,held.sources());
        authorize(definition,WorkloadSourceGovernance.PROPOSE,originalDocument,active,true);
        var until=min(now.plus(lifetime),held.validUntil(),original.authenticationUntil(),original.authorityUntil());
        for(var s:held.sources())until=min(until,s.endsAt());
        if(!now.isBefore(until))throw denied("Original proposer expired");
        String id=UUID.randomUUID().toString();String raw=mapper.writeValueAsString(definition),ev=mapper.writeValueAsString(originalDocument);
        jdbc.update("INSERT INTO pbac_workload_source_proposal(proposal_id,principal_id,source_id,expected_head_revision,policy_epoch,proposer_id,definition_document,definition_sha256,original_evidence,evidence_sha256,proposed_at,expires_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",id,proof.principalId(),source,head[0],active.epoch(),original.subjectId(),raw,sha(raw),ev,sha(ev),time(now),time(until));
        var stored=new Stored(id,active.epoch(),original.subjectId(),until,definition,originalDocument);
        var proposalDeadline=until;commit(()->{if(!clock.instant().isBefore(proposalDeadline))throw denied("Proposal expired before commit");authorize(definition,WorkloadSourceGovernance.PROPOSE,originalDocument,active,true);});
        return project(stored,"PENDING");
    }); }
    static void requireStandingExportTransition(List<JdbcWorkloadSourceStore.Grant> previous,
                                                List<JdbcWorkloadSourceStore.Grant> proposed) {
        if (!JdbcWorkloadSourceStore.supportsStandingSource("export-worker", previous)
                || !JdbcWorkloadSourceStore.supportsStandingSource("export-worker", proposed)
                || proposed.stream().anyMatch(grant -> "platform:export:field".equals(grant.action()))) {
            throw denied("Standing export requires the platform test-data action set without field grants");
        }
        var previousByAction = new HashMap<String, JdbcWorkloadSourceStore.Grant>();
        for (var grant : previous) previousByAction.put(grant.action(), grant);
        var platformRows = new Equal(new PolicyModel.Attribute(Namespace.RESOURCE, "tenantId"), new Text("platform"));
        for (var grant : proposed) {
            var prior = previousByAction.get(grant.action());
            var oldCondition = GrantSourceConditions.decode(prior.conditionDocument());
            var newCondition = GrantSourceConditions.decode(grant.conditionDocument());
            if (!grant.resourceType().equals(prior.resourceType())
                    || (!oldCondition.equals(newCondition)
                        && !("platform:export:usage-row".equals(grant.action()) && platformRows.equals(newCondition)))) {
                throw denied("Standing export may only move test-data row reads to the platform scope");
            }
        }
    }

    @Override public Proposal detail(String id) { return owned(()->{
        var original=current();var readProof=document(original,WorkloadSourceGovernance.READ);fence.lockSourceRows(List.of(original.subjectId()));var stored=load(id);
        authorize(stored.definition(),WorkloadSourceGovernance.READ,readProof,releases.readActiveForExecution(),false);
        return project(stored,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_workload_source_approval_receipt WHERE proposal_id=?",Integer.class,id)>0?"APPROVED":clock.instant().isBefore(stored.expiry())?"PENDING":"EXPIRED");
    }); }
    @Override public Receipt approve(String id,Approve command) { return owned(()->{
        var actor=current();var reviewer=document(actor,WorkloadSourceGovernance.APPROVE);var stored=load(id);fence.lockSourceRows(List.of(actor.subjectId(),stored.proposer()));
        var d=stored.definition();var p=d.proof();var h=head(p.principalId());var active=releases.readActiveForExecution();
        WorkloadSourceGovernance.requireApproval(Long.toString(stored.proposer()),Long.toString(actor.subjectId()),d.headRevision(),h[0],stored.epoch(),active.epoch(),stored.expiry(),clock.instant());
        if(!p.definitionSha256().equals(command.definitionSha256())||command.expectedHeadRevision()!=h[0])throw denied("Approval definition changed");
        Runnable check=()->{if(!clock.instant().isBefore(stored.expiry())||expired(p.endsAt(),clock.instant()))throw denied("Proposal or source expired before commit");workloadCredentials.authenticate(p.principalId(),p.credentialDigest());authorize(d,WorkloadSourceGovernance.PROPOSE,stored.evidence(),active,true);authorize(d,WorkloadSourceGovernance.APPROVE,reviewer,active,true);};check.run();
        var now=clock.instant();if(expired(p.endsAt(),now))throw denied("Proposed source expired");
        String ev=mapper.writeValueAsString(reviewer);
        jdbc.update("INSERT INTO pbac_workload_source_approval_receipt(receipt_id,proposal_id,source_id,proposer_id,approver_id,definition_sha256,policy_epoch,approval_evidence,evidence_sha256,approved_at) VALUES(?,?,?,?,?,?,?,?,?,?)",p.approvalReceiptId(),id,p.sourceId(),stored.proposer(),actor.subjectId(),p.definitionSha256(),active.epoch(),ev,sha(ev),time(now));
        jdbc.update("INSERT INTO pbac_workload_source(source_id,principal_id,generation,credential_digest,starts_at,ends_at,status,revision,approval_receipt_id,definition_sha256,created_at) VALUES(?,?,?,?,?,?,'ACTIVE',1,?,?,?)",p.sourceId(),p.principalId(),p.generation(),p.credentialDigest(),time(p.startsAt()),time(p.endsAt()),p.approvalReceiptId(),p.definitionSha256(),time(now));
        for(var g:d.grants())jdbc.update("INSERT INTO pbac_workload_source_grant(source_id,ordinal,scope_type,scope_id,action,resource_type,condition_document) VALUES(?,?,?,?,?,?,?)",p.sourceId(),g.ordinal(),g.scopeType(),g.scopeId(),g.action(),g.resourceType(),g.conditionDocument());
        if(h[0]==0)jdbc.update("INSERT INTO pbac_workload_source_head(principal_id,current_source_id,current_generation,revision) VALUES(?,?,?,1)",p.principalId(),p.sourceId(),p.generation());
        else if(jdbc.update("UPDATE pbac_workload_source_head SET current_source_id=?,current_generation=?,revision=revision+1 WHERE principal_id=? AND revision=?",p.sourceId(),p.generation(),p.principalId(),h[0])!=1)throw denied("Workload head changed");
        commit(check);return new Receipt(p.approvalReceiptId(),p.sourceId(),p.principalId(),p.generation(),p.definitionSha256(),now);
    }); }
    @Override public Receipt revoke(Revoke command) { return owned(()->{
        var actor=current();var revokeProof=document(actor,WorkloadSourceGovernance.REVOKE);requireUuid(command.sourceId());fence.lockSourceRows(List.of(actor.subjectId()));
        var rows=jdbc.queryForList("SELECT principal_id FROM pbac_workload_source WHERE source_id=?",command.sourceId());if(rows.size()!=1)throw denied("Source unavailable");
        String principal=rows.getFirst().get("principal_id").toString();head(principal,false);
        var r=jdbc.queryForMap("SELECT * FROM pbac_workload_source WHERE source_id=? FOR UPDATE",command.sourceId());
        if(((Number)r.get("generation")).longValue()!=command.generation()||command.expectedRevision()!=1||((Number)r.get("revision")).longValue()!=1||!"ACTIVE".equals(r.get("status")))throw denied("Exact active source revision required");
        if(command.reason()==null||command.reason().isBlank()||command.reason().length()>500)throw new IllegalArgumentException("Revocation reason required");
        var p=new JdbcWorkloadSourceStore.Proof(command.sourceId(),principal,command.generation(),r.get("definition_sha256").toString(),r.get("credential_digest").toString(),instant(r.get("starts_at")),instant(r.get("ends_at")),r.get("approval_receipt_id").toString());
        var d=storedDefinition(p,0);var original=revokeProof;var active=releases.readActiveForExecution();
        Runnable check=()->authorize(d,WorkloadSourceGovernance.REVOKE,original,active,false);check.run();var now=clock.instant();String id=UUID.randomUUID().toString(),ev=mapper.writeValueAsString(original);
        jdbc.update("INSERT INTO pbac_workload_source_revocation_receipt(receipt_id,source_id,principal_id,generation,expected_revision,actor_id,reason,original_evidence,evidence_sha256,revoked_at) VALUES(?,?,?,?,?,?,?,?,?,?)",id,p.sourceId(),principal,p.generation(),1,actor.subjectId(),command.reason(),ev,sha(ev),time(now));
        if(jdbc.update("UPDATE pbac_workload_source SET status='REVOKED',revision=2,revoked_at=? WHERE source_id=? AND revision=1 AND status='ACTIVE'",time(now),p.sourceId())!=1)throw denied("Source changed");
        commit(check);return new Receipt(id,p.sourceId(),principal,p.generation(),p.definitionSha256(),now);
    }); }
    /** Governance reads/revocation retain immutable target scopes even after execution authority expires. */
    private Definition storedDefinition(JdbcWorkloadSourceStore.Proof proof,long headRevision) {
        var grants=jdbc.query("SELECT ordinal,scope_type,scope_id,action,resource_type,condition_document FROM pbac_workload_source_grant WHERE source_id=? ORDER BY ordinal LIMIT 129 FOR SHARE",
            (rs,n)->new JdbcWorkloadSourceStore.Grant(rs.getInt(1),rs.getString(2),(Long)rs.getObject(3),rs.getString(4),rs.getString(5),rs.getString(6)),proof.sourceId());
        if(!proof.definitionSha256().equals(JdbcWorkloadSourceStore.definitionSha256(proof,grants)))
            throw denied("Immutable workload source target mismatch");
        return new Definition(proof,List.copyOf(grants),headRevision);
    }
    record AuthorizationTarget(String auditId,Map<PolicyModel.Attribute,Value> facts,JdbcWorkloadSourceStore.Grant grant) {
        AuthorizationTarget { facts=Map.copyOf(facts); }
    }
    /** Only a registered principal and caller-selected prospective scope are known before the first source. */
    static AuthorizationTarget prospectiveTarget(String registeredPrincipal,CatalogueScope scope) {
        if(registeredPrincipal==null||!registeredPrincipal.matches("[a-z0-9]+(?:-[a-z0-9]+)*")||registeredPrincipal.length()>64)
            throw new IllegalArgumentException("Registered workload principal required");
        Objects.requireNonNull(scope,"Explicit catalogue scope required");
        return new AuthorizationTarget("workload:"+registeredPrincipal,Map.of(
            new PolicyModel.Attribute(Namespace.RESOURCE,"principalId"),new Text(registeredPrincipal),
            new PolicyModel.Attribute(Namespace.RESOURCE,"targetScopeType"),new Text(scope.targetScopeType()),
            new PolicyModel.Attribute(Namespace.RESOURCE,"targetScopeId"),new Text(scope.targetScopeId()==null?"platform":scope.targetScopeId().toString())),null);
    }
    private void authorize(Definition d,String point,PolicyProposalOriginalEvidence.Document original,PolicyRelease release,boolean ceiling) {
        if(d.grants().isEmpty())throw denied("Complete workload grant targets required");
        var targets=d.grants().stream().map(target->new AuthorizationTarget(d.proof().sourceId(),Map.<PolicyModel.Attribute,Value>of(
            new PolicyModel.Attribute(Namespace.RESOURCE,"id"),new Text(d.proof().sourceId()),
            new PolicyModel.Attribute(Namespace.RESOURCE,"principalId"),new Text(d.proof().principalId()),
            new PolicyModel.Attribute(Namespace.RESOURCE,"generation"),new IntegerValue(Long.toString(d.proof().generation())),
            new PolicyModel.Attribute(Namespace.RESOURCE,"targetAction"),new Text(target.action()),
            new PolicyModel.Attribute(Namespace.RESOURCE,"targetResourceType"),new Text(target.resourceType()),
            new PolicyModel.Attribute(Namespace.RESOURCE,"targetScopeType"),new Text(target.scopeType()),
            new PolicyModel.Attribute(Namespace.RESOURCE,"targetScopeId"),new Text(target.scopeId()==null?"platform":target.scopeId().toString())),target)).toList();
        authorizeTargets(targets,point,original,release,ceiling);
    }
    private void authorizeTargets(List<AuthorizationTarget> targets,String point,PolicyProposalOriginalEvidence.Document original,PolicyRelease release,boolean ceiling) {
        if(targets.isEmpty()||ceiling&&targets.stream().anyMatch(t->t.grant()==null))throw denied("Complete workload grant targets required");
        String action=action(point);var now=clock.instant();if(releases.currentPolicyEpoch()!=release.epoch())throw denied("Policy epoch changed");var held=evidence.current(original.original(),action,now);
        if(original.sources().isEmpty()||!held.sources().containsAll(original.sources())||original.sources().stream().anyMatch(s->!s.action().equals(action)))throw denied("Original governance source revoked or changed");
        var grants=original.sources().stream().map(s->new PolicyModel.Grant("original:"+s.assignmentId()+":"+s.effectiveRoleId()+":"+s.permissionId(),"original-assignment:"+s.assignmentId(),Long.toString(original.original().subjectId()),PolicyPublication.PLATFORM,action,WorkloadSourceGovernance.RESOURCE,GrantSourceConditions.decode(s.conditionDocument()),s.startsAt(),s.endsAt(),GrantSourceConditions.authorization(s.authorizationDocument()))).toList();
        var until=min(held.validUntil(),original.original().authenticationUntil(),original.original().authorityUntil());
        for(var g:grants)until=min(until,g.endsAt());if(!now.isBefore(until))throw denied("Original governance proof expired");
        var bundle=release.compile(registry,Set.of());
        for(var authorizedTarget:targets) {
            var target=authorizedTarget.grant();
            var facts=new HashMap<PolicyModel.Attribute,Value>(authorizedTarget.facts());facts.put(new PolicyModel.Attribute(Namespace.SUBJECT,"id"),new Text(Long.toString(original.original().subjectId())));
            var request=new Request(Long.toString(original.original().subjectId()),PolicyPublication.PLATFORM,PolicyPublication.PLATFORM,action,WorkloadSourceGovernance.RESOURCE,true,facts,now);
            Decision decision;
            try(var binding=TrustedRiskFactsPip.bind(evidence.independentRisk(original.original(),original.operationReceipt(),!original.original().equals(VerifiedCredentialContext.current())))) {
                decision=TrustedRiskDecisions.evaluate(request,grants,bundle.candidates(request),bundle.platformConstraints(),Set.of(),until);
                audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,authorizedTarget.auditId()),request.subjectId(),request.subjectScope(),decision,release.epoch(),now));
                if(decision.outcome()!=Outcome.ALLOW)throw denied("Workload governance denied: "+decision.reason());
                TrustedRiskFactsPip.verifyOperation(request,until);
            if(ceiling) {
                boolean covered=false;var condition=GrantSourceConditions.decode(target.conditionDocument());
                for(var g:grants)if(decision.grantIds().contains(g.id())&&g.authorization()!=null){
                    try {var ownDecision=sourceDecision(request,g,bundle,until);if(ownDecision.outcome()!=Outcome.ALLOW)continue;var upper=limits.readForAction(g.authorization().id(),action);new GrantAuthorityLimitsCodec().validate(upper,registry);WorkloadSourceGovernance.requireCeiling(ownDecision,g,upper,action,target.action(),target.resourceType(),condition,facts,JdbcGrantAuthorityLimitsStore.requiresLimits(target.action(),registry));covered=true;break;}catch(SecurityException|AccessDeniedException rejected){/* another independently allowed source may cover the exact requested grant */}
                }
                if(!covered)throw denied("No same-source grant ceiling covers workload target");
            }
            }
        }
    }
    /** A matching grant id in an aggregate decision is not proof that this source independently allows. */
    static Decision sourceDecision(Request request,PolicyModel.Grant source,PolicyBundle bundle,Instant until) {
        return TrustedRiskDecisions.evaluate(request,List.of(source),bundle.candidates(request),bundle.platformConstraints(),Set.of(),until);
    }
    private PolicyProposalOriginalEvidence.Document document(VerifiedCredentialContext.Snapshot actor,String point){return new PolicyProposalOriginalEvidence.Document(1,actor,evidence.current(actor,action(point),clock.instant()).sources());}
    private String action(String point){return WorkloadSourceGovernance.action(registry,point);}
    private long[] head(String principal){return head(principal,true);}
    private long[] head(String principal,boolean replacement){
        if(principal==null||!principal.matches("[a-z0-9]+(?:-[a-z0-9]+)*")||principal.length()>64)throw new IllegalArgumentException("Workload principal required");
        if(jdbc.queryForList("SELECT principal_id FROM pbac_workload_principal WHERE principal_id=? FOR UPDATE",principal).size()!=1)throw denied("Registered workload principal required");
        var heads=jdbc.queryForList("SELECT current_source_id,current_generation,revision FROM pbac_workload_source_head WHERE principal_id=? FOR UPDATE",principal);
        if(heads.isEmpty()){
            if(replacement){var legacy=jdbc.queryForMap("SELECT enabled,expires_at FROM pbac_workload_principal WHERE principal_id=?",principal);if(Boolean.TRUE.equals(legacy.get("enabled"))&&clock.instant().isBefore(instant(legacy.get("expires_at"))))throw denied("Legacy workload source is still active");}
            return new long[]{0,0};
        }var h=heads.getFirst();
        if(replacement){var source=jdbc.queryForMap("SELECT status,ends_at FROM pbac_workload_source WHERE source_id=? FOR UPDATE",h.get("current_source_id"));if("ACTIVE".equals(source.get("status"))&&!expired(instant(source.get("ends_at")),clock.instant()))throw denied("An active source cannot be replaced");}
        return new long[]{((Number)h.get("revision")).longValue(),((Number)h.get("current_generation")).longValue()};
    }
    private Stored load(String id){requireUuid(id);var matches=jdbc.queryForList("SELECT * FROM pbac_workload_source_proposal WHERE proposal_id=? FOR SHARE",id);if(matches.size()!=1)throw denied("Workload proposal unavailable");var r=matches.getFirst();String raw=r.get("definition_document").toString(),ev=r.get("original_evidence").toString();
        // JSON storage may normalize whitespace, so compare canonical reserialization.
        var d=mapper.readValue(raw,Definition.class);var e=mapper.readValue(ev,PolicyProposalOriginalEvidence.Document.class);
        if(!sha(mapper.writeValueAsString(d)).equals(r.get("definition_sha256"))||!sha(mapper.writeValueAsString(e)).equals(r.get("evidence_sha256"))||!d.proof().definitionSha256().equals(JdbcWorkloadSourceStore.definitionSha256(d.proof(),d.grants())))throw denied("Immutable proposal proof mismatch");
        return new Stored(id,((Number)r.get("policy_epoch")).longValue(),((Number)r.get("proposer_id")).longValue(),instant(r.get("expires_at")),d,e);
    }
    private Proposal project(Stored s,String status){var d=s.definition();return new Proposal(s.id(),d.proof().sourceId(),d.proof().principalId(),d.headRevision(),s.epoch(),s.proposer(),d.proof().definitionSha256(),s.expiry(),status,d.grants().stream().map(g->new WorkloadSourceUseCase.Grant(g.scopeType(),g.scopeId(),g.action(),g.resourceType(),g.conditionDocument())).toList(),d.proof().startsAt(),d.proof().endsAt(),"PENDING".equals(status)&&s.proposer()!=current().subjectId()&&can(d,WorkloadSourceGovernance.APPROVE,releases.readActiveForExecution())?Set.of("approve"):Set.of());}
    private VerifiedCredentialContext.Snapshot current(){var a=VerifiedCredentialContext.current();if(a==null||a.kind()!=VerifiedCredentialContext.Kind.REQUEST||!"PLATFORM".equals(a.scopeType())||a.scopeId()!=null||a.tenantId()!=null)throw denied("Original platform authentication required");return a;}
    private <T>T owned(java.util.function.Supplier<T> action){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Governance must own transaction");try{return tx.execute(s->action.get());}catch(SecurityException ex){throw new AccessDeniedException("Workload source governance rejected",ex);}}
    private void commit(Runnable check){check.run();TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){check.run();}});}
    private LocalDateTime time(Instant value){return value == null ? null : LocalDateTime.ofInstant(value,zone);}
    private Instant instant(Object value){if(value == null)return null;if(value instanceof java.sql.Timestamp t)return t.toLocalDateTime().atZone(zone).toInstant();return ((LocalDateTime)value).atZone(zone).toInstant();}
    private static boolean expired(Instant end, Instant now){return end != null && !now.isBefore(end);}
    private static Instant min(Instant... values){return Arrays.stream(values).min(Instant::compareTo).orElseThrow();}
    private static String sha(String text){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    static void requireUuid(String id){try{if(!UUID.fromString(id).toString().equals(id))throw new IllegalArgumentException();}catch(IllegalArgumentException|NullPointerException invalid){throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"Invalid workload governance identifier");}}
    private static AccessDeniedException denied(String message){return new AccessDeniedException(message);}
}
