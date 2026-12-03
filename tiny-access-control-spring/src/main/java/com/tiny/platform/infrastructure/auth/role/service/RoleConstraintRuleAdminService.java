package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.infrastructure.auth.role.domain.RoleCardinality;
import com.tiny.platform.infrastructure.auth.role.domain.RoleHierarchy;
import com.tiny.platform.infrastructure.auth.role.domain.RoleMutex;
import com.tiny.platform.infrastructure.auth.role.domain.RolePrerequisite;
import com.tiny.platform.infrastructure.auth.role.repository.RoleCardinalityRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleHierarchyRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleMutexRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RolePrerequisiteRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * PBAC rule commands: final policy execution owns each mutation transaction.
 *
 * <p>Provide a single place to enforce basic invariants (cycle prevention, normalization, validation)
 * before rules are persisted and later used in runtime enforcement.</p>
 */
@Service
public class RoleConstraintRuleAdminService {

    private final RoleHierarchyRepository roleHierarchyRepository;
    private final RoleMutexRepository roleMutexRepository;
    private final RoleCardinalityRepository roleCardinalityRepository;
    private final RolePrerequisiteRepository rolePrerequisiteRepository;
    private final RoleRepository roleRepository;
    private final RoleConstraintMutationPolicy mutationPolicy;

    public RoleConstraintRuleAdminService(
        RoleHierarchyRepository roleHierarchyRepository,
        RoleMutexRepository roleMutexRepository,
        RoleCardinalityRepository roleCardinalityRepository,
        RolePrerequisiteRepository rolePrerequisiteRepository,
        RoleRepository roleRepository,
        RoleConstraintMutationPolicy mutationPolicy
    ) {
        this.roleHierarchyRepository = roleHierarchyRepository;
        this.roleMutexRepository = roleMutexRepository;
        this.roleCardinalityRepository = roleCardinalityRepository;
        this.rolePrerequisiteRepository = rolePrerequisiteRepository;
        this.roleRepository = roleRepository;
        this.mutationPolicy = java.util.Objects.requireNonNull(mutationPolicy);
    }

