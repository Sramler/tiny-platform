package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.identityaccess.application.service.RoleConstraintService;

import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.infrastructure.auth.role.domain.RoleHierarchy;
import com.tiny.platform.infrastructure.auth.role.domain.RoleConstraintViolationLog;
import com.tiny.platform.infrastructure.auth.role.domain.RoleCardinality;
import com.tiny.platform.infrastructure.auth.role.domain.RoleMutex;
import com.tiny.platform.infrastructure.auth.role.domain.RolePrerequisite;
import com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleCardinalityRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleHierarchyRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleMutexRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RolePrerequisiteRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.Set;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Role assignment invariants. PBAC calls use current locked, detached constraint facts and always enforce violations.
 */
@Service
public class RoleConstraintServiceImpl implements RoleConstraintService {

    private static final Logger logger = LoggerFactory.getLogger(RoleConstraintServiceImpl.class);


    private final RoleHierarchyRepository roleHierarchyRepository;
    private final RoleMutexRepository roleMutexRepository;
    private final RoleConstraintViolationLogWriteService violationLogWriteService;
    private final RolePrerequisiteRepository rolePrerequisiteRepository;
    private final RoleCardinalityRepository roleCardinalityRepository;
    private final RoleAssignmentRepository roleAssignmentRepository;
    private final RoleRepository roleRepository;
    private final JdbcRoleConstraintSnapshotReader currentConstraints;

    public RoleConstraintServiceImpl(
        RoleHierarchyRepository roleHierarchyRepository,
        RoleMutexRepository roleMutexRepository,
        RoleConstraintViolationLogWriteService violationLogWriteService,
        RolePrerequisiteRepository rolePrerequisiteRepository,
        RoleCardinalityRepository roleCardinalityRepository,
        RoleAssignmentRepository roleAssignmentRepository,
        RoleRepository roleRepository,
        JdbcRoleConstraintSnapshotReader currentConstraints
    ) {
        this.roleHierarchyRepository = roleHierarchyRepository;
        this.roleMutexRepository = roleMutexRepository;
        this.violationLogWriteService = violationLogWriteService;
        this.rolePrerequisiteRepository = rolePrerequisiteRepository;
        this.roleCardinalityRepository = roleCardinalityRepository;
        this.roleAssignmentRepository = roleAssignmentRepository;
        this.roleRepository = roleRepository;
        this.currentConstraints = java.util.Objects.requireNonNull(currentConstraints);
    }


    @Override
    public void validateCurrentAssignments(String principalType,Long principalId,Long tenantId,String scopeType,Long scopeId,
            List<Long> roleIdsToGrant,LocalDateTime observedAt) {
        boolean exactPlatform = tenantId == null && "PLATFORM".equals(scopeType) && scopeId == null;
        boolean exactTenant = tenantId != null && tenantId > 0 && "TENANT".equals(scopeType) && tenantId.equals(scopeId);
        if(observedAt==null || principalId==null || principalId<=0 || !"USER".equals(principalType)
                || !(exactPlatform || exactTenant)
                || roleIdsToGrant==null || roleIdsToGrant.stream().anyMatch(id->id==null||id<=0))
            throw new IllegalArgumentException("Exact current platform or tenant assignment facts required");
        validate(principalType,principalId,tenantId,scopeType,scopeId,roleIdsToGrant,observedAt);
    }

