package com.tiny.platform.application.controller.user;

import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.dto.UserRequestDto;
import com.tiny.platform.infrastructure.auth.user.dto.UserResponseDto;
import com.tiny.platform.infrastructure.auth.user.service.UserService;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries;
import com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance;
import com.tiny.platform.identityaccess.application.port.NativeAvatarCommands;
import com.tiny.platform.infrastructure.idempotent.sdk.annotation.Idempotent;
import com.tiny.platform.core.oauth.tenant.ActiveScope;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.AuthUserResolutionService;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.security.PermissionVersionService;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/sys/users")
public class UserController {
    
    private final UserService userService;
    private final AuthenticationAuditQueries auditQueries;
    private final NativeAvatarCommands avatarCommands;
    private final UserDetailsService userDetailsService;
    private final AuthUserResolutionService authUserResolutionService;
    private final PermissionVersionService permissionVersionService;
    private final com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance scopeCredentialAcceptance;
    private final com.tiny.platform.identityaccess.application.port.ScopedUserQueries nativeUserQueries;
    private final com.tiny.platform.identityaccess.application.port.CredentialRealmVerifier realmVerifier;
    private final org.springframework.security.web.context.SecurityContextRepository securityContextRepository;

    public UserController(UserService userService,
            AuthenticationAuditQueries auditQueries,
            NativeAvatarCommands avatarCommands,
            UserDetailsService userDetailsService,
            AuthUserResolutionService authUserResolutionService,
            PermissionVersionService permissionVersionService,
            com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance scopeCredentialAcceptance,
            com.tiny.platform.identityaccess.application.port.ScopedUserQueries nativeUserQueries,
            com.tiny.platform.identityaccess.application.port.CredentialRealmVerifier realmVerifier,
            org.springframework.security.web.context.SecurityContextRepository securityContextRepository) {
        this.userService = Objects.requireNonNull(userService, "userService");
        this.auditQueries = Objects.requireNonNull(auditQueries, "auditQueries");
        this.avatarCommands = Objects.requireNonNull(avatarCommands, "avatarCommands");
        this.userDetailsService = Objects.requireNonNull(userDetailsService, "userDetailsService");
        this.authUserResolutionService = Objects.requireNonNull(authUserResolutionService, "authUserResolutionService");
        this.permissionVersionService = Objects.requireNonNull(permissionVersionService, "permissionVersionService");
        this.scopeCredentialAcceptance = Objects.requireNonNull(scopeCredentialAcceptance, "scopeCredentialAcceptance");
        this.nativeUserQueries = Objects.requireNonNull(nativeUserQueries, "nativeUserQueries");
        this.realmVerifier = Objects.requireNonNull(realmVerifier, "realmVerifier");
        this.securityContextRepository = Objects.requireNonNull(securityContextRepository, "securityContextRepository");
    }

    @GetMapping("/{id}")
    public ResponseEntity<com.tiny.platform.identityaccess.application.model.ScopedUserSummary> getUser(@PathVariable("id") Long id) {
        return nativeUserQueries.get(id)
            .map(view -> ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(view))
            .orElse(ResponseEntity.notFound().build());
    }

