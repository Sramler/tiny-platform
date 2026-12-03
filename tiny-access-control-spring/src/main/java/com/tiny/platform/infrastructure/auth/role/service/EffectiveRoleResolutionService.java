package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.infrastructure.auth.role.domain.RoleHierarchy;
import com.tiny.platform.infrastructure.auth.role.repository.RoleHierarchyRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.identityaccess.application.port.RoleHierarchyReader;
import com.tiny.platform.identityaccess.application.port.RoleHierarchyReader.RoleHierarchyEdge;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 解析用户在某租户下的有效角色，仅基于 role_assignment。
 */
@Service
public class EffectiveRoleResolutionService {

    private final RoleRepository roleRepository;
    private final RoleAssignmentSyncService roleAssignmentSyncService;
    private final RoleHierarchyReader roleHierarchyReader;

    @Autowired
    public EffectiveRoleResolutionService(RoleRepository roleRepository,
                                          RoleAssignmentSyncService roleAssignmentSyncService,
                                          RoleHierarchyReader roleHierarchyReader) {
        this.roleRepository = roleRepository;
        this.roleAssignmentSyncService = roleAssignmentSyncService;
        this.roleHierarchyReader = roleHierarchyReader;
    }

    /** Compatibility constructor for existing unit tests. */
    public EffectiveRoleResolutionService(RoleRepository roleRepository,
                                          RoleAssignmentSyncService roleAssignmentSyncService,
                                          RoleHierarchyRepository roleHierarchyRepository) {
        this(roleRepository, roleAssignmentSyncService, new RoleHierarchyReader() {
            @Override
            public List<RoleHierarchyEdge> findParents(Long tenantId, Collection<Long> childRoleIds) {
                List<RoleHierarchy> rows = tenantId == null
                    ? roleHierarchyRepository.findByTenantIdIsNullAndChildRoleIdIn(childRoleIds)
                    : roleHierarchyRepository.findByTenantIdAndChildRoleIdIn(tenantId, childRoleIds);
                return rows.stream().map(row -> new RoleHierarchyEdge(row.getChildRoleId(), row.getParentRoleId())).toList();
            }

            @Override
            public List<RoleHierarchyEdge> findChildren(Long tenantId, Collection<Long> parentRoleIds) {
                List<RoleHierarchy> rows = tenantId == null
                    ? roleHierarchyRepository.findByTenantIdIsNullAndParentRoleIdIn(parentRoleIds)
                    : roleHierarchyRepository.findByTenantIdAndParentRoleIdIn(tenantId, parentRoleIds);
                return rows.stream().map(row -> new RoleHierarchyEdge(row.getChildRoleId(), row.getParentRoleId())).toList();
            }
        });
    }

    @Transactional(readOnly = true)
    public List<Long> findEffectiveRoleIdsForUserInTenant(Long userId, Long tenantId) {
        return findEffectiveRoleIdsForUserInTenant(userId, tenantId, "TENANT", tenantId);
    }

    /**
     * 解析用户在租户内、指定 active scope 下的有效角色。
     *
     * <p>说明：</p>
     * <ul>
     *   <li>{@code activeScopeType=TENANT}：只包含租户级赋权（兼容既有行为）。</li>
     *   <li>{@code activeScopeType=ORG/DEPT}：包含租户级赋权 + 当前 scope 下赋权（不自动合并其它 org/dept）。</li>
     * </ul>
     */
    @Transactional(readOnly = true)
    public List<Long> findEffectiveRoleIdsForUserInTenant(Long userId, Long tenantId, String activeScopeType, Long activeScopeId) {
        if (userId == null || tenantId == null || tenantId <= 0) {
            return List.of();
        }
        String normalizedScopeType = activeScopeType == null ? "TENANT" : activeScopeType.trim().toUpperCase(java.util.Locale.ROOT);
        List<Long> assignmentRoleIds;
        if(!"TENANT".equals(normalizedScopeType)||!java.util.Objects.equals(tenantId,activeScopeId))throw new org.springframework.security.access.AccessDeniedException("Exact native tenant role scope required");
        assignmentRoleIds=roleAssignmentSyncService.findActiveRoleIdsForUserInScope(userId,tenantId,"TENANT",tenantId);
        if (!assignmentRoleIds.isEmpty()) {
            return expandRoleHierarchy(tenantId, assignmentRoleIds).stream()
                .sorted()
                .collect(Collectors.toList());
        }
        return List.of();
    }

