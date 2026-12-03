package com.tiny.platform.identityaccess.application.port;

import java.time.Instant;
import java.util.List;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;

/** Trusted original facts, released only after current source/workload validation in the caller's transaction. */
public interface DelegatedExecutionFacts {
    record Facts(long subjectId, String scopeType, Long scopeId, String totpState,
            Instant authenticationUntil, Instant authorityUntil, List<CredentialRealmProof> originalFactors) {
        public Facts { originalFactors=List.copyOf(originalFactors); }
    }
    Facts validateAndRead(List<DelegationAuthority.Binding> bindings,
            DelegationAuthority.Evidence evidence, String workloadPrincipal, DelegationAuthority.Stage stage);
}
