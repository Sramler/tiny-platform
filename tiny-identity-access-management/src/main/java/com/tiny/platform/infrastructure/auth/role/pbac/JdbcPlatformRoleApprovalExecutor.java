package com.tiny.platform.infrastructure.auth.role.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentRequestAuthorization;
import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.Function;
import com.tiny.platform.accesscontrol.application.pbac.QueryAuthorization;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Transactional object PEP. The release and database facts remain locked until the owning commit. */
public final class JdbcPlatformRoleApprovalExecutor implements RoleAssignmentRequestAuthorization {
    private static final int MAX_LOCK_ROWS = 10000;
    private static final PolicyModel.Scope PLATFORM = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform");
    private final ThreadLocal<QueryAuthorization> activeQuery = new ThreadLocal<>();
    private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final PlatformRoleGrantReader grants;
    private final com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence sources;
    private final Clock clock;
    private final java.time.ZoneId storedTimeZone;
    private final java.time.Duration recentAuthenticationAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final PlatformRoleApprovalMutationAudit mutationAudit;
    private final List<RoleAssignmentEffects.WorkflowCandidateRoles> candidateRoles;

    public JdbcPlatformRoleApprovalExecutor(DataSource source, JdbcPolicyReleaseStore releases, com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,
            PlatformRoleGrantReader grants, Clock clock, java.time.ZoneId storedTimeZone, java.time.Duration recentAuthenticationAge, Consumer<PbacExecutionService.AuditRecord> audit,
            PlatformRoleApprovalMutationAudit mutationAudit) {
        this(source, releases, registry, grants, clock, storedTimeZone, recentAuthenticationAge, audit, mutationAudit, List.of());
    }

