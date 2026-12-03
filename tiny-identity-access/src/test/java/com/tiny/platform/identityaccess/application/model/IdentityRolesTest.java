package com.tiny.platform.identityaccess.application.model;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IdentityRolesTest {
    @Test
    void onlyAbsenceOfTheNewClaimAllowsLegacyRoles() {
        var claims = new HashMap<String, Object>();
        claims.put("authorities", List.of("ROLE_ADMIN", "system:user:list"));
        assertThat(IdentityRoles.fromSignedClaims(claims)).isEmpty();
        claims.put("roleCodes", List.of("ROLE_MEMBER", "native-current", "ROLE_MEMBER"));
        assertThat(IdentityRoles.fromSignedClaims(claims)).containsExactly("ROLE_MEMBER", "native-current");
        claims.put("roles", List.of("SELF_ACCOUNT", "SELF_ACCOUNT"));
        assertThat(IdentityRoles.fromSignedClaims(claims)).containsExactly("SELF_ACCOUNT");
        for (Object invalid : List.of(List.of(), "ROLE_ADMIN", Map.of("id", "ROLE_ADMIN"),
                List.of("SELF_ACCOUNT", 3), List.of("SELF_ACCOUNT", " "), List.of("SELF_ACCOUNT", "ROLE_UNUSED "),
                List.of("SELF_ACCOUNT", "\u00a0MEMBER"), List.of("SELF_ACCOUNT", "A\nB"),
                List.of("SELF_ACCOUNT", "X".repeat(51)))) {
            claims.put("roles", invalid);
            assertThat(IdentityRoles.fromSignedClaims(claims)).isEmpty();
        }
        claims.put("roles", null);
        assertThat(IdentityRoles.fromSignedClaims(claims)).isEmpty();
        claims.put("roles", List.of("X".repeat(50)));
        assertThat(IdentityRoles.fromSignedClaims(claims)).containsExactly("X".repeat(50));
    }
}
