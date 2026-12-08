package com.tiny.platform.identityaccess.application.port;

import java.time.Instant;
import java.util.Objects;
import java.util.List;
import java.util.UUID;

/** Durable user delegation. This port is only called with authenticated server-owned facts. */
public interface DelegationAuthority {
    int PROOF_MAX_BYTES = 256 * 1024;

    /** The authorized operation cannot be represented within the durable proof budget. */
    final class ProofBudgetExceeded extends IllegalStateException {
        public ProofBudgetExceeded() {
            super("Delegation proof budget exceeded");
        }
    }

    enum Stage { DISPATCH, CLAIM, START, CHECKPOINT, FINAL_COMMIT, DOWNSTREAM }

    /** A locked original record is absent or no longer matches independently supplied execution facts. */
    final class OriginalDelegationUnavailable extends IllegalStateException {
        public enum Reason { NOT_FOUND, BINDING_CHANGED }
        private final UUID delegationId;
        private final Reason reason;
        public OriginalDelegationUnavailable(UUID delegationId, Reason reason) {
            super(reason == Reason.NOT_FOUND ? "Delegation not found" : "Delegation original binding differs");
            this.delegationId = Objects.requireNonNull(delegationId);
            this.reason = Objects.requireNonNull(reason);
        }
        public UUID delegationId() { return delegationId; }
        public Reason reason() { return reason; }
    }

    /**
     * A loaded original delegation with matching bindings has permanently reached its fixed deadline.
     * This is not a worker-lease timeout, a source-denial classification, or permission to consume a result.
     */
    final class OriginalDelegationExpired extends IllegalStateException {
        private final UUID delegationId;
        private final Instant expiredAt;
        private final Instant observedAt;

        public OriginalDelegationExpired(UUID delegationId, Instant expiredAt, Instant observedAt) {
            super("Original delegation expired");
            this.delegationId = Objects.requireNonNull(delegationId);
            this.expiredAt = Objects.requireNonNull(expiredAt);
            this.observedAt = Objects.requireNonNull(observedAt);
            if (observedAt.isBefore(expiredAt)) throw new IllegalArgumentException("Observed original expiry required");
        }
        public UUID delegationId() { return delegationId; }
        public Instant expiredAt() { return expiredAt; }
        public Instant observedAt() { return observedAt; }
    }

    record Binding(long subjectId, String scopeType, Long scopeId, String action,
                   String resourceType, String resourceId, String resourceRevision, String inputHash) {
        public Binding {
            if (subjectId <= 0 || !("PLATFORM".equals(scopeType) && scopeId == null
                    || "TENANT".equals(scopeType) && scopeId != null && scopeId > 0)
                    || action == null || !action.matches("[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}")
                    || resourceType == null || !resourceType.matches("[a-z][a-z0-9-]{0,63}")
                    || resourceId == null || resourceId.isBlank() || resourceId.length() > 128
                    || resourceRevision == null || !resourceRevision.matches("0|[1-9][0-9]{0,18}")
                    || inputHash == null || !inputHash.matches("[a-f0-9]{64}")) {
                throw new IllegalArgumentException("Incomplete trusted delegation binding");
            }
        }
    }

    /** Immutable original source proof; replacement assignments must never satisfy this evidence. */
    enum Purpose { INTERACTIVE, AUTO_SCHEDULE }
    record Evidence(String sourceProof, String tokenSecurityVersion, Instant tokenNotBefore,
                    Instant authenticatedUntil, Instant expiresAt, Purpose purpose, Instant consentUntil) {
        public Evidence(String sourceProof,String tokenSecurityVersion,Instant tokenNotBefore,Instant authenticatedUntil,Instant expiresAt) {
            this(sourceProof,tokenSecurityVersion,tokenNotBefore,authenticatedUntil,expiresAt,Purpose.INTERACTIVE,null);
        }
        public Evidence {
            if (sourceProof == null || sourceProof.isBlank()
                    || tokenSecurityVersion == null || tokenSecurityVersion.isBlank()
                    || tokenSecurityVersion.length() > 128) throw new IllegalArgumentException("Incomplete delegation evidence");
            if (sourceProof.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > PROOF_MAX_BYTES) {
                throw new ProofBudgetExceeded();
            }
            Objects.requireNonNull(tokenNotBefore); Objects.requireNonNull(authenticatedUntil); Objects.requireNonNull(expiresAt);
            Objects.requireNonNull(purpose);
            if(purpose==Purpose.INTERACTIVE && (consentUntil!=null || expiresAt.isAfter(authenticatedUntil)))
                throw new IllegalArgumentException("Interactive delegation exceeds authentication lifetime");
            if(purpose==Purpose.AUTO_SCHEDULE && (consentUntil==null || expiresAt.isAfter(consentUntil)))
                throw new IllegalArgumentException("Automatic delegation requires bounded explicit schedule consent");
        }
    }

