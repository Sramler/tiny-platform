package com.tiny.platform.infrastructure.auth.role.repository;

import com.tiny.platform.accesscontrol.application.pbac.QueryAuthorization;
import com.tiny.platform.infrastructure.auth.role.domain.PlatformRoleAssignmentRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface PlatformRoleAssignmentRequestQuery {
    Page<PlatformRoleAssignmentRequest> searchAuthorized(QueryAuthorization authorization, Long requestId, Long targetUserId,
                                                         String status, Pageable pageable);
}
