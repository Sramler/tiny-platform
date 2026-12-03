package com.tiny.platform.boot.pbac;

import com.tiny.platform.core.oauth.security.pbac.DelegationAuthorityConfiguration;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;

class NativeWorkloadCredentialConfigurationTest {
    @Test void numberingPublicationUsesItsOwnExplicitConfiguredCredential() throws Exception {
        String secret="owned-numbering-publication-credential-32-bytes";
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)));
        var configured=new DelegationAuthorityConfiguration().workloadCredentialAuthenticator(
            new MockEnvironment().withProperty("tiny.pbac.workloads.numbering-publication-worker.credential",secret));
        assertDoesNotThrow(()->configured.authenticate("numbering-publication-worker",digest));
        assertThrows(AccessDeniedException.class,()->configured.authenticate("export-worker",digest));
        assertThrows(AccessDeniedException.class,()->configured.authenticate("numbering-publication-worker","0".repeat(64)));
        var missing=new DelegationAuthorityConfiguration().workloadCredentialAuthenticator(new MockEnvironment());
        assertThrows(AccessDeniedException.class,()->missing.authenticate("numbering-publication-worker",digest));
    }
    @Test void demoGenerationDoesNotBorrowExportCredentials() throws Exception {
        String secret="owned-demo-generator-credential-32-bytes";
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)));
        var configured=new DelegationAuthorityConfiguration().workloadCredentialAuthenticator(
            new MockEnvironment().withProperty("tiny.pbac.workloads.demo-generator.credential",secret));
        assertDoesNotThrow(()->configured.authenticate("demo-generator",digest));
        assertThrows(AccessDeniedException.class,()->configured.authenticate("export-worker",digest));
    }
}
