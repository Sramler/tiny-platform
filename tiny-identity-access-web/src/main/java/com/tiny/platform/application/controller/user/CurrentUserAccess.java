package com.tiny.platform.application.controller.user;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.ActiveScope;
import com.tiny.platform.identityaccess.application.model.BusinessAuthorities;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.model.IdentityRoles;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Read model of the admitted request. Business decisions still run at each execution point. */
record CurrentUserAccess(List<String> authorities, List<String> authenticationMethods, List<String> roles) {
    static CurrentUserAccess from(Authentication authentication, SecurityUser sessionUser, Long userId, ActiveScope scope) {
        var credential = VerifiedCredentialContext.current();
        if (credential == null) {
            return new CurrentUserAccess(List.of(), List.of(), List.of());
        }
        if (credential.kind() != VerifiedCredentialContext.Kind.REQUEST || !Objects.equals(userId, credential.subjectId())
            || scope == null || !scope.scopeType().equals(credential.scopeType()) || !Objects.equals(scope.scopeId(), credential.scopeId())) {
            throw new VerifiedCredentialContext.Rejected("Authenticated subject and active scope required");
        }
        var methods = credential.originalFactors().stream().map(CredentialRealmProof::authenticationMethod).sorted().toList();
        Set<String> declared;
        List<String> roles;
        if (authentication instanceof JwtAuthenticationToken bearer) {
            var claims = bearer.getToken().getClaims();
            declared = Set.copyOf(BusinessAuthorities.fromSignedClaims(claims));
            roles = IdentityRoles.fromSignedClaims(claims);
        } else if (sessionUser != null && Objects.equals(sessionUser.getUserId(), credential.subjectId())
                && Objects.equals(sessionUser.getActiveTenantId(), credential.tenantId())) {
            declared = sessionUser.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(BusinessAuthorities::isBusinessAction).collect(Collectors.toSet());
            roles = IdentityRoles.fromRoleCodes(sessionUser.getRoleCodes());
        } else {
            return new CurrentUserAccess(List.of(), methods, List.of());
        }
        var actions = authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
            .filter(Objects::nonNull).filter(declared::contains).distinct().sorted().toList();
        return new CurrentUserAccess(actions, methods, roles);
    }
}
