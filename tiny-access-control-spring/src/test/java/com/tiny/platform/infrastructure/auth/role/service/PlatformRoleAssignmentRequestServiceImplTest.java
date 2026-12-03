package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentRequestAuthorization;
import jakarta.persistence.EntityManager;
import com.tiny.platform.infrastructure.auth.role.domain.PlatformRoleAssignmentRequest;
import com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes;
import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestReviewDto;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto;
import com.tiny.platform.infrastructure.auth.role.repository.PlatformRoleAssignmentRequestRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.auth.user.repository.PlatformUserProfileRepository;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformRoleAssignmentRequestServiceImplTest {

    private PlatformRoleAssignmentRequestRepository requestRepository;
    private RoleRepository roleRepository;
    private PlatformUserProfileRepository platformUserProfileRepository;
    private RoleAssignmentSyncService roleAssignmentSyncService;
    private PlatformRoleAssignmentRequestServiceImpl service;
    private EntityManager entityManager;
    private RoleAssignmentRequestAuthorization authorization;
    private static final java.time.Instant NOW=java.time.Instant.parse("2026-11-10T00:00:00Z");
    private static final java.time.ZoneId ZONE=java.time.ZoneId.of("Asia/Shanghai");

    @BeforeEach
    void setUp() {
        requestRepository = mock(PlatformRoleAssignmentRequestRepository.class);
        roleRepository = mock(RoleRepository.class);
        platformUserProfileRepository = mock(PlatformUserProfileRepository.class);
        roleAssignmentSyncService = mock(RoleAssignmentSyncService.class);
        authorization = mock(RoleAssignmentRequestAuthorization.class);
        entityManager = mock(EntityManager.class);
        when(authorization.execute(any(), any())).thenAnswer(inv -> ((java.util.function.Supplier<?>) inv.getArgument(1)).get());
        when(authorization.execute(any(), org.mockito.ArgumentMatchers.nullable(String.class), any())).thenAnswer(inv -> ((java.util.function.Supplier<?>) inv.getArgument(2)).get());
        when(authorization.query(any(), any())).thenAnswer(inv -> ((java.util.function.Function<com.tiny.platform.accesscontrol.application.pbac.QueryAuthorization, ?>) inv.getArgument(1)).apply(mock(com.tiny.platform.accesscontrol.application.pbac.QueryAuthorization.class)));
        when(authorization.submit(any(), any())).thenAnswer(inv -> ((java.util.function.Supplier<?>) inv.getArgument(1)).get());
        service = new PlatformRoleAssignmentRequestServiceImpl(
            requestRepository,
            roleRepository,
            platformUserProfileRepository,
            roleAssignmentSyncService, authorization, entityManager
        );
        service.useClock(java.time.Clock.fixed(NOW,ZONE));
        loginAs(9001L);
    }

    @Test void batchRejectsDuplicateEmptyAndOversizedRoleSelections() {
        assertThatThrownBy(()->service.submitBatch(12L,List.of(1L,1L),"GRANT",null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->service.submitBatch(12L,List.of(),"GRANT",null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->service.submitBatch(12L,java.util.stream.LongStream.rangeClosed(1,21).boxed().toList(),"GRANT",null)).isInstanceOf(BusinessException.class);
        org.mockito.Mockito.verifyNoInteractions(authorization,requestRepository);
    }

    @Test void batchChecksEveryRoleBeforeAnySubmission() {
        var checked=org.mockito.Mockito.spy(service);
        org.mockito.Mockito.doNothing().when(checked).precheck(new PlatformRoleAssignmentRequestSubmitDto(12L,1L,"GRANT",null));
        org.mockito.Mockito.doThrow(new org.springframework.security.access.AccessDeniedException("Denied second role"))
            .when(checked).precheck(new PlatformRoleAssignmentRequestSubmitDto(12L,2L,"GRANT",null));
        assertThatThrownBy(()->checked.submitBatch(12L,List.of(2L,1L),"GRANT",null)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(checked,never()).submit(any());
        org.mockito.Mockito.verifyNoInteractions(requestRepository);
    }

    @Test void batchForwardsAcknowledgedEffectsToEveryProposalWithoutCreatingSources() {
        var checked=org.mockito.Mockito.spy(service);
        String digest="a".repeat(64);
        org.mockito.Mockito.doNothing().when(checked).precheck(any());
        org.mockito.Mockito.doReturn(mock(com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestResponseDto.class)).when(checked).submit(any());
        // Use precheck path: no request persistence, while retaining all acknowledgements.
        checked.submitBatch(12L,List.of(2L,1L),"GRANT",null,digest);
        verify(checked).precheck(new PlatformRoleAssignmentRequestSubmitDto(12L,1L,"GRANT",null,digest));
        verify(checked).precheck(new PlatformRoleAssignmentRequestSubmitDto(12L,2L,"GRANT",null,digest));
        verify(checked).submit(new PlatformRoleAssignmentRequestSubmitDto(12L,1L,"GRANT",null,digest));
        verify(checked).submit(new PlatformRoleAssignmentRequestSubmitDto(12L,2L,"GRANT",null,digest));
        org.mockito.Mockito.verifyNoInteractions(requestRepository);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        org.springframework.transaction.support.TransactionSynchronizationManager.clear();
    }

    private static void loginAs(Long userId) {
        SecurityUser principal = new SecurityUser(
            userId,
            1L,
            "u",
            "",
            List.of(new SimpleGrantedAuthority("platform:role:approval:submit")),
            true,
            true,
            true,
            true
        );
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
            principal,
            "",
            principal.getAuthorities()
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test void exactRevocationPersistsImmutableSourceEvenWhenTargetIsNotCurrentlyEligible() {
        Role role=platformRole(7L,PlatformRoleGovernanceCodes.APPROVAL_MODE_NONE);role.setEnabled(false);
        when(roleRepository.findById(7L)).thenReturn(Optional.of(role));
        var intent=new PlatformRoleAssignmentRequestSubmitDto(10L,7L,"REVOKE","cleanup",null,null,81L,4L);
        var dto=service.submit(intent);
        assertThat(dto.targetAssignmentId()).isEqualTo(81L);assertThat(dto.targetAssignmentRevision()).isEqualTo(4L);
        verify(roleAssignmentSyncService).precheckExactPlatformRevocation(10L,7L,81L,4L);
        verify(roleAssignmentSyncService,never()).findCurrentRoleIdsForUserInPlatform(any());
        verify(platformUserProfileRepository,never()).existsByUserId(any());
    }

    @Test void exactRevocationApprovalDeletesOnlyOriginalSourceAndReplayCannotDeleteReplacement() {
        var request=pendingRequest(2L,10L,7L,"REVOKE");request.setTargetAssignmentId(81L);request.setTargetAssignmentRevision(4L);
        when(requestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(request));
        when(roleRepository.findById(7L)).thenReturn(Optional.of(platformRole(7L,PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP)));
        var dto=service.approve(2L,new PlatformRoleAssignmentRequestReviewDto("ok"));
        assertThat(dto.status()).isEqualTo("APPLIED");assertThat(dto.targetAssignmentId()).isEqualTo(81L);
        service.approve(2L,new PlatformRoleAssignmentRequestReviewDto("ok"));
        verify(roleAssignmentSyncService,org.mockito.Mockito.times(1)).revokeExactPlatformSource(10L,7L,81L,4L);
        verify(roleAssignmentSyncService,never()).applyUserPlatformRoleChange(any(),any(),any());
    }

    @Test void staleExactSourceApprovalRemainsPendingAndDoesNotSaveAppliedRequest() {
        var request=pendingRequest(2L,10L,7L,"REVOKE");request.setTargetAssignmentId(81L);request.setTargetAssignmentRevision(4L);
        when(requestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(request));
        when(roleRepository.findById(7L)).thenReturn(Optional.of(platformRole(7L,PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP)));
        doThrow(BusinessException.conflict("changed source")).when(roleAssignmentSyncService).revokeExactPlatformSource(10L,7L,81L,4L);
        assertThatThrownBy(()->service.approve(2L,new PlatformRoleAssignmentRequestReviewDto("ok"))).isInstanceOf(BusinessException.class);
        assertThat(request.getStatus()).isEqualTo("PENDING");verify(requestRepository,never()).save(any());
    }

    @Test void exactTargetsRejectGrantPartialDuplicateAndMismatchedRolesBeforePrecheck() {
        var target=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget(7L,"81","4");
        assertThatThrownBy(()->service.submitBatch(10L,List.of(7L),"GRANT",null,null,null,List.of(target))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->service.submitBatch(10L,List.of(7L,8L),"REVOKE",null,null,null,List.of(target))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->service.submitBatch(10L,List.of(8L),"REVOKE",null,null,null,List.of(target))).isInstanceOf(BusinessException.class);
        org.mockito.Mockito.verifyNoInteractions(authorization,requestRepository);
    }

    @Test void exactSourceCannotReplaceAnOlderRoleOnlyPendingIntent() {
        var old=pendingRequest(2L,10L,7L,"REVOKE");old.setRequestedBy(9001L);
        when(roleRepository.findById(7L)).thenReturn(Optional.of(platformRole(7L,PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP)));
        when(requestRepository.findByTargetUserIdAndRoleIdAndActionTypeAndStatus(10L,7L,"REVOKE","PENDING")).thenReturn(Optional.of(old));
        assertThatThrownBy(()->service.submit(new PlatformRoleAssignmentRequestSubmitDto(10L,7L,"REVOKE",null,null,null,81L,4L)))
            .isInstanceOf(BusinessException.class).hasMessageContaining("内容");
        verify(requestRepository,never()).saveAndFlush(any());assertThat(old.getTargetAssignmentId()).isNull();
    }

    @Test void rejectsPendingReplayWhenRequestBecomesTerminalBeforeLock() {
        var request = pendingRequest(2L, 10L, 7L, "REVOKE");
        request.setRequestedBy(9001L);
        request.setTargetAssignmentId(81L);
        request.setTargetAssignmentRevision(4L);
        when(roleRepository.findById(7L)).thenReturn(Optional.of(platformRole(7L, PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP)));
        when(requestRepository.findByTargetUserIdAndRoleIdAndActionTypeAndStatus(10L, 7L, "REVOKE", "PENDING"))
            .thenReturn(Optional.of(request));
        org.mockito.Mockito.doAnswer(call -> {
            request.setStatus("CANCELED");
            return null;
        }).when(entityManager).refresh(request, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        var proposal = new PlatformRoleAssignmentRequestSubmitDto(10L, 7L, "REVOKE", null, null, null, 81L, 4L);
        assertThatThrownBy(() -> service.submit(proposal))
            .isInstanceOf(BusinessException.class).hasMessageContaining("申请状态已变化");
        verify(requestRepository, never()).saveAndFlush(any());
    }

    @Test void newRevocationRequestsRequireExactProofBeforeAuthorizingOrResolvingAnyCurrentSource() {
        var unbound=new PlatformRoleAssignmentRequestSubmitDto(10L,7L,"REVOKE","cleanup");
        assertThatThrownBy(()->service.precheck(unbound)).isInstanceOf(BusinessException.class).hasMessageContaining("分配来源及修订号");
        assertThatThrownBy(()->service.submit(unbound)).isInstanceOf(BusinessException.class).hasMessageContaining("分配来源及修订号");
        assertThatThrownBy(()->service.precheckBatch(10L,List.of(7L),"REVOKE",null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->service.submitBatch(10L,List.of(7L),"REVOKE",null)).isInstanceOf(BusinessException.class);
        org.mockito.Mockito.verifyNoInteractions(authorization,requestRepository,roleAssignmentSyncService);
    }

    @Test void legacyPendingRevocationCannotInspectOrDeleteAReplacementSourceForTheSameRole() {
        var old=pendingRequest(2L,10L,7L,"REVOKE");
        when(requestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(old));
        // A newly granted current source for the same role must never become this old request's target.
        when(roleAssignmentSyncService.findCurrentRoleIdsForUserInPlatform(10L)).thenReturn(List.of(7L));
        assertThatThrownBy(()->service.approve(2L,new PlatformRoleAssignmentRequestReviewDto("cleanup")))
            .isInstanceOfSatisfying(BusinessException.class,failure->assertThat(failure.getErrorCode())
                .isEqualTo(com.tiny.platform.infrastructure.core.exception.code.ErrorCode.RESOURCE_CONFLICT))
            .hasMessageContaining("旧撤销申请未绑定分配来源");
        assertThat(old.getStatus()).isEqualTo("PENDING");
        assertThat(old.getReviewedBy()).isNull();assertThat(old.getReviewedAt()).isNull();assertThat(old.getReviewComment()).isNull();
        assertThat(old.getTargetAssignmentId()).isNull();assertThat(old.getTargetAssignmentRevision()).isNull();
        org.mockito.Mockito.verifyNoInteractions(roleAssignmentSyncService,roleRepository);
        verify(requestRepository,never()).save(any());
    }

    @Test void legacyAppliedRevocationReplayDoesNotResolveOrDeleteAnyReplacementSource() {
        var old=pendingRequest(2L,10L,7L,"REVOKE");old.setStatus("APPLIED");old.setReviewedBy(9001L);old.setReviewComment("done");
        when(requestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(old));
        when(roleRepository.findById(7L)).thenReturn(Optional.of(platformRole(7L,PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP)));
        assertThat(service.approve(2L,new PlatformRoleAssignmentRequestReviewDto("done")).status()).isEqualTo("APPLIED");
        org.mockito.Mockito.verifyNoInteractions(roleAssignmentSyncService);
        verify(requestRepository,never()).save(any());
    }

    @Test void requesterCanCancelLegacyUnboundRevocationWithoutTouchingAnyAssignment() {
        var old=pendingRequest(2L,10L,7L,"REVOKE");old.setRequestedBy(9001L);
        when(requestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(old));
        service.cancel(2L);
        assertThat(old.getStatus()).isEqualTo("CANCELED");assertThat(old.getTargetAssignmentId()).isNull();
        verify(requestRepository).save(old);
        org.mockito.Mockito.verifyNoInteractions(roleAssignmentSyncService);
    }

    @Test void exactSourceRequesterAndRecipientCannotApproveEvenIfApplicationPepIsStubbed() {
        for(boolean requester:List.of(true,false)) {
            var pending=pendingRequest(2L,requester?10L:9001L,7L,"REVOKE");
            pending.setTargetAssignmentId(81L);pending.setTargetAssignmentRevision(4L);
            if(requester)pending.setRequestedBy(9001L);
            when(requestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(pending));
            assertThatThrownBy(()->service.approve(2L,new PlatformRoleAssignmentRequestReviewDto("ok")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不能自批");
        }
        verify(roleAssignmentSyncService,never()).revokeExactPlatformSource(any(),any(),any(),any());
        verify(requestRepository,never()).save(any());
    }

    @Test void currentApprovalPepDenialCannotReachExactDeletion() {
        org.mockito.Mockito.doThrow(new org.springframework.security.access.AccessDeniedException("Reviewer source revoked"))
            .when(authorization).execute(any(),org.mockito.ArgumentMatchers.nullable(String.class),any());
        assertThatThrownBy(()->service.approve(2L,new PlatformRoleAssignmentRequestReviewDto("ok")))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        org.mockito.Mockito.verifyNoInteractions(requestRepository,roleAssignmentSyncService);
    }

    @Test void queueDriftIsReportedAsConflictForRefresh() {
        when(requestRepository.searchAuthorized(any(),any(),any(),any(),any())).thenThrow(new org.springframework.dao.OptimisticLockingFailureException("changed"));
        assertThatThrownBy(()->service.list(null,null,PageRequest.of(0,10))).isInstanceOf(BusinessException.class).hasMessageContaining("刷新后重试");
    }

    @Test void lockedTargetProfileRejectsTheWholeQueuePageForRefresh() {
        var row = pendingRequest(3L, 10L, 8L, PlatformRoleGovernanceCodes.ACTION_GRANT);
        when(requestRepository.searchAuthorized(any(), isNull(), isNull(), isNull(), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 10), 1));
        when(authorization.projectActions(any(), eq(List.of(3L))))
            .thenThrow(new org.springframework.jdbc.UncategorizedSQLException("Profile lock", null,
                new java.sql.SQLException("Lock could not be acquired immediately", "HY000", 3572)));

        assertThatThrownBy(() -> service.list(null, null, PageRequest.of(0, 10)))
            .isInstanceOf(BusinessException.class).hasMessageContaining("刷新后重试");
    }

    @Test
    void submit_shouldPersistPending_whenOneStepGrant() {
        when(platformUserProfileRepository.existsByUserId(10L)).thenReturn(true);
        Role role = platformRole(7L, PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP);
        when(roleRepository.findById(7L)).thenReturn(Optional.of(role));
        when(requestRepository.findByTargetUserIdAndRoleIdAndActionTypeAndStatus(
            10L, 7L, PlatformRoleGovernanceCodes.ACTION_GRANT, PlatformRoleGovernanceCodes.STATUS_PENDING
        )).thenReturn(Optional.empty());
        when(roleAssignmentSyncService.findCurrentRoleIdsForUserInPlatform(10L)).thenReturn(List.of());
        when(requestRepository.saveAndFlush(any(PlatformRoleAssignmentRequest.class))).thenAnswer(inv -> {
            PlatformRoleAssignmentRequest e = inv.getArgument(0);
            e.setId(100L);
            return e;
        });

        var dto = service.submit(new PlatformRoleAssignmentRequestSubmitDto(10L, 7L, "GRANT", "need"));

        assertThat(dto.status()).isEqualTo(PlatformRoleGovernanceCodes.STATUS_PENDING);
        assertThat(dto.id()).isEqualTo(100L);
        verify(requestRepository).saveAndFlush(any(PlatformRoleAssignmentRequest.class));
    }

    @Test
    void submit_shouldTranslateDuplicatePendingConstraintViolation() {
        when(platformUserProfileRepository.existsByUserId(10L)).thenReturn(true);
        Role role = platformRole(7L, PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP);
        when(roleRepository.findById(7L)).thenReturn(Optional.of(role));
        when(requestRepository.findByTargetUserIdAndRoleIdAndActionTypeAndStatus(
            10L, 7L, PlatformRoleGovernanceCodes.ACTION_GRANT, PlatformRoleGovernanceCodes.STATUS_PENDING
        )).thenReturn(Optional.empty());
        when(roleAssignmentSyncService.findCurrentRoleIdsForUserInPlatform(10L)).thenReturn(List.of());
        when(requestRepository.saveAndFlush(any(PlatformRoleAssignmentRequest.class)))
            .thenThrow(new DataIntegrityViolationException("duplicate pending"));

        assertThatThrownBy(() -> service.submit(new PlatformRoleAssignmentRequestSubmitDto(10L, 7L, "GRANT", null)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("待审批申请");
    }

    @Test
    void submit_shouldReject_whenApprovalModeNone() {
        when(platformUserProfileRepository.existsByUserId(10L)).thenReturn(true);
        Role role = platformRole(7L, PlatformRoleGovernanceCodes.APPROVAL_MODE_NONE);
        when(roleRepository.findById(7L)).thenReturn(Optional.of(role));
        when(roleAssignmentSyncService.findCurrentRoleIdsForUserInPlatform(10L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.submit(new PlatformRoleAssignmentRequestSubmitDto(10L, 7L, "GRANT", null)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("无需审批");
    }

    @Test
    void approve_shouldPropagate_whenRbac3RejectsApply() {
        PlatformRoleAssignmentRequest entity = pendingRequest(1L, 10L, 7L, PlatformRoleGovernanceCodes.ACTION_GRANT);
        when(requestRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(entity));
        Role role = platformRole(7L, PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP);
        when(roleRepository.findById(7L)).thenReturn(Optional.of(role));
        when(roleAssignmentSyncService.findCurrentRoleIdsForUserInPlatform(10L)).thenReturn(List.of());
        doThrow(BusinessException.validationError("RBAC3 冲突"))
            .when(roleAssignmentSyncService).applyUserPlatformRoleChange(10L, 7L, "GRANT");

        assertThatThrownBy(() -> service.approve(1L, new PlatformRoleAssignmentRequestReviewDto("ok")))
            .isInstanceOf(BusinessException.class).hasMessageContaining("RBAC3");
        assertThat(entity.getStatus()).isEqualTo(PlatformRoleGovernanceCodes.STATUS_PENDING);
        verify(requestRepository, never()).save(any());
        verify(requestRepository).findByIdForUpdate(1L);
        verify(requestRepository, never()).findById(1L);
    }

    @Test
    void approve_shouldPropagate_whenUnexpectedApplyErrorOccurs() {
        PlatformRoleAssignmentRequest entity = pendingRequest(11L, 10L, 7L, PlatformRoleGovernanceCodes.ACTION_GRANT);
        when(requestRepository.findByIdForUpdate(11L)).thenReturn(Optional.of(entity));
        Role role = platformRole(7L, PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP);
        when(roleRepository.findById(7L)).thenReturn(Optional.of(role));
        when(roleAssignmentSyncService.findCurrentRoleIdsForUserInPlatform(10L)).thenReturn(List.of());
        doThrow(new IllegalStateException("db down"))
            .when(roleAssignmentSyncService).applyUserPlatformRoleChange(10L, 7L, "GRANT");

        assertThatThrownBy(() -> service.approve(11L, new PlatformRoleAssignmentRequestReviewDto("ok")))
            .isInstanceOf(IllegalStateException.class).hasMessage("db down");
        assertThat(entity.getStatus()).isEqualTo(PlatformRoleGovernanceCodes.STATUS_PENDING);
        verify(requestRepository, never()).save(any());
    }

    @Test
    void approve_shouldApply_whenRbac3Passes() {
        PlatformRoleAssignmentRequest entity = pendingRequest(2L, 10L, 7L, PlatformRoleGovernanceCodes.ACTION_GRANT);
        when(requestRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(entity));
        Role role = platformRole(7L, PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP);
        when(roleRepository.findById(7L)).thenReturn(Optional.of(role));
        when(roleAssignmentSyncService.findCurrentRoleIdsForUserInPlatform(10L)).thenReturn(List.of());

        var dto = service.approve(2L, new PlatformRoleAssignmentRequestReviewDto(null));

        assertThat(dto.status()).isEqualTo(PlatformRoleGovernanceCodes.STATUS_APPLIED);
        verify(roleAssignmentSyncService).applyUserPlatformRoleChange(10L, 7L, "GRANT");
        verify(requestRepository).save(entity);
    }

    @Test
    void approve_shouldRejectSelfApprovalEvenWhenAuthorizationAllows() {
        PlatformRoleAssignmentRequest entity = pendingRequest(99L, 10L, 7L, PlatformRoleGovernanceCodes.ACTION_GRANT);
        entity.setRequestedBy(9001L);
        when(requestRepository.findByIdForUpdate(99L)).thenReturn(Optional.of(entity));
        assertThatThrownBy(() -> service.approve(99L, new PlatformRoleAssignmentRequestReviewDto(null)))
            .isInstanceOf(BusinessException.class).hasMessageContaining("不能自批");
        verify(roleAssignmentSyncService, never()).applyUserPlatformRoleChange(any(), any(), any());
        verify(requestRepository, never()).save(any());
        assertThat(entity.getStatus()).isEqualTo(PlatformRoleGovernanceCodes.STATUS_PENDING);
    }

    @Test
    void reject_shouldUseLockedLookup() {
        PlatformRoleAssignmentRequest entity = pendingRequest(12L, 10L, 7L, PlatformRoleGovernanceCodes.ACTION_GRANT);
        when(requestRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(entity));
        when(roleRepository.findById(7L)).thenReturn(Optional.of(platformRole(7L, PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP)));

        var dto = service.reject(12L, new PlatformRoleAssignmentRequestReviewDto("no"));

        assertThat(dto.status()).isEqualTo(PlatformRoleGovernanceCodes.STATUS_REJECTED);
        verify(requestRepository).findByIdForUpdate(12L);
        verify(requestRepository, never()).findById(12L);
    }

    @Test
    void requesterCannotRejectOwnPendingRequest() {
        var entity = new PlatformRoleAssignmentRequest();
        entity.setId(12L); entity.setRequestedBy(9001L); entity.setStatus("PENDING");
        when(requestRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(entity));
        assertThatThrownBy(() -> service.reject(12L, new PlatformRoleAssignmentRequestReviewDto("no")))
            .isInstanceOf(BusinessException.class).hasMessageContaining("撤销");
        assertThat(entity.getStatus()).isEqualTo("PENDING");
        verify(requestRepository, never()).save(any());
    }

    @Test
    void cancel_shouldUseLockedLookup() {
        PlatformRoleAssignmentRequest entity = pendingRequest(13L, 10L, 7L, PlatformRoleGovernanceCodes.ACTION_GRANT);
        entity.setRequestedBy(9001L);
        when(requestRepository.findByIdForUpdate(13L)).thenReturn(Optional.of(entity));

        service.cancel(13L);

        assertThat(entity.getStatus()).isEqualTo(PlatformRoleGovernanceCodes.STATUS_CANCELED);
        verify(requestRepository).findByIdForUpdate(13L);
        verify(requestRepository, never()).findById(13L);
    }

    @Test
    void list_shouldMapPage() {
        PlatformRoleAssignmentRequest row = pendingRequest(3L, 10L, 8L, PlatformRoleGovernanceCodes.ACTION_REVOKE);
        Role role = platformRole(8L, PlatformRoleGovernanceCodes.APPROVAL_MODE_ONE_STEP);
        row.setTargetUsername("reviewer");
        row.setTargetDisplayName("平台复核员");
        when(requestRepository.searchAuthorized(any(), isNull(), isNull(), isNull(), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 10), 1));
        when(roleRepository.findByIdInAndTenantIdIsNullOrderByIdAsc(List.of(8L))).thenReturn(List.of(role));
        when(authorization.projectActions(any(),eq(List.of(3L)))).thenReturn(
            java.util.Map.of(3L,java.util.Set.of("approve","reject","cancel")));

        var page = service.list(null, null, PageRequest.of(0, 10));

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).targetUsername()).isEqualTo("reviewer");
        assertThat(page.getContent().get(0).targetDisplayName()).isEqualTo("平台复核员");
        assertThat(page.getContent().get(0).roleCode()).isEqualTo("ROLE_X");
        assertThat(page.getContent().get(0).allowedActions()).containsExactlyInAnyOrder("reject","cancel");
    }

    @Test void finiteSubmissionPersistsAbsoluteExpiryInStoredZoneAndReturnsTheSameInstant() {
        prepareGrantSubmission();
        var end=NOW.plusSeconds(1800);
        var result=service.submit(new PlatformRoleAssignmentRequestSubmitDto(10L,7L,"GRANT","finite",null,end));
        var saved=org.mockito.ArgumentCaptor.forClass(PlatformRoleAssignmentRequest.class);
        verify(requestRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getRequestedEndTime()).isEqualTo(LocalDateTime.of(2026,11,10,8,30));
        assertThat(result.requestedEndTime()).isEqualTo(end);
        verify(authorization).submit(eq(new RoleAssignmentRequestAuthorization.Proposal(10,7,"GRANT",null,end)),any());
    }

    @Test void expiryMustBeFutureSecondPrecisionAndGrantOnlyBeforeAuthorizationOrPersistence() {
        for(var request:List.of(
                new PlatformRoleAssignmentRequestSubmitDto(10L,7L,"GRANT",null,null,NOW),
                new PlatformRoleAssignmentRequestSubmitDto(10L,7L,"GRANT",null,null,NOW.minusSeconds(1)),
                new PlatformRoleAssignmentRequestSubmitDto(10L,7L,"GRANT",null,null,NOW.plusNanos(1)),
                new PlatformRoleAssignmentRequestSubmitDto(10L,7L,"REVOKE",null,null,NOW.plusSeconds(1800)))) {
            assertThatThrownBy(()->service.precheck(request)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(()->service.submit(request)).isInstanceOf(BusinessException.class);
        }
        org.mockito.Mockito.verifyNoInteractions(authorization,requestRepository,roleAssignmentSyncService);
    }

    @Test void pendingReplayCannotExtendOrRemoveTheRequestedExpiry() {
        prepareGrantSubmission();
        var pending=pendingRequest(100L,10L,7L,"GRANT");pending.setRequestedBy(9001L);pending.setReason("finite");
        pending.setRequestedEndTime(LocalDateTime.ofInstant(NOW.plusSeconds(600),ZONE));
        when(requestRepository.findByTargetUserIdAndRoleIdAndActionTypeAndStatus(10L,7L,"GRANT","PENDING")).thenReturn(Optional.of(pending));
        for(var end:java.util.Arrays.asList(NOW.plusSeconds(1800),null)) {
            assertThatThrownBy(()->service.submit(new PlatformRoleAssignmentRequestSubmitDto(10L,7L,"GRANT","finite",null,end)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("待审批申请");
        }
        verify(requestRepository,never()).saveAndFlush(any());
    }

    @Test void finiteApprovalUsesThePersistedDeadlineWithoutExtendingIt() {
        var pending=prepareApproval(201L);
        var end=NOW.plusSeconds(600);var stored=LocalDateTime.ofInstant(end,ZONE);pending.setRequestedEndTime(stored);
        var result=service.approve(201L,new PlatformRoleAssignmentRequestReviewDto("finite"));
        verify(roleAssignmentSyncService).applyUserPlatformRoleChange(10L,7L,"GRANT",stored);
        verify(roleAssignmentSyncService,never()).applyUserPlatformRoleChange(any(),any(),any());
        assertThat(result.requestedEndTime()).isEqualTo(end);
        assertThat(result.status()).isEqualTo("APPLIED");
    }

    @Test void expiredPendingApprovalDoesNotApplyOrMarkReviewed() {
        var pending=prepareApproval(202L);pending.setRequestedEndTime(LocalDateTime.ofInstant(NOW,ZONE));
        assertThatThrownBy(()->service.approve(202L,new PlatformRoleAssignmentRequestReviewDto("late")))
            .isInstanceOf(BusinessException.class).hasMessageContaining("到期时间");
        assertThat(pending.getStatus()).isEqualTo("PENDING");assertThat(pending.getReviewedBy()).isNull();
        org.mockito.Mockito.verifyNoInteractions(roleAssignmentSyncService);verify(requestRepository,never()).save(any());
    }

    @Test void expiryCrossedDuringApprovalAbortsAtTransactionCommitCheck() {
        var pending=prepareApproval(203L);var end=NOW.plusSeconds(1);pending.setRequestedEndTime(LocalDateTime.ofInstant(end,ZONE));
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        service.approve(203L,new PlatformRoleAssignmentRequestReviewDto("race"));
        service.useClock(java.time.Clock.fixed(end,ZONE));
        assertThatThrownBy(()->org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations().forEach(check->check.beforeCommit(false)))
            .isInstanceOf(BusinessException.class).hasMessageContaining("到期时间");
    }

    private void prepareGrantSubmission() {
        when(platformUserProfileRepository.existsByUserId(10L)).thenReturn(true);
        when(roleRepository.findById(7L)).thenReturn(Optional.of(platformRole(7L,"ONE_STEP")));
        when(requestRepository.findByTargetUserIdAndRoleIdAndActionTypeAndStatus(10L,7L,"GRANT","PENDING")).thenReturn(Optional.empty());
        when(roleAssignmentSyncService.findCurrentRoleIdsForUserInPlatform(10L)).thenReturn(List.of());
        when(requestRepository.saveAndFlush(any())).thenAnswer(inv->{PlatformRoleAssignmentRequest row=inv.getArgument(0);row.setId(100L);return row;});
    }
    private PlatformRoleAssignmentRequest prepareApproval(long id) {
        var pending=pendingRequest(id,10L,7L,"GRANT");
        when(requestRepository.findByIdForUpdate(id)).thenReturn(Optional.of(pending));
        when(roleRepository.findById(7L)).thenReturn(Optional.of(platformRole(7L,"ONE_STEP")));
        return pending;
    }

    private static PlatformRoleAssignmentRequest pendingRequest(Long id, Long targetUserId, Long roleId, String action) {
        PlatformRoleAssignmentRequest e = new PlatformRoleAssignmentRequest();
        e.setId(id);
        e.setTargetUserId(targetUserId);
        e.setRoleId(roleId);
        e.setActionType(action);
        e.setStatus(PlatformRoleGovernanceCodes.STATUS_PENDING);
        e.setRequestedBy(1L);
        e.setRequestedAt(LocalDateTime.now());
        return e;
    }

    private static Role platformRole(Long id, String approvalMode) {
        Role r = new Role();
        r.setId(id);
        r.setTenantId(null);
        r.setRoleLevel("PLATFORM");
        r.setCode("ROLE_X");
        r.setName("X");
        r.setEnabled(true);
        r.setBuiltin(false);
        r.setApprovalMode(approvalMode);
        r.setRiskLevel("NORMAL");
        return r;
    }
}
