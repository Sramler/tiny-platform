package com.tiny.platform.workforce.api;

import java.math.BigDecimal;
import java.time.Instant;

public record PositionAssignmentContract(Long id, Long tenantId, Long personId, Long userId,
                                           Long workforceRelationshipId, Long organizationMembershipId,
                                           Long positionId, Long unitId, AssignmentType assignmentType,
                                           boolean primary, boolean occupiesHeadcount, BigDecimal workloadRatio,
                                           Instant effectiveFrom, Instant effectiveTo,
                                           WorkforceStatus status, long version) {
    public enum AssignmentType { PRIMARY, SECONDARY, ACTING, SECONDMENT, PROJECT }

    public PositionAssignmentContract {
        if (workloadRatio != null && (workloadRatio.signum() < 0 || workloadRatio.compareTo(new BigDecimal("100.00")) > 0))
            throw new IllegalArgumentException("workloadRatio must be between 0 and 100");
    }
}
