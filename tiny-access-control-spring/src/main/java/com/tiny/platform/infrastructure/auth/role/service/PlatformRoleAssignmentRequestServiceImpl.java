package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes;

import com.tiny.platform.infrastructure.auth.role.domain.PlatformRoleAssignmentRequest;
import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestResponseDto;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestReviewDto;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto;
import com.tiny.platform.infrastructure.auth.role.repository.PlatformRoleAssignmentRequestRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.auth.user.repository.PlatformUserProfileRepository;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.annotation.Isolation;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentRequestAuthorization;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Invocation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes.ACTION_GRANT;
import static com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes.ACTION_REVOKE;
import static com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes.APPROVAL_MODE_NONE;
import static com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP;
import static com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes.STATUS_APPLIED;
import static com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes.STATUS_CANCELED;
import static com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes.STATUS_PENDING;
import static com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes.STATUS_REJECTED;

@Service
public class PlatformRoleAssignmentRequestServiceImpl implements PlatformRoleAssignmentRequestService {

    private final PlatformRoleAssignmentRequestRepository requestRepository;
    private final RoleRepository roleRepository;
    private final PlatformUserProfileRepository platformUserProfileRepository;
    private final RoleAssignmentSyncService roleAssignmentSyncService;
    private final RoleAssignmentRequestAuthorization authorization;
    private final EntityManager entityManager;
    private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    @org.springframework.beans.factory.annotation.Value("${tiny.pbac.stored-time-zone}")
    void configureStoredTimeZone(String zone) { clock = java.time.Clock.system(java.time.ZoneId.of(zone)); }

    void useClock(java.time.Clock value) { clock = java.util.Objects.requireNonNull(value); }

    public PlatformRoleAssignmentRequestServiceImpl(
        PlatformRoleAssignmentRequestRepository requestRepository,
        RoleRepository roleRepository,
        PlatformUserProfileRepository platformUserProfileRepository,
        RoleAssignmentSyncService roleAssignmentSyncService,
        @Qualifier("platformRoleApprovalExecution") RoleAssignmentRequestAuthorization authorization,
        EntityManager entityManager
    ) {
        this.requestRepository = requestRepository;
        this.roleRepository = roleRepository;
        this.platformUserProfileRepository = platformUserProfileRepository;
        this.roleAssignmentSyncService = roleAssignmentSyncService;
        this.authorization = java.util.Objects.requireNonNull(authorization);
        this.entityManager = java.util.Objects.requireNonNull(entityManager);
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Page<PlatformRoleAssignmentRequestResponseDto> list(Long targetUserId, String status, Pageable pageable) {
        return authorization.query(new Invocation("role-approval.list", "platform"),
            query -> listAuthorized(query, null, targetUserId, status, pageable));
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public PlatformRoleAssignmentRequestResponseDto detail(Long id) {
        if (id == null || id <= 0) { throw BusinessException.validationError("申请 ID 必须为正整数"); }
        return authorization.query(new Invocation("role-approval.detail", id.toString()), query ->
            listAuthorized(query, id, null, null, org.springframework.data.domain.PageRequest.of(0, 1)).getContent().stream()
                .findFirst().orElseThrow(() -> BusinessException.notFound("申请不存在或不可见")));
    }

    private Page<PlatformRoleAssignmentRequestResponseDto> listAuthorized(com.tiny.platform.accesscontrol.application.pbac.QueryAuthorization query, Long requestId, Long targetUserId, String status, Pageable pageable) {
        String normalizedStatus = normalizeUpper(status);
        Page<PlatformRoleAssignmentRequest> page;
        try { page=requestRepository.searchAuthorized(query,requestId,targetUserId,normalizedStatus,pageable); }
        catch(org.springframework.dao.OptimisticLockingFailureException changed){throw BusinessException.conflict("审批列表已变化，请刷新后重试");}
        Set<Long> roleIds = page.getContent().stream().map(PlatformRoleAssignmentRequest::getRoleId).collect(Collectors.toSet());
        Map<Long, Role> roleMap = roleRepository.findByIdInAndTenantIdIsNullOrderByIdAsc(new ArrayList<>(roleIds)).stream()
            .collect(Collectors.toMap(Role::getId, r -> r, (a, b) -> a));
        Map<Long, Set<String>> actions;
        try {
            actions = authorization.projectActions(query,
                page.getContent().stream().map(PlatformRoleAssignmentRequest::getId).toList());
        } catch (org.springframework.dao.DataAccessException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.sql.SQLException sql && sql.getErrorCode() == 3572) {
                    throw BusinessException.conflict("审批列表已变化，请刷新后重试");
                }
            }
            throw failure;
        }
        return page.map(r -> toDto(r, roleMap.get(r.getRoleId()), actions.getOrDefault(r.getId(), Set.of())));
    }

