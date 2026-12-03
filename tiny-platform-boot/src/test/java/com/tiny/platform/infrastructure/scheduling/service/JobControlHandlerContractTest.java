package com.tiny.platform.infrastructure.scheduling.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JobControlHandlerContractTest {
    private final JobControlHandler handler = new JobControlHandler() {
        @Override
        public Capabilities capabilities() {
            return new Capabilities(Mode.BEAN, ResultMode.SYNC, false, false);
        }

        @Override
        public Observation submit(Invocation invocation, Map<String, Object> params) {
            return Observation.success(null);
        }
    };

    @Test
    void controlsDefaultToUnsupported() {
        assertThat(handler.controlCapabilities().checkpointResumable()).isFalse();
        assertThatThrownBy(() -> handler.requestPause(null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> handler.resume(null, null, null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> handler.requestTermination(null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> handler.observeControl(null)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void checkpointPauseRequiresResumeAndConfirmation() {
        assertThatThrownBy(() -> new JobControlHandler.ControlCapabilities(1,
                JobControlHandler.PauseMode.CHECKPOINT_EXIT, false, null,
                JobControlHandler.TerminationMode.NONE, JobControlHandler.ConfirmationMode.QUERY))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JobControlHandler.ControlCapabilities(1,
                JobControlHandler.PauseMode.CHECKPOINT_EXIT, true, "v1",
                JobControlHandler.TerminationMode.NONE, JobControlHandler.ConfirmationMode.NONE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void platformNullIsValidButTenantZeroIsNot() {
        assertThat(new JobControlHandler.ExecutionIdentity(1L, 1, 1, null).tenantId()).isNull();
        assertThatThrownBy(() -> new JobControlHandler.ExecutionIdentity(1L, 1, 1, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JobControlHandler.ExecutionIdentity(1L, 1, 0, 1L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptanceIsNotPauseConfirmation() {
        var identity = new JobControlHandler.ExecutionIdentity(1L, 1, 1, null);
        var id = UUID.randomUUID();
        assertThat(new JobControlHandler.ControlObservation(id, identity,
                JobControlHandler.ControlPhase.ACCEPTED, null, null).phase())
                .isEqualTo(JobControlHandler.ControlPhase.ACCEPTED);
        assertThatThrownBy(() -> new JobControlHandler.ControlObservation(id, identity,
                JobControlHandler.ControlPhase.PAUSED, null, "proof"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JobControlHandler.ControlObservation(id, identity,
                JobControlHandler.ControlPhase.TERMINATED, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void checkpointAndCommandDoNotExposePayloadInToString() {
        var checkpoint = new JobControlHandler.Checkpoint("private-reference", "v1", "private-digest");
        var identity = new JobControlHandler.ExecutionIdentity(1L, 1, 1, null);
        var command = new JobControlHandler.Command(UUID.randomUUID(), identity,
                JobControlHandler.Action.PAUSE, 0, Instant.now(), "private-reason");
        assertThat(checkpoint.toString()).doesNotContain("private-reference", "private-digest");
        assertThat(command.toString()).doesNotContain("private-reason");
    }
}
