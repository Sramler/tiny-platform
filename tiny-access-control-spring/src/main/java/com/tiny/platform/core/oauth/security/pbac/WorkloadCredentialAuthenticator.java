package com.tiny.platform.core.oauth.security.pbac;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.security.access.AccessDeniedException;

/** A code-owned local workload credential must match the registered digest, never a worker UUID. */
public final class WorkloadCredentialAuthenticator implements com.tiny.platform.identityaccess.application.port.RegisteredWorkloadCredentialVerifier {
    private final Map<String,String> credentials;
    public WorkloadCredentialAuthenticator(Map<String,String> credentials) {
        this.credentials=Map.copyOf(credentials);
        credentials.forEach((principal,secret)->{
            if(!principal.matches("[a-z][a-z0-9-]{0,63}") || secret.length()<32 || secret.length()>4096)
                throw new IllegalArgumentException("Invalid registered workload credential");
        });
    }
    public void authenticate(String principal,String registeredDigest) {
        String secret=principal==null?null:credentials.get(principal);
        if(secret==null || registeredDigest==null || !registeredDigest.matches("[a-f0-9]{64}"))
            throw new AccessDeniedException("Registered workload credential required");
        try {
            byte[] actual=MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            if(!MessageDigest.isEqual(actual,HexFormat.of().parseHex(registeredDigest)))
                throw new AccessDeniedException("Registered workload credential required");
        } catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