    private void validate(String principalType,Long principalId,Long tenantId,String scopeType,Long scopeId,
            List<Long> roleIdsToGrant,LocalDateTime observedAt) {
        if (roleIdsToGrant == null || roleIdsToGrant.isEmpty()) {
            return;
        }
        boolean platformScope = tenantId == null;
        if (!platformScope && (tenantId == null || tenantId <= 0)) {
            return;
        }
        String normalizedScopeType = scopeType == null ? "" : scopeType.trim().toUpperCase(java.util.Locale.ROOT);

        Set<Long> directRoleIds = new LinkedHashSet<>(roleIdsToGrant);
        if (platformScope) {
            assertPlatformAssignableRoleIds(directRoleIds);
        }

        boolean violated = false;
        List<String> violationSummaries = new ArrayList<>();
        var snapshot=currentConstraints.read(tenantId,directRoleIds);
        Set<Long> effectiveRoleIds = expandRoleHierarchy(tenantId, directRoleIds, snapshot);
        for(Long roleId:effectiveRoleIds) {
            var role=roleRepository.findById(roleId).orElseThrow(()->new IllegalStateException("Missing constrained role"));
            if(!java.util.Objects.equals(tenantId,role.getTenantId())||!(platformScope?"PLATFORM":"TENANT").equals(role.getRoleLevel()))throw new IllegalStateException("Constrained role is outside current scope");
        }
        if (!effectiveRoleIds.equals(directRoleIds)) {
            logger.debug(
                "RBAC3 role_hierarchy expanded: tenantId={}, principalType={}, principalId={}, scopeType={}, scopeId={}, directRoleIds={}, effectiveRoleIds={}",
                tenantId,
                principalType,
                principalId,
                scopeType,
                scopeId,
                directRoleIds,
                effectiveRoleIds
            );
        }

        List<RoleMutex> rules = snapshot.mutex().stream().filter(rule->effectiveRoleIds.contains(rule.getLeftRoleId())||effectiveRoleIds.contains(rule.getRightRoleId())).toList();
        if (!rules.isEmpty()) {
            List<String> conflicts = new ArrayList<>();
            for (RoleMutex rule : rules) {
                Long left = rule.getLeftRoleId();
                Long right = rule.getRightRoleId();
                if (left == null || right == null) {
                    continue;
                }
                if (effectiveRoleIds.contains(left) && effectiveRoleIds.contains(right)) {
                    conflicts.add(left + "&" + right);
                }
            }

            if (!conflicts.isEmpty()) {
                logger.debug(
                    "RBAC3 role_mutex violation: tenantId={}, principalType={}, principalId={}, scopeType={}, scopeId={}, roleIdsToGrant={}, conflicts={}",
                    tenantId,
                    principalType,
                    principalId,
                    scopeType,
                    scopeId,
                    effectiveRoleIds,
                    conflicts
                );

                RoleConstraintViolationLog log = new RoleConstraintViolationLog();
                log.setTenantId(tenantId);
                log.setPrincipalType(principalType == null ? "" : principalType);
                log.setPrincipalId(principalId);
                log.setScopeType(normalizedScopeType);
                log.setScopeId(scopeId);
                log.setViolationType("MUTEX");
                log.setViolationCode("ROLE_CONFLICT_MUTEX");
                log.setDirectRoleIds(joinIds(directRoleIds));
                log.setEffectiveRoleIds(joinIds(effectiveRoleIds));
                log.setDetails("{\"conflicts\":\"" + String.join(",", conflicts) + "\"}");
                violationLogWriteService.write(log);
                violated = true;
                violationSummaries.add("互斥角色冲突: " + String.join(", ", conflicts));
            }
        }

        // role_prerequisite: check prerequisites for directly granted roles against effective roles.
        List<RolePrerequisite> prerequisites = snapshot.prerequisites().stream().filter(rule->directRoleIds.contains(rule.getRoleId())).toList();
        if (!prerequisites.isEmpty()) {
            Map<Long, List<Long>> missingByRole = new LinkedHashMap<>();
            for (RolePrerequisite rp : prerequisites) {
                Long roleId = rp.getRoleId();
                Long requiredRoleId = rp.getRequiredRoleId();
                if (roleId == null || requiredRoleId == null) {
                    continue;
                }
                if (!effectiveRoleIds.contains(requiredRoleId)) {
                    missingByRole.computeIfAbsent(roleId, ignored -> new ArrayList<>()).add(requiredRoleId);
                }
            }

            if (!missingByRole.isEmpty()) {
                logger.debug(
                    "RBAC3 role_prerequisite missing: tenantId={}, principalType={}, principalId={}, scopeType={}, scopeId={}, directRoleIds={}, missingByRole={}",
                    tenantId,
                    principalType,
                    principalId,
                    scopeType,
                    scopeId,
                    directRoleIds,
                    missingByRole
                );

                RoleConstraintViolationLog log = new RoleConstraintViolationLog();
                log.setTenantId(tenantId);
                log.setPrincipalType(principalType == null ? "" : principalType);
                log.setPrincipalId(principalId);
                log.setScopeType(normalizedScopeType);
                log.setScopeId(scopeId);
                log.setViolationType("PREREQUISITE");
                log.setViolationCode("ROLE_CONFLICT_PREREQUISITE_MISSING");
                log.setDirectRoleIds(joinIds(directRoleIds));
                log.setEffectiveRoleIds(joinIds(effectiveRoleIds));
                log.setDetails("{\"missingByRole\":\"" + missingByRole + "\"}");
                violationLogWriteService.write(log);
                violated = true;
                violationSummaries.add("缺少前置角色: " + formatMissingByRole(missingByRole));
            }
        }

        // role_cardinality: limit number of active assignments within scope.
        // Supports the validated USER principal and exact PLATFORM/TENANT scope.
        if ("USER".equals(principalType)
            && principalId != null
            && !normalizedScopeType.isBlank()
            && (platformScope || scopeId != null)) {
            String st = normalizedScopeType;
            List<RoleCardinality> limits = snapshot.cardinality().stream().filter(rule->st.equals(rule.getScopeType())&&effectiveRoleIds.contains(rule.getRoleId())).toList();
            if (!limits.isEmpty()) {
                LocalDateTime now = observedAt;
                List<Long> existingRoleIds = roleAssignmentRepository.findCurrentUserRoleIdsInExactScopeForUpdate(principalId,tenantId,st,scopeId,now.toString());
                if(existingRoleIds.size()>10000)throw new IllegalStateException("Role assignment cardinality budget exceeded");

                List<String> exceeded = new ArrayList<>();
                for (RoleCardinality limit : limits) {
                    Long roleId = limit.getRoleId();
                    Integer max = limit.getMaxAssignments();
                    if (roleId == null || max == null || max <= 0) {
                        throw new IllegalStateException("Invalid mandatory role cardinality constraint");
                    }

                    var currentUsers=roleAssignmentRepository.findCurrentRoleUserIdsInExactScopeForUpdate(roleId,tenantId,st,scopeId,now.toString());
                    if(currentUsers.size()>10000)throw new IllegalStateException("Role assignment cardinality budget exceeded");
                    long current=new java.util.HashSet<>(currentUsers).size();
                    int delta = existingRoleIds.contains(roleId) ? 0 : 1;
                    if (current + delta > max) {
                        exceeded.add(roleId + ":" + (current + delta) + "/" + max);
                    }
                }

                if (!exceeded.isEmpty()) {
                    logger.debug(
                        "RBAC3 role_cardinality exceeded: tenantId={}, principalType={}, principalId={}, scopeType={}, scopeId={}, exceeded={}",
                        tenantId,
                        principalType,
                        principalId,
                        scopeType,
                        scopeId,
                        exceeded
                    );

                    RoleConstraintViolationLog log = new RoleConstraintViolationLog();
                    log.setTenantId(tenantId);
                    log.setPrincipalType(principalType);
                    log.setPrincipalId(principalId);
                    log.setScopeType(normalizedScopeType);
                    log.setScopeId(scopeId);
                    log.setViolationType("CARDINALITY");
                    log.setViolationCode("ROLE_CONFLICT_CARDINALITY_EXCEEDED");
                    log.setDirectRoleIds(joinIds(directRoleIds));
                    log.setEffectiveRoleIds(joinIds(effectiveRoleIds));
                    log.setDetails("{\"exceeded\":\"" + String.join(",", exceeded) + "\"}");
                    violationLogWriteService.write(log);
                    violated = true;
                    violationSummaries.add("角色基数超限: " + String.join(", ", exceeded));
                }
            }
        }

        if (violated) {
            String detail = buildEnforceMessage(normalizedScopeType, scopeId, violationSummaries);
            logger.info(
                "RBAC3 enforce blocked assignment: tenantId={}, principalType={}, principalId={}, scopeType={}, scopeId={}, detail={}",
                tenantId,
                principalType,
                principalId,
                normalizedScopeType,
                scopeId,
                detail
            );
            throw new BusinessException(ErrorCode.RESOURCE_CONFLICT, detail);
        }
    }


