package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.TenantRoleGrantReader;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** One authoritative MySQL statement preserves assignment/role/action/time correlation. */
public final class JdbcTenantRoleGrantReader implements TenantRoleGrantReader {
    private final NamedParameterJdbcTemplate jdbc;
    private final ZoneId storedTimeZone;

    public JdbcTenantRoleGrantReader(DataSource dataSource, ZoneId storedTimeZone) {
        this.jdbc = new NamedParameterJdbcTemplate(Objects.requireNonNull(dataSource, "dataSource"));
        this.storedTimeZone = Objects.requireNonNull(storedTimeZone, "storedTimeZone");
        this.jdbc.getJdbcTemplate().setQueryTimeout(5);
    }

    @Override
    public List<GrantView> read(long subjectId, long tenantId, String action, Instant now) {
        if (action == null) throw new IllegalArgumentException("Canonical action required");
        return readActions(subjectId, tenantId, Set.of(action), now);
    }

    /** Bounded multi-action projection read; source/action/time associations remain separate rows. */
    public List<GrantView> readActions(long subjectId, long tenantId, Set<String> actions, Instant now) {
        if (subjectId <= 0 || tenantId <= 0 || actions == null || actions.isEmpty() || actions.size() > 256
                || actions.stream().anyMatch(action -> action == null || !action.matches("[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}"))) {
            throw new IllegalArgumentException("Canonical subject and bounded actions required");
        }
        var parameters = new MapSqlParameterSource("subject", subjectId).addValue("tenant", tenantId).addValue("actions", Set.copyOf(actions))
            .addValue("now", LocalDateTime.ofInstant(Objects.requireNonNull(now, "now"), storedTimeZone));
        var captured = jdbc.query("""
            WITH RECURSIVE lineage AS (
                SELECT ra.id assignment_id, ra.role_id effective_role_id, GREATEST(ra.start_time, tu.joined_at) start_time,
                       LEAST(COALESCE(ra.end_time, '9999-12-31 23:59:59'),
                             COALESCE(tu.left_at, '9999-12-31 23:59:59'),
                             COALESCE(t.expires_at, '9999-12-31 23:59:59')) end_time, tu.id membership_id,
                       CAST(CONCAT(',', ra.role_id, ',') AS CHAR(4096)) path, 0 depth, 0 cycle
                FROM role_assignment ra JOIN role r ON r.id = ra.role_id
                JOIN tenant_user tu ON tu.tenant_id = :tenant AND tu.user_id = :subject
                JOIN `user` u ON u.id = :subject
                JOIN tenant t ON t.id = :tenant
                WHERE BINARY ra.principal_type = BINARY 'USER' AND ra.principal_id = :subject
                  AND BINARY ra.scope_type = BINARY 'TENANT' AND ra.scope_id = :tenant AND ra.tenant_id = :tenant
                  AND BINARY tu.status = BINARY 'ACTIVE' AND tu.joined_at <= :now
                  AND (tu.left_at IS NULL OR tu.left_at > :now)
                  AND u.enabled = TRUE AND u.account_non_expired = TRUE AND u.account_non_locked = TRUE
                  AND u.credentials_non_expired = TRUE
                  AND t.enabled = TRUE AND BINARY t.lifecycle_status = BINARY 'ACTIVE'
                  AND (t.expires_at IS NULL OR t.expires_at > :now)
                  AND BINARY ra.status = BINARY 'ACTIVE' AND ra.start_time <= :now
                  AND (ra.end_time IS NULL OR ra.end_time > :now)
                  AND r.tenant_id = :tenant AND BINARY r.role_level = BINARY 'TENANT' AND r.enabled = TRUE
                UNION ALL
                SELECT l.assignment_id, h.parent_role_id, l.start_time, l.end_time, l.membership_id,
                       CONCAT(l.path, h.parent_role_id, ','), l.depth + 1,
                       LOCATE(CONCAT(',', h.parent_role_id, ','), l.path) > 0
                FROM lineage l JOIN role_hierarchy h ON h.child_role_id = l.effective_role_id
                JOIN role r ON r.id = h.parent_role_id
                WHERE h.tenant_id = :tenant AND r.tenant_id = :tenant AND BINARY r.role_level = BINARY 'TENANT'
                  AND r.enabled = TRUE AND l.cycle = 0 AND l.depth < 32
            )
            SELECT l.assignment_id, l.effective_role_id, l.start_time, l.end_time, l.membership_id, l.cycle,
                   (l.depth = 32 AND EXISTS (
                       SELECT 1 FROM role_hierarchy h JOIN role r ON r.id = h.parent_role_id
                       WHERE h.child_role_id = l.effective_role_id AND h.tenant_id = :tenant
                         AND r.tenant_id = :tenant AND BINARY r.role_level = BINARY 'TENANT' AND r.enabled = TRUE
                   )) overflow,
                   p.id permission_id, p.permission_code, rp.id role_permission_id, c.condition_document
            FROM lineage l
            LEFT JOIN role_permission rp ON rp.role_id = l.effective_role_id AND rp.normalized_tenant_id = :tenant
            LEFT JOIN permission p ON p.id = rp.permission_id AND p.normalized_tenant_id = :tenant
                AND p.enabled = TRUE AND BINARY p.permission_code IN (:actions)
            LEFT JOIN pbac_grant_condition c ON c.role_permission_id = rp.id
            ORDER BY l.assignment_id, l.effective_role_id, p.id
            """, parameters, rs -> {
                var result = new LinkedHashSet<GrantView>();
                int rows = 0;
                while (rs.next()) {
                    if (++rows > 10000 || rs.getBoolean("cycle") || rs.getBoolean("overflow")) {
                        throw new IllegalStateException("Tenant role graph invalid or exceeds evaluation budget");
                    }
                    Long permissionId = rs.getObject("permission_id", Long.class);
                    if (permissionId == null || rs.getString("condition_document") == null) { continue; }
                    LocalDateTime end = rs.getObject("end_time", LocalDateTime.class);
                    result.add(new GrantView(subjectId, tenantId, rs.getLong("membership_id"), rs.getLong("assignment_id"), rs.getLong("effective_role_id"),
                        permissionId, rs.getString("permission_code"),
                        rs.getObject("start_time", LocalDateTime.class).atZone(storedTimeZone).toInstant(),
                        end == null ? Instant.MAX : end.atZone(storedTimeZone).toInstant(), rs.getLong("role_permission_id"),rs.getString("condition_document")));
                }
                return List.copyOf(result);
            });
        var current = NativeGrantConditions.read(jdbc.getJdbcTemplate(), captured.stream().map(GrantView::rolePermissionId).toList());
        return captured.stream().filter(g -> current.containsKey(g.rolePermissionId())).map(g -> new GrantView(g.subjectId(),g.tenantId(),g.membershipId(),g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.rolePermissionId(),current.get(g.rolePermissionId()).conditionDocument(),current.get(g.rolePermissionId()).authorizationDocument())).toList();
    }
}
