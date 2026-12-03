package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Account-derived self-service source; no role or scope-specific credential is consulted. */
public final class JdbcAccountSelfServiceFence {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ZoneId zone;
    public JdbcAccountSelfServiceFence(DataSource source, Clock clock, ZoneId zone) {
        jdbc = new JdbcTemplate(source); jdbc.setQueryTimeout(5);
        this.clock = Objects.requireNonNull(clock); this.zone = Objects.requireNonNull(zone);
    }
    public Instant lock(long actor, String scope, Long tenant) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive())
            throw new IllegalStateException("Account source requires owning transaction");
        var admitted = VerifiedCredentialContext.current();
        if (admitted == null || admitted.kind() != VerifiedCredentialContext.Kind.REQUEST
                || actor != admitted.subjectId() || !Objects.equals(scope, admitted.scopeType())
                || !Objects.equals(tenant, admitted.tenantId())) throw rejected();
        Instant observed = clock.instant();
        Instant deadline = admitted.authorityUntil();
        if (tenant != null) {
            var expirations = jdbc.query("SELECT expires_at FROM tenant WHERE id=? AND enabled=TRUE AND BINARY lifecycle_status=BINARY 'ACTIVE' FOR SHARE",
                (rs, n) -> Optional.ofNullable(rs.getObject(1, LocalDateTime.class)), tenant);
            if (expirations.size() != 1) throw rejected();
            if (expirations.getFirst().isPresent()) deadline = earlier(deadline, expirations.getFirst().get().atZone(zone).toInstant());
        }
        if (jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND enabled=TRUE AND account_non_expired=TRUE AND account_non_locked=TRUE AND credentials_non_expired=TRUE FOR SHARE", Long.class, actor).size() != 1) throw rejected();
        JdbcVerifiedCredentialFence.lock(jdbc, actor, tenant, scope, tenant, clock, zone);
        if ("PLATFORM".equals(scope)) {
            if (!jdbc.queryForList("SELECT status FROM platform_user_profile WHERE user_id=? FOR SHARE", String.class, actor).equals(List.of("ACTIVE"))) throw rejected();
        } else if ("TENANT".equals(scope) && tenant != null) {
            var memberships = jdbc.query("SELECT joined_at,left_at FROM tenant_user WHERE tenant_id=? AND user_id=? AND BINARY status=BINARY 'ACTIVE' FOR SHARE",
                (rs, n) -> new Membership(rs.getObject(1, LocalDateTime.class), rs.getObject(2, LocalDateTime.class)), tenant, actor);
            if (memberships.size() != 1 || memberships.getFirst().joined() == null
                    || memberships.getFirst().joined().atZone(zone).toInstant().isAfter(observed)) throw rejected();
            if (memberships.getFirst().left() != null) deadline = earlier(deadline, memberships.getFirst().left().atZone(zone).toInstant());
        } else throw rejected();
        Instant until = deadline;
        if (!observed.isBefore(until)) throw rejected();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                Instant now = clock.instant();
                if (now.isBefore(observed) || !now.isBefore(until)) throw rejected();
            }
        });
        return until;
    }
    private record Membership(LocalDateTime joined, LocalDateTime left) {}
    private static Instant earlier(Instant a, Instant b) { return a.isBefore(b) ? a : b; }
    private static VerifiedCredentialContext.Rejected rejected() { return new VerifiedCredentialContext.Rejected("Current account and admitted scope required for self-service"); }
}
