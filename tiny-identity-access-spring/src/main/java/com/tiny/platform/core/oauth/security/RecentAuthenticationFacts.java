package com.tiny.platform.core.oauth.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.FactorGrantedAuthority;

/** Trusted session PIP input; factor presence alone is not evidence of recent verification. */
public final class RecentAuthenticationFacts {
    public enum State { RECENT, EXPIRED, UNKNOWN }
    public record Evidence(State state, Instant verifiedAt, Instant validUntil) {}

    private RecentAuthenticationFacts() {}

    /** Calculates recency only; callers must first verify the factor's identity and provenance.
     * This neither enables operation verification nor supplies a default verification age. */
    public static Evidence evaluateVerifiedAt(Instant verifiedAt, Instant now, Duration maximumAge) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(maximumAge, "maximumAge");
        if (maximumAge.isZero() || maximumAge.isNegative()) {
            throw new IllegalArgumentException("Positive authentication age required");
        }
        if (verifiedAt == null || verifiedAt.isAfter(now)) return new Evidence(State.UNKNOWN, null, null);
        Instant until = verifiedAt.plus(maximumAge);
        return new Evidence(now.isBefore(until) ? State.RECENT : State.EXPIRED, verifiedAt, until);
    }

    public static Evidence evaluate(Authentication authentication,
                                    MultiFactorAuthenticationToken.AuthenticationFactorType factor,
                                    Instant now, Duration maximumAge) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(maximumAge, "maximumAge");
        if (maximumAge.isZero() || maximumAge.isNegative()) {
            throw new IllegalArgumentException("Positive authentication age required");
        }
        String required = AuthenticationFactorAuthorities.toAuthority(factor);
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken || required == null) {
            return new Evidence(State.UNKNOWN, null, null);
        }
        Instant verifiedAt = null;
        for (var authority : authentication.getAuthorities()) {
            if (!required.equals(authority.getAuthority())) { continue; }
            if (!(authority instanceof FactorGrantedAuthority verified) || verified.getIssuedAt().isAfter(now)) {
                return new Evidence(State.UNKNOWN, null, null);
            }
            // Conflicting timestamps are not reconciled by choosing the most permissive value.
            if (verifiedAt != null && !verifiedAt.equals(verified.getIssuedAt())) {
                return new Evidence(State.UNKNOWN, null, null);
            }
            verifiedAt = verified.getIssuedAt();
        }
        if (verifiedAt == null) { return new Evidence(State.UNKNOWN, null, null); }
        var provenance=authentication.getAuthorities().stream()
                .filter(RealmVerifiedFactorAuthority.class::isInstance).map(RealmVerifiedFactorAuthority.class::cast)
                .map(RealmVerifiedFactorAuthority::proof).filter(proof->required.equals(proof.factorAuthority())).distinct().toList();
        Long subject=CurrentSubjectIdentity.resolveUserId(authentication);
        if(provenance.size()!=1||subject==null||provenance.getFirst().subjectId()!=subject||!provenance.getFirst().verifiedAt().equals(verifiedAt))
            return new Evidence(State.UNKNOWN,null,null);
        var admitted=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        if(admitted!=null&&!admitted.originalFactors().contains(provenance.getFirst()))return new Evidence(State.UNKNOWN,null,null);
        return evaluateVerifiedAt(verifiedAt, now, maximumAge);
    }
}
