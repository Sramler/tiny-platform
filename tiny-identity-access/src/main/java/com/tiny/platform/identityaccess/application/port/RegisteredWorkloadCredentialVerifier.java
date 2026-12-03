package com.tiny.platform.identityaccess.application.port;
/** A configured code-owned workload credential must match the actual registered digest; never a worker UUID. */
@FunctionalInterface
public interface RegisteredWorkloadCredentialVerifier { void authenticate(String principal,String registeredDigest); }
