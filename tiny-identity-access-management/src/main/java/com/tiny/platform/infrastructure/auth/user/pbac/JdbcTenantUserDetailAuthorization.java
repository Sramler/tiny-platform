package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.*;

/** Final tenant user-detail PEP: current membership and scalar projection share commit-held locks. */
public final class JdbcTenantUserDetailAuthorization {
    private final JdbcTemplate jdbc;
    private final JdbcTenantRoleGrantFence sources;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final Clock clock;
    private final ZoneId zone;
    private final Consumer<PbacExecutionService.AuditRecord> audit;

    public JdbcTenantUserDetailAuthorization(DataSource dataSource, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, Clock clock, ZoneId zone, Consumer<PbacExecutionService.AuditRecord> audit) {
        this.jdbc = new JdbcTemplate(dataSource); jdbc.setQueryTimeout(5);
        this.sources = new JdbcTenantRoleGrantFence(dataSource, zone, clock);
        this.releases = Objects.requireNonNull(releases); this.registry = Objects.requireNonNull(registry);
        this.clock = Objects.requireNonNull(clock); this.zone = Objects.requireNonNull(zone);
        this.audit = Objects.requireNonNull(audit);
    }

    public <T> Optional<T> read(long targetId, Function<User, T> projection) {
        if (targetId <= 0) { throw new IllegalArgumentException("Positive target user required"); }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        Long tenant = CurrentActorResolver.resolveActiveTenantId(authentication);
        Long actor = CurrentActorResolver.resolveUserId(authentication);
        if (authentication == null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken
                || actor == null || actor <= 0 || tenant == null || tenant <= 0
                || !"TENANT".equals(TenantContext.getActiveScopeType())
                || !tenant.equals(TenantContext.getActiveTenantId()) || !tenant.equals(TenantContext.getActiveScopeId())) {
            throw new AccessDeniedException("Authenticated tenant scope required");
        }
        var release = releases.readActiveForExecution();
        var bundle = release.compile(registry, Set.of());
        // Consistent subject/target ordering before source locks; no cached managed entities are read.
        jdbc.query("SELECT id FROM tenant WHERE id=? FOR SHARE", (org.springframework.jdbc.core.RowCallbackHandler) row -> {}, tenant);
        jdbc.query("SELECT id FROM `user` WHERE id IN (?,?) ORDER BY id FOR SHARE",
            (org.springframework.jdbc.core.RowCallbackHandler) row -> {}, actor, targetId);
        try { return sources.execute(actor, tenant, ((registry).requireExecutionPoints(Set.of("tenant-user.detail")).action()), source -> {
            Instant observed = clock.instant();
            var rows = jdbc.query("""
                SELECT u.id, u.username, u.nickname, u.user_code, u.enabled, u.account_non_expired,
                       u.account_non_locked, u.credentials_non_expired, u.last_login_at, u.failed_login_count,
                       u.last_failed_login_at, tu.status membership_status, tu.left_at membership_end
                FROM `user` u JOIN tenant_user tu ON tu.user_id=u.id AND tu.tenant_id=?
                WHERE u.id=? AND BINARY tu.status=BINARY 'ACTIVE' AND tu.joined_at<=?
                  AND (tu.left_at IS NULL OR tu.left_at>?) FOR SHARE
                """, (rs, index) -> {
                    var user = new User(); user.setId(rs.getLong("id")); user.setUsername(rs.getString("username"));
                    user.setNickname(rs.getString("nickname")); user.setUserCode(rs.getString("user_code"));
                    user.setEnabled(strictFlag(rs, "enabled")); user.setAccountNonExpired(strictFlag(rs, "account_non_expired"));
                    user.setAccountNonLocked(strictFlag(rs, "account_non_locked")); user.setCredentialsNonExpired(strictFlag(rs, "credentials_non_expired"));
                    user.setLastLoginAt(rs.getObject("last_login_at", LocalDateTime.class));
                    user.setFailedLoginCount(rs.getObject("failed_login_count", Integer.class));
                    user.setLastFailedLoginAt(rs.getObject("last_failed_login_at", LocalDateTime.class));
                    LocalDateTime end = rs.getObject("membership_end", LocalDateTime.class);
                    return new Target(user, rs.getString("membership_status"), end == null ? Instant.MAX : end.atZone(zone).toInstant());
                }, tenant, targetId, LocalDateTime.ofInstant(observed, zone), LocalDateTime.ofInstant(observed, zone));
            if (rows.size() != 1) { throw new AccessDeniedException("User unavailable in current tenant"); }
            Target target = rows.getFirst();
            Instant deadline = source.validUntil().isBefore(target.validUntil()) ? source.validUntil() : target.validUntil();
            var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, tenant.toString());
            var request = new PolicyModel.Request(actor.toString(), scope, scope, ((registry).requireExecutionPoints(Set.of("tenant-user.detail")).action()),
                ("tenant-user"), true, Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(actor.toString()),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id")), new PolicyModel.Text(Long.toString(targetId)),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled")), new PolicyModel.Flag(target.user().isEnabled()),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus")), new PolicyModel.Text(target.status())), observed);
            var grants = source.grants().stream().map(g -> new PolicyModel.Grant(
                "tenant-assignment:" + g.assignmentId() + ":role:" + g.effectiveRoleId() + ":permission:" + g.permissionId(),
                "tenant-assignment:" + g.assignmentId(), Long.toString(g.subjectId()), scope, g.action(), ("tenant-user"),
                com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()), g.startsAt(), g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            var invocation = new PbacExecutionService.Invocation(("tenant-user.detail"), Long.toString(targetId));
            var snapshot = new PbacExecutionService.Snapshot(invocation.resourceId(), request, grants, bundle,
                release.epoch(), observed, deadline);
            Runnable freshness = () -> {
                Instant now = clock.instant();
                if (now.isBefore(observed) || !now.isBefore(deadline)) { throw new AccessDeniedException("User detail authorization expired"); }
            };
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { freshness.run(); }
            });
            T result = new PbacExecutionService(registry, ignored -> snapshot, clock, audit, Map.of())
                .execute(invocation, () -> projection.apply(target.user()));
            freshness.run();
            return Optional.ofNullable(result);
        }); } catch (JdbcTenantRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("User detail requires a current authority source", denied);
        }
    }
    private static boolean strictFlag(java.sql.ResultSet row, String column) throws java.sql.SQLException {
        Integer value = row.getObject(column, Integer.class);
        if (value == null || (value != 0 && value != 1)) { throw new AccessDeniedException("Invalid user security fact"); }
        return value == 1;
    }
    private record Target(User user, String status, Instant validUntil) {}
}
