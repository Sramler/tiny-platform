package com.tiny.platform.infrastructure.auth.role.repository;

import com.tiny.platform.infrastructure.auth.role.domain.RoleAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
public interface RoleAssignmentRepository extends JpaRepository<RoleAssignment, Long> {

    interface AssignmentSource {
        Long getAssignmentId(); Long getRevision();
        LocalDateTime getStartTime(); LocalDateTime getEndTime(); String getStatus();
    }

    /** Current exact-scope sources, including future/expired rows; no JPA identity-map reuse. */
    @Query(value = """
        SELECT ra.id AS assignmentId, rev.generation AS revision, ra.start_time AS startTime,
               ra.end_time AS endTime, ra.status AS status
        FROM role_assignment ra JOIN pbac_authorization_source_revision rev
          ON rev.source_kind='ASSIGNMENT' AND rev.source_id=ra.id
        WHERE ra.principal_type='USER' AND ra.principal_id=:userId AND ra.role_id=:roleId
          AND ra.scope_type='PLATFORM' AND ra.tenant_id IS NULL AND ra.scope_id IS NULL
          AND (:assignmentId IS NULL OR ra.id=:assignmentId)
        ORDER BY ra.id LIMIT 21 FOR UPDATE
        """,nativeQuery=true)
    List<AssignmentSource> findPlatformSourcesForUpdate(@Param("userId") Long userId,@Param("roleId") Long roleId,@Param("assignmentId") Long assignmentId);

    @Modifying
    @Query(value="""
        DELETE FROM role_assignment WHERE id=:assignmentId AND principal_type='USER' AND principal_id=:userId
          AND role_id=:roleId AND scope_type='PLATFORM' AND tenant_id IS NULL AND scope_id IS NULL
        """,nativeQuery=true)
    int deleteExactPlatformSource(@Param("userId") Long userId,@Param("roleId") Long roleId,@Param("assignmentId") Long assignmentId);

    /** Lock the role before checking its immutable provisioning ownership; this is a current read. */
    @Query(value = "SELECT id FROM role WHERE id=:roleId FOR UPDATE", nativeQuery = true)
    List<Long> lockRoleForGovernanceMutation(@Param("roleId") Long roleId);

    @Query(value = """
        SELECT command_id FROM pbac_human_policy_governance_receipt
        WHERE JSON_CONTAINS(JSON_EXTRACT(result_document,'$.entries[*].roleId'), CAST(:roleId AS JSON))
        LIMIT 1 FOR SHARE
        """, nativeQuery = true)
    List<String> findGovernanceProvisionForRoleCurrent(@Param("roleId") String roleId);

    /** Current reads for mandatory cardinality, including rows committed after an older RR snapshot. */
    @Query(value = """
        SELECT role_id FROM role_assignment
        WHERE principal_type = 'USER' AND principal_id = :userId
          AND tenant_id <=> :tenantId AND scope_type = :scopeType AND scope_id <=> :scopeId
          AND status = 'ACTIVE' AND start_time <= CAST(:now AS DATETIME(6))
          AND (end_time IS NULL OR end_time > CAST(:now AS DATETIME(6)))
        ORDER BY id LIMIT 10001 FOR UPDATE
        """, nativeQuery = true)
    List<Long> findCurrentUserRoleIdsInExactScopeForUpdate(@Param("userId") Long userId,
        @Param("tenantId") Long tenantId,@Param("scopeType") String scopeType,@Param("scopeId") Long scopeId,
        @Param("now") String storedLocalTime);

    @Query(value = """
        SELECT principal_id FROM role_assignment
        WHERE principal_type = 'USER' AND role_id = :roleId
          AND tenant_id <=> :tenantId AND scope_type = :scopeType AND scope_id <=> :scopeId
          AND status = 'ACTIVE' AND start_time <= CAST(:now AS DATETIME(6))
          AND (end_time IS NULL OR end_time > CAST(:now AS DATETIME(6)))
        ORDER BY id LIMIT 10001 FOR UPDATE
        """, nativeQuery = true)
    List<Long> findCurrentRoleUserIdsInExactScopeForUpdate(@Param("roleId") Long roleId,
        @Param("tenantId") Long tenantId,@Param("scopeType") String scopeType,@Param("scopeId") Long scopeId,
        @Param("now") String storedLocalTime);

