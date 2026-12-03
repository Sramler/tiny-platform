package com.tiny.platform.infrastructure.scheduling.service;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;
import static com.tiny.platform.infrastructure.scheduling.service.ChainControlTransition.*;

class ChainControlTransitionTest {
    @Test void createsOnceAndDoesNotResubmitWhenChildObservationIsUnavailable() {
        assertThat(child(false,null,null).action()).isEqualTo(Action.START_CHILD);
        assertThat(child(false,123L,null).action()).isEqualTo(Action.WAIT);
    }
    @Test void acceptedAndLogicallyTerminalButStillExecutingDoNotReleaseParent() {
        assertThat(child(false,123L,new ChildObservation("RUNNING",false,Map.of())).action()).isEqualTo(Action.WAIT);
        assertThat(child(false,123L,new ChildObservation("SUCCESS",false,Map.of())).action()).isEqualTo(Action.WAIT);
        assertThat(child(false,123L,new ChildObservation("SUCCESS",true,Map.of("approved",true))).result()).containsEntry("approved",true);
    }
    @Test void cancellationWaitsForConfirmedExitRatherThanCompletingParentEarly() {
        assertThat(child(true,null,null).action()).isEqualTo(Action.CANCELLED);
        assertThat(child(true,123L,new ChildObservation("RUNNING",false,Map.of())).action()).isEqualTo(Action.REQUEST_CHILD_CANCEL);
        assertThat(child(true,123L,new ChildObservation("CANCELLED",false,Map.of())).action()).isEqualTo(Action.REQUEST_CHILD_CANCEL);
        assertThat(child(true,123L,new ChildObservation("CANCELLED",true,Map.of())).action()).isEqualTo(Action.CANCELLED);
    }
    @Test void failureDoesNotAutomaticallyStartAnotherChildRun() {
        assertThat(child(false,123L,new ChildObservation("PARTIAL_FAILED",true,Map.of())).action()).isEqualTo(Action.FAIL);
        assertThat(child(false,123L,new ChildObservation("FAILED",true,Map.of())).action()).isEqualTo(Action.FAIL);
    }
}
