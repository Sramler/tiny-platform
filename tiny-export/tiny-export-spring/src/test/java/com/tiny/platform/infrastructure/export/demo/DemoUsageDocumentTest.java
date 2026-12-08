package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Status;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Transition;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DemoUsageDocumentTest {
    @Test
    void onlyTheApplicantCanWithdrawOrResubmitAndCannotReview() {
        assertEquals(List.of(Transition.SUBMIT), Status.OPEN.transitions(null, 7));
        assertEquals(List.of(Transition.WITHDRAW), Status.PENDING_REVIEW.transitions(7L, 7));
        assertEquals(List.of(Transition.APPROVE, Transition.RETURN), Status.PENDING_REVIEW.transitions(7L, 8));
        assertEquals(List.of(Transition.SUBMIT), Status.RETURNED.transitions(7L, 7));
        assertTrue(Status.RETURNED.transitions(7L, 8).isEmpty());
        assertTrue(Status.APPROVED.transitions(7L, 8).isEmpty());
        assertFalse(Status.APPROVED.editable());
    }

    @Test
    void returnRequiresABoundedReason() {
        assertEquals("请核对数量", Transition.RETURN.validateReason(" 请核对数量 "));
        assertThrows(IllegalArgumentException.class, () -> Transition.RETURN.validateReason("  "));
        assertThrows(IllegalArgumentException.class, () -> Transition.RETURN.validateReason("x".repeat(501)));
        assertEquals("同意", Transition.APPROVE.validateReason(" 同意 "));
        assertNull(Transition.APPROVE.validateReason(" "));
        assertThrows(IllegalArgumentException.class, () -> Transition.APPROVE.validateReason("x".repeat(501)));
    }
}
