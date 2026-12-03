package com.tiny.platform.infrastructure.auth.audit.pbac;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AuthorizationAuditSummaryTest {
    private static Map<String,Object> group(String event,String result,long amount,long sources) {
        return Map.of("event_type",event,"result",result,"amount",amount,"source_rejected",sources);
    }

    @Test void stagesRemainSeparateAndUnknownOrLegacyEventsRemainVisibleInTotal() {
        var summary=JdbcAuthorizationAuditQueries.summarize(List.of(
            group("PBAC_DECISION","ALLOW",7,0),group("PBAC_DECISION","DENY",3,0),
            group("PBAC_DECISION","NOT_APPLICABLE",2,0),group("PBAC_SOURCE_PRECONDITION","NOT_APPLICABLE",5,4),
            group("PBAC_MUTATION","SUCCESS",6,0),group("ROLE_ASSIGNMENT_GRANT","SUCCESS",2,0),
            group("LEGACY","DENIED",1,0),group("UNKNOWN","ALLOW",1,0)));
        assertEquals(27,summary.totalCount());assertEquals(7,summary.decisionAllowCount());
        assertEquals(3,summary.decisionDenyCount());assertEquals(4,summary.sourceRejectedCount());
        assertEquals(6,summary.mutationSuccessCount());assertEquals(7,summary.otherCount());
        assertEquals(summary.totalCount(),summary.decisionAllowCount()+summary.decisionDenyCount()+summary.sourceRejectedCount()+summary.mutationSuccessCount()+summary.otherCount());
        assertEquals("PBAC_DECISION",summary.eventTypeCounts().getFirst().eventType());
        assertEquals(12,summary.eventTypeCounts().getFirst().count());
    }

    @Test void sourcePreconditionRejectionIsNotAFinalDecisionOrSuccessfulSubmission() {
        var summary=JdbcAuthorizationAuditQueries.summarize(List.of(group("PBAC_SOURCE_PRECONDITION","NOT_APPLICABLE",1,1)));
        assertEquals(1,summary.sourceRejectedCount());assertEquals(0,summary.decisionDenyCount());
        assertEquals(0,summary.decisionAllowCount());assertEquals(0,summary.mutationSuccessCount());assertEquals(0,summary.otherCount());
    }

    @Test void allowAndMutationForOneRequestCountAsTwoDifferentAuditRecords() {
        var summary=JdbcAuthorizationAuditQueries.summarize(List.of(group("PBAC_DECISION","ALLOW",1,0),group("PBAC_MUTATION","SUCCESS",1,0)));
        assertEquals(2,summary.totalCount());assertEquals(1,summary.decisionAllowCount());assertEquals(1,summary.mutationSuccessCount());
    }

    @Test void emptyAndLargeAggregatesPreserveExactLongCounts() {
        var empty=JdbcAuthorizationAuditQueries.summarize(List.of());assertEquals(0,empty.totalCount());assertTrue(empty.eventTypeCounts().isEmpty());
        long count=3_000_000_000L;
        var large=JdbcAuthorizationAuditQueries.summarize(List.of(group("PBAC_DECISION","ALLOW",count,0)));
        assertEquals(count,large.totalCount());assertEquals(count,large.decisionAllowCount());
    }
}
