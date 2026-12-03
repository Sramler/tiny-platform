package com.tiny.platform.identityaccess.application.port;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;

/** Returns original material evidence from actual verification, never from later metadata lookup. */
public interface CredentialRealmVerifier {
    CredentialRealmProof verifyPassword(long subjectId,ActiveScopeCredentialAcceptance.Target target,String password);
    CredentialRealmProof verifyFreshPassword(long subjectId,ActiveScopeCredentialAcceptance.Target target,String password,java.time.Instant authenticationUntil);
}
