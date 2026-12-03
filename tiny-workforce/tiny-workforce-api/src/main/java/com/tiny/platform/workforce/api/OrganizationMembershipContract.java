package com.tiny.platform.workforce.api;

import java.time.Instant;

public record OrganizationMembershipContract(Long id, Long tenantId, Long personId, Long userId,
                                               Long workforceRelationshipId, Long unitId,
                                               MembershipType membershipType, boolean primaryAdministrative,
                                               Instant effectiveFrom, Instant effectiveTo,
                                               WorkforceStatus status, long version) {
    public enum MembershipType { ADMINISTRATIVE, FUNCTIONAL, PROJECT, MATRIX, EXTERNAL }
}
