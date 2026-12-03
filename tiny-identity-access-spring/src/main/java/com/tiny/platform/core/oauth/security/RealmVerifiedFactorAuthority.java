package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.io.Serializable;
import java.util.Objects;
import org.springframework.security.core.GrantedAuthority;

/** Server-created provenance carried alongside the actual FactorGrantedAuthority. */
public final class RealmVerifiedFactorAuthority implements GrantedAuthority,Serializable {
    private final CredentialRealmProof proof;
    public RealmVerifiedFactorAuthority(CredentialRealmProof proof){this.proof=Objects.requireNonNull(proof,"proof");}
    public CredentialRealmProof proof(){return proof;}
    @Override public String getAuthority(){return "VERIFIED_CREDENTIAL:"+proof.factorAuthority();}
    @Override public boolean equals(Object other){return other instanceof RealmVerifiedFactorAuthority authority&&proof.equals(authority.proof);}
    @Override public int hashCode(){return proof.hashCode();}
}