    record Delegation(UUID id, List<Binding> bindings, Evidence evidence) {
        public Delegation {
            Objects.requireNonNull(id); Objects.requireNonNull(evidence);
            bindings = checkedBindings(bindings);
        }
    }

    static List<Binding> checkedBindings(List<Binding> bindings) {
        if (bindings == null || bindings.isEmpty() || bindings.size() > 2048) throw new IllegalArgumentException("Bounded delegation claims required");
        var copy = List.copyOf(bindings);
        var first = copy.getFirst();
        if (copy.stream().anyMatch(b -> b.subjectId() != first.subjectId()
                || !b.scopeType().equals(first.scopeType()) || !Objects.equals(b.scopeId(), first.scopeId()))
                || copy.stream().distinct().count() != copy.size()) throw new IllegalArgumentException("Mixed or duplicate delegation claims");
        return copy;
    }

    /** Must execute inside the submitting business transaction. Retries reauthorize original evidence. */
    Delegation capture(List<Binding> bindings, UUID commandId, String workloadPrincipal);
    /** Validation only: complete fixed-plan submission coverage, with the original persisted evidence; issues no child proof. */
    default void verifySubmissionCoverage(UUID delegationId,List<Binding> expectedParent,List<Binding> planned,String workloadPrincipal){
        throw new UnsupportedOperationException("Complete submission coverage validation required");
    }
    /** Verify an owner-proven superset of a complete fixed plan. False requires exhaustive validation. */
    default boolean verifyFixedPlanRange(UUID delegationId, List<Binding> expectedParent, String workloadPrincipal) { return false; }
    /** Explicit fresh-authenticated consent; no implicit renewal or interactive-purpose promotion. */
    Delegation captureScheduleConsent(List<Binding> bindings,UUID commandId,Instant consentUntil,String workloadPrincipal);

    /** Derivation retains original proof and lifetime; adapter verifies each child target is covered. */
    Delegation derive(UUID parentId, List<Binding> bindings, UUID commandId, String workloadPrincipal);
    /** One persistent manifest fixes every ordered child group; one trusted batch range validation. */
    List<Delegation> deriveBatch(UUID parentId, List<List<Binding>> children, UUID commandId, String workloadPrincipal);

    /** Must execute inside the fenced business transaction; callers retain worker lease fencing separately. */
    Delegation revalidate(UUID delegationId, List<Binding> expected, String workloadPrincipal, Stage stage);

    /** Store-owned one-pass release of original facts; no caller-provided evidence is accepted. */
    record Verified(Delegation delegation,DelegatedExecutionFacts.Facts facts) {
        public Verified {Objects.requireNonNull(delegation);Objects.requireNonNull(facts);var first=delegation.bindings().getFirst();if(first.subjectId()!=facts.subjectId()||!first.scopeType().equals(facts.scopeType())||!Objects.equals(first.scopeId(),facts.scopeId())||!delegation.evidence().authenticatedUntil().equals(facts.authenticationUntil())||facts.authorityUntil().isAfter(delegation.evidence().expiresAt()))throw new IllegalArgumentException("Exact validated original facts required");}
    }
    Verified revalidateAndReadFacts(UUID delegationId,List<Binding> expected,String workloadPrincipal,Stage stage);

    /** Trusted production adapter: current original source, strong identity state and both PDPs. */
    interface CurrentAuthority {
        Evidence capture(List<Binding> bindings, String workloadPrincipal);
        default Evidence captureSchedule(List<Binding> bindings,Instant consentUntil,String workloadPrincipal) {
            throw new UnsupportedOperationException("Adapter does not support explicit automatic schedule consent");
        }
        void validateSubmission(List<Binding> bindings, Evidence original, String workloadPrincipal);
        default boolean coversFixedPlan(List<Binding> bindings, Evidence original, String workloadPrincipal) { return false; }
        default void validateScheduleSubmission(List<Binding> bindings,Evidence original,String workloadPrincipal) {
            throw new UnsupportedOperationException("Adapter does not validate explicit schedule submission");
        }
        void validateDerived(List<Binding> parentBindings, List<Binding> childBindings, Evidence original, String workloadPrincipal);
        void validate(List<Binding> bindings, Evidence original, String workloadPrincipal, Stage stage);
    }
}