    JdbcPlatformRoleApprovalExecutor(DataSource source, JdbcPolicyReleaseStore releases, OperationRegistry registry,
            PlatformRoleGrantReader grants, Clock clock, java.time.ZoneId storedTimeZone, java.time.Duration recentAuthenticationAge,
            Consumer<PbacExecutionService.AuditRecord> audit, PlatformRoleApprovalMutationAudit mutationAudit,
            List<RoleAssignmentEffects.WorkflowCandidateRoles> candidateRoles) {
        this.candidateRoles = List.copyOf(candidateRoles);
        this.registry = Objects.requireNonNull(registry);
        this.source = Objects.requireNonNull(source); this.releases = Objects.requireNonNull(releases);
        this.grants = Objects.requireNonNull(grants); this.clock = Objects.requireNonNull(clock);
        this.storedTimeZone=Objects.requireNonNull(storedTimeZone);
        this.sources = new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,Objects.requireNonNull(storedTimeZone),clock);
        this.recentAuthenticationAge = Objects.requireNonNull(recentAuthenticationAge);
        if (recentAuthenticationAge.isNegative() || recentAuthenticationAge.isZero()) {
            throw new IllegalArgumentException("Positive recent authentication age required");
        }
        this.audit = Objects.requireNonNull(audit); this.mutationAudit = Objects.requireNonNull(mutationAudit); this.jdbc = new JdbcTemplate(source); jdbc.setQueryTimeout(5);
    }

    @Override public <T> T execute(PbacExecutionService.Invocation invocation, Supplier<T> operation) {
        return execute(invocation,null,operation);
    }

    @Override public <T> T execute(PbacExecutionService.Invocation invocation, String activationReviewDigest, Supplier<T> operation) {
        registry.requireExecutionPoint(invocation.executionPoint());
        if (!Set.of("role-approval.approve", "role-approval.reject", "role-approval.cancel").contains(invocation.executionPoint())) {
            throw new AccessDeniedException("Delegation requires an owning approval operation");
        }
        requireTransaction();
        Long actor = requireActor();
        var release = releases.readActiveForExecution();
        return withCurrentSources(actor,invocation.executionPoint(),()->executeHeld(invocation,activationReviewDigest,operation,actor,release));
    }

    private <T>T executeHeld(PbacExecutionService.Invocation invocation,String activationReviewDigest,Supplier<T> operation,long actor,com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease release) {
        if (!invocation.resourceId().matches("[1-9][0-9]{0,18}")) { throw new AccessDeniedException("Canonical approval identity required"); }
        long id;
        try { id = Long.parseLong(invocation.resourceId()); }
        catch (NumberFormatException invalid) { throw new AccessDeniedException("Invalid approval identity"); }
        var approval = jdbc.queryForMap("SELECT * FROM platform_role_assignment_request WHERE id=? FOR UPDATE", id);
        Instant requestedEndTime=storedExpiry(approval.get("requested_end_time"));
        if("role-approval.approve".equals(invocation.executionPoint()))requireExpiry(Objects.toString(approval.get("action_type")),requestedEndTime);
        boolean ownRequest = actor == number(approval, "requested_by");
        long target = number(approval, "target_user_id");
        if (ownRequest && Set.of("role-approval.approve", "role-approval.reject").contains(invocation.executionPoint()))
            throw new AccessDeniedException("申请人不能审批自己的申请，请使用撤销操作");
        if (isBeneficiary(actor, approval) && "role-approval.approve".equals(invocation.executionPoint()))
            throw new AccessDeniedException("被授权人不能批准自己的角色分配申请");
        if (!ownRequest && "role-approval.cancel".equals(invocation.executionPoint()))
            throw new AccessDeniedException("仅申请人可撤销申请");
        ManagedGovernanceRoles.rejectOrdinaryMutation(jdbc,number(approval, "role_id"));
        // Stable sorted anchors serialize concurrent role writers even for a user with zero grants.
        lockTarget(target);
        var approved = new LinkedHashMap<PbacExecutionService.Invocation, PbacExecutionService.Snapshot>();
        var bundle = release.compile(registry, Set.of());
        PbacExecutionService.SnapshotSource snapshots = requested -> {
            var metadata = registry.requireExecutionPoint(requested.executionPoint());
            String expectedId = requested.executionPoint().startsWith("role-approval.")
                ? invocation.resourceId() : Long.toString(number(approval, "role_id"));
            if (!expectedId.equals(requested.resourceId())) { throw new AccessDeniedException("Execution object mismatch"); }
            Instant now = clock.instant();
            var recency = recentAuthentication(now);
            boolean enabled = subjectEnabled(actor);
            var role = jdbc.queryForMap("SELECT CAST(enabled AS SIGNED) enabled,role_level,tenant_id FROM `role` WHERE id=? FOR SHARE",
                number(approval, "role_id"));
            if (role.get("tenant_id") != null || !"PLATFORM".equals(role.get("role_level"))) {
                throw new AccessDeniedException("Approval role outside platform boundary");
            }
            var facts = new java.util.HashMap<>(Map.<PolicyModel.Attribute, PolicyModel.Value>of(
                (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(Long.toString(actor)),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")), new PolicyModel.Text(Long.toString(number(approval, "requested_by"))),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")), new PolicyModel.Text(Long.toString(target)),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")), new PolicyModel.Text(Objects.toString(approval.get("status"))),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")), new PolicyModel.Flag(flag(role, "enabled")),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")), new PolicyModel.Text(Long.toString(number(approval, "role_id"))),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")), new PolicyModel.Text(Objects.toString(approval.get("action_type"))),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")), new PolicyModel.Flag(subjectEnabled(target))));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")), new PolicyModel.Text(recency.state().name()));
            if (approval.get("reviewed_by") instanceof Number reviewer && reviewer.longValue() > 0) {
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"reviewedBy")), new PolicyModel.Text(Long.toString(reviewer.longValue())));
            }
            var current = grants.read(actor, metadata.action(), now).stream().map(g -> {
                if (!metadata.action().equals(g.action())) { throw new IllegalStateException("Grant action mismatch"); }
                return new PolicyModel.Grant("assignment:" + g.assignmentId() + ":role:" + g.effectiveRoleId()
                    + ":permission:" + g.permissionId(), "role-assignment:" + g.assignmentId(), Long.toString(actor),
                    PLATFORM, g.action(), metadata.resourceType(), com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()), g.startsAt(), g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()));
            }).toList();
            Instant validUntil = freshnessExpiry(now, recency, Long.toString(actor), metadata.action(), metadata.resourceType(), current, release);
            if (!now.isBefore(validUntil)) {
                var decision = new PolicyModel.Decision(PolicyModel.Outcome.DENY,
                    current.isEmpty() ? "NO_COMPLETE_AUTHORIZATION" : "AUTHORIZATION_EXPIRED",
                    Set.of(), Set.of(), Set.of());
                audit.accept(new PbacExecutionService.AuditRecord(requested, Long.toString(actor),
                    PLATFORM, decision, release.epoch(), now));
                throw new PbacExecutionService.AuthorizationRejected(decision);
            }
            var snapshot = new PbacExecutionService.Snapshot(requested.resourceId(), new PolicyModel.Request(
                Long.toString(actor), PLATFORM, PLATFORM, metadata.action(), metadata.resourceType(), enabled, facts, now),
                current, bundle, release.epoch(), now, validUntil);
            approved.put(requested, snapshot); return snapshot;
        };
        var pep = new PbacExecutionService(registry, snapshots, clock, audit, Map.of());
        Supplier<T> auditedOperation = () -> mutationAudit.execute(invocation, release.epoch(), target,
            number(approval, "role_id"), id, Objects.toString(approval.get("action_type")), operation);
        T result = pep.execute(invocation, () -> {
            if (!"role-approval.approve".equals(invocation.executionPoint())) { return auditedOperation.get(); }
            String action = Objects.toString(approval.get("action_type"));
            String point = switch (action) {
                case "GRANT" -> "role-delegation.grant";
                case "REVOKE" -> "role-delegation.revoke";
                default -> throw new AccessDeniedException("Unsupported role assignment action");
            };
            return pep.execute(new PbacExecutionService.Invocation(point, Long.toString(number(approval, "role_id"))), () -> {
                if("GRANT".equals(action))reviewAssignment(release,target,number(approval,"role_id"),activationReviewDigest,requestedEndTime);
                return auditedOperation.get();
            });
        });
        registerCommitChecks(approved);
        if("role-approval.approve".equals(invocation.executionPoint()))registerExpiry(Objects.toString(approval.get("action_type")),requestedEndTime);
        return result;
    }

    @Override public void precheck(Proposal proposal, Runnable validation) {
        Objects.requireNonNull(validation);
        authorizeProposal(proposal,"role-approval.precheck",()->{validation.run();return null;},false);
    }
    @Override public <T> T submit(Proposal proposal, Supplier<T> operation) {
        return authorizeProposal(proposal,"role-approval.submit",operation,true);
    }
    private <T> T authorizeProposal(Proposal proposal,String point,Supplier<T> operation,boolean mutation) {
        Objects.requireNonNull(proposal); Objects.requireNonNull(operation); requireTransaction();
        requireExpiry(proposal.actionType(),proposal.requestedEndTime());
        long actor = requireActor();
        var release = releases.readActiveForExecution();
        return withCurrentSources(actor,point,()->authorizeProposalHeld(proposal,point,operation,mutation,actor,release));
    }
    private <T>T authorizeProposalHeld(Proposal proposal,String point,Supplier<T> operation,boolean mutation,long actor,com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease release) {
        ManagedGovernanceRoles.rejectOrdinaryMutation(jdbc,proposal.roleId());
        lockTarget(proposal.targetUserId());
        var invocation = new PbacExecutionService.Invocation(point,
            "proposal:" + proposal.targetUserId() + ":" + proposal.roleId() + ":" + proposal.actionType()
                + (proposal.targetAssignmentId()==null?"":":assignment:"+proposal.targetAssignmentId()+":revision:"+proposal.targetAssignmentRevision()));
        var metadata = registry.requireExecutionPoint(invocation.executionPoint());
        var bundle = release.compile(registry, Set.of());
        var approved = new LinkedHashMap<PbacExecutionService.Invocation, PbacExecutionService.Snapshot>();
        PbacExecutionService.SnapshotSource snapshots = requested -> {
            if (!requested.equals(invocation)) { throw new AccessDeniedException("Proposal execution binding mismatch"); }
            var role = jdbc.queryForMap("SELECT CAST(enabled AS SIGNED) enabled,role_level,tenant_id FROM `role` WHERE id=? FOR SHARE", proposal.roleId());
            if (role.get("tenant_id") != null || !"PLATFORM".equals(role.get("role_level"))) {
                throw new AccessDeniedException("Proposed role outside platform boundary");
            }
            Instant now = clock.instant();
            var recency = recentAuthentication(now);
            var facts = Map.<PolicyModel.Attribute, PolicyModel.Value>of(
                (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(Long.toString(actor)),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")), new PolicyModel.Text(Long.toString(actor)),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")), new PolicyModel.Text(Long.toString(proposal.targetUserId())),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")), new PolicyModel.Text("PROPOSED"),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")), new PolicyModel.Flag(flag(role, "enabled")),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")), new PolicyModel.Text(Long.toString(proposal.roleId())),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")), new PolicyModel.Text(proposal.actionType()),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")), new PolicyModel.Flag(subjectEnabled(proposal.targetUserId())),
                (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")), new PolicyModel.Text(recency.state().name()));
            var current = grants.read(actor, metadata.action(), now).stream().map(g -> {
                if (!metadata.action().equals(g.action())) { throw new IllegalStateException("Grant action mismatch"); }
                return new PolicyModel.Grant("assignment:" + g.assignmentId() + ":role:" + g.effectiveRoleId()
                    + ":permission:" + g.permissionId(), "role-assignment:" + g.assignmentId(), Long.toString(actor),
                    PLATFORM, g.action(), metadata.resourceType(), com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()), g.startsAt(), g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()));
            }).toList();
            Instant validUntil = freshnessExpiry(now, recency, Long.toString(actor), metadata.action(), metadata.resourceType(), current, release);
            if (!now.isBefore(validUntil)) {
                var decision = new PolicyModel.Decision(PolicyModel.Outcome.DENY,
                    current.isEmpty() ? "NO_COMPLETE_AUTHORIZATION" : "AUTHORIZATION_EXPIRED",
                    Set.of(), Set.of(), Set.of());
                audit.accept(new PbacExecutionService.AuditRecord(requested, Long.toString(actor),
                    PLATFORM, decision, release.epoch(), now));
                throw new PbacExecutionService.AuthorizationRejected(decision);
            }
            var snapshot = new PbacExecutionService.Snapshot(requested.resourceId(), new PolicyModel.Request(
                Long.toString(actor), PLATFORM, PLATFORM, metadata.action(), metadata.resourceType(),
                subjectEnabled(actor), facts, now),
                current, bundle, release.epoch(), now, validUntil);
            approved.put(requested, snapshot); return snapshot;
        };
        T result = new PbacExecutionService(registry, snapshots, clock, audit, Map.of())
            .execute(invocation, () -> {
                if(!mutation) {
                    // Read-only business validation precedes the effect report: an already-held or
                    // ineligible role must not become a candidate merely because it needs review.
                    T prepared=operation.get();
                    if("GRANT".equals(proposal.actionType()))reviewAssignment(release,proposal.targetUserId(),proposal.roleId(),proposal.activationReviewDigest(),proposal.requestedEndTime());
                    return prepared;
                }
                if("GRANT".equals(proposal.actionType()))reviewAssignment(release,proposal.targetUserId(),proposal.roleId(),proposal.activationReviewDigest(),proposal.requestedEndTime());
                return mutationAudit.execute(invocation, release.epoch(), proposal.targetUserId(),
                    proposal.roleId(), null, proposal.actionType(), operation);
            });
        registerCommitChecks(approved); registerExpiry(proposal.actionType(),proposal.requestedEndTime()); return result;
    }

    void reviewAssignment(com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease release,long target,long role,String digest) {
        reviewAssignment(release,target,role,digest,null);
    }
    void reviewAssignment(com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease release,long target,long role,String digest,Instant requestedEndTime) {
        var uses = candidateRoles.stream().flatMap(provider -> provider.platformRole(role).stream()).toList();
        if (uses.size() > 1) throw new AccessDeniedException("Ambiguous workflow candidate role");
        if (uses.size() == 1) {
            RoleAssignmentEffects.requireConfirmed(
                com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcRoleAssignmentEffects.assessPlatformCandidate(
                    jdbc, registry, release, target, PLATFORM, role, requestedEndTime, uses.getFirst()), digest);
            return;
        }
        var report=requestedEndTime==null
            ? com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcRoleAssignmentEffects.assess(jdbc,registry,release,target,PLATFORM,List.of(role))
            : com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcRoleAssignmentEffects.assess(jdbc,registry,release,target,PLATFORM,List.of(role),requestedEndTime);
        com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects.requireConfirmed(report,digest);
    }

    private Instant storedExpiry(Object value) {
        if(value==null)return null;
        java.time.LocalDateTime local=value instanceof java.sql.Timestamp timestamp?timestamp.toLocalDateTime()
            : value instanceof java.time.LocalDateTime date?date:null;
        if(local==null)throw new AccessDeniedException("Invalid persisted assignment expiry");
        return local.atZone(storedTimeZone).toInstant();
    }
    private void requireExpiry(String action,Instant end) {
        if(end!=null && (!"GRANT".equals(action) || end.getNano()!=0 || !clock.instant().isBefore(end)))
            throw new AccessDeniedException("Requested assignment expiry is invalid or elapsed");
    }
    private void registerExpiry(String action,Instant end) {
        if(end!=null)TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){requireExpiry(action,end);}
        });
    }

    private Long requireActor() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
            || authentication instanceof AnonymousAuthenticationToken || !TenantContext.isPlatformScope()
            || CurrentActorResolver.resolveActiveTenantId(authentication) != null) {
            throw new AccessDeniedException("Authenticated platform scope required");
        }
        Long actor = CurrentActorResolver.resolveUserId(authentication);
        if (actor == null || actor <= 0) { throw new AccessDeniedException("Current subject identity required"); }
        return actor;
    }

    private <T>T withCurrentSources(long actor,String point,Supplier<T> operation) {
        try { return sources.execute(actor,registry.requireExecutionPoint(point).action(),held->operation.get()); }
        catch(com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Current platform approval authority required",denied);
        }
    }
    private void lockTarget(long target) {
        // The source fence already protects the actor. Serialize only the actual recipient's
        // role writers, including the empty-assignment key range, through this command's commit.
        boundedLock("SELECT id FROM `user` WHERE id=? FOR UPDATE",target);
        boundedLock("SELECT user_id FROM platform_user_profile WHERE user_id=? FOR SHARE",target);
        boundedLock("SELECT id FROM role_assignment WHERE principal_type='USER' AND scope_type='PLATFORM' "
            + "AND tenant_id IS NULL AND scope_id IS NULL AND principal_id=? FOR SHARE",target);
    }

    @Override public <T> T query(PbacExecutionService.Invocation invocation, Function<QueryAuthorization, T> operation) {
        Objects.requireNonNull(operation); requireTransaction();
        long actor = requireActor();
        if (!Set.of("role-approval.list", "role-approval.detail").contains(invocation.executionPoint())) {
            throw new IllegalArgumentException("Query execution point required");
        }
        if (invocation.executionPoint().equals("role-approval.list") ? !invocation.resourceId().equals("platform")
            : !invocation.resourceId().matches("[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException("Canonical query identity required");
        }
        if (invocation.executionPoint().equals("role-approval.detail")) { Long.parseLong(invocation.resourceId()); }
        var release = releases.readActiveForExecution();
        try {
            return sources.execute(actor, registry.requireExecutionPoint(invocation.executionPoint()).action(),
                held -> queryHeld(invocation, operation, actor, release),
                denied -> queryRejection(invocation, actor, release.epoch(), "AUTHORIZATION_EXPIRED_BEFORE_COMMIT"));
        } catch (com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw queryRejection(invocation, actor, release.epoch(), "CURRENT_AUTHORIZATION_UNAVAILABLE");
        }
    }
    private <T>T queryHeld(PbacExecutionService.Invocation invocation,Function<QueryAuthorization,T> operation,long actor,com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease release) {
        var metadata = registry.requireExecutionPoint(invocation.executionPoint());
        release.compile(registry, Set.of());
        Instant now = clock.instant();
        var recency = recentAuthentication(now);
        if (!subjectEnabled(actor)) { rejectQuery(invocation, actor, release.epoch(), "SECURITY_BOUNDARY"); }
        var current = grants.read(actor, metadata.action(), now).stream().map(g -> {
            if (!metadata.action().equals(g.action())) { throw new IllegalStateException("Grant action mismatch"); }
            return new PolicyModel.Grant("assignment:" + g.assignmentId() + ":role:" + g.effectiveRoleId()
                + ":permission:" + g.permissionId(), "role-assignment:" + g.assignmentId(), Long.toString(actor),
                PLATFORM, g.action(), metadata.resourceType(), com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()), g.startsAt(), g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()));
        }).toList();
        boolean hasPolicy = com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(PLATFORM,metadata.action(),metadata.resourceType(),current,release.policies());
        if (current.isEmpty() || !hasPolicy) { rejectQuery(invocation, actor, release.epoch(), "NO_COMPLETE_AUTHORIZATION"); }
        Instant expires = freshnessExpiry(now, recency, Long.toString(actor), metadata.action(), metadata.resourceType(), current, release);
        for (var grant : current) { if (grant.endsAt().isBefore(expires)) { expires = grant.endsAt(); } }
        var context = new QueryAuthorization(invocation, new PolicyModel.Request(Long.toString(actor), PLATFORM, PLATFORM,
            metadata.action(), metadata.resourceType(), true,
            Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(Long.toString(actor)),
                (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")), new PolicyModel.Text(recency.state().name())), now), current, release, expires);
        // This audit authorizes filtered query execution, not unfiltered objects or per-row matches.
        audit.accept(new PbacExecutionService.AuditRecord(invocation, Long.toString(actor), PLATFORM,
            new PolicyModel.Decision(PolicyModel.Outcome.ALLOW, "QUERY_FILTER_REQUIRED", Set.of(), Set.of(), Set.of()), release.epoch(), now));
        Runnable check = () -> {
            Instant checkedAt = clock.instant();
            if (checkedAt.isBefore(context.request().now())) {
                rejectQuery(invocation, actor, release.epoch(), "AUTHORIZATION_CLOCK_REGRESSED");
            }
            if (!checkedAt.isBefore(context.validUntil())) {
                rejectQuery(invocation, actor, release.epoch(), "AUTHORIZATION_EXPIRED_BEFORE_COMMIT");
            }
        };
        check.run();
        QueryAuthorization previous = activeQuery.get();
        T result;
        activeQuery.set(context);
        try { result = operation.apply(context); }
        finally { if (previous == null) { activeQuery.remove(); } else { activeQuery.set(previous); } }
        check.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { check.run(); }
        });
        return result;
    }

    @Override public Map<Long, Set<String>> projectActions(QueryAuthorization context, List<Long> requestIds) {
        requireTransaction();
        if (context == null || context != activeQuery.get()) { throw new IllegalStateException("Active authorized query required"); }
        requestIds = List.copyOf(requestIds);
        if (requestIds.size() > 200 || requestIds.stream().anyMatch(id -> id <= 0)
            || new java.util.HashSet<>(requestIds).size() != requestIds.size()) {
            throw new IllegalArgumentException("Bounded unique request identities required");
        }
        if (requestIds.isEmpty()) { return Map.of(); }
        String placeholders = String.join(",", java.util.Collections.nCopies(requestIds.size(), "?"));
        // The page and source locks are already held. Do not wait on the additional profile row.
        var rows = jdbc.queryForList("SELECT STRAIGHT_JOIN req.*,CAST(r.enabled AS SIGNED) role_enabled,"
            + "COALESCE((u.enabled=1 AND u.account_non_expired=1 AND u.account_non_locked=1 AND u.credentials_non_expired=1 "
            + "AND BINARY p.status=BINARY 'ACTIVE'),FALSE) target_enabled "
            + "FROM platform_role_assignment_request req FORCE INDEX (PRIMARY) JOIN `role` r ON r.id=req.role_id "
            + "LEFT JOIN `user` u ON u.id=req.target_user_id LEFT JOIN platform_user_profile p ON p.user_id=u.id "
            + "WHERE r.tenant_id IS NULL AND BINARY r.role_level=BINARY 'PLATFORM' AND req.id IN ("
            + placeholders + ") ORDER BY req.id FOR SHARE NOWAIT", requestIds.toArray());
        var facts = rows.stream().map(row -> {
            var values = new java.util.HashMap<PolicyModel.Attribute, PolicyModel.Value>();
            values.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")), context.request().facts().get((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency"))));
            values.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(context.request().subjectId()));
            values.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")), new PolicyModel.Text(Long.toString(number(row, "requested_by"))));
            values.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")), new PolicyModel.Text(Long.toString(number(row, "target_user_id"))));
            values.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")), new PolicyModel.Text(Long.toString(number(row, "role_id"))));
            values.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")), new PolicyModel.Text(Objects.toString(row.get("status"))));
            values.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")), new PolicyModel.Text(Objects.toString(row.get("action_type"))));
            values.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")), new PolicyModel.Flag(flag(row, "role_enabled")));
            values.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")), new PolicyModel.Flag(flag(row, "target_enabled")));
            if (row.get("reviewed_by") instanceof Number reviewer && reviewer.longValue() > 0) {
                values.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"reviewedBy")), new PolicyModel.Text(Long.toString(reviewer.longValue())));
            }
            return Map.copyOf(values);
        }).toList();
        var outcomes = new LinkedHashMap<String, List<PolicyModel.Decision>>();
        for (String point : List.of("role-approval.approve", "role-approval.reject", "role-approval.cancel",
                                   "role-delegation.grant", "role-delegation.revoke")) {
            var metadata = registry.requireExecutionPoint(point);
            var current = grants.read(Long.parseLong(context.request().subjectId()), metadata.action(), context.request().now()).stream()
                .map(g -> new PolicyModel.Grant("assignment:" + g.assignmentId() + ":role:" + g.effectiveRoleId() + ":permission:" + g.permissionId(),
                    "role-assignment:" + g.assignmentId(), context.request().subjectId(), PLATFORM, g.action(), metadata.resourceType(),
                    com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()), g.startsAt(), g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            var requests = facts.stream().map(values -> new PolicyModel.Request(context.request().subjectId(), PLATFORM, PLATFORM,
                metadata.action(), metadata.resourceType(), true, values, context.request().now())).toList();
            outcomes.put(point, com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDecisions.evaluateBatch(requests, current, context.release().policies(),
                context.release().platformConstraints(), Set.of(), context.validUntil()));
        }
        var result = new LinkedHashMap<Long, Set<String>>();
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            var actions = new java.util.LinkedHashSet<String>();
            if ("PENDING".equals(row.get("status"))) {
                for (String verb : List.of("approve", "reject", "cancel")) {
                    boolean ownRequest = context.request().subjectId().equals(Long.toString(number(row, "requested_by")));
                    if (verb.equals("cancel") != ownRequest) continue;
                    boolean allowed = outcomes.get("role-approval." + verb).get(index).outcome() == PolicyModel.Outcome.ALLOW;
                    if (verb.equals("approve")) {
                        if (isBeneficiary(Long.parseLong(context.request().subjectId()), row)) continue;
                        Instant end=storedExpiry(row.get("requested_end_time"));
                        if(end!=null && (!"GRANT".equals(row.get("action_type")) || !clock.instant().isBefore(end)))continue;
                        String delegation = "GRANT".equals(row.get("action_type")) ? "grant" : "revoke";
                        allowed &= outcomes.get("role-delegation." + delegation).get(index).outcome() == PolicyModel.Outcome.ALLOW;
                    }
                    if (allowed) { actions.add(verb); }
                }
            }
            result.put(number(row, "id"), Set.copyOf(actions));
        }
        return Map.copyOf(result);
    }

    private static boolean isBeneficiary(long actor, Map<String, Object> request) {
        return actor == number(request, "target_user_id");
    }

    private com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.Evidence recentAuthentication(Instant now) {
        return com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.evaluate(
            SecurityContextHolder.getContext().getAuthentication(),
            com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,
            now, recentAuthenticationAge);
    }

    static Instant freshnessExpiry(Instant now, com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.Evidence evidence,
            String actor, String action, String resource, List<PolicyModel.Grant> grants, com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease release) {
        // Rows remain fenced through commit; elapsed transaction time is not an authentication expiry.
        Instant sourceUntil = grants.stream().map(PolicyModel.Grant::endsAt).min(Instant::compareTo).orElse(now);
        return com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(new PolicyModel.Request(actor,PLATFORM,PLATFORM,action,resource,true,Map.of(),now),grants,release.policies(),release.platformConstraints(),
            evidence.state()==com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),evidence.validUntil()):Map.of(),sourceUntil);
    }

    private void rejectQuery(PbacExecutionService.Invocation invocation, long actor, long epoch, String reason) {
        throw queryRejection(invocation, actor, epoch, reason);
    }

    private PbacExecutionService.AuthorizationRejected queryRejection(
            PbacExecutionService.Invocation invocation, long actor, long epoch, String reason) {
        var decision = new PolicyModel.Decision(PolicyModel.Outcome.DENY, reason, Set.of(), Set.of(), Set.of());
        audit.accept(new PbacExecutionService.AuditRecord(invocation, Long.toString(actor), PLATFORM, decision, epoch, clock.instant()));
        return new PbacExecutionService.AuthorizationRejected(decision);
    }

    private boolean subjectEnabled(long actor) {
        var rows = jdbc.queryForList("SELECT CAST(enabled AS SIGNED) enabled,CAST(account_non_expired AS SIGNED) account_non_expired,"
            + "CAST(account_non_locked AS SIGNED) account_non_locked,CAST(credentials_non_expired AS SIGNED) credentials_non_expired "
            + "FROM `user` WHERE id=? FOR SHARE", actor);
        if (rows.isEmpty()) { return false; }
        var identity = rows.getFirst();
        return flag(identity, "enabled") && flag(identity, "account_non_expired")
            && flag(identity, "account_non_locked") && flag(identity, "credentials_non_expired")
            && jdbc.queryForList("SELECT status FROM platform_user_profile WHERE user_id=? FOR SHARE",
                String.class, actor).stream().anyMatch("ACTIVE"::equals);
    }

    private void registerCommitChecks(Map<PbacExecutionService.Invocation, PbacExecutionService.Snapshot> approved) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                for (var entry : approved.entrySet()) {
                    var snapshot = entry.getValue();
                    var old = snapshot.request(); Instant now = clock.instant();
                    var current = new PolicyModel.Request(old.subjectId(), old.subjectScope(), old.resourceScope(),
                        old.action(), old.resourceType(), old.subjectEnabled(), old.facts(), now);
                    var decision = com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDecisions.evaluate(current, snapshot.grants(),
                        snapshot.bundle().candidates(current), snapshot.bundle().platformConstraints(), Set.of(), snapshot.validUntil());
                    // The original before-state remains protected; business changes are not reclassified as new input.
                    if (readOnly || now.isBefore(snapshot.observedAt()) || !now.isBefore(snapshot.validUntil()) || decision.outcome() != PolicyModel.Outcome.ALLOW) {
                        var rejected = new PolicyModel.Decision(PolicyModel.Outcome.DENY,
                            now.isBefore(snapshot.observedAt()) ? "AUTHORIZATION_CLOCK_REGRESSED" : "AUTHORIZATION_EXPIRED_BEFORE_COMMIT",
                            Set.of(), Set.of(), Set.of());
                        audit.accept(new PbacExecutionService.AuditRecord(entry.getKey(), old.subjectId(), old.subjectScope(),
                            rejected, snapshot.activeEpoch(), now));
                        throw new PbacExecutionService.AuthorizationRejected(rejected);
                    }
                }
            }
        });
    }

    private void boundedLock(String sql, Object... arguments) {
        if (jdbc.queryForList(sql, Long.class, arguments).size() > MAX_LOCK_ROWS) {
            throw new IllegalStateException("PBAC lock set exceeds acceptance budget");
        }
    }
    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Approval PEP requires an owning writable transaction");
        }
        var connection = DataSourceUtils.getConnection(source);
        try {
            if (!DataSourceUtils.isConnectionTransactional(connection, source)
                || connection.getTransactionIsolation() != Connection.TRANSACTION_REPEATABLE_READ) {
                throw new IllegalStateException("Approval facts require the same REPEATABLE_READ transaction");
            }
        } catch (java.sql.SQLException e) { throw new IllegalStateException("Cannot validate PBAC transaction", e); }
        finally { DataSourceUtils.releaseConnection(connection, source); }
    }
    private static long number(Map<String, Object> row, String key) {
        if (!(row.get(key) instanceof Number value) || value.longValue() <= 0) {
            throw new IllegalStateException("Required approval identity missing");
        }
        return value.longValue();
    }
    private static boolean flag(Map<String, Object> row, String key) {
        Object value = row.get(key);
        if (value instanceof Boolean flag) { return flag; }
        if (value instanceof Number number && (number.doubleValue() == 0 || number.doubleValue() == 1)) {
            return number.doubleValue() == 1;
        }
        throw new IllegalStateException("Required security flag missing");
    }
}
