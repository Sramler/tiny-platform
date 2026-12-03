package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthenticationResponseContextTest {
    private final PermissionVersionService versions = mock(PermissionVersionService.class);
    private final AuthenticationResponseContext reader = new DefaultAuthenticationResponseContext(versions);
    @AfterEach void clear() { TenantContext.clear(); }
    @Test void sessionRetainsItsVersionAndStableIdentity() {
        TenantContext.setActiveScopeType("PLATFORM");
        var user = new SecurityUser(7L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"session-v");
        var snapshot = reader.read(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of()));
        assertThat(snapshot).isEqualTo(new AuthenticationResponseContext.Snapshot(7L,null,"PLATFORM",null,"session-v"));
        verifyNoInteractions(versions);
    }
    @Test void bearerClaimRetainedAndMissingClaimReloadsExactCurrentScope() {
        TenantContext.setActiveScopeType("TENANT");
        TenantContext.setActiveTenantId(9L); TenantContext.setActiveScopeId(9L);
        var jwt = Jwt.withTokenValue("test").header("alg","RS256").subject("7").claim("userId",7L);
        assertThat(reader.read(new JwtAuthenticationToken(jwt.claim("permissionsVersion"," bearer-v ").build())).permissionsVersion()).isEqualTo("bearer-v");
        verifyNoInteractions(versions);
        when(versions.resolvePermissionsVersion(7L,9L,"TENANT",9L)).thenReturn("current-v");
        var missing = new JwtAuthenticationToken(Jwt.withTokenValue("test").header("alg","RS256").subject("7").claim("userId",7L).build());
        assertThat(reader.read(missing)).isEqualTo(new AuthenticationResponseContext.Snapshot(7L,9L,"TENANT",9L,"current-v"));
        verify(versions).resolvePermissionsVersion(7L,9L,"TENANT",9L);
    }
    @Test void missingBearerVersionIsReloadedForEachCurrentScope() {
        var auth = new JwtAuthenticationToken(Jwt.withTokenValue("test").header("alg","RS256").subject("7").claim("userId",7L).build());
        TenantContext.setActiveScopeType("TENANT");
        TenantContext.setActiveTenantId(9L); TenantContext.setActiveScopeId(9L);
        when(versions.resolvePermissionsVersion(7L,9L,"TENANT",9L)).thenReturn("tenant-v");
        assertThat(reader.read(auth).permissionsVersion()).isEqualTo("tenant-v");
        TenantContext.setActiveScopeType("PLATFORM");
        TenantContext.setActiveTenantId(null); TenantContext.setActiveScopeId(null);
        when(versions.resolvePermissionsVersion(7L,null,"PLATFORM",null)).thenReturn("platform-v");
        assertThat(reader.read(auth)).isEqualTo(new AuthenticationResponseContext.Snapshot(7L,null,"PLATFORM",null,"platform-v"));
        verify(versions).resolvePermissionsVersion(7L,9L,"TENANT",9L);
        verify(versions).resolvePermissionsVersion(7L,null,"PLATFORM",null);
    }
    @Test void unstableIdentityCannotBecomeResponseContext() {
        assertThatThrownBy(() -> reader.read(UsernamePasswordAuthenticationToken.authenticated("actor",null,List.of())))
            .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(versions);
    }
}
