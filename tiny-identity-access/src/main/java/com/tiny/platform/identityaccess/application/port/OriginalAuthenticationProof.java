package com.tiny.platform.identityaccess.application.port;

import java.time.Instant;

/** Original identity evidence only. Does not decide business or governance authorization. */
public interface OriginalAuthenticationProof {
    Instant lockWithinTransaction(VerifiedCredentialContext.Snapshot original);
    Instant requireRecentTotp(VerifiedCredentialContext.Snapshot original, Instant now);
    final class RecentTotpRequired extends SecurityException {
        public RecentTotpRequired() { super("Recent original TOTP proof required"); }
    }
}
