package com.tiny.platform.identityaccess.application.port;
/** Explicit application ingress proof revalidation in the caller's existing business transaction. */
public interface OriginalCredentialTransactionFence {
 void guardUntil(java.time.Instant observedAt,java.time.Instant validUntil);
 void lockOriginal(VerifiedCredentialContext.Snapshot expected);
}
