package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.infrastructure.auth.role.domain.Role;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.LinkedHashSet;
import java.util.Set;

@Service
public class UserDetailsServiceImpl implements ScopedUserDetailsService {

    private final AuthUserResolutionService authUserResolutionService;
    private final PermissionVersionService permissionVersionService;
    private final SecurityUserAuthorityService securityUserAuthorityService;
    private final org.springframework.jdbc.core.JdbcTemplate nativeIdentities;
    private final java.time.Clock clock;
    private final java.time.ZoneId storedTimeZone;

    @Autowired
    public UserDetailsServiceImpl(AuthUserResolutionService authUserResolutionService,
                                  PermissionVersionService permissionVersionService,
                                  SecurityUserAuthorityService securityUserAuthorityService, javax.sql.DataSource dataSource,
                                  @org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock") java.time.Clock clock,
                                  @org.springframework.beans.factory.annotation.Value("${tiny.pbac.stored-time-zone}") String storedTimeZone) {
        this.authUserResolutionService = java.util.Objects.requireNonNull(authUserResolutionService, "AuthUserResolutionService 未配置");
        this.permissionVersionService = java.util.Objects.requireNonNull(permissionVersionService);
        this.nativeIdentities=new org.springframework.jdbc.core.JdbcTemplate(java.util.Objects.requireNonNull(dataSource));
        this.nativeIdentities.setQueryTimeout(5);
        this.clock=java.util.Objects.requireNonNull(clock);
        this.storedTimeZone=java.time.ZoneId.of(java.util.Objects.requireNonNull(storedTimeZone));
        this.securityUserAuthorityService = java.util.Objects.requireNonNull(securityUserAuthorityService, "SecurityUserAuthorityService 未配置");
    }

    @Override
    @Transactional(readOnly = true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        Long activeTenantId = resolveActiveTenantId();
        String activeScopeType = resolveActiveScopeType();
        Long activeScopeId = resolveActiveScopeId(activeScopeType, activeTenantId);
        if (!TenantContextContract.SCOPE_TYPE_PLATFORM.equalsIgnoreCase(activeScopeType)
            && activeTenantId == null) {
            throw new UsernameNotFoundException("缺少租户信息");
        }

        AuthResolvedUser resolvedUser;
        if (TenantContextContract.SCOPE_TYPE_PLATFORM.equalsIgnoreCase(activeScopeType)) {
            resolvedUser = requireAuthUserResolutionService()
                .resolveUserInScope(username, activeTenantId, activeScopeType)
                .orElseThrow(() -> new UsernameNotFoundException("用户不存在: " + username));
        } else {
            resolvedUser = requireAuthUserResolutionService()
                .resolveUserInActiveTenant(username, activeTenantId)
                .orElseThrow(() -> new UsernameNotFoundException("用户不存在: " + username));
        }

        return toSecurityUser(resolvedUser, activeScopeType, activeTenantId, activeScopeId);
    }

