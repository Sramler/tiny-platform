package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.identityaccess.application.service.RoleConstraintService;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Owns current membership authorization, quota, lifecycle and durable audit in one transaction. */
public final class JdbcTenantMembershipOperations {
    public record View(String membershipId,String userId,String tenantId,String status,String revision) {}
    public record Mutation(long actorId,long tenantId,PolicyModel.ScopeKind actorScope,Long actorScopeId,String action,View before,View after) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcTenantRoleGrantFence sources;
    private final JdbcPlatformRoleGrantFence platformSources;
    private final JdbcOriginalCredentialTransactionFence credentialFence;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final Clock clock;
    private final ZoneId zone;
    private final Duration recentAge;
    private final RoleConstraintService constraints;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    private final JdbcTenantMembershipDelegationFence delegations;

    public JdbcTenantMembershipOperations(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,Clock clock,ZoneId zone,Duration recentAge,RoleConstraintService constraints,
            Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        this(source, manager, releases, registry, clock, zone, recentAge, constraints, audit, mutations, null);
    }

    JdbcTenantMembershipOperations(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,Clock clock,ZoneId zone,Duration recentAge,RoleConstraintService constraints,
            Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations,
            JdbcTenantMembershipDelegationFence delegations) {
        this.delegations = delegations;
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);
        this.zone=Objects.requireNonNull(zone);this.recentAge=Objects.requireNonNull(recentAge);this.constraints=Objects.requireNonNull(constraints);
        this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);sources=new JdbcTenantRoleGrantFence(source,zone,clock);
        platformSources = new JdbcPlatformRoleGrantFence(source, zone, clock);
        credentialFence = new JdbcOriginalCredentialTransactionFence(source, clock, zone);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive proof lifetime required");
    }
    public record Selection(String membershipId,String expectedRevision){
        public Selection{
            if(membershipId==null||!membershipId.matches("[1-9][0-9]{0,18}")||expectedRevision==null||!expectedRevision.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical membership ID and revision required");
            try{Long.parseLong(membershipId);Long.parseLong(expectedRevision);}catch(NumberFormatException invalid){throw new IllegalArgumentException("Membership selection exceeds range",invalid);}
        }
    }
    public List<View> changeMany(String verb,List<Selection> selections){
        if(!Set.of("suspend","resume","remove").contains(verb)||selections==null||selections.isEmpty()||selections.size()>50)throw new IllegalArgumentException("Explicit bounded membership batch required");
        var stable=List.copyOf(selections);if(stable.stream().map(Selection::membershipId).distinct().count()!=stable.size())throw new IllegalArgumentException("Duplicate membership selection");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Membership batch must own transaction");
        return transaction.execute(tx->stable.stream().sorted(Comparator.comparingLong(value->Long.parseLong(value.membershipId()))).map(value->execute(Long.parseLong(value.membershipId()),verb,value.expectedRevision(),true)).toList());
    }
    public View join(long userId) {
        return execute(userId, "join", null);
    }

    public record Invitation(String invitationId, String tenantId, String userId, Instant expiresAt) {}

    public Invitation invite(long userId, Instant expiresAt) {
        Objects.requireNonNull(expiresAt);
        return execute(userId, "invite", null, false, null, (actor, tenant, user, scope, action, now) -> {
            Instant observed = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            if (!observed.isBefore(expiresAt) || expiresAt.isAfter(observed.plus(Duration.ofDays(7)))
                    || expiresAt.getNano() % 1_000 != 0) {
                throw new IllegalArgumentException("Invitation requires an explicit expiry within seven days");
            }
            requireNewMembership(tenant, user);
            var pending = jdbc.queryForList("""
                SELECT invitation_id FROM tenant_membership_invitation
                WHERE tenant_id=? AND user_id=? AND accepted_at IS NULL AND expires_at>? FOR UPDATE
                """, String.class, tenant, user, LocalDateTime.ofInstant(observed, ZoneOffset.UTC));
            if (!pending.isEmpty()) throw new AccessDeniedException("Pending invitation already exists");
            String id = UUID.randomUUID().toString();
            if (jdbc.update("""
                INSERT INTO tenant_membership_invitation(invitation_id,tenant_id,user_id,inviter_id,created_at,expires_at)
                VALUES (?,?,?,?,?,?)
                """, id, tenant, user, actor, LocalDateTime.ofInstant(observed, ZoneOffset.UTC),
                LocalDateTime.ofInstant(expiresAt, ZoneOffset.UTC)) != 1) {
                throw new IllegalStateException("Invitation creation count mismatch");
            }
            return new Invitation(id, Long.toString(tenant), Long.toString(user), expiresAt);
        }, ignored -> { throw new IllegalStateException("Invitation cannot change an existing member"); });
    }

    public View acceptInvitation(UUID invitationId) {
        Objects.requireNonNull(invitationId);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Invitation acceptance must own transaction");
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var proof = VerifiedCredentialContext.current();
        Long actor = CurrentActorResolver.resolveUserId(authentication);
        if (actor == null || proof == null || proof.kind() != VerifiedCredentialContext.Kind.REQUEST
                || proof.subjectId() != actor || !"TENANT".equals(proof.scopeType())
                || !Objects.equals(proof.tenantId(), TenantContext.getActiveTenantId())
                || !Objects.equals(proof.scopeId(), TenantContext.getActiveScopeId())) {
            throw new AccessDeniedException("Current tenant account evidence required");
        }
        String invite = invitationId.toString();
        return transaction.execute(tx -> {
            var targets = jdbc.queryForList("""
                SELECT tenant_id FROM tenant_membership_invitation
                WHERE invitation_id=? AND user_id=?
                """, Long.class, invite, actor);
            if (targets.size() != 1) throw unavailableInvitation();
            long tenant = targets.getFirst();
            Instant now = clock.instant();
            var tenants = jdbc.queryForList("""
                SELECT max_users FROM tenant WHERE id=? AND enabled=TRUE AND lifecycle_status='ACTIVE'
                  AND deleted_at IS NULL AND (expires_at IS NULL OR expires_at > ?) FOR UPDATE
                """, tenant, LocalDateTime.ofInstant(now, zone));
            if (tenants.size() != 1) throw unavailableInvitation();
            credentialFence.lockOriginal(proof);
            if (jdbc.queryForList("""
                SELECT id FROM `user` WHERE id=? AND enabled=TRUE AND builtin=FALSE
                  AND account_non_expired=TRUE AND account_non_locked=TRUE
                  AND credentials_non_expired=TRUE AND deleted_at IS NULL FOR UPDATE
                """, Long.class, actor).size() != 1) throw unavailableInvitation();
            var invitations = jdbc.query("""
                SELECT expires_at FROM tenant_membership_invitation
                WHERE invitation_id=? AND user_id=? AND tenant_id=? AND accepted_at IS NULL FOR UPDATE
                """, (row, index) -> row.getObject(1, LocalDateTime.class).toInstant(ZoneOffset.UTC),
                invite, actor, tenant);
            if (invitations.size() != 1 || !now.isBefore(invitations.getFirst())) throw unavailableInvitation();
            credentialFence.guardUntil(now, invitations.getFirst());
            requireCapacity(tenant, tenants.getFirst().get("max_users"));
            var member = addMember(actor, tenant, actor, PolicyModel.ScopeKind.TENANT, proof.scopeId(),
                    registry.requireExecutionPoint("tenant-membership.invitation.accept").action(),
                    LocalDateTime.ofInstant(now, zone));
            if (jdbc.update("""
                UPDATE tenant_membership_invitation SET accepted_at=?
                WHERE invitation_id=? AND tenant_id=? AND user_id=? AND accepted_at IS NULL
                """, LocalDateTime.ofInstant(now, ZoneOffset.UTC), invite, tenant, actor) != 1) {
                throw unavailableInvitation();
            }
            return member;
        });
    }

    private static AccessDeniedException unavailableInvitation() {
        return new AccessDeniedException("Current invitation for this account required");
    }

    public View platformJoin(long tenantId, long userId) {
        return execute(userId, "join", null, false, tenantId);
    }

    public View platformRemove(long tenantId, Selection selection) {
        return execute(Long.parseLong(selection.membershipId()), "remove", selection.expectedRevision(), false, tenantId);
    }

    public View read(long membershipId){return execute(membershipId,"read",null);}
    public View change(long membershipId,String verb,String expectedRevision){
        if(!Set.of("suspend","resume","remove").contains(verb))throw new IllegalArgumentException("Exact lifecycle operation required");
        if(expectedRevision==null||!expectedRevision.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical revision string required");
        try{Long.parseLong(expectedRevision);}catch(NumberFormatException invalid){throw new IllegalArgumentException("Revision exceeds range",invalid);}
        return execute(membershipId,verb,expectedRevision);
    }
    private View execute(long id,String verb,String expectedRevision){return execute(id,verb,expectedRevision,false);}
    private View execute(long id,String verb,String expectedRevision,boolean ownedBatch){
        return execute(id, verb, expectedRevision, ownedBatch, null);
    }

    private View execute(long id, String verb, String expectedRevision, boolean ownedBatch, Long targetTenant) {
        return execute(id, verb, expectedRevision, ownedBatch, targetTenant, (actor, tenant, user, scope, action, now) -> addMember(actor, tenant, user, scope, scope == PolicyModel.ScopeKind.TENANT ? tenant : null, action, now), Function.identity());
    }

    @FunctionalInterface
    private interface NewMemberCommand<T> {
        T apply(long actor, long tenant, long user, PolicyModel.ScopeKind scope, String action, LocalDateTime now);
    }

    private <T> T execute(long id, String verb, String expectedRevision, boolean ownedBatch, Long targetTenant,
            NewMemberCommand<T> newMemberCommand, Function<View,T> existingMemberResult) {


        if(id<=0)throw new IllegalArgumentException("Positive membership ID required");
        if(TransactionSynchronizationManager.isActualTransactionActive()&&!ownedBatch)throw new IllegalStateException("Membership operation must own transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        Long actor = CurrentActorResolver.resolveUserId(authentication);
        boolean platform = targetTenant != null;
        Long tenant = platform ? targetTenant : TenantContext.getActiveTenantId();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken || actor == null || actor <= 0
                || tenant == null || tenant <= 0) {
            throw new AccessDeniedException("Current membership actor and target required");
        }
        Long authenticationTenant = CurrentActorResolver.resolveActiveTenantId(authentication);
        if (platform) {
            if (!"PLATFORM".equals(TenantContext.getActiveScopeType()) || TenantContext.getActiveTenantId() != null
                    || TenantContext.getActiveScopeId() != null || authenticationTenant != null) {
                throw new AccessDeniedException("Exact PLATFORM stewardship scope required");
            }
        } else if (!"TENANT".equals(TenantContext.getActiveScopeType()) || !tenant.equals(TenantContext.getActiveScopeId())
                || !tenant.equals(authenticationTenant)) {
            throw new AccessDeniedException("Exact current tenant identity required");
        }
        String point = (platform ? "platform-tenant-membership." : "tenant-membership.") + verb;
        String action = registry.requireExecutionPoint(point).action();
        var scope = platform ? new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform")
                : new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, tenant.toString());
        String resourceId = platform ? tenant + ":" + id : Long.toString(id);
        boolean write = !verb.equals("read");
        boolean joining = verb.equals("join") || verb.equals("invite");
        try{return transaction.execute(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            // Serialize membership capacity changes on their tenant anchor before source locks.
            var tenants = joining || platform
                    ? jdbc.queryForList("""
                        SELECT max_users FROM tenant WHERE id=? AND enabled=TRUE AND lifecycle_status='ACTIVE'
                          AND deleted_at IS NULL AND (expires_at IS NULL OR expires_at > ?) FOR UPDATE
                        """,tenant,LocalDateTime.ofInstant(clock.instant(),zone))
                    : jdbc.queryForList("SELECT max_users FROM tenant WHERE id=? FOR UPDATE",tenant);
            if(tenants.size()!=1)throw new AccessDeniedException("Tenant unavailable");
            return withAuthority(actor, tenant, action, scope, platform, current -> {
                var rows = joining
                    ? jdbc.queryForList("""
                        SELECT id,id AS user_id,? AS tenant_id,'ABSENT' AS status,'ABSENT' AS revision,
                               CAST(enabled AND account_non_expired AND account_non_locked AND credentials_non_expired AS SIGNED) identity_enabled
                        FROM `user` WHERE id=? AND deleted_at IS NULL AND builtin=FALSE FOR UPDATE
                        """,tenant,id)
                    : jdbc.queryForList("SELECT m.id,m.user_id,m.tenant_id,m.status,m.revision,m.joined_at,m.left_at,CAST(u.enabled AND u.account_non_expired AND u.account_non_locked AND u.credentials_non_expired AS SIGNED) identity_enabled FROM tenant_user m JOIN `user` u ON u.id=m.user_id WHERE m.id=? AND m.tenant_id=? FOR UPDATE",id,tenant);
                if(rows.size()!=1)throw new AccessDeniedException("Membership unavailable in current tenant");
                var row=rows.getFirst();var before=view(row);long user=Long.parseLong(before.userId());
                if(write&&actor.equals(user))throw new AccessDeniedException("Self membership mutation prohibited");
                var now=clock.instant();var localNow=LocalDateTime.ofInstant(now,zone);
                if(!joining && !Set.of("ACTIVE","SUSPENDED","LEFT").contains(before.status()))throw new AccessDeniedException("Unrecognized membership state");
                String proposed=switch(verb){case "suspend"->"SUSPENDED";case "resume","join"->"ACTIVE";case "invite"->"INVITED";case "remove"->"LEFT";default->before.status();};
                if(write && !joining){
                    if(!before.revision().equals(expectedRevision))throw new AccessDeniedException("Membership revision changed");
                    if(before.status().equals("LEFT")||row.get("left_at")!=null||row.get("joined_at")==null||local(row.get("joined_at")).isAfter(localNow))throw new AccessDeniedException("Ended or future membership cannot be changed");
                    if(verb.equals("suspend")&&!before.status().equals("ACTIVE")||verb.equals("resume")&&!before.status().equals("SUSPENDED"))throw new AccessDeniedException("Invalid membership transition");
                    if(Long.parseLong(before.revision())==Long.MAX_VALUE)throw new AccessDeniedException("Membership revision exhausted");
                }
                var proof=RecentAuthenticationFacts.evaluate(authentication,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,recentAge);
                var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name()));
                Map.of("id",before.membershipId(),"userId",before.userId(),"tenantId",before.tenantId(),"beforeStatus",before.status(),"afterStatus",proposed,"revision",before.revision()).forEach((key,value)->facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value)));
                Object flag=row.get("identity_enabled");if(!(flag instanceof Number n)||(n.longValue()!=0&&n.longValue()!=1))throw new AccessDeniedException("Invalid identity security state");
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("identityEnabled"))),new PolicyModel.Flag(n.longValue()==1));
                if((joining || verb.equals("resume")) && n.longValue()!=1)throw new AccessDeniedException("Target identity is unavailable");
                var grants = current.grants();
                var request=new PolicyModel.Request(actor.toString(),scope,scope,action,("tenant-membership"),true,facts,now);
                var sourceDeadline = platform || delegations == null ? current.validUntil()
                        : delegations.deadline(tenant, actor, user, verb, now, current.tenantGrants(), current.validUntil());
                final Instant expires=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),sourceDeadline);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(clock.instant().isBefore(now)||!clock.instant().isBefore(expires))throw new AccessDeniedException("Membership authorization expired");}});
                var snapshot=new PbacExecutionService.Snapshot(resourceId,request,grants,bundle,release.epoch(),now,expires);
                return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,resourceId),()->{
                    if(!write)return existingMemberResult.apply(before);
                    if(joining) {
                        requireCapacity(tenant, tenants.getFirst().get("max_users"));
                        return newMemberCommand.apply(actor, tenant, user, scope.kind(), action, localNow);
                    }
                    if(verb.equals("resume")){
                        requireCapacity(tenant, tenants.getFirst().get("max_users"));
                        var roles=jdbc.queryForList("SELECT DISTINCT role_id FROM role_assignment WHERE tenant_id=? AND principal_id=? AND BINARY principal_type=BINARY 'USER' AND BINARY scope_type=BINARY 'TENANT' AND scope_id=? AND BINARY status=BINARY 'ACTIVE' AND start_time<=? AND (end_time IS NULL OR end_time>?) ORDER BY role_id",Long.class,tenant,user,tenant,localNow,localNow);
                        constraints.validateCurrentAssignments("USER",user,tenant,"TENANT",tenant,roles,localNow);
                    }
                    long next=Long.parseLong(before.revision())+1;
                    int changed=jdbc.update("UPDATE tenant_user SET status=?,revision=?,left_at=?,is_default=CASE WHEN ?='LEFT' THEN 0 ELSE is_default END,updated_at=? WHERE id=? AND tenant_id=? AND revision=?",proposed,next,proposed.equals("LEFT")?localNow:null,proposed,localNow,id,tenant,Long.parseLong(before.revision()));
                    if(changed!=1)throw new AccessDeniedException("Membership changed concurrently");
                    var after=new View(before.membershipId(),before.userId(),before.tenantId(),proposed,Long.toString(next));
                    var actual=view(jdbc.queryForMap("SELECT id,user_id,tenant_id,status,revision FROM tenant_user WHERE id=? AND tenant_id=? FOR UPDATE",id,tenant));
                    if(!after.equals(actual))throw new AccessDeniedException("Membership result differs from authorized state");
                    mutations.accept(new Mutation(actor,tenant,scope.kind(),platform ? null : tenant,action,before,after));return existingMemberResult.apply(after);
                });
            });
        });}catch(JdbcTenantRoleGrantFence.SourceRejected | JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current membership authority required",denied);}
    }
    private record Authority(List<PolicyModel.Grant> grants, Instant validUntil,
            List<com.tiny.platform.identityaccess.application.port.TenantRoleGrantReader.GrantView> tenantGrants) {}

    private <T> T withAuthority(long actor, long tenant, String action, PolicyModel.Scope scope, boolean platform,
            Function<Authority,T> operation) {
        if (platform) {
            return platformSources.execute(actor, action, current -> operation.apply(new Authority(
                    current.grants().stream().map(g -> grant(actor, scope, g.action(), g.assignmentId(),
                        g.effectiveRoleId(), g.permissionId(), g.conditionDocument(), g.authorizationDocument(),
                        g.startsAt(), g.endsAt())).toList(),
                    current.validUntil(), List.of())));
        }
        return sources.execute(actor, tenant, action, current -> operation.apply(new Authority(
                current.grants().stream().map(g -> grant(actor, scope, g.action(), g.assignmentId(),
                    g.effectiveRoleId(), g.permissionId(), g.conditionDocument(), g.authorizationDocument(),
                    g.startsAt(), g.endsAt())).toList(),
                current.validUntil(), current.grants())));
    }

    private static PolicyModel.Grant grant(long actor, PolicyModel.Scope scope, String action, long assignment,
            long role, long permission, String condition, String authorization, Instant start, Instant end) {
        return new PolicyModel.Grant("assignment:" + assignment + ":role:" + role + ":permission:" + permission,
                (scope.kind() == PolicyModel.ScopeKind.PLATFORM ? "platform-assignment:" : "tenant-assignment:") + assignment,
                Long.toString(actor), scope, action, "tenant-membership",
                com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(condition),
                start, end, com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorization));
    }

    private void requireCapacity(long tenant, Object limit) {
        if(limit!=null && !(limit instanceof Integer || limit instanceof Long))throw new IllegalStateException("Invalid tenant member quota");
        // The tenant row serializes every capacity mutation. This current read sees
        // committed predecessors even when this RR transaction already has a snapshot.
        long used=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user FORCE INDEX (idx_tenant_user_tenant_status) WHERE tenant_id=? AND status='ACTIVE' AND BINARY status=BINARY 'ACTIVE' FOR SHARE",Long.class,tenant));
        if(!com.tiny.platform.tenantmanagement.application.TenantUserQuota.allows(limit==null?null:((Number)limit).longValue(),used,1))throw new com.tiny.platform.infrastructure.core.exception.exception.BusinessException(com.tiny.platform.infrastructure.core.exception.code.ErrorCode.RESOURCE_STATE_INVALID,"当前租户用户配额不足或无效");
    }

    private void requireNewMembership(long tenant, long user) {
        // Prior membership or scope state must use its own governance workflow; do not resurrect it.
        if (!jdbc.queryForList("SELECT id FROM tenant_user WHERE tenant_id=? AND user_id=? FOR UPDATE", tenant, user).isEmpty()
                || !jdbc.queryForList("SELECT user_id FROM user_scope_profile WHERE user_id=? AND scope_key=? FOR UPDATE", user, "TENANT:" + tenant).isEmpty()
                || !jdbc.queryForList("""
                    SELECT id FROM role_assignment WHERE tenant_id=? AND principal_type='USER' AND principal_id=?
                      AND scope_type='TENANT' AND scope_id=? AND status='ACTIVE' FOR UPDATE
                    """, tenant, user, tenant).isEmpty()) {
            throw new AccessDeniedException("Existing tenant relationship requires separate governance");
        }
    }

    private View addMember(long actor, long tenant, long user, PolicyModel.ScopeKind actorScope, Long actorScopeId, String action, LocalDateTime now) {
        requireNewMembership(tenant, user);
        int inserted = jdbc.update("""
            INSERT INTO tenant_user(tenant_id,user_id,status,is_default,joined_at,last_activated_at,revision)
            VALUES (?,?,'ACTIVE',FALSE,?,?,1)
            """, tenant, user, now, now);
        int profiles = jdbc.update("""
            INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,revision)
            VALUES (?,'TENANT',?,1)
            """, user, tenant);
        if (inserted != 1 || profiles != 1) throw new IllegalStateException("Membership creation count mismatch");
        var after = view(jdbc.queryForMap("""
            SELECT id,user_id,tenant_id,status,revision FROM tenant_user WHERE tenant_id=? AND user_id=? FOR UPDATE
            """, tenant, user));
        mutations.accept(new Mutation(actor, tenant, actorScope, actorScopeId, action, null, after));
        return after;
    }

    private static View view(Map<String,Object> row){return new View(row.get("id").toString(),row.get("user_id").toString(),row.get("tenant_id").toString(),row.get("status").toString(),row.get("revision").toString());}
    private static LocalDateTime local(Object value){return value instanceof LocalDateTime date?date:((java.sql.Timestamp)value).toLocalDateTime();}
}