    /** Current locking read: do not reuse an older REPEATABLE_READ snapshot after waiting on a user lock. */
    @Query(value = """
        SELECT role_id FROM role_assignment
        WHERE principal_type = 'USER' AND principal_id = :userId
          AND scope_type = 'PLATFORM' AND tenant_id IS NULL AND scope_id IS NULL
          AND status = 'ACTIVE' AND start_time <= CAST(:now AS DATETIME(6)) AND (end_time IS NULL OR end_time > CAST(:now AS DATETIME(6)))
        ORDER BY role_id, id FOR UPDATE
        """, nativeQuery = true)
    List<Long> findCurrentPlatformRoleIdsForUpdate(@Param("userId") Long userId, @Param("now") String storedLocalTime);

    @Query(value = """
        SELECT role_id FROM role_assignment
        WHERE principal_type = 'USER' AND principal_id = :userId
          AND scope_type = 'PLATFORM' AND tenant_id IS NULL AND scope_id IS NULL
        ORDER BY role_id, id FOR UPDATE
        """, nativeQuery = true)
    List<Long> findAllPlatformRoleIdsForUpdate(@Param("userId") Long userId);

    @Modifying
    @Query("""
        delete from RoleAssignment ra where ra.principalType = 'USER' and ra.principalId = :userId
          and ra.scopeType = 'PLATFORM' and ra.tenantId is null and ra.scopeId is null and ra.roleId = :roleId
        """)
    void deleteUserPlatformRole(@Param("userId") Long userId, @Param("roleId") Long roleId);

    @Query("""
        select distinct ra.roleId
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.principalId = :userId
          and ra.scopeType = 'TENANT'
          and ra.tenantId = :tenantId
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        order by ra.roleId asc
        """)
    List<Long> findActiveRoleIdsForUserInTenant(
        @Param("userId") Long userId,
        @Param("tenantId") Long tenantId,
        @Param("now") LocalDateTime now
    );

    @Query("""
        select distinct ra.roleId
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.principalId = :userId
          and ra.scopeType = 'PLATFORM'
          and ra.tenantId is null
          and ra.scopeId is null
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        order by ra.roleId asc
        """)
    List<Long> findActiveRoleIdsForUserInPlatform(
        @Param("userId") Long userId,
        @Param("now") LocalDateTime now
    );

    @Query("""
        select distinct ra.principalId
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.roleId = :roleId
          and ra.scopeType = 'TENANT'
          and ra.tenantId = :tenantId
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        order by ra.principalId asc
        """)
    List<Long> findActiveUserIdsForRoleInTenant(
        @Param("roleId") Long roleId,
        @Param("tenantId") Long tenantId,
        @Param("now") LocalDateTime now
    );

    @Query("""
        select distinct ra.principalId
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.roleId = :roleId
          and ra.scopeType = 'PLATFORM'
          and ra.tenantId is null
          and ra.scopeId is null
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        order by ra.principalId asc
        """)
    List<Long> findActiveUserIdsForRoleInPlatform(
        @Param("roleId") Long roleId,
        @Param("now") LocalDateTime now
    );

    @Query("""
        select distinct ra.principalId
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.roleId in :roleIds
          and ra.scopeType = 'TENANT'
          and ra.tenantId = :tenantId
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        order by ra.principalId asc
        """)
    List<Long> findActiveUserIdsForRoleIdsInTenant(
        @Param("roleIds") Collection<Long> roleIds,
        @Param("tenantId") Long tenantId,
        @Param("now") LocalDateTime now
    );

    @Query("""
        select distinct ra.principalId
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.roleId = :roleId
          and ra.tenantId = :tenantId
          and ra.scopeType = :scopeType
          and ra.scopeId = :scopeId
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        order by ra.principalId asc
        """)
    List<Long> findActiveUserIdsForRoleInScope(
        @Param("roleId") Long roleId,
        @Param("tenantId") Long tenantId,
        @Param("scopeType") String scopeType,
        @Param("scopeId") Long scopeId,
        @Param("now") LocalDateTime now
    );

