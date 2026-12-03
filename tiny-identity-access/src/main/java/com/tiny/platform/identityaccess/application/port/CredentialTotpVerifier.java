package com.tiny.platform.identityaccess.application.port;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.time.Instant;

/** A second-factor verifier consumes original first-factor evidence, never a browser supplied actor or timestamp. */
public interface CredentialTotpVerifier {
    CredentialRealmProof verify(CredentialRealmProof originalPassword,ActiveScopeCredentialAcceptance.Target target,String code,Instant authenticationUntil);
}