    /**
     * 获取当前登录用户信息
     */
    @GetMapping("/current")
    public ResponseEntity<Map<String, Object>> getCurrentUser() {
        try {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !authentication.isAuthenticated()) {
                return ResponseEntity.status(401).body(Map.of(
                    "success", false,
                    "error", "用户未认证"
                ));
            }

            var account = authentication instanceof JwtAuthenticationToken
                    || com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current() != null
                    ? findScopedAccountById(authentication) : userService.findByUsername(authentication.getName());
            return account
                .map(user -> {
                    // 返回完整的用户信息，包括所有状态字段
                    Map<String, Object> userInfo = new java.util.HashMap<>();
                    userInfo.put("id", user.getId().toString());
                    userInfo.put("userCode", user.getUserCode());
                    userInfo.put("username", user.getUsername());
                    Long activeTenantIdForPv = ActiveTenantResponseSupport.resolveActiveTenantId(authentication);
                    ActiveScope activeScope = ActiveTenantResponseSupport.resolveActiveScopeFromRequestContext();
                    ActiveTenantResponseSupport.putTenantFields(userInfo, activeTenantIdForPv, activeScope);
                    ActiveTenantResponseSupport.putScopeFields(userInfo, activeScope);
                    String activeScopeType = activeScope != null ? activeScope.scopeType() : null;
                    Long activeScopeId = activeScope != null ? activeScope.scopeId() : null;
                    userInfo.put(
                        "permissionsVersion",
                        CurrentActorResolver.resolvePermissionsVersionForResponse(
                            authentication,
                            activeTenantIdForPv,
                            activeScopeType,
                            activeScopeId,
                            permissionVersionService
                        )
                    );
                    SecurityUser currentSecurityUser = CurrentActorResolver.resolveSecurityUser(authentication);
                    var access = CurrentUserAccess.from(authentication, currentSecurityUser, user.getId(), activeScope);
                    userInfo.put("authorities", access.authorities());
                    userInfo.put("authenticationMethods", access.authenticationMethods());
                    userInfo.put("roles", access.roles());
                    userInfo.put("enabled", user.isEnabled());
                    userInfo.put("accountNonExpired", user.isAccountNonExpired());
                    userInfo.put("accountNonLocked", user.isAccountNonLocked());
                    userInfo.put("credentialsNonExpired", user.isCredentialsNonExpired());
                    if (user.getLastLoginAt() != null) {
                        userInfo.put("lastLoginAt", user.getLastLoginAt().toString());
                    }
                    if (user.getLastLoginIp() != null) {
                        userInfo.put("lastLoginIp", user.getLastLoginIp());
                    }
                    if (user.getLastLoginDevice() != null) {
                        userInfo.put("lastLoginDevice", user.getLastLoginDevice());
                    }
                    userInfo.put("hasAvatar", hasAvatar(user.getId()));
                    return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(userInfo);
                })
                .orElse(ResponseEntity.status(404).body(Map.of(
                    "success", false,
                    "error", "用户不存在"
                )));
        } catch (com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected | org.springframework.security.access.AccessDeniedException rejected) {
            throw rejected;
        } catch (Exception e) {
            return ResponseEntity.status(500).cacheControl(org.springframework.http.CacheControl.noStore()).body(Map.of(
                "success", false,
                "error", "获取用户信息失败"
            ));
        }
    }

    private java.util.Optional<User> findScopedAccountById(Authentication authentication) {
        Long id = CurrentActorResolver.resolveUserId(authentication);
        if (id == null || !Objects.equals(TenantContext.getActiveScopeId(), TenantContext.getActiveTenantId())) {
            throw new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected("Exact account and scope required");
        }
        return authUserResolutionService.resolveUserRecordByIdInScope(id, TenantContext.getActiveTenantId(), TenantContext.getActiveScopeType());
    }

    @PostMapping("/current/active-scope")
    public ResponseEntity<Map<String,Object>> switchActiveScope(@RequestBody ActiveScopeSwitchRequest body,HttpServletRequest request,HttpServletResponse httpResponse) {
        return switchNativeScope(body.scopeType(),body.scopeId(),null,request,httpResponse);
    }
    @PostMapping("/current/active-scope/reauthenticate")
    public ResponseEntity<Map<String,Object>> reauthenticateActiveScope(@RequestBody ActiveScopeReauthenticationRequest body,HttpServletRequest request,HttpServletResponse httpResponse) {
        if(body.password()==null || body.password().isEmpty() || body.password().length()>1024)throw new IllegalArgumentException("Target password required");
        return switchNativeScope(body.scopeType(),body.scopeId(),body.password(),request,httpResponse);
    }
    private ResponseEntity<Map<String,Object>> switchNativeScope(String scopeType,String scopeId,String password,HttpServletRequest request,HttpServletResponse httpResponse) {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        Long actor=CurrentActorResolver.resolveUserId(authentication);
        if(authentication==null || !authentication.isAuthenticated() || authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken
                || original==null || original.kind()!=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST || actor==null || original.subjectId()!=actor)
            throw new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected("Original authenticated actor required");
        Long tenant;
        if("PLATFORM".equals(scopeType)&&scopeId==null)tenant=null;
        else if("TENANT".equals(scopeType)&&scopeId!=null&&scopeId.matches("[1-9][0-9]{0,18}")){
            try{tenant=Long.parseLong(scopeId);}catch(NumberFormatException invalid){throw new IllegalArgumentException("Canonical target tenant required");}
        }else throw new IllegalArgumentException("Exact native target scope required");
        var target=new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target(scopeType,tenant,tenant);
        final ActiveScopeCredentialAcceptance.AcceptedScope accepted;
        try {
            var factors = new ArrayList<com.tiny.platform.identityaccess.application.model.CredentialRealmProof>();
            if (password == null) {
                factors.addAll(original.originalFactors());
            } else {
                factors.add(realmVerifier.verifyPassword(actor, target, password));
                original.originalFactors().stream().filter(f -> !"FACTOR_PASSWORD".equals(f.factorAuthority())).forEach(factors::add);
            }
            accepted = scopeCredentialAcceptance.accept(target, factors);
        } catch (ActiveScopeCredentialAcceptance.TargetUnavailable unavailable) {
            return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).body(Map.of("code", "TARGET_SCOPE_UNAVAILABLE"));
        } catch (ActiveScopeCredentialAcceptance.TargetVerificationFailed failed) {
            return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).body(Map.of("code", "TARGET_VERIFICATION_FAILED"));
        } catch (ActiveScopeCredentialAcceptance.TargetReauthenticationRequired required) {
            var error = new HashMap<String,Object>();
            error.put("code", "TARGET_REAUTHENTICATION_REQUIRED");
            error.put("scopeType", scopeType);
            error.put("scopeId", scopeId);
            return ResponseEntity.status(409).cacheControl(CacheControl.noStore()).body(error);
        }
        var stamp=accepted.snapshot();
        if(stamp.subjectId()!=actor || !scopeType.equals(stamp.scopeType()) || !Objects.equals(tenant,stamp.tenantId()) || !Objects.equals(tenant,stamp.scopeId()))throw new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected("Target acceptance mismatch");
        String oldType=TenantContext.getActiveScopeType(),oldSource=TenantContext.getTenantSource();Long oldTenant=TenantContext.getActiveTenantId(),oldId=TenantContext.getActiveScopeId();
        final org.springframework.security.core.userdetails.UserDetails updated;
        final String accountName;
        var reloadDeadline=original.authorityUntil().isBefore(stamp.authorityUntil())?original.authorityUntil():stamp.authorityUntil();
        var reloadStamp=new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(
            stamp.subjectId(),stamp.tenantId(),stamp.scopeType(),stamp.scopeId(),stamp.tokenSecurityVersion(),stamp.tokenNotBefore(),
            stamp.authenticationUntil(),reloadDeadline,stamp.originalFactors(),stamp.kind());
        try(var bound=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(reloadStamp)){
            TenantContext.setActiveScopeType(scopeType);TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeId(tenant);
            accountName = authentication instanceof JwtAuthenticationToken
                    ? findScopedAccountById(authentication).map(User::getUsername).orElseThrow(() ->
                        new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected("Target account unavailable"))
                    : authentication.getName();
            updated=userDetailsService.loadUserByUsername(accountName);
        }finally{
            TenantContext.setActiveScopeType(oldType);TenantContext.setActiveTenantId(oldTenant);TenantContext.setActiveScopeId(oldId);TenantContext.setTenantSource(oldSource);
        }
        if(!(updated instanceof SecurityUser resolved) || !Objects.equals(resolved.getUserId(),actor)
                || !Objects.equals(resolved.getActiveTenantId(),tenant) || !Objects.equals(resolved.getUsername(),accountName))
            throw new IllegalStateException("Native target principal reload required");
        var principal=com.tiny.platform.core.oauth.security.NativeAuthenticatedPrincipal.withoutMaterial(resolved);
        var authorities=com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(principal.getAuthorities(),accepted.acceptedFactors());
        var completed=java.util.EnumSet.noneOf(com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType.class);
        accepted.acceptedFactors().forEach(proof->completed.add(com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType.valueOf(proof.factorAuthority().substring("FACTOR_".length()))));
        var provider=authentication instanceof com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken nativeAuthentication
            ?nativeAuthentication.getProvider():completed.contains(com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD)
            ?com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL
            :com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationProviderType.UNKNOWN;
        var replacement=new com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken(principal.getUsername(),null,provider,completed,authorities);
        replacement.setDetails(principal);replacement.setOriginalAuthentication(stamp);
        var session=request.getSession(true);
        com.tiny.platform.core.oauth.security.SessionTokenSecurityState.stampAcceptedScope(session,stamp);
        if(tenant==null){session.removeAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY);session.removeAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY);}
        else {session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY,tenant);session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,tenant);}
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY,scopeType);
        TenantContext.setTenantSource(TenantContext.SOURCE_SESSION);TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeType(scopeType);TenantContext.setActiveScopeId(tenant);
        var acceptedContext=SecurityContextHolder.createEmptyContext();acceptedContext.setAuthentication(replacement);
        securityContextRepository.saveContext(acceptedContext,request,httpResponse);
        SecurityContextHolder.setContext(acceptedContext);
        var response=new HashMap<String,Object>();response.put("success",true);response.put("activeScopeType",scopeType);response.put("newActiveScopeType",scopeType);response.put("activeScopeId",scopeId);response.put("newActiveScopeId",scopeId);response.put("activeTenantId",scopeId);response.put("bearerAuthorizationRequired",hasBearerAuthorization(request)||CurrentActorResolver.isJwtAuthenticationPrincipal(authentication));
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(response);
    }

    private static boolean hasBearerAuthorization(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        return authorization != null
            && authorization.regionMatches(true, 0, "Bearer ", 0, "Bearer ".length());
    }

    /** 供 {@link #switchActiveScope} 与测试直接构造请求体。 */
    public record ActiveScopeSwitchRequest(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String scopeType,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) @com.fasterxml.jackson.annotation.JsonProperty(required=true) String scopeId) {
        @com.fasterxml.jackson.annotation.JsonAnySetter public void rejectUnknown(String field,Object value){throw new IllegalArgumentException("Unsupported scope field");}
    }
    public record ActiveScopeReauthenticationRequest(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String scopeType,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) @com.fasterxml.jackson.annotation.JsonProperty(required=true) String scopeId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String password) {
        @com.fasterxml.jackson.annotation.JsonAnySetter public void rejectUnknown(String field,Object value){throw new IllegalArgumentException("Unsupported scope field");}
        @Override public String toString(){return "ActiveScopeReauthenticationRequest[secret=REDACTED]";}
    }

    /**
     * 批量启用用户
     */

    
    /**
     * 批量禁用用户
     */

    
    /**
     * 批量删除用户
     */


    /**
     * 获取当前用户的登录历史（认证审计记录）
     */
    @GetMapping("/current/login-history")
    public ResponseEntity<Map<String, Object>> getCurrentUserLoginHistory(
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable, @RequestParam Map<String,String> parameters) {
        if(!java.util.Set.of("page","size","sort").containsAll(parameters.keySet()) || (parameters.containsKey("sort") && !"createdAt,desc".equals(parameters.get("sort"))))
            throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Only bounded login history pagination is accepted");
        if(pageable.getPageSize()>100 || pageable.getOffset()>100000)
            throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Login history page exceeds budget");
        var result=auditQueries.currentLoginHistory(pageable.getPageNumber(),pageable.getPageSize());
        return ResponseEntity.ok(Map.of("success",true,"content",result.records(),"totalElements",result.total(),
            "totalPages",(result.total()+result.size()-1)/result.size(),"number",result.page(),"size",result.size()));
    }

    private boolean hasAvatar(Long userId) {
        if(userId==null)return false;
        try { return avatarCommands.hasOwnAvatar(); }
        catch(org.springframework.security.access.AccessDeniedException|com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected denied){return false;}
    }
}
