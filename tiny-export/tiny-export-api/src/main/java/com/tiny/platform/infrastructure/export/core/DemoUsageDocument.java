package com.tiny.platform.infrastructure.export.core;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/** Workflow metadata is server-managed and separate from the editable usage definition. */
public final class DemoUsageDocument {
    private DemoUsageDocument() {}

    public enum Status {
        OPEN("开立"), PENDING_REVIEW("待审核"), APPROVED("已审核"), RETURNED("退回");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public boolean editable() {
            return this == OPEN || this == RETURNED;
        }

        public List<Transition> transitions(Long applicant, long actor) {
            boolean ownApplication = Objects.equals(applicant, actor);
            return switch (this) {
                case OPEN -> List.of(Transition.SUBMIT);
                case RETURNED -> ownApplication ? List.of(Transition.SUBMIT) : List.of();
                case PENDING_REVIEW -> ownApplication ? List.of(Transition.WITHDRAW)
                        : List.of(Transition.APPROVE, Transition.RETURN);
                case APPROVED -> List.of();
            };
        }
    }

    public enum Transition {
        OPEN_DOCUMENT(Status.OPEN), SUBMIT(Status.PENDING_REVIEW), WITHDRAW(Status.OPEN),
        APPROVE(Status.APPROVED), RETURN(Status.RETURNED);

        private final Status destination;

        Transition(Status destination) {
            this.destination = destination;
        }

        public Status destination() {
            return destination;
        }

        public String validateReason(String reason) {
            if (this == APPROVE) {
                if (reason == null || reason.isBlank()) return null;
                String opinion = reason.strip();
                if (opinion.length() > 500) throw new IllegalArgumentException("Approval opinion must not exceed 500 characters");
                return opinion;
            }
            if (this != RETURN) {
                if (reason != null) throw new IllegalArgumentException("Return reason is only accepted for RETURN");
                return null;
            }
            if (reason == null || reason.isBlank() || reason.strip().length() > 500) {
                throw new IllegalArgumentException("Return reason must contain 1–500 characters");
            }
            return reason.strip();
        }
    }

    public record Event(Transition transition, String actorId, LocalDateTime occurredAt, String reason, String workflowInstanceId,
                        String actorDisplayName) {
        public Event(Transition transition, String actorId, LocalDateTime occurredAt, String reason, String workflowInstanceId) {
            this(transition, actorId, occurredAt, reason, workflowInstanceId, null);
        }
    }
}