    @Override
    @Transactional(readOnly = true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public SecurityUser loadUserById(long userId) {
        Long tenant = resolveActiveTenantId();
        String scope = resolveActiveScopeType();
        Long scopeId = resolveActiveScopeId(scope, tenant);
        AuthResolvedUser resolved = authUserResolutionService.resolveUserByIdInScope(userId, tenant, scope)
                .orElseThrow(() -> new UsernameNotFoundException("User unavailable in the active scope"));
        return toSecurityUser(resolved, scope, tenant, scopeId);
    }

    private SecurityUser toSecurityUser(AuthResolvedUser resolvedUser, String activeScopeType, Long activeTenantId, Long activeScopeId) {
        requireNativeIdentity(resolvedUser, activeScopeType, activeTenantId);
        return new SecurityUser(
            resolvedUser.user().getId(),
            TenantContextContract.SCOPE_TYPE_PLATFORM.equalsIgnoreCase(activeScopeType) ? null : resolvedUser.activeTenantId(),
            resolvedUser.user().getUsername(),
            null,
            resolveAuthorities(
                resolvedUser.user().getId(),
                TenantContextContract.SCOPE_TYPE_PLATFORM.equalsIgnoreCase(activeScopeType) ? null : resolvedUser.activeTenantId(),
                activeScopeType,
                activeScopeId,
                resolvedUser.effectiveRoles()
            ),
            extractRoleCodes(resolvedUser.effectiveRoles()),
            resolvedUser.user().isAccountNonExpired(), resolvedUser.user().isAccountNonLocked(),
            resolvedUser.user().isCredentialsNonExpired(), resolvedUser.user().isEnabled(),
            resolvePermissionsVersion(resolvedUser.user().getId(), resolvedUser.activeTenantId(), activeScopeType, activeScopeId)
        );
    }

    private Set<String> extractRoleCodes(Set<Role> roles) {
        if (roles == null || roles.isEmpty()) {
            return Set.of();
        }
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (Role role : roles) {
            if (role == null || role.getCode() == null) {
                continue;
            }
            String code = role.getCode().trim();
            if (!code.isEmpty()) {
                values.add(code);
            }
        }
        return Set.copyOf(values);
    }

    private String resolvePermissionsVersion(Long userId, Long activeTenantId, String activeScopeType, Long activeScopeId) {
        if(userId==null||userId<=0)throw new UsernameNotFoundException("Native stable identity required");
        String version=permissionVersionService.resolvePermissionsVersion(userId, activeTenantId, activeScopeType, activeScopeId);
        if(version==null||version.isBlank())throw new UsernameNotFoundException("Current authorization version required");
        return version;
    }

    private java.util.Collection<? extends org.springframework.security.core.GrantedAuthority> resolveAuthorities(Long userId,
                                                                                                                    Long activeTenantId,
                                                                                                                    String activeScopeType,
                                                                                                                    Long activeScopeId,
                                                                                                                    java.util.Set<Role> effectiveRoles) {
        return securityUserAuthorityService.buildAuthorities(
            userId,
            activeTenantId,
            activeScopeType,
            activeScopeId,
            effectiveRoles
        );
    }

    private AuthUserResolutionService requireAuthUserResolutionService() {
        if (authUserResolutionService == null) {
            throw new IllegalStateException("AuthUserResolutionService 未配置");
        }
        return authUserResolutionService;
    }

    private Long resolveActiveTenantId() {
        return ActiveTenantResponseSupport.resolveActiveTenantIdFromRequestContext();
    }

    private String resolveActiveScopeType() {
        String scope=ActiveTenantResponseSupport.resolveActiveScopeTypeFromRequestContext();
        if(scope==null||!java.util.Set.of("TENANT","PLATFORM").contains(scope))throw new UsernameNotFoundException("Explicit native scope required");
        return scope;
    }
    private Long resolveActiveScopeId(String scope,Long tenant){
        Long id=ActiveTenantResponseSupport.resolveActiveScopeIdFromRequestContext();
        if("PLATFORM".equals(scope)){if(tenant!=null||id!=null)throw new UsernameNotFoundException("Exact platform scope required");return null;}
        if(tenant==null||tenant<=0||!tenant.equals(id))throw new UsernameNotFoundException("Exact tenant scope required");return id;
    }
    private void requireNativeIdentity(AuthResolvedUser resolved,String scope,Long tenant){
        Long user=resolved.user().getId();
        if(user==null||user<=0||!java.util.Objects.equals(resolved.activeTenantId(),tenant))throw new UsernameNotFoundException("Resolved native scope mismatch");
        String key="TENANT".equals(scope)?"TENANT:"+tenant:"PLATFORM";
        var now=java.time.LocalDateTime.ofInstant(clock.instant(),storedTimeZone);
        if(nativeIdentities.queryForList("SELECT user_id FROM user_scope_profile WHERE user_id=? AND BINARY scope_key=BINARY ?",Long.class,user,key).size()!=1)throw new UsernameNotFoundException("Native scope profile required");
        if("PLATFORM".equals(scope)){
            if(!nativeIdentities.queryForList("SELECT status FROM platform_user_profile WHERE user_id=?",String.class,user).equals(java.util.List.of("ACTIVE")))throw new UsernameNotFoundException("Active platform identity required");
        }else if(nativeIdentities.queryForList("SELECT m.id FROM tenant_user m JOIN tenant t ON t.id=m.tenant_id WHERE m.user_id=? AND m.tenant_id=? AND BINARY m.status=BINARY 'ACTIVE' AND m.joined_at<=? AND (m.left_at IS NULL OR m.left_at>?) AND t.enabled=TRUE AND BINARY t.lifecycle_status=BINARY 'ACTIVE' AND (t.expires_at IS NULL OR t.expires_at>?)",Long.class,user,tenant,now,now,now).size()!=1)throw new UsernameNotFoundException("Active native tenant identity required");
    }
}
