package com.tiny.platform.identityaccess.application.port;

import java.util.List;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;

/** Explicit credential acceptance for a separately authorized scope switch; never grants business access. */
public interface ActiveScopeCredentialAcceptance {
    record Target(String scopeType, Long tenantId, Long scopeId) {
        public Target {
            if (!("PLATFORM".equals(scopeType) && tenantId == null && scopeId == null)
                    && !("TENANT".equals(scopeType) && tenantId != null && tenantId > 0 && tenantId.equals(scopeId)))
                throw new IllegalArgumentException("Exact native target scope required");
        }
    }
    record AcceptedScope(VerifiedCredentialContext.Snapshot snapshot,List<CredentialRealmProof> acceptedFactors) {
        public AcceptedScope {java.util.Objects.requireNonNull(snapshot);acceptedFactors=List.copyOf(acceptedFactors);}
    }
    /** A valid source session cannot enter the requested target. Do not disclose which prerequisite failed. */
    final class TargetUnavailable extends RuntimeException {}
    /** The source session is valid, but the additional password check did not succeed. */
    final class TargetVerificationFailed extends RuntimeException {}
    /** Original request remains valid, but needs a real password verification against the selected target. */
    final class TargetReauthenticationRequired extends RuntimeException {
        private final Target target;
        public TargetReauthenticationRequired(Target target){super("Target credential reauthentication required");this.target=java.util.Objects.requireNonNull(target);}
        public Target target(){return target;}
    }
    /** Only server-verified current target/GLOBAL proof may be supplied; browser data never supplies proof. */
    AcceptedScope accept(Target target,List<CredentialRealmProof> targetFactors);
}