    /**
     * Fail-closed：平台赋权不得引用租户角色 ID 或非 PLATFORM 模板角色，避免 tenant roleId 进入平台 RBAC3 语义。
     */
    private void assertPlatformAssignableRoleIds(Collection<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        List<Long> idList = roleIds.stream().filter(Objects::nonNull).distinct().toList();
        List<Role> roles = roleRepository.findByIdInAndTenantIdIsNullOrderByIdAsc(idList);
        if (roles.size() != idList.size()
            || roles.stream().anyMatch(role -> role.getTenantId() != null
                || !"PLATFORM".equalsIgnoreCase(role.getRoleLevel()))) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "平台赋权仅允许 tenant_id IS NULL + role_level=PLATFORM 的平台角色");
        }
    }



    private Set<Long> parseCsvLongIds(String raw) {
        if (raw == null || raw.isBlank()) {
            return Collections.emptySet();
        }
        Set<Long> ids = new HashSet<>();
        for (String part : raw.split(",")) {
            String s = part == null ? "" : part.trim();
            if (s.isEmpty()) {
                continue;
            }
            try {
                ids.add(Long.parseLong(s));
            } catch (NumberFormatException ignored) {
                // fail-safe: ignore invalid entries
            }
        }
        return ids.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(ids);
    }

    private String joinIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return null;
        }
        StringJoiner joiner = new StringJoiner(",");
        for (Long id : ids) {
            if (id != null) {
                joiner.add(String.valueOf(id));
            }
        }
        String joined = joiner.toString();
        return joined.isBlank() ? null : joined;
    }

    private String formatMissingByRole(Map<Long, List<Long>> missingByRole) {
        if (missingByRole == null || missingByRole.isEmpty()) {
            return "";
        }
        List<String> entries = new ArrayList<>();
        for (Map.Entry<Long, List<Long>> entry : missingByRole.entrySet()) {
            entries.add(entry.getKey() + " <- " + joinIds(entry.getValue()));
        }
        return String.join("; ", entries);
    }

    private String buildEnforceMessage(String scopeType, Long scopeId, List<String> violationSummaries) {
        StringBuilder message = new StringBuilder("RBAC3 enforce 已阻断本次赋权");
        if (scopeType != null && !scopeType.isBlank()) {
            message.append("（scope=").append(scopeType);
            if (scopeId != null) {
                message.append(":").append(scopeId);
            }
            message.append("）");
        }
        if (violationSummaries != null && !violationSummaries.isEmpty()) {
            message.append(": ").append(String.join("；", violationSummaries));
        }
        return message.toString();
    }

    private Set<Long> expandRoleHierarchy(Long tenantId, Collection<Long> directRoleIds, JdbcRoleConstraintSnapshotReader.Snapshot snapshot) {
        if (directRoleIds == null || directRoleIds.isEmpty()) {
            return Set.of();
        }
        boolean platformScope = tenantId == null;

        Set<Long> effective = new LinkedHashSet<>(directRoleIds);
        Set<Long> frontier = new LinkedHashSet<>(directRoleIds);
        Map<Long,Set<Long>> edgesByChild=new java.util.HashMap<>();

        // Iterate upwards: child -> parent. Use visited set to avoid infinite loops on bad configs.
        // Reject cycles and incomplete expansion before accepting assignments.
        int guard = 0;
        while (!frontier.isEmpty() && guard++ < 50) {
            Set<Long> currentFrontier=frontier;
            List<RoleHierarchy> edges = snapshot.hierarchy().stream().filter(edge->currentFrontier.contains(edge.getChildRoleId())).toList();
            if (edges.isEmpty()) {
                frontier=Set.of();break;
            }
            Set<Long> next = new LinkedHashSet<>();
            for (RoleHierarchy edge : edges) {
                Long parent = edge.getParentRoleId();
                if(parent==null||edge.getChildRoleId()==null) {
                    throw new IllegalStateException("Invalid role hierarchy edge");
                }
                edgesByChild.computeIfAbsent(edge.getChildRoleId(),ignored->new LinkedHashSet<>()).add(parent);
                if (effective.add(parent)) {
                    next.add(parent);
                }
            }
            frontier = next;
        }

         {
            if(!frontier.isEmpty())throw new IllegalStateException("Role hierarchy exceeds evaluation budget");
            var complete=new java.util.HashSet<Long>();
            for(Long role:effective)assertAcyclic(role,edgesByChild,new java.util.HashSet<>(),complete);
        }
        return effective;
    }
    private void assertAcyclic(Long role,Map<Long,Set<Long>> graph,Set<Long> visiting,Set<Long> complete) {
        if(complete.contains(role))return;
        if(!visiting.add(role))throw new IllegalStateException("Role hierarchy cycle");
        for(Long parent:graph.getOrDefault(role,Set.of()))assertAcyclic(parent,graph,visiting,complete);
        visiting.remove(role);complete.add(role);
    }
}
