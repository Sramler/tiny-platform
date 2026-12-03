package com.tiny.platform.infrastructure.auth.role.repository;

import com.tiny.platform.infrastructure.auth.role.domain.PlatformRoleAssignmentRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PlatformRoleAssignmentRequestRepository extends JpaRepository<PlatformRoleAssignmentRequest, Long>, PlatformRoleAssignmentRequestQuery {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PlatformRoleAssignmentRequest> findByTargetUserIdAndRoleIdAndActionTypeAndStatus(
        Long targetUserId,
        Long roleId,
        String actionType,
        String status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select r from PlatformRoleAssignmentRequest r
        where r.id = :id
        """)
    Optional<PlatformRoleAssignmentRequest> findByIdForUpdate(@Param("id") Long id);
}
