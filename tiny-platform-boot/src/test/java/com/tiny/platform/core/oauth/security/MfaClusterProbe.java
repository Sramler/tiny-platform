package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.config.jackson.MultiFactorAuthenticationTokenJackson3Deserializer;
import com.tiny.platform.core.oauth.config.jackson.MultiFactorAuthenticationTokenJackson3Serializer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/** Synthetic session serialization probe across two JVMs; not a browser/login bypass. */
public final class MfaClusterProbe {

    public static void main(String[] args) throws Exception {
        var module = new SimpleModule();
        module.addSerializer(MultiFactorAuthenticationToken.class, new MultiFactorAuthenticationTokenJackson3Serializer());
        module.addDeserializer(MultiFactorAuthenticationToken.class, new MultiFactorAuthenticationTokenJackson3Deserializer());
        var mapper = JsonMapper.builder().addModule(module).build();
        if (args.length != 1) { throw new IllegalArgumentException("issue or verify required"); }
        if (args[0].equals("issue")) {
            // Serialization-only fixture. It is never submitted to a credential verifier,
            // HTTP endpoint or business PEP and is not authentication acceptance evidence.
            var verified = Instant.now().minusSeconds(300);
            var origin = new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin(
                "1", Instant.EPOCH, "PLATFORM", null, null, "1", Instant.EPOCH);
            var proof = new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(7, 1, 1,
                new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(
                    com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.PLATFORM, null),
                "FACTOR_TOTP", verified, origin);
            var token = new MultiFactorAuthenticationToken("synthetic-probe-user", null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP),
                List.of(FactorGrantedAuthority.withAuthority("FACTOR_TOTP").issuedAt(verified).build(),
                    new RealmVerifiedFactorAuthority(proof)));
            token.setDetails(new com.tiny.platform.core.oauth.model.SecurityUser(7L, null,
                "synthetic-probe-user", null, List.of(), Set.of(), true, true, true, true, "probe"));
            token.setOriginalAuthentication(new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(
                7, null, "PLATFORM", null, "0".repeat(64), Instant.EPOCH,
                verified.plusSeconds(7200), verified.plusSeconds(7200), List.of(proof),
                com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST));
            System.out.write(mapper.writeValueAsBytes(token));
        } else if (args[0].equals("verify")) {
            var restored = mapper.readValue(System.in.readNBytes(65536), MultiFactorAuthenticationToken.class);
            var reloaded = restored.promoteToFullyAuthenticated(List.of());
            var verified = restored.getOriginalAuthentication().originalFactors().getFirst().verifiedAt();
            var facts = RecentAuthenticationFacts.evaluate(reloaded,
                MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP, verified.plusSeconds(300), Duration.ofMinutes(5));
            if (facts.state() != RecentAuthenticationFacts.State.EXPIRED || !verified.equals(facts.verifiedAt())
                    || !restored.getOriginalAuthentication().equals(reloaded.getOriginalAuthentication())) {
                throw new AssertionError("Cross-node restoration refreshed MFA time");
            }
            System.out.println("PASS MFA cross-node verification timestamp and expiry");
        } else {
            throw new IllegalArgumentException("Unknown operation");
        }
    }
}