    @Query("""
        select max(ra.updatedAt)
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.principalId = :userId
          and ra.scopeType = 'TENANT'
          and ra.tenantId = :tenantId
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        """)
    LocalDateTime findLatestUpdatedAtForActiveUserInTenant(
        @Param("userId") Long userId,
        @Param("tenantId") Long tenantId,
        @Param("now") LocalDateTime now
    );

    @Query("""
        select max(ra.updatedAt)
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.principalId = :userId
          and ra.scopeType = 'PLATFORM'
          and ra.tenantId is null
          and ra.scopeId is null
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        """)
    LocalDateTime findLatestUpdatedAtForActiveUserInPlatform(
        @Param("userId") Long userId,
        @Param("now") LocalDateTime now
    );

    @Modifying
    @Transactional
    @Query("""
        delete from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.principalId = :userId
          and ra.scopeType = 'TENANT'
          and ra.tenantId = :tenantId
        """)
    void deleteUserAssignmentsInTenant(
        @Param("userId") Long userId,
        @Param("tenantId") Long tenantId
    );



    @Modifying
    @Transactional
    @Query("""
        delete from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.principalId = :userId
          and ra.tenantId = :tenantId
          and ra.scopeType = :scopeType
          and ra.scopeId = :scopeId
        """)
    void deleteUserAssignmentsInScope(
        @Param("userId") Long userId,
        @Param("tenantId") Long tenantId,
        @Param("scopeType") String scopeType,
        @Param("scopeId") Long scopeId
    );

    @Modifying
    @Transactional
    @Query("""
        delete from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.roleId = :roleId
          and ra.scopeType = 'TENANT'
          and ra.tenantId = :tenantId
        """)
    void deleteRoleAssignmentsInTenant(
        @Param("roleId") Long roleId,
        @Param("tenantId") Long tenantId
    );

    @Modifying
    @Transactional
    @Query("""
        delete from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.roleId = :roleId
          and ra.tenantId = :tenantId
          and ra.scopeType = :scopeType
          and ra.scopeId = :scopeId
        """)
    void deleteRoleAssignmentsInScope(
        @Param("roleId") Long roleId,
        @Param("tenantId") Long tenantId,
        @Param("scopeType") String scopeType,
        @Param("scopeId") Long scopeId
    );

    /**
     * 统计指定 scope 下某角色的活跃赋权用户数（ORG/DEPT 基数检查用）。
     */
    @Query("""
        select count(distinct ra.principalId)
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.roleId = :roleId
          and ra.tenantId = :tenantId
          and ra.scopeType = :scopeType
          and ra.scopeId = :scopeId
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        """)
    long countActiveUsersForRoleInScope(
        @Param("roleId") Long roleId,
        @Param("tenantId") Long tenantId,
        @Param("scopeType") String scopeType,
        @Param("scopeId") Long scopeId,
        @Param("now") LocalDateTime now
    );

    /**
     * 查询用户在指定 scope 下的活跃角色 ID 列表。
     */
    @Query("""
        select distinct ra.roleId
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.principalId = :userId
          and ra.tenantId = :tenantId
          and ra.scopeType = :scopeType
          and ra.scopeId = :scopeId
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        order by ra.roleId asc
        """)
    List<Long> findActiveRoleIdsForUserInScope(
        @Param("userId") Long userId,
        @Param("tenantId") Long tenantId,
        @Param("scopeType") String scopeType,
        @Param("scopeId") Long scopeId,
        @Param("now") LocalDateTime now
    );

    @Query("""
        select ra
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.principalId = :userId
          and ra.tenantId = :tenantId
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        order by ra.roleId asc
        """)
    List<RoleAssignment> findActiveAssignmentsForUserInTenant(
        @Param("userId") Long userId,
        @Param("tenantId") Long tenantId,
        @Param("now") LocalDateTime now
    );

    @Query("""
        select ra
        from RoleAssignment ra
        where ra.principalType = 'USER'
          and ra.roleId in :roleIds
          and ra.tenantId = :tenantId
          and ra.status = 'ACTIVE'
          and ra.startTime <= :now
          and (ra.endTime is null or ra.endTime > :now)
        order by ra.principalId asc, ra.roleId asc
        """)
    List<RoleAssignment> findActiveAssignmentsForRoleIdsInTenant(
        @Param("roleIds") Collection<Long> roleIds,
        @Param("tenantId") Long tenantId,
        @Param("now") LocalDateTime now
    );

}
