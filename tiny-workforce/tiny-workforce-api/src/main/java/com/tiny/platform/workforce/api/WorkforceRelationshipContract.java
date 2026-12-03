package com.tiny.platform.workforce.api;

import java.time.Instant;

public record WorkforceRelationshipContract(Long id, Long tenantId, Long personId, Long legalEntityUnitId,
                                              RelationshipType relationshipType, String workforceNo,
                                              ExternalOrganizationReference externalOrganization,
                                              Instant effectiveFrom, Instant effectiveTo, WorkforceStatus status,
                                              String sourceSystem, String sourceRecordId, long version) {
    public enum RelationshipType { EMPLOYEE, CONTRACTOR, AGENCY_WORKER, INTERN, VOLUNTEER, EXTERNAL }
    public record ExternalOrganizationReference(String type, String source, String id, String nameSnapshot) {}

    public WorkforceRelationshipContract {
        if (tenantId == null || tenantId <= 0 || personId == null) throw new IllegalArgumentException("tenantId and personId are required");
        if (effectiveFrom != null && effectiveTo != null && !effectiveFrom.isBefore(effectiveTo))
            throw new IllegalArgumentException("effectiveFrom must be before effectiveTo");
        if (relationshipType == RelationshipType.EXTERNAL && externalOrganization == null)
            throw new IllegalArgumentException("external organization is required");
    }
}