    static java.util.List<Long> boundedRoleIds(java.util.List<Long> ids) {
        if(ids==null || ids.isEmpty() || ids.size()>20 || ids.stream().anyMatch(id->id==null || id<=0)
                || new java.util.HashSet<>(ids).size()!=ids.size())
            throw BusinessException.validationError("请选择 1 至 20 个不重复的平台角色");
        return ids.stream().sorted().toList();
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void precheckBatch(Long target, java.util.List<Long> ids, String action, String reason) {
        precheckBatch(target,ids,action,reason,null);
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void precheckBatch(Long target, java.util.List<Long> ids, String action, String reason, String activationReviewDigest) {
        precheckBatch(target,ids,action,reason,activationReviewDigest,null);
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void precheckBatch(Long target, java.util.List<Long> ids, String action, String reason, String activationReviewDigest, java.time.Instant requestedEndTime) {
        precheckBatch(target,ids,action,reason,activationReviewDigest,requestedEndTime,null);
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public java.util.List<PlatformRoleAssignmentRequestResponseDto> submitBatch(Long target, java.util.List<Long> ids, String action, String reason) {
        return submitBatch(target,ids,action,reason,null);
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public java.util.List<PlatformRoleAssignmentRequestResponseDto> submitBatch(Long target, java.util.List<Long> ids, String action, String reason, String activationReviewDigest) {
        return submitBatch(target,ids,action,reason,activationReviewDigest,null);
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public java.util.List<PlatformRoleAssignmentRequestResponseDto> submitBatch(Long target, java.util.List<Long> ids, String action, String reason, String activationReviewDigest, java.time.Instant requestedEndTime) {
        return submitBatch(target,ids,action,reason,activationReviewDigest,requestedEndTime,null);
    }

    private java.util.List<PlatformRoleAssignmentRequestSubmitDto> batch(Long target,java.util.List<Long> ids,String action,String reason,String digest,java.time.Instant end,
            java.util.List<com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget> targets) {
        var roles=boundedRoleIds(ids);
        var selected=new java.util.HashMap<Long,com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget>();
        if(targets!=null) {
            if(!ACTION_REVOKE.equals(normalizeActionType(action)) || end!=null || targets.size()!=roles.size())
                throw BusinessException.validationError("精确来源只能用于撤销，且必须与所选角色一一对应");
            var assignments=new java.util.HashSet<Long>();
            for(var source:targets)if(source==null || !roles.contains(source.roleId()) || selected.put(source.roleId(),source)!=null || !assignments.add(source.id()))
                throw BusinessException.validationError("请选择不重复且与角色对应的分配来源");
        }
        return roles.stream().map(role->{var source=selected.get(role);return new PlatformRoleAssignmentRequestSubmitDto(target,role,action,reason,digest,end,
            source==null?null:source.id(),source==null?null:source.revision());}).toList();
    }

    @Override @Transactional(isolation=Isolation.REPEATABLE_READ)
    public void precheckBatch(Long target,java.util.List<Long> ids,String action,String reason,String digest,java.time.Instant end,
            java.util.List<com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget> targets) {
        for(var request:batch(target,ids,action,reason,digest,end,targets))precheck(request);
    }

    @Override @Transactional(isolation=Isolation.REPEATABLE_READ)
    public java.util.List<PlatformRoleAssignmentRequestResponseDto> submitBatch(Long target,java.util.List<Long> ids,String action,String reason,String digest,java.time.Instant end,
            java.util.List<com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget> targets) {
        var requests=batch(target,ids,action,reason,digest,end,targets);
        for(var request:requests)precheck(request);
        return requests.stream().map(this::submit).toList();
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void precheck(PlatformRoleAssignmentRequestSubmitDto request) {
        authorization.precheck(proposal(request), () -> prepareSubmission(request));
    }

    private RoleAssignmentRequestAuthorization.Proposal proposal(PlatformRoleAssignmentRequestSubmitDto request) {
        if (request == null || request.targetUserId() == null || request.targetUserId() <= 0
                || request.roleId() == null || request.roleId() <= 0) {
            throw BusinessException.validationError("targetUserId 与 roleId 必须为正整数");
        }
        String action=normalizeActionType(request.actionType());
        validateRequestedEndTime(action,request.requestedEndTime());
        if(ACTION_REVOKE.equals(action) && (request.targetAssignmentId()==null || request.targetAssignmentRevision()==null))
            throw BusinessException.validationError("撤销申请必须明确选择分配来源及修订号");
        return new RoleAssignmentRequestAuthorization.Proposal(request.targetUserId(),request.roleId(),action,request.activationReviewDigest(),request.requestedEndTime(),request.targetAssignmentId(),request.targetAssignmentRevision());
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public PlatformRoleAssignmentRequestResponseDto submit(PlatformRoleAssignmentRequestSubmitDto request) {
        return authorization.submit(proposal(request), () -> submitAuthorized(request));
    }

    private Role validateProposalBusiness(PlatformRoleAssignmentRequestSubmitDto request) {
        String action = normalizeActionType(request.actionType());
        validateRequestedEndTime(action,request.requestedEndTime());
        if (!exactRevocation(request) && !platformUserProfileRepository.existsByUserId(request.targetUserId())) {
            throw BusinessException.notFound("平台用户档案不存在");
        }
        Role role = loadPlatformRoleOrThrow(request.roleId());
        assertPlatformRole(role);
        if (!role.isEnabled() && ACTION_GRANT.equals(action)) {
            throw BusinessException.validationError("角色已禁用，无法发起授予申请");
        }
        String mode = normalizeApprovalMode(role.getApprovalMode());
        if (!exactRevocation(request) && APPROVAL_MODE_NONE.equals(mode)) {
            throw BusinessException.validationError("该角色无需审批，请使用平台用户角色直写接口");
        }
        if (!APPROVAL_MODE_ONE_STEP.equals(mode) && !(exactRevocation(request) && APPROVAL_MODE_NONE.equals(mode))) {
            throw BusinessException.validationError("不支持的审批模式: " + mode);
        }
        return role;
    }

    private record PreparedProposal(Role role, PlatformRoleAssignmentRequest pending) {}

    private PreparedProposal prepareSubmission(PlatformRoleAssignmentRequestSubmitDto request) {
        if (request == null || request.targetUserId() == null || request.targetUserId() <= 0
            || request.roleId() == null || request.roleId() <= 0) {
            throw BusinessException.validationError("targetUserId 与 roleId 必须为正整数");
        }
        Long requesterId = requireCurrentUserId();
        String action = normalizeActionType(request.actionType());
        Role role = validateProposalBusiness(request);
        if(exactRevocation(request))roleAssignmentSyncService.precheckExactPlatformRevocation(request.targetUserId(),request.roleId(),request.targetAssignmentId(),request.targetAssignmentRevision());
        var pending = requestRepository.findByTargetUserIdAndRoleIdAndActionTypeAndStatus(
            request.targetUserId(), request.roleId(), action, STATUS_PENDING);
        if (pending.isPresent()) {
            var existing = pending.get();
            entityManager.refresh(existing, LockModeType.PESSIMISTIC_WRITE);
            if (!STATUS_PENDING.equals(existing.getStatus())) {
                throw BusinessException.conflict("申请状态已变化，请刷新审批列表后重新核验");
            }
            if (!Objects.equals(existing.getRequestedBy(), requesterId)
                || !Objects.equals(existing.getReason(), trimToNull(request.reason()))
                || !Objects.equals(existing.getRequestedEndTime(), storedEndTime(request.requestedEndTime()))
                || !Objects.equals(existing.getTargetAssignmentId(),request.targetAssignmentId())
                || !Objects.equals(existing.getTargetAssignmentRevision(),request.targetAssignmentRevision())) {
                throw BusinessException.conflict("已存在不同申请人或内容的待审批申请");
            }
            // The owning PBAC executor has already reauthorized and locked current facts.
            return new PreparedProposal(role,existing);
        }
        if(exactRevocation(request))return new PreparedProposal(role,null);
        List<Long> active = roleAssignmentSyncService.findCurrentRoleIdsForUserInPlatform(request.targetUserId());
        boolean holding = active.contains(request.roleId());
        if (ACTION_GRANT.equals(action)) {
            if (holding) {
                throw BusinessException.validationError("目标用户已持有该角色，无需申请授予");
            }
        } else if (ACTION_REVOKE.equals(action)) {
            if (!holding) {
                throw BusinessException.validationError("目标用户未持有该角色，无法申请回收");
            }
        } else {
            throw BusinessException.validationError("actionType 仅支持 GRANT 或 REVOKE");
        }

        return new PreparedProposal(role,null);
    }

    private PlatformRoleAssignmentRequestResponseDto submitAuthorized(PlatformRoleAssignmentRequestSubmitDto request) {
        var prepared = prepareSubmission(request);
        var role = prepared.role();
        if (prepared.pending() != null) return toDto(prepared.pending(),role);
        Long requesterId = requireCurrentUserId();
        String action = normalizeActionType(request.actionType());
        PlatformRoleAssignmentRequest entity = new PlatformRoleAssignmentRequest();
        entity.setTargetUserId(request.targetUserId());
        entity.setRoleId(request.roleId());
        entity.setActionType(action);
        entity.setStatus(STATUS_PENDING);
        entity.setRequestedBy(requesterId);
        entity.setRequestedAt(LocalDateTime.now(clock));
        entity.setRequestedEndTime(storedEndTime(request.requestedEndTime()));
        entity.setTargetAssignmentId(request.targetAssignmentId());
        entity.setTargetAssignmentRevision(request.targetAssignmentRevision());
        registerExpiryCheck(action,request.requestedEndTime());
        entity.setReason(trimToNull(request.reason()));
        try {
            requestRepository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException ex) {
            throw BusinessException.validationError("已存在相同目标、角色与动作的待审批申请");
        }
        return persistedDto(entity, role);
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public PlatformRoleAssignmentRequestResponseDto approve(Long id, PlatformRoleAssignmentRequestReviewDto review) {
        return authorization.execute(new Invocation("role-approval.approve", canonicalId(id)), review==null?null:review.activationReviewDigest(), () -> approveAuthorized(id, review));
    }

    private PlatformRoleAssignmentRequestResponseDto approveAuthorized(Long id, PlatformRoleAssignmentRequestReviewDto review) {
        if (id == null || id <= 0) {
            throw BusinessException.validationError("申请 id 无效");
        }
        Long reviewerId = requireCurrentUserId();
        PlatformRoleAssignmentRequest entity = loadRequestForUpdate(id);
        if (Objects.equals(entity.getRequestedBy(), reviewerId)) {
            throw BusinessException.validationError("角色授权必须由独立审批人审批，申请人不能自批");
        }
        if(entity.getTargetAssignmentId()!=null && Objects.equals(entity.getTargetUserId(),reviewerId))
            throw BusinessException.validationError("精确来源撤销必须由独立审批人处理，目标用户不能自批");
        if (STATUS_APPLIED.equals(entity.getStatus())) {
            assertSameReview(entity, reviewerId, review);
            Role role = loadPlatformRoleOrThrow(entity.getRoleId());
            return toDto(entity, role);
        }
        if (!STATUS_PENDING.equals(entity.getStatus())) {
            throw BusinessException.validationError("仅待审批的申请可通过审批动作处理");
        }
        if (unboundRevocation(entity)) {
            // Historical role-only intent cannot be rebound to whichever source exists today.
            throw BusinessException.conflict("旧撤销申请未绑定分配来源，请取消或拒绝后重新选择明确来源提交");
        }
        Role role = loadPlatformRoleOrThrow(entity.getRoleId());
        String mode = normalizeApprovalMode(role.getApprovalMode());
        if (!APPROVAL_MODE_ONE_STEP.equals(mode) && !(entity.getTargetAssignmentId()!=null && ACTION_REVOKE.equals(entity.getActionType()) && APPROVAL_MODE_NONE.equals(mode))) {
            throw BusinessException.validationError("角色审批策略已变更，请拒绝该申请后重新提交");
        }
        java.time.Instant endTime=instantEndTime(entity.getRequestedEndTime());
        validateRequestedEndTime(entity.getActionType(),endTime);
        registerExpiryCheck(entity.getActionType(),endTime);
        LocalDateTime reviewedAt = LocalDateTime.now(clock);
        entity.setReviewedBy(reviewerId);
        entity.setReviewedAt(reviewedAt);
        entity.setReviewComment(trimToNull(review != null ? review.comment() : null));

        // Serialize the target user's current grants and apply only this request's role delta.
        if(entity.getTargetAssignmentId()!=null) {
            roleAssignmentSyncService.revokeExactPlatformSource(entity.getTargetUserId(),entity.getRoleId(),entity.getTargetAssignmentId(),entity.getTargetAssignmentRevision());
        } else if(entity.getRequestedEndTime()==null) {
            roleAssignmentSyncService.applyUserPlatformRoleChange(entity.getTargetUserId(),entity.getRoleId(),entity.getActionType());
        } else {
            roleAssignmentSyncService.applyUserPlatformRoleChange(entity.getTargetUserId(),entity.getRoleId(),entity.getActionType(),entity.getRequestedEndTime());
        }
        entity.setStatus(STATUS_APPLIED);
        entity.setAppliedAt(LocalDateTime.now(clock));
        entity.setApplyError(null);
        requestRepository.save(entity);
        return persistedDto(entity, role);
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public PlatformRoleAssignmentRequestResponseDto reject(Long id, PlatformRoleAssignmentRequestReviewDto review) {
        return authorization.execute(new Invocation("role-approval.reject", canonicalId(id)), () -> rejectAuthorized(id, review));
    }

    private PlatformRoleAssignmentRequestResponseDto rejectAuthorized(Long id, PlatformRoleAssignmentRequestReviewDto review) {
        if (id == null || id <= 0) {
            throw BusinessException.validationError("申请 id 无效");
        }
        Long reviewerId = requireCurrentUserId();
        PlatformRoleAssignmentRequest entity = loadRequestForUpdate(id);
        if (Objects.equals(entity.getRequestedBy(), reviewerId)) {
            throw BusinessException.validationError("申请人不能拒绝自己的申请，请使用撤销操作");
        }
        if (STATUS_REJECTED.equals(entity.getStatus())) {
            assertSameReview(entity, reviewerId, review);
            return toDto(entity, loadPlatformRoleOrThrow(entity.getRoleId()));
        }
        if (!STATUS_PENDING.equals(entity.getStatus())) {
            throw BusinessException.validationError("仅待审批的申请可拒绝");
        }
        entity.setStatus(STATUS_REJECTED);
        entity.setReviewedBy(reviewerId);
        entity.setReviewedAt(LocalDateTime.now(clock));
        entity.setReviewComment(trimToNull(review != null ? review.comment() : null));
        requestRepository.save(entity);
        return persistedDto(entity, loadPlatformRoleOrThrow(entity.getRoleId()));
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void cancel(Long id) {
        authorization.execute(new Invocation("role-approval.cancel", canonicalId(id)), () -> { cancelAuthorized(id); return null; });
    }

    private void cancelAuthorized(Long id) {
        if (id == null || id <= 0) {
            throw BusinessException.validationError("申请 id 无效");
        }
        Long actorId = requireCurrentUserId();
        PlatformRoleAssignmentRequest entity = loadRequestForUpdate(id);
        if (STATUS_CANCELED.equals(entity.getStatus())
            && Objects.equals(entity.getRequestedBy(), actorId) && Objects.equals(entity.getReviewedBy(), actorId)) {
            return;
        }
        if (!STATUS_PENDING.equals(entity.getStatus())) {
            throw BusinessException.validationError("仅待审批的申请可撤销");
        }
        if (!Objects.equals(entity.getRequestedBy(), actorId)) {
            throw BusinessException.validationError("仅申请人可撤销待审批申请");
        }
        entity.setStatus(STATUS_CANCELED);
        entity.setReviewedBy(actorId);
        entity.setReviewedAt(LocalDateTime.now(clock));
        requestRepository.save(entity);
    }

    private PlatformRoleAssignmentRequestResponseDto persistedDto(PlatformRoleAssignmentRequest entity, Role role) {
        // Return database-normalized timestamps, so the initial response equals a later replay.
        entityManager.flush();
        entityManager.refresh(entity, LockModeType.PESSIMISTIC_WRITE);
        return toDto(entity, role);
    }

    private void assertSameReview(PlatformRoleAssignmentRequest entity, Long actor,
                                  PlatformRoleAssignmentRequestReviewDto review) {
        if (!Objects.equals(entity.getReviewedBy(), actor)
            || !Objects.equals(entity.getReviewComment(), trimToNull(review != null ? review.comment() : null))) {
            throw BusinessException.conflict("审批已完成，重试的处理人或意见不一致");
        }
    }

    private PlatformRoleAssignmentRequest loadRequestForUpdate(Long id) {
        var entity = requestRepository.findByIdForUpdate(id)
            .orElseThrow(() -> BusinessException.notFound("审批申请不存在"));
        entityManager.refresh(entity, LockModeType.PESSIMISTIC_WRITE);
        return entity;
    }

    private Role loadPlatformRoleOrThrow(Long roleId) {
        Role role = roleRepository.findById(roleId)
            .orElseThrow(() -> BusinessException.validationError("角色不存在"));
        entityManager.refresh(role, LockModeType.PESSIMISTIC_READ);
        assertPlatformRole(role);
        return role;
    }

    private void assertPlatformRole(Role role) {
        if (role.getTenantId() != null || !"PLATFORM".equalsIgnoreCase(role.getRoleLevel())) {
            throw BusinessException.validationError("仅允许引用 tenant_id IS NULL 且 role_level=PLATFORM 的平台角色");
        }
    }

    private PlatformRoleAssignmentRequestResponseDto toDto(PlatformRoleAssignmentRequest entity, Role role) {
        return toDto(entity, role, Set.of());
    }

    private PlatformRoleAssignmentRequestResponseDto toDto(PlatformRoleAssignmentRequest entity, Role role, Set<String> actions) {
        String code = role != null ? role.getCode() : null;
        String name = role != null ? role.getName() : null;
        if (STATUS_PENDING.equals(entity.getStatus()) && unboundRevocation(entity))
            actions = actions.stream().filter(action -> !"approve".equals(action)).collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new PlatformRoleAssignmentRequestResponseDto(
            entity.getId(),
            entity.getTargetUserId(),
            entity.getTargetUsername(),
            entity.getTargetDisplayName(),
            entity.getRoleId(),
            code,
            name,
            entity.getActionType(),
            entity.getStatus(),
            entity.getRequestedBy(),
            entity.getRequestedAt(),
            entity.getReviewedBy(),
            entity.getReviewedAt(),
            entity.getReason(),
            entity.getReviewComment(),
            entity.getAppliedAt(),
            entity.getApplyError(),
            actions,
            instantEndTime(entity.getRequestedEndTime()),entity.getTargetAssignmentId(),entity.getTargetAssignmentRevision()
        );
    }

    private static boolean exactRevocation(PlatformRoleAssignmentRequestSubmitDto request){return ACTION_REVOKE.equals(normalizeActionType(request.actionType())) && request.targetAssignmentId()!=null;}
    private static boolean unboundRevocation(PlatformRoleAssignmentRequest request) {
        return ACTION_REVOKE.equals(request.getActionType())
            && (request.getTargetAssignmentId()==null || request.getTargetAssignmentRevision()==null);
    }

    private void validateRequestedEndTime(String action,java.time.Instant end) {
        if(end==null)return;
        if(!"GRANT".equals(action))throw BusinessException.validationError("回收申请不能指定到期时间");
        if(end.getNano()!=0 || !end.isAfter(clock.instant()))throw BusinessException.validationError("授权到期时间须精确到秒且晚于当前时间");
        storedEndTime(end);
    }

    private LocalDateTime storedEndTime(java.time.Instant end) {
        if(end==null)return null;
        var stored=LocalDateTime.ofInstant(end,clock.getZone());
        if(stored.getYear()<1000 || stored.getYear()>9999)throw BusinessException.validationError("到期时间超出支持范围");
        if(!stored.atZone(clock.getZone()).toInstant().equals(end))throw BusinessException.validationError("到期时间在存储时区存在歧义");
        return stored;
    }

    private java.time.Instant instantEndTime(LocalDateTime end) { return end==null?null:end.atZone(clock.getZone()).toInstant(); }

    private void registerExpiryCheck(String action,java.time.Instant end) {
        if(end!=null && org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive())
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){validateRequestedEndTime(action,end);}
            });
    }

    private static String normalizeActionType(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw BusinessException.validationError("actionType 不能为空");
        }
        String u = raw.trim().toUpperCase(Locale.ROOT);
        if (ACTION_GRANT.equals(u) || ACTION_REVOKE.equals(u)) {
            return u;
        }
        throw BusinessException.validationError("actionType 仅支持 GRANT 或 REVOKE");
    }

    private static String normalizeUpper(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static String normalizeApprovalMode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return APPROVAL_MODE_NONE;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static String trimToNull(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }

    private static String canonicalId(Long id) {
        if (id == null || id <= 0) { throw BusinessException.validationError("申请 id 无效"); }
        return id.toString();
    }

    private Long requireCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw BusinessException.validationError("未登录用户无法执行该操作");
        }
        Long id = CurrentSubjectIdentity.resolveUserId(authentication);
        if (id != null) { return id; }
        throw BusinessException.validationError("无法解析当前用户");
    }
}
