package com.tiny.platform.infrastructure.scheduling.service;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Optional execution-control SPI. Implementing this interface does not enable platform control
 * until a durable coordinator has authenticated and persisted the command. Transport acceptance
 * is never evidence of stopped execution. Existing JobHandler implementations remain unsupported.
 */
public interface JobControlHandler extends JobHandler {

    /** Supported checkpoint pause behavior; DRAIN belongs to the chain coordinator. */
    enum PauseMode { NONE, CHECKPOINT_EXIT }

    /** Termination describes a real executor capability, not a UI promise. */
    enum TerminationMode { NONE, COOPERATIVE_CANCEL, ISOLATED_KILL, REMOTE_CONFIRMED }

    /** At least one final confirmation channel is required for any control capability. */
    enum ConfirmationMode { NONE, QUERY, AUTHENTICATED_EVENT, BOTH }

    /** Distinct commands prevent treating termination as resumable pause. */
    enum Action {
        PAUSE, RESUME, TERMINATE;
        /** Shared by command execution and deployed HTTP branch validation; permissions remain configured data. */
        public String executionPoint(boolean platform) {
            return (platform ? "platform." : "tenant.")+"scheduling.execution."+name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** Control observations never masquerade as JobHandler.Phase.SUCCESS. */
    enum ControlPhase { ACCEPTED, IN_PROGRESS, PAUSED, RESUMED, TERMINATED, REJECTED, UNKNOWN }

    /** Immutable, versioned capabilities of one concrete handler, independent of result mode. */
    record ControlCapabilities(
            int protocolVersion,
            PauseMode pauseMode,
            boolean checkpointResumable,
            String checkpointSchemaVersion,
            TerminationMode terminationMode,
            ConfirmationMode confirmationMode,
            boolean checkpointPortable) {
        /** 默认不允许跨进程恢复；只有持久化且可跨节点读取的检查点实现才能显式声明。 */
        public ControlCapabilities(int protocolVersion, PauseMode pauseMode, boolean checkpointResumable,
                String checkpointSchemaVersion, TerminationMode terminationMode, ConfirmationMode confirmationMode) {
            this(protocolVersion,pauseMode,checkpointResumable,checkpointSchemaVersion,terminationMode,confirmationMode,false);
        }
        public ControlCapabilities {
            if (protocolVersion < 1) {
                throw new IllegalArgumentException("Positive control protocol version required");
            }
            Objects.requireNonNull(pauseMode);
            Objects.requireNonNull(terminationMode);
            Objects.requireNonNull(confirmationMode);
            if(checkpointPortable && !checkpointResumable) {
                throw new IllegalArgumentException("可迁移检查点必须支持检查点恢复");
            }
            if (checkpointResumable != (pauseMode == PauseMode.CHECKPOINT_EXIT)) {
                throw new IllegalArgumentException("Checkpoint pause requires checkpoint resume");
            }
            if (checkpointResumable) {
                requireText(checkpointSchemaVersion, "checkpointSchemaVersion");
            } else if (checkpointSchemaVersion != null) {
                throw new IllegalArgumentException("Unsupported checkpoint schema declaration");
            }
            if ((checkpointResumable || terminationMode != TerminationMode.NONE)
                    && confirmationMode == ConfirmationMode.NONE) {
                throw new IllegalArgumentException("Control requires final confirmation");
            }
        }

        /** Fail-closed default for handlers which do not advertise execution control. */
        public static ControlCapabilities unsupported() {
            return new ControlCapabilities(1, PauseMode.NONE, false, null,
                    TerminationMode.NONE, ConfirmationMode.NONE);
        }
    }

    /** Platform-assigned identity. A null tenant denotes PLATFORM, not tenant zero. */
    record ExecutionIdentity(Long instanceId, int attemptNo, long executionEpoch, Long tenantId) {
        public ExecutionIdentity {
            if (instanceId == null || instanceId <= 0 || attemptNo < 1 || executionEpoch < 1) {
                throw new IllegalArgumentException("Valid execution identity required");
            }
            if (tenantId != null && tenantId <= 0) {
                throw new IllegalArgumentException("Invalid tenant identity");
            }
        }
    }

    /** Checkpoint reference only; payload and credentials must not appear in ordinary logs. */
    record Checkpoint(String reference, String schemaVersion, String inputDigest) {
        public Checkpoint {
            requireText(reference, "checkpoint reference");
            requireText(schemaVersion, "checkpoint schema version");
            requireText(inputDigest, "checkpoint input digest");
        }

        @Override
        public String toString() {
            return "Checkpoint[redacted]";
        }
    }

    /** Authenticated, persisted command; deadline expiry is not proof of execution exit. */
    record Command(UUID commandId, ExecutionIdentity execution, Action action,
                   long expectedVersion, Instant deadline, String reason) {
        public Command {
            Objects.requireNonNull(commandId);
            Objects.requireNonNull(execution);
            Objects.requireNonNull(action);
            Objects.requireNonNull(deadline);
            requireText(reason, "control reason");
            if (expectedVersion < 0) {
                throw new IllegalArgumentException("Negative expected version");
            }
        }

        @Override
        public String toString() {
            return "JobControlCommand[id=" + commandId + ", action=" + action + "]";
        }
    }

    /**
     * Confirmation references must be verified by the coordinator, including execution identity.
     * A non-empty reference alone is not evidence and cannot authorize unlock or resume.
     */
    record ControlObservation(UUID commandId, ExecutionIdentity execution, ControlPhase phase,
                              Checkpoint checkpoint, String confirmationReference, JobHandler.Observation result) {
        public ControlObservation(UUID commandId, ExecutionIdentity execution, ControlPhase phase,
                Checkpoint checkpoint,String confirmationReference) {
            this(commandId,execution,phase,checkpoint,confirmationReference,null);
        }
        public ControlObservation {
            Objects.requireNonNull(commandId);
            Objects.requireNonNull(execution);
            Objects.requireNonNull(phase);
            // 同步恢复必须能够交回最终业务结果；控制确认本身不是业务成功。
            if(result!=null && (phase!=ControlPhase.RESUMED || !result.phase().terminal()))
                throw new IllegalArgumentException("只有恢复确认可以携带最终业务结果");
            if (phase == ControlPhase.PAUSED && checkpoint == null) {
                throw new IllegalArgumentException("Paused execution requires a checkpoint");
            }
            if (phase == ControlPhase.PAUSED || phase == ControlPhase.TERMINATED
                    || phase == ControlPhase.RESUMED) {
                requireText(confirmationReference, "control confirmation");
            }
        }

        @Override
        public String toString() {
            return "JobControlObservation[id=" + commandId + ", phase=" + phase + "]";
        }
    }

    /** Defaults to no control; a handler must deliberately implement and advertise each action. */
    default ControlCapabilities controlCapabilities() {
        return ControlCapabilities.unsupported();
    }

    /** Must be bounded and idempotent by commandId, and independent of the busy execution thread. */
    default ControlObservation requestPause(Command command) throws Exception {
        throw new UnsupportedOperationException("Execution pause not supported");
    }

    /** Starts a new platform-assigned epoch, never restarts an unconfirmed old execution. */
    default ControlObservation resume(Command command, Invocation invocation, Checkpoint checkpoint)
            throws Exception {
        throw new UnsupportedOperationException("Checkpoint resume not supported");
    }

    /** Must not claim termination merely because a signal or remote request was delivered. */
    default ControlObservation requestTermination(Command command) throws Exception {
        throw new UnsupportedOperationException("Execution termination not supported");
    }

    /** Query remains available while business dispatch is paused. */
    default ControlObservation observeControl(Command command) throws Exception {
        throw new UnsupportedOperationException("Control query not supported");
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 512) {
            throw new IllegalArgumentException("Invalid " + field);
        }
    }
}