    @Transactional(readOnly = true)
    public List<Long> findEffectiveRoleIdsForUserInPlatform(Long userId) {
        if (userId == null || userId <= 0) {
            return List.of();
        }
        return expandPlatformAssignedRoles(roleAssignmentSyncService.findActiveRoleIdsForUserInPlatform(userId));
    }

    /** Expands direct roles already read from the current platform assignments. */
    @Transactional(readOnly = true)
    public List<Long> expandPlatformAssignedRoles(List<Long> assignmentRoleIds) {
        return expandRoleHierarchy(null, assignmentRoleIds).stream().sorted().collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public Set<Role> findEffectiveRolesForUserInTenant(Long userId, Long tenantId) {
        List<Long> effectiveRoleIds = findEffectiveRoleIdsForUserInTenant(userId, tenantId);
        if (!effectiveRoleIds.isEmpty()) {
            return new LinkedHashSet<>(roleRepository.findByIdInAndTenantIdOrderByIdAsc(effectiveRoleIds, tenantId));
        }
        return Set.of();
    }

    @Transactional(readOnly = true)
    public Set<Role> findEffectiveRolesForUserInPlatform(Long userId) {
        List<Long> effectiveRoleIds = findEffectiveRoleIdsForUserInPlatform(userId);
        if (!effectiveRoleIds.isEmpty()) {
            return new LinkedHashSet<>(roleRepository.findByIdInAndTenantIdIsNullOrderByIdAsc(effectiveRoleIds));
        }
        return Set.of();
    }

    @Transactional(readOnly = true)
    public List<Long> findEffectiveUserIdsForRoleInTenant(Long roleId, Long tenantId) {
        Set<Long> effectiveRoleIds = expandChildRoleHierarchy(tenantId, List.of(roleId));
        if (effectiveRoleIds.isEmpty()) {
            return List.of();
        }
        return roleAssignmentSyncService.findActiveUserIdsForRolesInTenant(effectiveRoleIds, tenantId);
    }

    private Set<Long> expandRoleHierarchy(Long tenantId, Collection<Long> directRoleIds) {
        if (directRoleIds == null || directRoleIds.isEmpty()) {
            return Set.of();
        }
        boolean platformScope = tenantId == null;
        if (!platformScope && (tenantId == null || tenantId.longValue() <= 0L)) {
            return Set.of();
        }

        Set<Long> effective = new LinkedHashSet<>(directRoleIds);
        Set<Long> frontier = new LinkedHashSet<>(directRoleIds);

        // child -> parent expansion. Keep runtime semantics aligned with RBAC3 constraint checks.
        int guard = 0;
        while (!frontier.isEmpty() && guard++ < 50) {
            List<RoleHierarchyEdge> edges = roleHierarchyReader.findParents(platformScope ? null : tenantId, frontier);
            if (edges.isEmpty()) {
                break;
            }
            Set<Long> next = new LinkedHashSet<>();
            for (RoleHierarchyEdge edge : edges) {
                Long parentRoleId = edge.parentRoleId();
                if (parentRoleId == null) {
                    continue;
                }
                if (effective.add(parentRoleId)) {
                    next.add(parentRoleId);
                }
            }
            frontier = next;
        }

        return effective;
    }

    private Set<Long> expandChildRoleHierarchy(Long tenantId, Collection<Long> parentRoleIds) {
        if (tenantId == null || tenantId <= 0 || parentRoleIds == null || parentRoleIds.isEmpty()) {
            return Set.of();
        }

        Set<Long> effective = new LinkedHashSet<>(parentRoleIds);
        Set<Long> frontier = new LinkedHashSet<>(parentRoleIds);

        // parent -> child expansion. Used only for reverse lookup of effective principals.
        int guard = 0;
        while (!frontier.isEmpty() && guard++ < 50) {
            List<RoleHierarchyEdge> edges = roleHierarchyReader.findChildren(tenantId, frontier);
            if (edges.isEmpty()) {
                break;
            }
            Set<Long> next = new LinkedHashSet<>();
            for (RoleHierarchyEdge edge : edges) {
                Long childRoleId = edge.childRoleId();
                if (childRoleId == null) {
                    continue;
                }
                if (effective.add(childRoleId)) {
                    next.add(childRoleId);
                }
            }
            frontier = next;
        }

        return effective;
    }
}
