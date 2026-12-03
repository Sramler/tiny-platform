package com.tiny.platform.workforce.api;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class WorkforceContractsTest {
    @Test void mergedPersonRequiresCanonicalTarget() {
        assertThrows(IllegalArgumentException.class, () -> new PersonContract(1L, "P1", "A", null,
            PersonContract.PersonType.NATURAL_PERSON, PersonContract.PersonStatus.MERGED, null, 0, null, null));
    }

    @Test void relationshipRejectsInvalidEffectiveInterval() {
        Instant now = Instant.now();
        assertThrows(IllegalArgumentException.class, () -> new WorkforceRelationshipContract(1L, 1L, 2L, null,
            WorkforceRelationshipContract.RelationshipType.EMPLOYEE, "W1", null, now, now,
            WorkforceStatus.ACTIVE, "HR", "1", 0));
    }

    @Test void assignmentRejectsWorkloadAboveOneHundred() {
        assertThrows(IllegalArgumentException.class, () -> new PositionAssignmentContract(1L, 1L, 2L, null,
            3L, 4L, 5L, 6L, PositionAssignmentContract.AssignmentType.PRIMARY, true, true,
            new BigDecimal("100.01"), null, null, WorkforceStatus.ACTIVE, 0));
    }
}
