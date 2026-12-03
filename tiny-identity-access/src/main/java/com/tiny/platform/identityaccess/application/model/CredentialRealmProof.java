package com.tiny.platform.identityaccess.application.model;

import java.io.Serializable;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/** Immutable original authentication evidence, captured only after actual credential verification. */
public record CredentialRealmProof(long subjectId, long credentialId, long credentialGeneration,
        Realm realm, String factorAuthority, Instant verifiedAt, VerificationOrigin verificationOrigin) implements Serializable {
    /** Application method name for this verified proof in current-user and token-inspection responses. */
    public String authenticationMethod() {
        return factorAuthority.substring("FACTOR_".length()).toLowerCase(Locale.ROOT);
    }

    public enum Kind { GLOBAL, PLATFORM, TENANT }
    public record Realm(Kind kind, Long tenantId) implements Serializable {
        public Realm {
            Objects.requireNonNull(kind,"kind");
            if(kind==Kind.TENANT ? tenantId==null||tenantId<=0 : tenantId!=null)
                throw new IllegalArgumentException("Canonical credential realm required");
        }
        public String key(){return kind==Kind.TENANT?"TENANT:"+tenantId:kind.name();}
    }
    /** Exact strong-state versions held when the server actually verified this factor. */
    public record VerificationOrigin(String globalVersion, Instant globalNotBefore,
            String scopeType, Long tenantId, Long scopeId, String scopeVersion, Instant scopeNotBefore)
            implements Serializable {
        public VerificationOrigin {
            Objects.requireNonNull(globalNotBefore,"globalNotBefore");
            Objects.requireNonNull(scopeNotBefore,"scopeNotBefore");
            if(globalVersion==null||!globalVersion.matches("[1-9][0-9]*")
                    ||scopeVersion==null||!scopeVersion.matches("[1-9][0-9]*")
                    ||globalNotBefore.isBefore(Instant.EPOCH)||scopeNotBefore.isBefore(Instant.EPOCH)
                    ||!("PLATFORM".equals(scopeType)?tenantId==null&&scopeId==null:
                         "TENANT".equals(scopeType)&&tenantId!=null&&tenantId>0&&tenantId.equals(scopeId)))
                throw new IllegalArgumentException("Original verification strong-state origin required");
        }
    }
    public CredentialRealmProof {
        if(subjectId<=0||credentialId<=0||credentialGeneration<=0)
            throw new IllegalArgumentException("Stable credential identity and generation required");
        Objects.requireNonNull(realm,"realm");Objects.requireNonNull(verifiedAt,"verifiedAt");Objects.requireNonNull(verificationOrigin,"verificationOrigin");
        if(realm.kind()!=Kind.GLOBAL&&(!realm.kind().name().equals(verificationOrigin.scopeType())
                ||!Objects.equals(realm.tenantId(),verificationOrigin.tenantId())))
            throw new IllegalArgumentException("Exact realm factor requires exact verification scope");
        if(verifiedAt.isBefore(verificationOrigin.globalNotBefore())||verifiedAt.isBefore(verificationOrigin.scopeNotBefore()))throw new IllegalArgumentException("Factor predates original strong-state cutoff");
        if(verifiedAt.isBefore(Instant.EPOCH)||!java.util.Set.of("FACTOR_PASSWORD","FACTOR_TOTP","FACTOR_OAUTH2","FACTOR_EMAIL","FACTOR_MFA").contains(factorAuthority))
            throw new IllegalArgumentException("Verified native factor required");
    }
}
