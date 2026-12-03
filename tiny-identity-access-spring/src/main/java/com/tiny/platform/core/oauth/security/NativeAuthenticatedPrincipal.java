package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.model.SecurityUser;
import java.util.Objects;

/** Authentication stores stable principal facts; actual credential material remains in the authoritative realm store. */
public final class NativeAuthenticatedPrincipal {
    private NativeAuthenticatedPrincipal(){}
    public static SecurityUser withoutMaterial(SecurityUser user){Objects.requireNonNull(user);return new SecurityUser(user.getUserId(),user.getActiveTenantId(),user.getUsername(),null,user.getAuthorities(),user.getRoleCodes(),user.isAccountNonExpired(),user.isAccountNonLocked(),user.isCredentialsNonExpired(),user.isEnabled(),user.getPermissionsVersion());}
}
