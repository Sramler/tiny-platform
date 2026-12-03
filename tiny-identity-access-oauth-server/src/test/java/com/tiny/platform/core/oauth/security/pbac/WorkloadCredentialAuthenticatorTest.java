package com.tiny.platform.core.oauth.security.pbac;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

class WorkloadCredentialAuthenticatorTest {
    private static final String SECRET="owned-workload-fixture-secret-32-bytes-minimum";
    private static String digest(String secret)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)));}
    @Test void registeredCredentialAuthenticatesOnlyExactPrincipalAndDigest()throws Exception{
        var auth=new WorkloadCredentialAuthenticator(Map.of("scheduling-worker",SECRET));
        assertDoesNotThrow(()->auth.authenticate("scheduling-worker",digest(SECRET)));
        assertThrows(AccessDeniedException.class,()->auth.authenticate("camunda-engine",digest(SECRET)));
        assertThrows(AccessDeniedException.class,()->auth.authenticate("scheduling-worker",digest(SECRET+"changed")));
    }
    @Test void workerUuidOrMissingRegistrationCannotBecomeServiceIdentity()throws Exception{
        var auth=new WorkloadCredentialAuthenticator(Map.of());
        assertThrows(AccessDeniedException.class,()->auth.authenticate(UUID.randomUUID().toString(),digest(SECRET)));
        assertThrows(AccessDeniedException.class,()->auth.authenticate("scheduling-worker",null));
    }
    @Test void rejectsShortCredentialsAtConfigurationBoundary(){
        assertThrows(IllegalArgumentException.class,()->new WorkloadCredentialAuthenticator(Map.of("scheduling-worker","short")));
    }
}
