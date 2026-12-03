package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestResponseDto;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestReviewDto;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface PlatformRoleAssignmentRequestService {

    Page<PlatformRoleAssignmentRequestResponseDto> list(Long targetUserId, String status, Pageable pageable);

    PlatformRoleAssignmentRequestResponseDto detail(Long id);

    void precheckBatch(Long targetUserId, java.util.List<Long> roleIds, String actionType, String reason);

    java.util.List<PlatformRoleAssignmentRequestResponseDto> submitBatch(Long targetUserId, java.util.List<Long> roleIds, String actionType, String reason);

    void precheckBatch(Long targetUserId, java.util.List<Long> roleIds, String actionType, String reason, String activationReviewDigest);

    java.util.List<PlatformRoleAssignmentRequestResponseDto> submitBatch(Long targetUserId, java.util.List<Long> roleIds, String actionType, String reason, String activationReviewDigest);

    void precheckBatch(Long targetUserId, java.util.List<Long> roleIds, String actionType, String reason, String activationReviewDigest, java.time.Instant requestedEndTime);

    java.util.List<PlatformRoleAssignmentRequestResponseDto> submitBatch(Long targetUserId, java.util.List<Long> roleIds, String actionType, String reason, String activationReviewDigest, java.time.Instant requestedEndTime);

    void precheckBatch(Long targetUserId, java.util.List<Long> roleIds, String actionType, String reason, String activationReviewDigest, java.time.Instant requestedEndTime,
        java.util.List<com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget> assignmentTargets);
    java.util.List<PlatformRoleAssignmentRequestResponseDto> submitBatch(Long targetUserId, java.util.List<Long> roleIds, String actionType, String reason, String activationReviewDigest, java.time.Instant requestedEndTime,
        java.util.List<com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget> assignmentTargets);

    void precheck(PlatformRoleAssignmentRequestSubmitDto request);

    PlatformRoleAssignmentRequestResponseDto submit(PlatformRoleAssignmentRequestSubmitDto request);

    PlatformRoleAssignmentRequestResponseDto approve(Long id, PlatformRoleAssignmentRequestReviewDto review);

    PlatformRoleAssignmentRequestResponseDto reject(Long id, PlatformRoleAssignmentRequestReviewDto review);

    void cancel(Long id);
}
