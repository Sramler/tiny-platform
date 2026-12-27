package com.tiny.platform.infrastructure.auth.role.repository;

import com.tiny.platform.infrastructure.auth.role.domain.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RoleRepository extends JpaRepository<Role, Long>, JpaSpecificationExecutor<Role> {

    Optional<Role> findByIdAndTenantId(Long id, Long tenantId);

    Optional<Role> findByCodeAndTenantId(String code, Long tenantId);

    Optional<Role> findByNameAndTenantId(String name, Long tenantId);

    List<Role> findByIdInAndTenantId(List<Long> ids, Long tenantId);

    List<Role> findByIdInAndTenantIdOrderByIdAsc(List<Long> ids, Long tenantId);

    List<Role> findByIdInAndTenantIdIsNullOrderByIdAsc(List<Long> ids);

    @Query(value = """
        SELECT r.code
        FROM role r
        WHERE r.tenant_id <=> :tenantId
          AND r.enabled = 1
          AND r.code IN (:roleCodes)
        ORDER BY r.code ASC
        """, nativeQuery = true)
    List<String> findEnabledRoleCodesByTenantIdAndCodes(@Param("tenantId") Long tenantId,
                                                        @Param("roleCodes") List<String> roleCodes);

    /**
     * Resolves the {@code platform-role:<roleId>} candidate-group form used by the
     * PBAC direct-assignment task query. Returns the ids that are enabled and
     * visible in the given tenant scope.
     */
    @Query(value = """
        SELECT CAST(r.id AS CHAR)
        FROM role r
        WHERE r.tenant_id <=> :tenantId
          AND r.enabled = 1
          AND r.id IN (:roleIds)
        ORDER BY r.id ASC
        """, nativeQuery = true)
    List<String> findEnabledRoleIdsByTenantIdAndIds(@Param("tenantId") Long tenantId,
                                                    @Param("roleIds") List<Long> roleIds);

    @Query(value = """
        SELECT p.permission_code
        FROM permission p
        WHERE p.normalized_tenant_id = IFNULL(:tenantId, 0)
          AND p.enabled = 1
          AND p.permission_code IN (:permissionCodes)
        ORDER BY p.permission_code ASC
        """, nativeQuery = true)
    List<String> findEnabledPermissionCodesByTenantIdAndCodes(@Param("tenantId") Long tenantId,
                                                              @Param("permissionCodes") List<String> permissionCodes);

    @Query(value = """
        SELECT DISTINCT rp.permission_id
        FROM role_permission rp
        WHERE rp.role_id IN (:roleIds)
          AND rp.tenant_id <=> :tenantId
        ORDER BY rp.permission_id ASC
        """, nativeQuery = true)
    List<Long> findPermissionIdsByRoleIdsAndTenantId(@Param("roleIds") List<Long> roleIds, @Param("tenantId") Long tenantId);

    /**
     * When a carrier becomes the last reference of a permission under a tenant scope,
     * revoke all role_permission relations by {@code permission_id}.
     */
    @Modifying
    @Query(value = "DELETE FROM role_permission WHERE permission_id = :permissionId AND tenant_id <=> :tenantId", nativeQuery = true)
    void deleteRolePermissionRelationsByPermissionIdAndTenantId(@Param("permissionId") Long permissionId,
                                                                   @Param("tenantId") Long tenantId);

}
