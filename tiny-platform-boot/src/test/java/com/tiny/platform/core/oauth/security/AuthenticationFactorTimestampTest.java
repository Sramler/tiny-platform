package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.config.jackson.MultiFactorAuthenticationTokenJackson3Deserializer;
import com.tiny.platform.core.oauth.config.jackson.MultiFactorAuthenticationTokenJackson3Serializer;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import static org.assertj.core.api.Assertions.assertThat;

class AuthenticationFactorTimestampTest {
    private static final Instant VERIFIED_AT = Instant.parse("2026-09-20T01:00:00Z");

    private MultiFactorAuthenticationToken token() {
        var proof=proof();
        var token=new MultiFactorAuthenticationToken("7",null,
            MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
            Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP),
            AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(new SimpleGrantedAuthority("obsolete:role:grant")),List.of(proof)));
        token.setOriginalAuthentication(new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(7L,11L,"TENANT",11L,"a".repeat(64),Instant.EPOCH,VERIFIED_AT.plusSeconds(300),VERIFIED_AT.plusSeconds(300),List.of(proof),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST));
        token.setDetails(new com.tiny.platform.core.oauth.model.SecurityUser(7L,11L,"7",null,List.of(),Set.of(),true,true,true,true,"owned-pv"));
        return token;
    }

    @Test
    void readingAndRefreshingAuthoritiesNeverRefreshVerificationTimeOrRestoreOldPermissions() {
        var original = token();
        assertThat(time(original)).isEqualTo(VERIFIED_AT);
        assertThat(time(original)).isEqualTo(VERIFIED_AT);
        var promoted = original.promoteToFullyAuthenticated(List.of(new SimpleGrantedAuthority("current:role:read")));
        assertThat(time(promoted)).isEqualTo(VERIFIED_AT);
        assertThat(promoted.getAuthorities()).extracting(a -> a.getAuthority())
                .contains("current:role:read").doesNotContain("obsolete:role:grant");
    }

    @Test
    void sessionSerializationPreservesExactFactorTimeAndAuthenticationState() {
        var module = new SimpleModule();
        module.addSerializer(MultiFactorAuthenticationToken.class, new MultiFactorAuthenticationTokenJackson3Serializer());
        module.addDeserializer(MultiFactorAuthenticationToken.class, new MultiFactorAuthenticationTokenJackson3Deserializer());
        var mapper = JsonMapper.builder().addModule(module).build();
        var original = token();
        var restored = mapper.readValue(mapper.writeValueAsBytes(original), MultiFactorAuthenticationToken.class);
        assertThat(time(restored)).isEqualTo(VERIFIED_AT);
        assertThat(restored.isAuthenticated()).isTrue();
        assertThat(restored.getOriginalAuthentication()).isEqualTo(original.getOriginalAuthentication());
    }

    @Test
    void unauthenticatedTokenCannotBeSerializedAsOriginalEvidence() {
        var module = new SimpleModule();
        module.addSerializer(MultiFactorAuthenticationToken.class, new MultiFactorAuthenticationTokenJackson3Serializer());
        var mapper=JsonMapper.builder().addModule(module).build();
        var original=token();original.setAuthenticated(false);
        org.assertj.core.api.Assertions.assertThatThrownBy(()->mapper.writeValueAsBytes(original)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void factorPresenceWithoutTrustedTimeDoesNotBecomeRecentVerification() {
        var authorities = AuthenticationFactorAuthorities.augmentAuthorities(
                List.of(new SimpleGrantedAuthority("FACTOR_TOTP")),
                Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP));
        assertThat(authorities).noneMatch(FactorGrantedAuthority.class::isInstance);
    }

    @Test
    void onlyExplicitVerifiedEventCanAssignNewFactorTime() {
        var authorities = AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof()));
        assertThat(authorities.stream().filter(FactorGrantedAuthority.class::isInstance).toList()).singleElement().isInstanceOfSatisfying(FactorGrantedAuthority.class,
                factor -> assertThat(factor.getIssuedAt()).isEqualTo(VERIFIED_AT));
    }

    private com.tiny.platform.identityaccess.application.model.CredentialRealmProof proof(){
        return new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(7L,71L,3L,new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.TENANT,11L),"FACTOR_TOTP",VERIFIED_AT,new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"TENANT",11L,11L,"1",Instant.EPOCH));
    }
    private Instant time(MultiFactorAuthenticationToken token) {
        return token.getAuthorities().stream().filter(a -> "FACTOR_TOTP".equals(a.getAuthority()))
                .map(a -> ((FactorGrantedAuthority) a).getIssuedAt()).findFirst().orElseThrow();
    }
}