    public void upsertRoleHierarchyEdge(Long tenantId, Long childRoleId, Long parentRoleId) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(tenantId,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.HIERARCHY,childRoleId,parentRoleId,null,null,false), () -> {
        requirePositive(tenantId, "tenantId");
        upsertRoleHierarchyEdgeInternal(tenantId, childRoleId, parentRoleId, false);
            });
    }

    public void upsertPlatformRoleHierarchyEdge(Long childRoleId, Long parentRoleId) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(null,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.HIERARCHY,childRoleId,parentRoleId,null,null,false), () -> {
        assertPlatformRoles(List.of(childRoleId, parentRoleId));
        upsertRoleHierarchyEdgeInternal(null, childRoleId, parentRoleId, true);
            });
    }

    private void upsertRoleHierarchyEdgeInternal(Long tenantId, Long childRoleId, Long parentRoleId, boolean platformScope) {
        requirePositive(childRoleId, "childRoleId");
        requirePositive(parentRoleId, "parentRoleId");
        if (Objects.equals(childRoleId, parentRoleId)) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "role_hierarchy 不允许 parent=child");
        }
        if (wouldCreateCycle(tenantId, childRoleId, parentRoleId, platformScope)) {
            throw new BusinessException(ErrorCode.RESOURCE_CONFLICT, "role_hierarchy 不允许形成环");
        }

        if (platformScope) {
            roleHierarchyRepository.deleteByTenantIdIsNullAndChildRoleIdAndParentRoleId(childRoleId, parentRoleId);
        } else {
            roleHierarchyRepository.deleteByTenantIdAndChildRoleIdAndParentRoleId(tenantId, childRoleId, parentRoleId);
        }
        RoleHierarchy edge = new RoleHierarchy();
        edge.setTenantId(tenantId);
        edge.setChildRoleId(childRoleId);
        edge.setParentRoleId(parentRoleId);
        roleHierarchyRepository.save(edge);
    }



    public void deleteRoleHierarchyEdge(Long tenantId, Long childRoleId, Long parentRoleId) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(tenantId,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.HIERARCHY,childRoleId,parentRoleId,null,null,true), () -> {
        requirePositive(tenantId, "tenantId");
        requirePositive(childRoleId, "childRoleId");
        requirePositive(parentRoleId, "parentRoleId");
        roleHierarchyRepository.deleteByTenantIdAndChildRoleIdAndParentRoleId(tenantId, childRoleId, parentRoleId);
            });
    }

    public void deletePlatformRoleHierarchyEdge(Long childRoleId, Long parentRoleId) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(null,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.HIERARCHY,childRoleId,parentRoleId,null,null,true), () -> {
        requirePositive(childRoleId, "childRoleId");
        requirePositive(parentRoleId, "parentRoleId");
        roleHierarchyRepository.deleteByTenantIdIsNullAndChildRoleIdAndParentRoleId(childRoleId, parentRoleId);
            });
    }

    public void upsertRoleMutex(Long tenantId, Long roleIdA, Long roleIdB) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(tenantId,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.MUTEX,roleIdA,roleIdB,null,null,false), () -> {
        requirePositive(tenantId, "tenantId");
        upsertRoleMutexInternal(tenantId, roleIdA, roleIdB, false);
            });
    }

    public void upsertPlatformRoleMutex(Long roleIdA, Long roleIdB) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(null,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.MUTEX,roleIdA,roleIdB,null,null,false), () -> {
        assertPlatformRoles(List.of(roleIdA, roleIdB));
        upsertRoleMutexInternal(null, roleIdA, roleIdB, true);
            });
    }

    private void upsertRoleMutexInternal(Long tenantId, Long roleIdA, Long roleIdB, boolean platformScope) {
        requirePositive(roleIdA, "roleIdA");
        requirePositive(roleIdB, "roleIdB");
        if (Objects.equals(roleIdA, roleIdB)) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "role_mutex 不允许 self-mutex");
        }
        long left = Math.min(roleIdA, roleIdB);
        long right = Math.max(roleIdA, roleIdB);

        if (platformScope) {
            roleMutexRepository.deleteByTenantIdIsNullAndLeftRoleIdAndRightRoleId(left, right);
        } else {
            roleMutexRepository.deleteByTenantIdAndLeftRoleIdAndRightRoleId(tenantId, left, right);
        }
        RoleMutex rule = new RoleMutex();
        rule.setTenantId(tenantId);
        rule.setLeftRoleId(left);
        rule.setRightRoleId(right);
        roleMutexRepository.save(rule);
    }



    public void deleteRoleMutex(Long tenantId, Long roleIdA, Long roleIdB) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(tenantId,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.MUTEX,roleIdA,roleIdB,null,null,true), () -> {
        requirePositive(tenantId, "tenantId");
        requirePositive(roleIdA, "roleIdA");
        requirePositive(roleIdB, "roleIdB");
        long left = Math.min(roleIdA, roleIdB);
        long right = Math.max(roleIdA, roleIdB);
        roleMutexRepository.deleteByTenantIdAndLeftRoleIdAndRightRoleId(tenantId, left, right);
            });
    }

    public void deletePlatformRoleMutex(Long roleIdA, Long roleIdB) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(null,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.MUTEX,roleIdA,roleIdB,null,null,true), () -> {
        requirePositive(roleIdA, "roleIdA");
        requirePositive(roleIdB, "roleIdB");
        long left = Math.min(roleIdA, roleIdB);
        long right = Math.max(roleIdA, roleIdB);
        roleMutexRepository.deleteByTenantIdIsNullAndLeftRoleIdAndRightRoleId(left, right);
            });
    }

    public void upsertRoleCardinality(Long tenantId, Long roleId, String scopeType, int maxAssignments) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(tenantId,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.CARDINALITY,roleId,null,scopeType,maxAssignments,false), () -> {
        requirePositive(tenantId, "tenantId");
        upsertRoleCardinalityInternal(tenantId, roleId, scopeType, maxAssignments, false);
            });
    }

    public void upsertPlatformRoleCardinality(Long roleId, String scopeType, int maxAssignments) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(null,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.CARDINALITY,roleId,null,scopeType,maxAssignments,false), () -> {
        assertPlatformRoles(List.of(roleId));
        upsertRoleCardinalityInternal(null, roleId, scopeType, maxAssignments, true);
            });
    }

    private void upsertRoleCardinalityInternal(Long tenantId, Long roleId, String scopeType, int maxAssignments, boolean platformScope) {
        requirePositive(roleId, "roleId");
        String st = scopeType == null ? "" : scopeType.trim();
        if (!"TENANT".equals(st) && !"PLATFORM".equals(st) && !"ORG".equals(st) && !"DEPT".equals(st)) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "role_cardinality scope_type 仅支持 PLATFORM/TENANT/ORG/DEPT");
        }
        if (maxAssignments <= 0) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "role_cardinality.max_assignments 必须为正整数");
        }

        if (platformScope) {
            roleCardinalityRepository.deleteByTenantIdIsNullAndRoleIdAndScopeType(roleId, st);
        } else {
            roleCardinalityRepository.deleteByTenantIdAndRoleIdAndScopeType(tenantId, roleId, st);
        }

        RoleCardinality rc = new RoleCardinality();
        rc.setTenantId(tenantId);
        rc.setRoleId(roleId);
        rc.setScopeType(st);
        rc.setMaxAssignments(maxAssignments);
        roleCardinalityRepository.save(rc);
    }



    public void deleteRoleCardinality(Long tenantId, Long roleId, String scopeType) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(tenantId,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.CARDINALITY,roleId,null,scopeType,null,true), () -> {
        requirePositive(tenantId, "tenantId");
        requirePositive(roleId, "roleId");
        String st = scopeType == null ? "" : scopeType.trim();
        roleCardinalityRepository.deleteByTenantIdAndRoleIdAndScopeType(tenantId, roleId, st);
            });
    }

    public void deletePlatformRoleCardinality(Long roleId, String scopeType) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(null,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.CARDINALITY,roleId,null,scopeType,null,true), () -> {
        requirePositive(roleId, "roleId");
        String st = scopeType == null ? "" : scopeType.trim();
        roleCardinalityRepository.deleteByTenantIdIsNullAndRoleIdAndScopeType(roleId, st);
            });
    }

    public void upsertRolePrerequisite(Long tenantId, Long roleId, Long requiredRoleId) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(tenantId,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.PREREQUISITE,roleId,requiredRoleId,null,null,false), () -> {
        requirePositive(tenantId, "tenantId");
        upsertRolePrerequisiteInternal(tenantId, roleId, requiredRoleId, false);
            });
    }

    public void upsertPlatformRolePrerequisite(Long roleId, Long requiredRoleId) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(null,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.PREREQUISITE,roleId,requiredRoleId,null,null,false), () -> {
        assertPlatformRoles(List.of(roleId, requiredRoleId));
        upsertRolePrerequisiteInternal(null, roleId, requiredRoleId, true);
            });
    }

    private void upsertRolePrerequisiteInternal(Long tenantId, Long roleId, Long requiredRoleId, boolean platformScope) {
        requirePositive(roleId, "roleId");
        requirePositive(requiredRoleId, "requiredRoleId");
        if (Objects.equals(roleId, requiredRoleId)) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "role_prerequisite 不允许 self prerequisite");
        }

        if (platformScope) {
            rolePrerequisiteRepository.deleteByTenantIdIsNullAndRoleIdAndRequiredRoleId(roleId, requiredRoleId);
        } else {
            rolePrerequisiteRepository.deleteByTenantIdAndRoleIdAndRequiredRoleId(tenantId, roleId, requiredRoleId);
        }
        RolePrerequisite rp = new RolePrerequisite();
        rp.setTenantId(tenantId);
        rp.setRoleId(roleId);
        rp.setRequiredRoleId(requiredRoleId);
        rolePrerequisiteRepository.save(rp);
    }



    public void deleteRolePrerequisite(Long tenantId, Long roleId, Long requiredRoleId) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(tenantId,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.PREREQUISITE,roleId,requiredRoleId,null,null,true), () -> {
        requirePositive(tenantId, "tenantId");
        requirePositive(roleId, "roleId");
        requirePositive(requiredRoleId, "requiredRoleId");
        rolePrerequisiteRepository.deleteByTenantIdAndRoleIdAndRequiredRoleId(tenantId, roleId, requiredRoleId);
            });
    }

    public void deletePlatformRolePrerequisite(Long roleId, Long requiredRoleId) {
        mutationPolicy.execute(new RoleConstraintMutationPolicy.Command(null,com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind.PREREQUISITE,roleId,requiredRoleId,null,null,true), () -> {
        requirePositive(roleId, "roleId");
        requirePositive(requiredRoleId, "requiredRoleId");
        rolePrerequisiteRepository.deleteByTenantIdIsNullAndRoleIdAndRequiredRoleId(roleId, requiredRoleId);
            });
    }

    private void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, field + " 必须为正整数");
        }
    }

    private void assertPlatformRoles(List<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        Set<Long> distinctRoleIds = new LinkedHashSet<>();
        for (Long roleId : roleIds) {
            requirePositive(roleId, "roleId");
            distinctRoleIds.add(roleId);
        }
        var roles = roleRepository.findByIdInAndTenantIdIsNullOrderByIdAsc(distinctRoleIds.stream().toList());
        if (roles.size() != distinctRoleIds.size()
            || roles.stream().anyMatch(role -> role.getTenantId() != null
                || !"PLATFORM".equalsIgnoreCase(role.getRoleLevel()))) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "平台 RBAC3 约束仅允许引用 tenant_id IS NULL + role_level=PLATFORM 的平台角色");
        }
    }

    /**
     * Adding edge (child -> parent) creates a cycle iff parent can reach child via existing parent links.
     */
    private boolean wouldCreateCycle(Long tenantId, Long childRoleId, Long parentRoleId, boolean platformScope) {
        Set<Long> visited = new HashSet<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        queue.add(parentRoleId);
        visited.add(parentRoleId);

        int guard = 0;
        while (!queue.isEmpty() && guard++ < 200) {
            Long node = queue.removeFirst();
            if (Objects.equals(node, childRoleId)) {
                return true;
            }
            List<RoleHierarchy> edges = platformScope
                ? roleHierarchyRepository.findByTenantIdIsNullAndChildRoleIdIn(List.of(node))
                : roleHierarchyRepository.findByTenantIdAndChildRoleIdIn(tenantId, List.of(node));
            for (RoleHierarchy edge : edges) {
                Long next = edge.getParentRoleId();
                if (next == null) {
                    continue;
                }
                if (visited.add(next)) {
                    queue.addLast(next);
                }
            }
        }
        if (!queue.isEmpty()) {
            throw new BusinessException(ErrorCode.RESOURCE_CONFLICT, "角色继承图超过校验预算，拒绝写入");
        }
        return false;
    }
}
