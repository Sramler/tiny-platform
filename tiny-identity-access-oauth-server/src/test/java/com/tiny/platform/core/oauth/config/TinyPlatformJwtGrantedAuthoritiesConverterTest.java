package com.tiny.platform.core.oauth.config;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.time.*;import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import static org.assertj.core.api.Assertions.*;
class TinyPlatformJwtGrantedAuthoritiesConverterTest {
 @Test void rejectsIdTokensAndAccessTokensForOtherResources() {
     var rejected = org.springframework.security.oauth2.server.resource.InvalidBearerTokenException.class;
     assertThatThrownBy(() -> converter.convert(jwt().audience(List.of("rp")).claim("azp", "rp").build()))
         .isInstanceOf(rejected);
     assertThatThrownBy(() -> converter.convert(jwt().audience(List.of("other")).claim("client_id", "rp").build()))
         .isInstanceOf(rejected);
     assertThatThrownBy(() -> converter.convert(jwt().claims(claims -> claims.remove("aud")).claim("client_id", "rp").build()))
         .isInstanceOf(rejected);
     assertThat(converter.convert(jwt().claim("client_id", "rp").claim("scope", "openid").build()))
         .extracting(GrantedAuthority::getAuthority).containsExactly("SCOPE_openid");
 }
 @Test void accessTokenTypesAreValidatedEvenWithMatchingAudience() {
     var rejected = org.springframework.security.oauth2.server.resource.InvalidBearerTokenException.class;
     assertThatThrownBy(() -> converter.convert(jwt().headers(headers -> headers.remove("typ")).build()))
         .isInstanceOf(rejected);
     assertThatThrownBy(() -> converter.convert(jwt().header("typ", "JWT").build()))
         .isInstanceOf(rejected);
     assertThat(converter.convert(jwt().header("typ", "application/at+jwt").claim("scope", "openid").build()))
         .extracting(GrantedAuthority::getAuthority).containsExactly("SCOPE_openid");
 }
 private final Instant now=Instant.parse("2026-10-08T00:00:00.123456789Z");private final TinyPlatformJwtGrantedAuthoritiesConverter converter=new TinyPlatformJwtGrantedAuthoritiesConverter(Clock.fixed(now,ZoneOffset.UTC));
 @Test void legacyExplicitPermissionsBoundConvertedBusinessActions() {
     var jwt = jwt().claim("authorities", List.of("ROLE_ADMIN", "system:org:delete", "FACTOR_TOTP"))
         .claim("scope", "openid")
         .claim("permissions", List.of("system:org:list", "system:org:list", "FACTOR_PASSWORD")).build();
     assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
         .containsExactlyInAnyOrder("SCOPE_openid", "system:org:list");
 }

 @Test void newTokenReadsOnlyBusinessActionsFromAuthorities() {
     var jwt = jwt().claim("authorities", List.of("system:org:list", "ROLE_ADMIN",
         "SCOPE_untrusted", "FACTOR_TOTP", "VERIFIED_CREDENTIAL:FACTOR_TOTP")).build();
     assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
         .containsExactly("system:org:list");
 }
 @Test void strictSignedProofRestoresBothOriginalTypedFactorAndRealmProvenance(){var jwt=jwt().claim("verified_factors",List.of(signed(now.minusSeconds(10)))).build();var authorities=converter.convert(jwt);assertThat(authorities).hasSize(2);assertThat(authorities.stream().filter(FactorGrantedAuthority.class::isInstance).map(FactorGrantedAuthority.class::cast).findFirst().orElseThrow().getIssuedAt()).isEqualTo(now.minusSeconds(10));var original=authorities.stream().filter(RealmVerifiedFactorAuthority.class::isInstance).map(RealmVerifiedFactorAuthority.class::cast).findFirst().orElseThrow().proof();assertThat(original.subjectId()).isEqualTo(7L);assertThat(original.credentialGeneration()).isEqualTo(3L);assertThat(original.realm().key()).isEqualTo("TENANT:11");assertThat(original.verificationOrigin().scopeVersion()).isEqualTo("5");}
 @Test void bothAmrSpellingsLeaveFactorAdmissionToTheOriginalProof() {
     for (String method : List.of("totp", "otp")) {
         var builder = jwt().claim("authorities", List.of("FACTOR_TOTP"))
                 .claim("amr", List.of(method)).claim("auth_time", now.getEpochSecond());
         assertThat(converter.convert(builder.build())).isEmpty();
         builder.claim("verified_factors", List.of(signed(now)));
         assertThat(converter.convert(builder.build())).filteredOn(RealmVerifiedFactorAuthority.class::isInstance)
                 .singleElement().satisfies(authority -> assertThat(((RealmVerifiedFactorAuthority) authority).proof().authenticationMethod())
                         .isEqualTo("totp"));
     }
 }
 @Test void futureLegacyMalformedOrUnknownSubjectFailClosed(){for(Object payload:List.of(List.of(signed(now.plusNanos(1))),List.of(Map.of("authority","FACTOR_TOTP","verifiedAt",now.toString())),List.of(Map.of("authority","FACTOR_UNKNOWN","verifiedAt",now.toString()))))assertThat(converter.convert(jwt().claim("verified_factors",payload).build())).isEmpty();assertThat(converter.convert(Jwt.withTokenValue("fixture").header("alg","RS256").header("typ",NativeAccessTokenAudience.JWT_TYPE).audience(List.of(NativeAccessTokenAudience.PLATFORM)).issuedAt(now).subject("7").claim("userId","007").claim("verified_factors",List.of(signed(now))).build())).isEmpty();}
 private Jwt.Builder jwt(){return Jwt.withTokenValue("verified-jwt-fixture").header("alg","RS256").header("typ",NativeAccessTokenAudience.JWT_TYPE).audience(List.of(NativeAccessTokenAudience.PLATFORM)).issuedAt(now).subject("7").claim("userId","7");}
 private Map<String,Object> signed(Instant at){var origin=new CredentialRealmProof.VerificationOrigin("2",Instant.EPOCH,"TENANT",11L,11L,"5",Instant.EPOCH);return Map.of("authority","FACTOR_TOTP","verifiedAt",at.toString(),"credentialId","71","credentialGeneration","3","realmKey","TENANT:11","verificationOrigin",VerifiedJwtFactorClaims.encodeOrigin(origin));}
}
