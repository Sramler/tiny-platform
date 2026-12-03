package com.tiny.platform.core.oauth.security;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Set;

@Repository
public class PermissionVersionReadRepository {

    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    public PermissionVersionReadRepository(NamedParameterJdbcTemplate namedParameterJdbcTemplate) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
    }

    public String platformProfileVersion(Long userId) {
        var rows=namedParameterJdbcTemplate.query("SELECT status,updated_at FROM platform_user_profile WHERE user_id=:userId",
            new MapSqlParameterSource("userId",userId),
            (rs,index)->rs.getString("status")+"@"+rs.getObject("updated_at",LocalDateTime.class));
        if(rows.size()>1)throw new IllegalStateException("Ambiguous platform profile");
        return rows.isEmpty()?"ABSENT":rows.getFirst();
    }

    public record RoleDefinitionSnapshot(long id,boolean enabled,boolean builtin,String risk,String approval,LocalDateTime updatedAt) {}
    public List<RoleDefinitionSnapshot> findRoleDefinitionSnapshots(Collection<Long> roleIds,Long tenantId) {
        if(roleIds==null||roleIds.isEmpty())return List.of();
        return namedParameterJdbcTemplate.query("SELECT id,enabled,builtin,risk_level,approval_mode,updated_at FROM role WHERE id IN (:roleIds) AND tenant_id <=> :tenantId",
            new MapSqlParameterSource("roleIds",roleIds).addValue("tenantId",tenantId),
            (rs,index)->new RoleDefinitionSnapshot(rs.getLong("id"),rs.getBoolean("enabled"),rs.getBoolean("builtin"),
                rs.getString("risk_level"),rs.getString("approval_mode"),rs.getObject("updated_at",LocalDateTime.class)));
    }

    public record NavigationRevisionSnapshot(long roleId, long revision) {}

    public List<NavigationRevisionSnapshot> findNavigationRevisions(Collection<Long> roleIds, Long tenantId) {
        if (roleIds == null || roleIds.isEmpty()) return List.of();
        return namedParameterJdbcTemplate.query("""
            SELECT r.id, COALESCE(v.revision, 0) revision
            FROM role r LEFT JOIN role_navigation_revision v ON v.role_id = r.id
            WHERE r.id IN (:roleIds) AND r.tenant_id <=> :tenantId
            ORDER BY r.id
            """, new MapSqlParameterSource("roleIds", roleIds).addValue("tenantId", tenantId),
            (rs, index) -> new NavigationRevisionSnapshot(rs.getLong("id"), rs.getLong("revision")));
    }

    public List<PermissionSnapshot> findPermissionSnapshotsByRoleIds(Set<Long> roleIds, Long tenantId) {
        if (roleIds == null || roleIds.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("roleIds", roleIds)
                .addValue("normalizedTenantId", normalizeTenantId(tenantId));
        return namedParameterJdbcTemplate.query(
                """
                SELECT DISTINCT p.permission_code, p.enabled, p.tenant_id, p.updated_at
                FROM role_permission rp
                JOIN permission p ON p.id = rp.permission_id
                WHERE rp.normalized_tenant_id = :normalizedTenantId
                  AND p.normalized_tenant_id = :normalizedTenantId
                  AND rp.role_id IN (:roleIds)
                """,
                params,
                (rs, rowNum) -> new PermissionSnapshot(
                        trimToNull(rs.getString("permission_code")),
                        rs.getBoolean("enabled"),
                        nullableLong(rs.getObject("tenant_id")),
                        rs.getObject("updated_at", LocalDateTime.class)
                )
        );
    }

    public record NativeConditionSnapshot(long bindingId,long roleId,long permissionId,Long revision,
                                          Long bindingGeneration,Long conditionGeneration,String conditionSha256) {}
    public List<NativeConditionSnapshot> findNativeConditionSnapshotsByRoleIds(Collection<Long> roleIds,Long tenantId) {
        if(roleIds==null || roleIds.isEmpty()) return List.of();
        var rows=namedParameterJdbcTemplate.query("""
            SELECT rp.id,rp.role_id,rp.permission_id,c.revision,
                   binding_rev.generation binding_generation,condition_rev.generation condition_generation,
                   SHA2(c.condition_document,256) condition_sha256
            FROM role_permission rp
            LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id
            LEFT JOIN pbac_authorization_source_revision binding_rev ON binding_rev.source_kind='ROLE_PERMISSION' AND binding_rev.source_id=rp.id
            LEFT JOIN pbac_authorization_source_revision condition_rev ON condition_rev.source_kind='CONDITION' AND condition_rev.source_id=rp.id
            WHERE rp.normalized_tenant_id=:owner AND rp.role_id IN (:roles)
            ORDER BY rp.id LIMIT 10001
            """,new MapSqlParameterSource("owner",normalizeTenantId(tenantId)).addValue("roles",roleIds),
            (rs,index)->new NativeConditionSnapshot(rs.getLong("id"),rs.getLong("role_id"),rs.getLong("permission_id"),
                rs.getObject("revision",Long.class),rs.getObject("binding_generation",Long.class),
                rs.getObject("condition_generation",Long.class),rs.getString("condition_sha256")));
        if(rows.size()>10000) throw new IllegalStateException("Native authorization snapshot exceeds budget");
        return rows;
    }

    public List<RoleHierarchySnapshot> findRoleHierarchySnapshotsByRoleIds(Collection<Long> roleIds, Long tenantId) {
        if (roleIds == null || roleIds.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("roleIds", roleIds)
                .addValue("tenantId", tenantId);
        return namedParameterJdbcTemplate.query(
                """
                SELECT DISTINCT parent_role_id, child_role_id, tenant_id, updated_at
                FROM role_hierarchy
                WHERE tenant_id <=> :tenantId
                  AND (parent_role_id IN (:roleIds) OR child_role_id IN (:roleIds))
                """,
                params,
                (rs, rowNum) -> new RoleHierarchySnapshot(
                        nullableLong(rs.getObject("parent_role_id")),
                        nullableLong(rs.getObject("child_role_id")),
                        nullableLong(rs.getObject("tenant_id")),
                        rs.getObject("updated_at", LocalDateTime.class)
                )
        );
    }

    private long normalizeTenantId(Long tenantId) {
        return tenantId == null ? 0L : tenantId;
    }

    private static Long nullableLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.valueOf(value.toString());
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }

    public record PermissionSnapshot(String permissionCode, boolean enabled, Long tenantId, LocalDateTime updatedAt) {
    }

    public record RoleHierarchySnapshot(Long parentRoleId, Long childRoleId, Long tenantId, LocalDateTime updatedAt) {
    }
}
