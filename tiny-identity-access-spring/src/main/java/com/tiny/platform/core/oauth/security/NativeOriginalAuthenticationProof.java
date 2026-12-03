package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;

/** Identity-owned original credential acceptance and factor freshness. Never refreshes verifiedAt. */
public final class NativeOriginalAuthenticationProof implements OriginalAuthenticationProof {
    private final CredentialAuthenticationAcceptance credentials;
    private final AuthenticationFreshnessPolicy freshness;
    public NativeOriginalAuthenticationProof(CredentialAuthenticationAcceptance credentials, AuthenticationFreshnessPolicy freshness) {
        this.credentials = Objects.requireNonNull(credentials);
        this.freshness = Objects.requireNonNull(freshness);
    }
    public Instant lockWithinTransaction(VerifiedCredentialContext.Snapshot original) {
        return credentials.lockOriginalWithinTransaction(original);
    }
    public Instant requireRecentTotp(VerifiedCredentialContext.Snapshot original, Instant now) {
        var proof = original.originalFactors().stream()
            .filter(f -> "FACTOR_TOTP".equals(f.factorAuthority()) && f.subjectId() == original.subjectId()
                && f.realm().kind() == CredentialRealmProof.Kind.GLOBAL)
            .max(Comparator.comparing(CredentialRealmProof::verifiedAt))
            .orElseThrow(RecentTotpRequired::new);
        Instant until = proof.verifiedAt().plus(freshness.sensitiveTotp());
        if (proof.verifiedAt().isAfter(now) || !now.isBefore(until)) throw new RecentTotpRequired();
        return until;
    }
}
