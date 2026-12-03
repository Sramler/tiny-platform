package com.tiny.platform.accesscontrol.spring.publication;

import com.tiny.platform.accesscontrol.application.pbac.PolicyPublication;
import com.tiny.platform.accesscontrol.adapter.web.api.PolicyPublicationUseCase;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;

/** Platform-only policy proposals. Caller-supplied authority evidence is never accepted. */
public final class JdbcPolicyPublicationService implements PolicyPublicationUseCase {
    private record Authority(PolicyPublication.Actor actor, Instant observedAt, Instant validUntil, com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot original, java.util.List<com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Proof> sourceProofs,Instant originalUntil) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Duration proposalLifetime;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final PolicyReleaseCodec codec = new PolicyReleaseCodec();
    private final PolicyProposalOriginalEvidence originalEvidence;
    private final com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence sourceFence;

    public JdbcPolicyPublicationService(com.tiny.platform.identityaccess.application.port.OriginalAuthenticationProof authenticationProof,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader sourceProofs,
            com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort risk, DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, OperationRegistry registry, Clock clock, ZoneId storedTimeZone,
            Duration proposalLifetime, Consumer<PbacExecutionService.AuditRecord> audit, tools.jackson.databind.ObjectMapper evidenceMapper) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource)); jdbc.setQueryTimeout(5);
        this.transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); transaction.setTimeout(10);
        this.releases = Objects.requireNonNull(releases); this.registry = Objects.requireNonNull(registry);
        this.clock = Objects.requireNonNull(clock); this.audit = Objects.requireNonNull(audit);
        Objects.requireNonNull(authenticationProof);
        this.proposalLifetime = Objects.requireNonNull(proposalLifetime);
        if (proposalLifetime.compareTo(Duration.ofMinutes(1)) < 0 || proposalLifetime.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalArgumentException("Policy proposal lifetime must be between one minute and one day");
        }
        originalEvidence=new PolicyProposalOriginalEvidence(dataSource,evidenceMapper,sourceProofs,authenticationProof,risk,registry);
        sourceFence=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(dataSource,storedTimeZone,clock);
    }

    private static final class AuditContext { long epoch; }

    private void recoveryCandidate(Authority authority,long epoch,String digest) {
        var roles=authority.sourceProofs().stream().map(com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Proof::effectiveRoleId).collect(java.util.stream.Collectors.toSet());
        PolicyRecoveryPublicationFence.check(jdbc,roles,epoch,digest,clock);
    }

    public Proposal propose(long expectedEpoch, String document) {
        return audited("policy-release.propose", "candidate", context -> propose(expectedEpoch, document, context));
    }
    private Proposal propose(long expectedEpoch, String document, AuditContext context) {
        long actor = requireActor(); requireOwnTransaction();
        if (document == null || document.length() > 1_048_576) { throw new IllegalArgumentException("Bounded policy document required"); }
        PolicyRelease candidate;
        try { candidate = codec.decode(document.getBytes(StandardCharsets.UTF_8)); }
        catch (tools.jackson.core.JacksonException invalid) { throw new IllegalArgumentException("Invalid policy document", invalid); }
        candidate.compileCandidate(registry, Set.of());
        releases.validateConfigurationCandidate(candidate);
        byte[] canonical = codec.encode(candidate);
        String digest = digest(canonical);
        String id = UUID.randomUUID().toString();
        return transaction.execute(status -> {
            PolicyRelease active = releases.readActiveForExecution(); context.epoch = active.epoch();
            if (active.epoch() != expectedEpoch) { throw new JdbcPolicyReleaseStore.PublicationConflictException(); }
            lockSources(List.of(actor), true);
            Authority authority = authority(actor, PolicyPublication.PROPOSE(registry));
            recoveryCandidate(authority,expectedEpoch,digest);
            var decision = authorize(() -> PolicyPublication.authorizeProposal(active, candidate, authority.actor(), registry, clock.instant()));
            audit("policy-release.propose", id, actor, active.epoch(), decision);
            Instant now = clock.instant();
            Instant proposalUntil=now.plus(proposalLifetime);
            if(authority.original().authenticationUntil().isBefore(proposalUntil))proposalUntil=authority.original().authenticationUntil();
            if(authority.original().authorityUntil().isBefore(proposalUntil))proposalUntil=authority.original().authorityUntil();
            if(authority.originalUntil().isBefore(proposalUntil))proposalUntil=authority.originalUntil();
            for(var proof:authority.sourceProofs())if(proof.endsAt().isBefore(proposalUntil))proposalUntil=proof.endsAt();
            var bundle=active.compile(registry,Set.of());
            var deps=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDependencies.applicable(authority.actor().request(),authority.actor().grants(),bundle.candidates(authority.actor().request()),bundle.platformConstraints());
            if(!deps.isEmpty()){var captured=authority.actor().independentRiskProvider().capture(new com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort.SubjectBinding(Long.toString(actor),PolicyPublication.PLATFORM));var riskUntil=captured.deadlineFor(deps);if(riskUntil.isBefore(proposalUntil))proposalUntil=riskUntil;}
            proposalUntil=authority.actor().independentRiskProvider().verifyOperation(authority.actor().request(),proposalUntil);
            if(!now.isBefore(proposalUntil))throw new AccessDeniedException("Original proposer evidence expired");
            Integer pending = jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_proposal WHERE proposed_by=? AND status='PENDING' AND expires_at>?",
                Integer.class, actor, utc(now));
            if (pending == null || pending >= 100) { throw new IllegalStateException("Pending policy proposal budget exceeded"); }
            jdbc.update("INSERT INTO pbac_policy_proposal (id,base_epoch,document,digest,proposed_by,status,created_at,expires_at) VALUES (?,?,?,?,?,'PENDING',?,?)",
                id, expectedEpoch, canonical, digest, actor, utc(now), utc(proposalUntil));
            originalEvidence.write(id,new PolicyProposalOriginalEvidence.Document(1,authority.original(),authority.sourceProofs()),now,proposalUntil);
            commitCheck(authority, () -> PolicyPublication.authorizeProposal(active, candidate, authority.actor(), registry, clock.instant()));
            return new Proposal(id, expectedEpoch, digest, actor, "PENDING", now.toString(), proposalUntil.toString(),
                new String(canonical, StandardCharsets.UTF_8), null, Set.of(), active.epoch());
        });
    }

    public ProposalPage list(int page, int size) {
        return audited("policy-release.read", "proposal-page", context -> list(page, size, context));
    }
    private ProposalPage list(int page, int size, AuditContext context) {
        long actor = requireActor(); requireOwnTransaction();
        if (page < 0 || page > 100_000 || size < 1 || size > 100) { throw new IllegalArgumentException("Bounded policy proposal page required"); }
        return transaction.execute(status -> {
            var active = releases.readActiveForExecution(); context.epoch = active.epoch(); lockSources(List.of(actor));
            var authority = authority(actor, PolicyPublication.READ(registry));
            var decision = authorize(() -> PolicyPublication.authorizeControlOperation(active, authority.actor(), PolicyPublication.READ(registry), registry, clock.instant()));
            audit("policy-release.read", "proposal-page", actor, active.epoch(), decision);
            var rows = jdbc.query("SELECT id,base_epoch,digest,proposed_by,status,created_at,expires_at,approved_epoch FROM pbac_policy_proposal ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ? FOR SHARE",
                (rs, row) -> proposal(rs, false).project(Set.of("view"), active.epoch()), size, (long) page * size);
            commitCheck(authority, () -> PolicyPublication.authorizeControlOperation(active, authority.actor(), PolicyPublication.READ(registry), registry, clock.instant()));
            var actions = canControl(active, actor, PolicyPublication.PROPOSE(registry)) ? Set.of("propose") : Set.<String>of();
            return new ProposalPage(rows, page, size, actions, active.epoch(), releases.configurationDocument());
        });
    }

    public Proposal detail(String id) {
        requireId(id);
        return audited("policy-release.read", id, context -> detail(id, context));
    }
    private Proposal detail(String id, AuditContext context) {
        return detail(id, context, false);
    }
    private Proposal detail(String id, AuditContext context, boolean approval) {
        requireId(id); long actor = requireActor(); requireOwnTransaction();
        return transaction.execute(status -> {
            var active = releases.readActiveForExecution(); context.epoch = active.epoch(); lockSources(List.of(actor));
            // Reject callers lacking approval authority before exposing proposal/version state.
            // Publication still locks and revalidates both original parties before commit.
            if (approval) {
                var approver = authority(actor, PolicyPublication.APPROVE(registry));
                authorize(() -> PolicyPublication.authorizeControlOperation(active, approver.actor(), PolicyPublication.APPROVE(registry), registry, clock.instant()));
                commitCheck(approver, () -> PolicyPublication.authorizeControlOperation(active, approver.actor(), PolicyPublication.APPROVE(registry), registry, clock.instant()));
            }
            var authority = authority(actor, PolicyPublication.READ(registry));
            var decision = authorize(() -> PolicyPublication.authorizeControlOperation(active, authority.actor(), PolicyPublication.READ(registry), registry, clock.instant()));
            audit("policy-release.read", id, actor, active.epoch(), decision);
            var result = projectDetail(load(id, false), actor, active);
            commitCheck(authority, () -> PolicyPublication.authorizeControlOperation(active, authority.actor(), PolicyPublication.READ(registry), registry, clock.instant()));
            return result;
        });
    }

    public void approve(String id, String reviewedDigest) {
        requireId(id);
        audited("policy-release.approve", id, context -> { approve(id, reviewedDigest, context); return null; });
    }
    private void approve(String id, String reviewedDigest, AuditContext context) {
        requireId(id); long actor = requireActor(); requireOwnTransaction();
        if (reviewedDigest == null || !reviewedDigest.matches("[a-f0-9]{64}")) { throw new IllegalArgumentException("Reviewed candidate digest required"); }
        // First read is authorized; its contents are reread and locked after the publication head lock.
        Proposal reviewed = detail(id, context, true); context.epoch = reviewed.policyEpoch();
        PolicyRelease candidate = codec.decode(reviewed.document().getBytes(StandardCharsets.UTF_8));
        try { releases.publishGoverned(reviewed.baseEpoch(), candidate, (epoch, candidateDigest) -> {
            Proposal current = load(id, true);
            if (!current.digest().equals(reviewedDigest) || !current.digest().equals(candidateDigest)
                    || current.baseEpoch() != epoch || !"PENDING".equals(current.status())) {
                throw new AccessDeniedException("Policy approval does not match a pending candidate");
            }
            Instant now = clock.instant();
            Instant expiry = Instant.parse(current.expiresAt());
            if (now.isBefore(Instant.parse(current.createdAt())) || !now.isBefore(expiry)) {
                throw new AccessDeniedException("Policy proposal expired or clock regressed");
            }
            lockSources(List.of(current.proposedBy(), actor), true);
            Authority proposer = authority(current.proposedBy(), PolicyPublication.PROPOSE(registry),originalEvidence.read(id,current.proposedBy()));
            Authority approver = authority(actor, PolicyPublication.APPROVE(registry));
            recoveryCandidate(proposer,epoch,candidateDigest);
            recoveryCandidate(approver,epoch,candidateDigest);
            Instant validUntil = proposer.validUntil().isBefore(approver.validUntil()) ? proposer.validUntil() : approver.validUntil();
            if (expiry.isBefore(validUntil)) { validUntil = expiry; }
            var evidence = new PolicyPublication.Evidence(current.digest(), epoch, proposer.actor(), approver.actor(), now, validUntil);
            var active = releases.readActiveForExecution();
            authorize(() -> { PolicyPublication.authorize(active, candidate, candidateDigest, evidence, registry, clock.instant()); return Boolean.TRUE; });
            var decision = authorize(() -> PolicyPublication.authorizeControlOperation(active, approver.actor(), PolicyPublication.APPROVE(registry), registry, clock.instant()));
            audit("policy-release.approve", id, actor, epoch, decision);
            if (jdbc.update("UPDATE pbac_policy_proposal SET status='APPLIED',approved_by=?,approved_epoch=?,approved_at=? WHERE id=? AND status='PENDING'",
                    actor, candidate.epoch(), utc(now), id) != 1) { throw new IllegalStateException("Policy proposal changed during approval"); }
            return evidence;
        }, clock); } catch (SecurityException denied) {
            throw new AccessDeniedException("Policy publication authority expired or changed", denied);
        }
    }

    /** Persist rejection after the owning transaction has rolled back. Epoch zero means no policy was observed. */
    private <T> T audited(String point, String id, java.util.function.Function<AuditContext, T> operation) {
        var context = new AuditContext();
        Long actor = CurrentSubjectIdentity.resolveUserId(SecurityContextHolder.getContext().getAuthentication());
        try { return operation.apply(context); }
        catch (JdbcPolicyReleaseStore.PublicationConflictException conflict) { throw new PublicationConflict(conflict); }
        catch (AccessDeniedException|com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected|com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required denied) {
            audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point, id),
                actor == null ? "unresolved" : actor.toString(), PolicyPublication.PLATFORM,
                new PolicyModel.Decision(PolicyModel.Outcome.DENY, "POLICY_CONTROL_REJECTED", Set.of(), Set.of(), Set.of()),
                context.epoch, clock.instant()));
            throw denied;
        }
    }

    private Proposal load(String id, boolean write) {
        var rows = jdbc.query("SELECT * FROM pbac_policy_proposal WHERE id=?" + (write ? " FOR UPDATE" : " FOR SHARE"),
            (rs, row) -> proposal(rs, true), id);
        if (rows.size() != 1) { throw new AccessDeniedException("Policy proposal unavailable"); }
        return rows.getFirst();
    }

    private Proposal proposal(java.sql.ResultSet rs, boolean document) throws java.sql.SQLException {
        byte[] bytes = document ? rs.getBytes("document") : null;
        if (document && !digest(bytes).equals(rs.getString("digest"))) { throw new IllegalStateException("Policy proposal digest mismatch"); }
        return new Proposal(rs.getString("id"), rs.getLong("base_epoch"), rs.getString("digest"), rs.getLong("proposed_by"),
            rs.getString("status"), rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC).toString(),
            rs.getObject("expires_at", LocalDateTime.class).toInstant(ZoneOffset.UTC).toString(),
            document ? new String(bytes, StandardCharsets.UTF_8) : null, rs.getObject("approved_epoch", Long.class), Set.of(), 0);
    }

    private boolean canControl(PolicyRelease active, long actor, String action) {
        try {
            var authority = authority(actor, action);
            PolicyPublication.authorizeControlOperation(active, authority.actor(), action, registry, clock.instant());
            return true;
        } catch (com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required needsVerification) { return true; } catch (SecurityException|AccessDeniedException denied) { return false; }
    }

    private Proposal projectDetail(Proposal proposal, long actor, PolicyRelease active) {
        Set<String> actions = new HashSet<>(Set.of("view"));
        Instant now = clock.instant();
        if ("PENDING".equals(proposal.status()) && proposal.baseEpoch() == active.epoch() && actor != proposal.proposedBy()
                && !now.isBefore(Instant.parse(proposal.createdAt())) && now.isBefore(Instant.parse(proposal.expiresAt()))) {
            try {
            lockSources(List.of(proposal.proposedBy(), actor));
            var proposer = authority(proposal.proposedBy(), PolicyPublication.PROPOSE(registry),originalEvidence.read(proposal.id(),proposal.proposedBy()));
            var approver = authority(actor, PolicyPublication.APPROVE(registry));
            Instant deadline = proposer.validUntil().isBefore(approver.validUntil()) ? proposer.validUntil() : approver.validUntil();
            Instant expiry = Instant.parse(proposal.expiresAt());
            if (expiry.isBefore(deadline)) { deadline = expiry; }
            var evidence = new PolicyPublication.Evidence(proposal.digest(), active.epoch(), proposer.actor(), approver.actor(), now, deadline);
            try {
                PolicyPublication.authorize(active, codec.decode(proposal.document().getBytes(StandardCharsets.UTF_8)),
                    proposal.digest(), evidence, registry, clock.instant());
                actions.add("approve");
            } catch (com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required needsVerification) { actions.add("approve"); } catch (SecurityException denied) { /* A denied control action is omitted from the advisory projection. */ }
            }catch(AccessDeniedException|com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected rejected){ /* Current read survives, stale approval is omitted. */ }
        }
        return proposal.project(actions, active.epoch());
    }

    private void lockSources(List<Long> actors) {
        lockSources(actors, false);
    }
    private void lockSources(List<Long> actors, boolean exclusiveIdentity) {
        // The same current closure lock protocol is used by native authorization.
        // It is only a source fence; authority() still verifies each party's own
        // original credential and immutable source lineage, followed by the PDP.
        try { sourceFence.lockSourceRows(actors); }
        catch (com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected changed) {
            throw new AccessDeniedException("Policy publication sources changed; retry required", changed);
        }
        for (long actor : actors.stream().distinct().sorted().toList()) {
            // Writes retain the stable actor anchor. Read-only projections use
            // shared locks, including when they inspect the independent proposer;
            // otherwise two readers can each hold their own actor exclusively.
            jdbc.queryForList("SELECT id FROM `user` WHERE id=? " + (exclusiveIdentity ? "FOR UPDATE" : "FOR SHARE"), Long.class, actor);
            jdbc.queryForList("SELECT user_id FROM platform_user_profile WHERE user_id=? FOR SHARE", Long.class, actor);
        }
    }

    private static com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt currentOperationReceipt(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot original,String action){var value=com.tiny.platform.accesscontrol.application.pbac.OperationVerification.evidence(original.scopeType()+":"+original.scopeId()+":"+action);return value instanceof com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt receipt&&com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.sameAuthentication(receipt.original(),original)?receipt:null;}
    private Authority authority(long actor,String action) {
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        if(original==null||original.kind()!=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST||original.subjectId()!=actor||!"PLATFORM".equals(original.scopeType())||original.scopeId()!=null||original.tenantId()!=null)throw new AccessDeniedException("Current original platform request proof required");
        return authority(actor,action,original,null,currentOperationReceipt(original,action));
    }
    private Authority authority(long actor,String action,PolicyProposalOriginalEvidence.Document persisted) {
        if(persisted.original().subjectId()!=actor)throw new AccessDeniedException("Independent proposer identity mismatch");
        try{return authority(actor,action,persisted.original(),persisted.sources(),persisted.operationReceipt());}catch(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected rejected){throw new AccessDeniedException("Persisted original proposer credential revoked or expired",rejected);}
    }
    private Authority authority(long actor,String action,com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot original,List<com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Proof> persisted,com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt receipt) {
        Instant now=clock.instant();
        var held=originalEvidence.current(original,action,now);
        var sources=held.sources();
        if(persisted!=null){if(persisted.isEmpty()||!sources.containsAll(persisted))throw new AccessDeniedException("Original proposer source lineage/condition/validity revoked or changed");sources=persisted;}
        if(sources.isEmpty())throw new AccessDeniedException("Current native publication source required");
        Instant originalUntil = held.validUntil();
        var current=sources.stream().map(proof->new PolicyModel.Grant("original:"+proof.assignmentId()+":"+proof.effectiveRoleId()+":"+proof.permissionId(),"original-assignment:"+proof.assignmentId(),Long.toString(actor),PolicyPublication.PLATFORM,action,PolicyPublication.RESOURCE,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(proof.conditionDocument()),proof.startsAt(),proof.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(proof.authorizationDocument()))).toList();
        // The locked original credential and sources define validity, not an artificial transaction window.
        Instant deadline=originalUntil;
        if(original.authenticationUntil().isBefore(deadline))deadline=original.authenticationUntil();
        if(original.authorityUntil().isBefore(deadline))deadline=original.authorityUntil();
        for(var proof:sources)if(proof.endsAt().isBefore(deadline))deadline=proof.endsAt();
        if(!now.isBefore(deadline))throw new AccessDeniedException("Original publication authority expired");
        var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(Long.toString(actor)));
        var request=new PolicyModel.Request(Long.toString(actor),PolicyPublication.PLATFORM,PolicyPublication.PLATFORM,action,PolicyPublication.RESOURCE,true,facts,now);
        return new Authority(new PolicyPublication.Actor(request,current,originalEvidence.independentRisk(original,receipt,persisted!=null)),now,deadline,original,List.copyOf(sources),originalUntil);
    }

    private void commitCheck(Authority authority, Runnable authorization) {
        Runnable check = () -> {
            if (clock.instant().isBefore(authority.observedAt()) || !clock.instant().isBefore(authority.validUntil())) {
                throw new AccessDeniedException("Policy control authority expired before commit");
            }
            authorize(() -> { authorization.run(); return Boolean.TRUE; });
        };
        check.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { check.run(); }
        });
    }
    private void audit(String point, String id, long actor, long epoch, PolicyModel.Decision decision) {
        audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point, id), Long.toString(actor),
            PolicyPublication.PLATFORM, decision, epoch, clock.instant()));
    }
    private static <T> T authorize(java.util.function.Supplier<T> operation) {
        try { return operation.get(); } catch (SecurityException denied) { throw new AccessDeniedException("Current policy control authority required", denied); }
    }
    private static long requireActor() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        Long actor = CurrentSubjectIdentity.resolveUserId(authentication);
        if (authentication == null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken
                || actor == null || actor <= 0 || !"PLATFORM".equals(TenantContext.getActiveScopeType())
                || TenantContext.getActiveScopeId() != null || TenantContext.getActiveTenantId() != null
                || ActiveTenantResponseSupport.resolveActiveTenantId(authentication) != null) {
            throw new AccessDeniedException("Authenticated platform scope required");
        }
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        if(original==null||original.kind()!=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST||original.subjectId()!=actor||!"PLATFORM".equals(original.scopeType())||original.tenantId()!=null||original.scopeId()!=null)throw new AccessDeniedException("Verified original platform request required");
        return actor;
    }
    private static void requireOwnTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) { throw new IllegalStateException("Policy control operation must own its transaction"); }
    }
    private static void requireId(String id) {
        if (id == null || !id.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")) {
            throw new IllegalArgumentException("Canonical policy proposal identity required");
        }
    }
    private static LocalDateTime utc(Instant instant) { return LocalDateTime.ofInstant(instant, ZoneOffset.UTC); }
    private static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
}
