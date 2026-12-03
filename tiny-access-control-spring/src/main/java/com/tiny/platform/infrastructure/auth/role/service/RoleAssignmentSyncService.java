package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.identityaccess.application.service.RoleConstraintService;

import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditEventType;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.auth.role.domain.RoleAssignment;
import com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository;
import com.tiny.platform.infrastructure.auth.user.domain.TenantUser;
import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class RoleAssignmentSyncService {

    private static final String ACTIVE = "ACTIVE";
    private static final String PRINCIPAL_TYPE_USER = "USER";
    private static final String SCOPE_TYPE_PLATFORM = "PLATFORM";
    private static final String SCOPE_TYPE_TENANT = "TENANT";

    private final UserRepository userRepository;
    private final TenantUserRepository tenantUserRepository;
    private final RoleAssignmentRepository roleAssignmentRepository;
    private final RoleConstraintService roleConstraintService;
    private final AuthorizationAuditService auditService;
    private java.time.Clock clock=java.time.Clock.systemDefaultZone();

    @org.springframework.beans.factory.annotation.Value("${tiny.pbac.stored-time-zone}")
    void configureStoredTimeZone(String zone){clock=java.time.Clock.system(java.time.ZoneId.of(zone));}

    void useClock(java.time.Clock value){clock=java.util.Objects.requireNonNull(value);}

    public RoleAssignmentSyncService(TenantUserRepository tenantUserRepository,


                                     RoleAssignmentRepository roleAssignmentRepository,
                                     RoleConstraintService roleConstraintService,
                                     AuthorizationAuditService auditService,
                                     UserRepository userRepository) {
        this.userRepository = userRepository;
        this.tenantUserRepository = tenantUserRepository;
        this.roleAssignmentRepository = roleAssignmentRepository;
        this.roleConstraintService = roleConstraintService;
        this.auditService = auditService;
    }

    @Transactional
    public void ensureTenantMembership(Long userId, Long tenantId, boolean isDefault) {
        if (userId == null || userId <= 0 || tenantId == null || tenantId <= 0) {
            throw BusinessException.validationError("明确的用户及租户身份必填");
        }
        if (userRepository.lockIdentityForRoleMutation(userId).isEmpty()) {
            throw BusinessException.notFound("成员目标用户不存在");
        }
        var existing = tenantUserRepository.findCurrentMembershipStateForUpdate(tenantId, userId);
        if (existing.isPresent()) {
            requireActiveMembership(existing.get());
            return;
        }
        TenantUser membership = new TenantUser();
        membership.setTenantId(tenantId);
        membership.setUserId(userId);
        membership.setStatus(ACTIVE);
        membership.setIsDefault(isDefault);
        membership.setLastActivatedAt(LocalDateTime.now(clock));
        tenantUserRepository.save(membership);
    }

    private void requireActiveMembership(String state) {
        if (!ACTIVE.equals(state)) {
            throw new org.springframework.security.access.AccessDeniedException("成员必须处于活动状态；恢复须经独立成员命令");
        }
    }


    /** Apply only explicit deltas after the caller's PEP; preserve every unmentioned source row. */
    @Transactional
    public void applyUserPlatformRoleChanges(Long userId, com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta delta, LocalDateTime observedAt) {
        if(userId==null || userId<=0 || delta==null || observedAt==null) throw BusinessException.validationError("无效的平台角色变更");
        lockPlatformRoleMutation(userId);
        List<Long> previous=roleAssignmentRepository.findCurrentPlatformRoleIdsForUpdate(userId,observedAt.toString());
        assertPlatformSourcesCurrent(userId, previous, delta.addRoleIds(), delta.removeRoleIds());
        Set<Long> desired=new LinkedHashSet<>(previous);
        desired.removeAll(delta.removeRoleIds());desired.addAll(delta.addRoleIds());
        roleConstraintService.validateCurrentAssignments(PRINCIPAL_TYPE_USER,userId,null,SCOPE_TYPE_PLATFORM,null,new ArrayList<>(desired),observedAt);
        for(Long roleId:delta.removeRoleIds()) roleAssignmentRepository.deleteUserPlatformRole(userId,roleId);
        for(Long roleId:delta.addRoleIds()) if(!previous.contains(roleId)) {
            roleAssignmentRepository.deleteUserPlatformRole(userId,roleId);
            savePlatformAssignments(userId,List.of(roleId),observedAt);
        }
        roleAssignmentRepository.flush();
        auditService.logSuccess(AuthorizationAuditEventType.ROLE_ASSIGNMENT_REPLACE,null,userId,null,SCOPE_TYPE_PLATFORM,null,
            buildReplaceDetail("previousRoleIds",previous,"newRoleIds",new ArrayList<>(desired),null));
    }

    @Transactional
    public void precheckUserPlatformRoleChanges(Long userId,com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta delta, LocalDateTime observedAt) {
        if(userId==null || userId<=0 || delta==null || observedAt==null)throw BusinessException.validationError("无效的平台角色变更");
        lockPlatformRoleMutation(userId);
        var previous=roleAssignmentRepository.findCurrentPlatformRoleIdsForUpdate(userId,observedAt.toString());
        assertPlatformSourcesCurrent(userId, previous, delta.addRoleIds(), delta.removeRoleIds());
        var desired=new LinkedHashSet<>(previous);
        desired.removeAll(delta.removeRoleIds());desired.addAll(delta.addRoleIds());
        roleConstraintService.validateCurrentAssignments(PRINCIPAL_TYPE_USER,userId,null,SCOPE_TYPE_PLATFORM,null,new ArrayList<>(desired),observedAt);
    }

    /** Approval applies one requested delta, preserving unrelated assignment IDs and validity windows. */
    @Transactional
    public void applyUserPlatformRoleChange(Long userId, Long roleId, String action) {
        applyUserPlatformRoleChange(userId,roleId,action,null);
    }

    @Transactional
    public void applyUserPlatformRoleChange(Long userId, Long roleId, String action, LocalDateTime requestedEndTime) {
        if (userId == null || userId <= 0 || roleId == null || roleId <= 0
            || !("GRANT".equals(action) || "REVOKE".equals(action))) {
            throw BusinessException.validationError("无效的平台角色变更");
        }
        lockPlatformRoleMutation(userId);
        LocalDateTime observedAt = LocalDateTime.now(clock);
        validateEndTime(action,requestedEndTime,observedAt);
        List<Long> previous = roleAssignmentRepository.findCurrentPlatformRoleIdsForUpdate(userId, observedAt.toString());
        assertPlatformSourcesCurrent(userId, previous, List.of(roleId), List.of());
        if(requestedEndTime!=null && previous.contains(roleId))throw BusinessException.validationError("已有角色分配不能通过审批续期");
        if(requestedEndTime!=null && org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive())
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){validateEndTime(action,requestedEndTime,LocalDateTime.now(clock));}
            });
        LinkedHashSet<Long> next = new LinkedHashSet<>(previous);
        if ("GRANT".equals(action)) { next.add(roleId); } else { next.remove(roleId); }
        roleConstraintService.validateCurrentAssignments(PRINCIPAL_TYPE_USER, userId, null,
            SCOPE_TYPE_PLATFORM, null, new ArrayList<>(next), observedAt);
        if ("REVOKE".equals(action) || !previous.contains(roleId)) {
            roleAssignmentRepository.deleteUserPlatformRole(userId, roleId);
            if ("GRANT".equals(action)) { savePlatformAssignments(userId, List.of(roleId), observedAt,requestedEndTime); }
        }
        auditService.logSuccess(AuthorizationAuditEventType.ROLE_ASSIGNMENT_REPLACE,
            null, userId, roleId, SCOPE_TYPE_PLATFORM, null,
            buildReplaceDetail("previousRoleIds", previous, "newRoleIds", new ArrayList<>(next), null));
    }

    /** Exact source lifecycle. The old role-only mutation path intentionally remains unchanged. */
    @Transactional
    public java.util.List<com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository.AssignmentSource> platformSources(Long userId,Long roleId) {
        lockPlatformRoleMutation(userId);
        assertOrdinaryRoles(java.util.List.of(roleId));
        var rows=roleAssignmentRepository.findPlatformSourcesForUpdate(userId,roleId,null);
        if(rows.size()>20)throw BusinessException.validationError("角色分配来源超过单次选择上限");
        return java.util.List.copyOf(rows);
    }

    @Transactional
    public void precheckExactPlatformRevocation(Long userId,Long roleId,Long assignmentId,Long expectedRevision) {
        exactPlatformSource(userId,roleId,assignmentId,expectedRevision);
    }

    private com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository.AssignmentSource exactPlatformSource(Long userId,Long roleId,Long assignmentId,Long expectedRevision) {
        if(userId==null||userId<=0||roleId==null||roleId<=0||assignmentId==null||assignmentId<=0||expectedRevision==null||expectedRevision<=0)
            throw BusinessException.validationError("精确撤销必须指定分配来源与修订号");
        lockPlatformRoleMutation(userId);
        assertOrdinaryRoles(java.util.List.of(roleId));
        var rows=roleAssignmentRepository.findPlatformSourcesForUpdate(userId,roleId,assignmentId);
        if(rows.size()!=1 || !assignmentId.equals(rows.getFirst().getAssignmentId()) || !expectedRevision.equals(rows.getFirst().getRevision()))
            throw BusinessException.conflict("角色分配来源已变化或已撤销，请重新选择来源");
        return rows.getFirst();
    }

    @Transactional
    public void revokeExactPlatformSource(Long userId,Long roleId,Long assignmentId,Long expectedRevision) {
        var source=exactPlatformSource(userId,roleId,assignmentId,expectedRevision);
        var observedAt=LocalDateTime.now(clock);
        // An inactive/future/expired source changes no current role set. Do not run GRANT effects.
        if("ACTIVE".equals(source.getStatus()) && !source.getStartTime().isAfter(observedAt)
                && (source.getEndTime()==null || source.getEndTime().isAfter(observedAt))) {
            var remaining=new java.util.ArrayList<>(roleAssignmentRepository.findCurrentPlatformRoleIdsForUpdate(userId,observedAt.toString()));
            remaining.remove(roleId);
            roleConstraintService.validateCurrentAssignments(PRINCIPAL_TYPE_USER,userId,null,SCOPE_TYPE_PLATFORM,null,remaining,observedAt);
        }
        if(roleAssignmentRepository.deleteExactPlatformSource(userId,roleId,assignmentId)!=1)
            throw BusinessException.conflict("角色分配来源已变化，撤销未执行");
        roleAssignmentRepository.flush();
        auditService.logSuccess(AuthorizationAuditEventType.ROLE_ASSIGNMENT_REPLACE,null,userId,roleId,SCOPE_TYPE_PLATFORM,null,
            "{\"revokedAssignmentId\":\""+assignmentId+"\",\"expectedRevision\":\""+expectedRevision+"\"}");
    }

    /** Role-only commands cannot identify a future, expired or disabled source to replace. */
    private void assertPlatformSourcesCurrent(Long userId, List<Long> current,
                                              List<Long> added, List<Long> removed) {
        Set<Long> managedTargets = new java.util.TreeSet<>(added);
        managedTargets.addAll(removed);
        assertOrdinaryRoles(managedTargets);
        List<Long> all = roleAssignmentRepository.findAllPlatformRoleIdsForUpdate(userId);
        Set<Long> targeted = new LinkedHashSet<>(added);
        targeted.addAll(removed);
        for (Long roleId : targeted) {
            if (java.util.Collections.frequency(all, roleId) != java.util.Collections.frequency(current, roleId)) {
                throw BusinessException.validationError("目标角色存在非当前分配，必须按明确分配来源处理");
            }
        }
    }

    private void assertOrdinaryRoles(Collection<Long> managedTargets) {
        for (Long roleId : new java.util.TreeSet<>(managedTargets)) {
            roleAssignmentRepository.lockRoleForGovernanceMutation(roleId);
            if (!roleAssignmentRepository.findGovernanceProvisionForRoleCurrent(roleId.toString()).isEmpty()) {
                throw new org.springframework.security.access.AccessDeniedException("Governance source requires its dedicated finite lifecycle command");
            }
        }
    }

    private void lockPlatformRoleMutation(Long userId) {
        if (userRepository.lockIdentityForRoleMutation(userId).isEmpty()) {
            throw BusinessException.notFound("平台角色目标用户不存在");
        }
    }


    @Transactional(readOnly = true)
    public List<Long> findActiveRoleIdsForUserInTenant(Long userId, Long tenantId) {
        if (userId == null || tenantId == null || tenantId <= 0) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Set<Long> roleIds = new LinkedHashSet<>();
        for (RoleAssignment assignment : roleAssignmentRepository.findActiveAssignmentsForUserInTenant(userId, tenantId, now)) {
            if (isNativeTenantUser(assignment,tenantId)) {
                roleIds.add(assignment.getRoleId());
            }
        }
        return roleIds.stream().sorted().toList();
    }

    @Transactional
    public List<Long> findCurrentRoleIdsForUserInPlatform(Long userId) {
        if (userId == null || userId <= 0) { throw BusinessException.validationError("用户 id 无效"); }
        lockPlatformRoleMutation(userId);
        return roleAssignmentRepository.findCurrentPlatformRoleIdsForUpdate(userId, LocalDateTime.now(clock).toString());
    }

    @Transactional(readOnly = true)
    public List<Long> findActiveRoleIdsForUserInPlatform(Long userId) {
        if (userId == null || userId <= 0) {
            return List.of();
        }
        return roleAssignmentRepository.findActiveRoleIdsForUserInPlatform(userId, LocalDateTime.now(clock));
    }

    @Transactional(readOnly = true)
    public List<Long> findActiveRoleIdsForUserInScope(Long userId, Long tenantId, String scopeType, Long scopeId) {
        if (userId == null || tenantId == null || tenantId <= 0) {
            return List.of();
        }
        AssignmentScope scope = resolveScope(tenantId, scopeType, scopeId);
        return roleAssignmentRepository.findActiveRoleIdsForUserInScope(
            userId, tenantId, scope.scopeType(), scope.scopeId(), LocalDateTime.now(clock));
    }

    @Transactional(readOnly = true)
    public List<Long> findActiveUserIdsForRolesInTenant(Collection<Long> roleIds, Long tenantId) {
        if (roleIds == null || roleIds.isEmpty() || tenantId == null || tenantId <= 0) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Set<Long> activeUserIds = new LinkedHashSet<>();
        for (RoleAssignment assignment : roleAssignmentRepository.findActiveAssignmentsForRoleIdsInTenant(
            new LinkedHashSet<>(roleIds), tenantId, now)) {
            Long principalId = assignment.getPrincipalId();
            if (principalId == null) {
                continue;
            }
            if (isNativeTenantUser(assignment,tenantId)) {
                activeUserIds.add(principalId);
            }
        }
        return activeUserIds.stream().sorted().toList();
    }


    private static void validateEndTime(String action,LocalDateTime end,LocalDateTime now){
        if(end!=null && (!"GRANT".equals(action) || end.getNano()!=0 || !end.isAfter(now)))
            throw BusinessException.validationError("仅新增授权可指定晚于当前时间的秒精度到期时间");
    }

    private void savePlatformAssignments(Long userId, List<Long> roleIds, LocalDateTime now) {
        savePlatformAssignments(userId,roleIds,now,null);
    }

    private void savePlatformAssignments(Long userId, List<Long> roleIds, LocalDateTime now,LocalDateTime requestedEndTime) {
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        Long grantedBy = resolveCurrentActorUserId();
        Set<Long> distinctRoleIds = new LinkedHashSet<>(roleIds);
        List<RoleAssignment> assignments = new ArrayList<>();
        for (Long roleId : distinctRoleIds) {
            RoleAssignment assignment = new RoleAssignment();
            assignment.setPrincipalType(PRINCIPAL_TYPE_USER);
            assignment.setPrincipalId(userId);
            assignment.setRoleId(roleId);
            assignment.setTenantId(null);
            assignment.setScopeType(SCOPE_TYPE_PLATFORM);
            assignment.setScopeId(null);
            assignment.setStatus(ACTIVE);
            assignment.setStartTime(now);
            assignment.setEndTime(requestedEndTime);
            assignment.setGrantedBy(grantedBy);
            assignment.setGrantedAt(now);
            assignments.add(assignment);
        }
        roleAssignmentRepository.saveAll(assignments);
    }

    private RoleAssignment buildScopedAssignment(Long userId, Long roleId,
                                                 Long tenantId, AssignmentScope scope,
                                                 LocalDateTime now, Long grantedBy) {
        RoleAssignment assignment = new RoleAssignment();
        assignment.setPrincipalType(PRINCIPAL_TYPE_USER);
        assignment.setPrincipalId(userId);
        assignment.setRoleId(roleId);
        assignment.setTenantId(tenantId);
        assignment.setScopeType(scope.scopeType());
        assignment.setScopeId(scope.scopeId());
        assignment.setStatus(ACTIVE);
        assignment.setStartTime(now);
        assignment.setEndTime(null);
        assignment.setGrantedBy(grantedBy);
        assignment.setGrantedAt(now);
        return assignment;
    }

    private Long resolveCurrentActorUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }
        Object principal = authentication.getPrincipal();
        if (principal instanceof com.tiny.platform.core.oauth.model.SecurityUser securityUser) {
            return securityUser.getUserId();
        }
        return null;
    }

    private AssignmentScope resolveScope(Long tenantId, String scopeType, Long scopeId) {
        if (tenantId == null || tenantId <= 0) {
            throw new BusinessException(ErrorCode.MISSING_PARAMETER, "缺少租户信息");
        }
        String normalizedScopeType = scopeType == null || scopeType.isBlank()
            ? SCOPE_TYPE_TENANT
            : scopeType.trim().toUpperCase(Locale.ROOT);
        if (SCOPE_TYPE_TENANT.equals(normalizedScopeType)) {
            return new AssignmentScope(SCOPE_TYPE_TENANT, tenantId);
        }
        throw new BusinessException(ErrorCode.INVALID_PARAMETER,"Only native TENANT role assignment scope is supported");
    }

    private void assertUsersAssignableToScope(Collection<Long> userIds,Long tenantId,AssignmentScope scope){if(!SCOPE_TYPE_TENANT.equals(scope.scopeType())||!java.util.Objects.equals(tenantId,scope.scopeId()))throw new BusinessException(ErrorCode.INVALID_PARAMETER,"Exact native tenant role scope required");}
    private boolean isNativeTenantUser(RoleAssignment assignment,Long tenantId){return PRINCIPAL_TYPE_USER.equals(assignment.getPrincipalType())&&assignment.getPrincipalId()!=null&&assignment.getPrincipalId()>0&&SCOPE_TYPE_TENANT.equals(assignment.getScopeType())&&java.util.Objects.equals(tenantId,assignment.getTenantId())&&java.util.Objects.equals(tenantId,assignment.getScopeId());}

    private String buildReplaceDetail(String previousKey, List<Long> previousIds,
                                      String nextKey, List<Long> nextIds,
                                      AssignmentScope scope) {
        if (scope == null) {
            return "{"
                + "\"scopeType\":\"" + SCOPE_TYPE_PLATFORM + "\","
                + "\"scopeId\":null,"
                + "\"" + previousKey + "\":" + (previousIds != null ? previousIds : List.of()) + ","
                + "\"" + nextKey + "\":" + (nextIds != null ? nextIds : List.of())
                + "}";
        }
        return "{"
            + "\"scopeType\":\"" + scope.scopeType() + "\","
            + "\"scopeId\":" + scope.scopeId() + ","
            + "\"" + previousKey + "\":" + (previousIds != null ? previousIds : List.of()) + ","
            + "\"" + nextKey + "\":" + (nextIds != null ? nextIds : List.of())
            + "}";
    }

    private record AssignmentScope(String scopeType,Long scopeId) {}
}
