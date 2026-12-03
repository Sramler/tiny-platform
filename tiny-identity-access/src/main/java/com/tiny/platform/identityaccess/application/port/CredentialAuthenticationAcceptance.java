package com.tiny.platform.identityaccess.application.port;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.util.List;

/** Strong admission of original verified material, before saving Session or signing claims. */
public interface CredentialAuthenticationAcceptance {
    /** Fresh login proof must be produced by actual provider verification, not old authorities or browser data. */
    VerifiedCredentialContext.Snapshot acceptFresh(List<CredentialRealmProof> originalFactors,ActiveScopeCredentialAcceptance.Target scope,java.time.Instant authenticationUntil);
    /** Refresh preserves original signed/session strong version and credential provenance; never adopts current state. */
    java.time.Instant validateOriginal(List<CredentialRealmProof> originalFactors,VerifiedCredentialContext.Snapshot originalAuthentication);
    /** Only a finite, immutable original OAuth refresh grant may authorize refresh past the old access/login deadline. */
    java.time.Instant validateRefresh(VerifiedCredentialContext.Snapshot originalAuthentication,java.time.Instant originalRefreshGrantUntil);
    /** Holds original strong/material and current native actor locks through the caller transaction. */
    java.time.Instant lockOriginalWithinTransaction(VerifiedCredentialContext.Snapshot admitted);
}
