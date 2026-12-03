package com.tiny.platform.application.token;

import com.tiny.platform.core.oauth.security.VerifiedJwtFactorClaims;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class PbacTokenInspectionProjectionTest {
    @Test
    void boundsTheSelectedRoleArrayBeforeDeduplication() {
        Clock clock = Clock.systemUTC();
        for (String claim : List.of("roles", "roleCodes")) {
            var token = Jwt.withTokenValue("fixture").header("alg", "RS256");
            var atLimit = token.claim(claim, Collections.nCopies(2000, "MEMBER")).build();
            assertThat(PbacTokenInspectionService.projectValidatedToken(atLimit, clock).roles()).containsExactly("MEMBER");
            var oversized = token.claim(claim, Collections.nCopies(2001, "MEMBER")).build();
            assertThatIllegalArgumentException().isThrownBy(() -> PbacTokenInspectionService.projectValidatedToken(oversized, clock))
                .withMessage("Role collection exceeds diagnostic limit");
        }
        var onlyCurrentClaimCounts = Jwt.withTokenValue("fixture").header("alg", "RS256")
            .claim("roleCodes", Collections.nCopies(2001, "MEMBER")).claim("roles", List.of()).build();
        assertThat(PbacTokenInspectionService.projectValidatedToken(onlyCurrentClaimCounts, clock).roles()).isEmpty();
    }

    @Test
    void separatesIssuedBusinessActionsFromProvenMethodsInBothTokenFormats() {
        Instant issued = Instant.parse("2026-10-10T09:00:00Z");
        Clock clock = Clock.fixed(issued.plusSeconds(20), ZoneOffset.UTC);
        var origin = new CredentialRealmProof.VerificationOrigin("1", Instant.EPOCH,
            "PLATFORM", null, null, "1", Instant.EPOCH);
        var proof = Map.of("authority", "FACTOR_PASSWORD", "verifiedAt", issued.toString(),
            "credentialId", "1", "credentialGeneration", "1", "realmKey", "PLATFORM",
            "verificationOrigin", VerifiedJwtFactorClaims.encodeOrigin(origin));
        var token = Jwt.withTokenValue("fixture").header("alg", "RS256").issuedAt(issued)
            .claim("userId", 1L).claim("activeScopeType", "PLATFORM").claim("scope", "openid")
            .claim("authorities", List.of("system:user:list", "ROLE_ADMIN"))
            .claim("roleCodes", List.of("OLD_ACCOUNT_ROLE"))
            .claim("amr", List.of("totp")).claim("verified_factors", List.of(proof));

        var projection = PbacTokenInspectionService.projectValidatedToken(token.build(), clock);
        assertThat(projection.authorities()).containsExactly("system:user:list");
        assertThat(projection.authenticationMethods()).containsExactly("password");
        assertThat(projection.roles()).containsExactly("OLD_ACCOUNT_ROLE");
        assertThat(projection.claims()).doesNotContainKeys("verified_factors", "amr");

        var legacy = PbacTokenInspectionService.projectValidatedToken(
            token.claim("permissions", List.of()).claim("roles", List.of("ACCOUNT_VIEWER")).build(), clock);
        assertThat(legacy.authorities()).isEmpty();
        assertThat(legacy.authenticationMethods()).containsExactly("password");
        assertThat(legacy.roles()).containsExactly("ACCOUNT_VIEWER");
    }
}
