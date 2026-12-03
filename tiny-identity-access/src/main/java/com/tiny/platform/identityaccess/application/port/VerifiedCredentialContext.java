package com.tiny.platform.identityaccess.application.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/** Trusted server admission evidence only. Never populate from unverified routing claims or current DB state. */
public final class VerifiedCredentialContext {
    public enum Kind { REQUEST, DELEGATION }
    public record Snapshot(long subjectId, Long tenantId, String scopeType, Long scopeId,
            String tokenSecurityVersion, Instant tokenNotBefore, Instant authenticationUntil, Instant authorityUntil, java.util.List<com.tiny.platform.identityaccess.application.model.CredentialRealmProof> originalFactors, Kind kind) implements java.io.Serializable {
        public Snapshot {
            Objects.requireNonNull(tokenNotBefore);Objects.requireNonNull(kind);Objects.requireNonNull(authenticationUntil);Objects.requireNonNull(authorityUntil);
            originalFactors=java.util.List.copyOf(originalFactors);
            if(originalFactors.isEmpty()||originalFactors.size()>5
                    ||originalFactors.stream().map(com.tiny.platform.identityaccess.application.model.CredentialRealmProof::factorAuthority).distinct().count()!=originalFactors.size()
                    ||originalFactors.stream().anyMatch(proof->proof.subjectId()!=subjectId||proof.verifiedAt().isAfter(authenticationUntil)
                        ||proof.realm().kind()!=com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.GLOBAL
                          && !proof.realm().key().equals("TENANT".equals(scopeType)?"TENANT:"+tenantId:"PLATFORM")))
                throw new IllegalArgumentException("Original factors must belong to admitted subject and native scope");
            if(!authenticationUntil.isAfter(tokenNotBefore)||!authorityUntil.isAfter(tokenNotBefore)
                    || kind==Kind.REQUEST&&authorityUntil.isAfter(authenticationUntil)
                    || subjectId<=0 || scopeType==null || !Set.of("TENANT","PLATFORM").contains(scopeType)
                    || tokenSecurityVersion==null || !tokenSecurityVersion.matches("[0-9a-f]{64}")
                    || ("TENANT".equals(scopeType) && (tenantId==null || tenantId<=0 || !tenantId.equals(scopeId)))
                    || ("PLATFORM".equals(scopeType) && (tenantId!=null || scopeId!=null)))
                throw new IllegalArgumentException("Verified native credential snapshot required");
        }
    }
    /** Strong revocation is distinct from permission drift; adapters must request reauthentication. */
    public static final class Rejected extends IllegalStateException { public Rejected(String reason){super(reason);} }
    private static final ThreadLocal<Snapshot> CURRENT=new ThreadLocal<>();
    private VerifiedCredentialContext() {}
    public static Snapshot current() { return CURRENT.get(); }
    public static Scope bind(Snapshot verified) {
        Snapshot previous=CURRENT.get();CURRENT.set(Objects.requireNonNull(verified));
        return new Scope(Thread.currentThread(),verified,previous);
    }
    /** Entry/exit boundary cleanup; no evidence survives a servlet request or pooled thread. */
    public static void clear() { CURRENT.remove(); }
    public static final class Scope implements AutoCloseable {
        private final Thread owner;private final Snapshot bound,previous;private boolean closed;
        private Scope(Thread owner,Snapshot bound,Snapshot previous){this.owner=owner;this.bound=bound;this.previous=previous;}
        public void close(){if(closed)return;if(Thread.currentThread()!=owner || CURRENT.get()!=bound)throw new IllegalStateException("Credential scopes must close in LIFO order on their owner thread");closed=true;if(previous==null)CURRENT.remove();else CURRENT.set(previous);}
    }
}
