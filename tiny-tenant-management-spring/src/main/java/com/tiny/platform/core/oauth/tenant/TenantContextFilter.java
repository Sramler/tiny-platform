package com.tiny.platform.core.oauth.tenant;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import com.tiny.platform.core.oauth.security.PermissionVersionService;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityState;
import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.core.oauth.security.SessionTokenSecurityState;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.entity.Tenant;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.net.URLEncoder;
import java.util.regex.Pattern;

/**
 * TenantContextFilter
 * - 认证后只信任 SecurityContext / Session 中冻结的 activeTenantId
 * - 未认证阶段只允许：
 *   1) POST /auth/login 参数解析 tenant（兼容 tenantCode）
 *   2) issuer path (`/{tenantCode}/oauth2/**`) 解析 tenant
 * - 若无有效 tenant，则拒绝请求（fail-closed）
 */
public class TenantContextFilter extends OncePerRequestFilter {

    private static final Logger logger = LoggerFactory.getLogger(TenantContextFilter.class);
    public static final String TENANT_SOURCE_REQUEST_ATTRIBUTE = TenantContextContract.TENANT_SOURCE_REQUEST_ATTRIBUTE;

    private static final String TENANT_ID_HEADER = TenantContextContract.ACTIVE_TENANT_ID_HEADER;
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String ACTIVE_TENANT_ID_CLAIM = TenantContextContract.ACTIVE_TENANT_ID_CLAIM;
    private static final String ISSUER_CLAIM = "iss";
    private static final String USER_ID_CLAIM = "userId";
    private static final String PERMISSIONS_VERSION_CLAIM = "permissionsVersion";
    private static final String TOKEN_SECURITY_VERSION_CLAIM = "tokenSecurityVersion";
    private static final String IAT_CLAIM = "iat";
    private static final String JTI_CLAIM = "jti";
    private static final String SESSION_ACTIVE_TENANT_ID_KEY = TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY;
    private static final String TENANT_CODE_PARAM = "tenantCode";
    private static final Pattern TENANT_CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{1,31}$");
    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static final List<String> SKIP_PATTERNS = List.of(
            "/favicon.ico",
            "/error",
            "/webjars/**",
            "/assets/**",
            "/css/**",
            "/js/**",
            "/dist/**"
    );

    private final java.time.Clock credentialClock;
    private final com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance credentialAdmission;
    private final TenantRepository tenantRepository;
    private final PermissionVersionService permissionVersionService;
    private final TokenSecurityStateService tokenSecurityStateService;
    private org.springframework.security.core.userdetails.UserDetailsService authorizationUsers;
    private org.springframework.security.web.context.SecurityContextRepository authorizationContexts;

    @org.springframework.beans.factory.annotation.Autowired
    public void configureAuthorizationRefresh(org.springframework.security.core.userdetails.UserDetailsService users,
            org.springframework.security.web.context.SecurityContextRepository contexts) {
        this.authorizationUsers=java.util.Objects.requireNonNull(users);
        this.authorizationContexts=java.util.Objects.requireNonNull(contexts);
    }

    public TenantContextFilter(TenantRepository tenantRepository,
                               PermissionVersionService permissionVersionService,
                               TokenSecurityStateService tokenSecurityStateService,
                               java.time.Clock credentialClock,com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance credentialAdmission) {
        this.credentialClock=java.util.Objects.requireNonNull(credentialClock);
        this.credentialAdmission=java.util.Objects.requireNonNull(credentialAdmission);
        this.tenantRepository=java.util.Objects.requireNonNull(tenantRepository);
        this.permissionVersionService=permissionVersionService;
        this.tokenSecurityStateService=java.util.Objects.requireNonNull(tokenSecurityStateService);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if ("GET".equalsIgnoreCase(request.getMethod()) && ("/login".equals(path) || "/csrf".equals(path))) {
            return true;
        }
        if (IssuerTenantSupport.isWellKnownOrJwkSetPath(path)) {
            return true;
        }
        if ("POST".equalsIgnoreCase(request.getMethod())) {
            String matchPath = resolvePathForTenantMatching(request);
            if (IssuerTenantSupport.isDefaultIssuerOAuth2ProtocolPostEndpoint(matchPath)) {
                return true;
            }
        }
        for (String pattern : SKIP_PATTERNS) {
            if (PATH_MATCHER.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 与 {@link #isLoginPostRequest(HttpServletRequest)} 一致：优先 servletPath，便于带 context-path 部署时匹配端点。
     */
    private static String resolvePathForTenantMatching(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        if (servletPath != null && !servletPath.isBlank()) {
            return servletPath;
        }
        return stripContextPath(request.getRequestURI(), request.getContextPath());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        try {
            filterWithCredentialBoundary(request,response,filterChain);
        } finally {
            com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        }
    }

    private void filterWithCredentialBoundary(HttpServletRequest request,HttpServletResponse response,
            FilterChain filterChain) throws ServletException,IOException {
        boolean loginPostRequest = isLoginPostRequest(request);
        ResolvedTenant authenticatedTenant = loginPostRequest
            ? new ResolvedTenant(null, null)
            : resolveTenantFromAuthentication();
        Long authenticatedActiveTenantId = authenticatedTenant.activeTenantId();
        Long issuerActiveTenantId = resolveActiveTenantIdFromIssuerPath(request);
        Long sessionActiveTenantId = loginPostRequest ? null : resolveActiveTenantIdFromSession(request);
        Long headerActiveTenantId = parseActiveTenantId(request.getHeader(TENANT_ID_HEADER));
        Long bearerTokenActiveTenantId = loginPostRequest ? null : resolveActiveTenantIdFromAuthorizationHeader(request);
        Long activeTenantId;
        String tenantSource;

        // /sys/users/current 同时承担前端登录态探测。登出后既没有 SecurityContext、Bearer，
        // 也没有活动租户时，应继续交给 Spring Security 返回 401/403，而不是在租户解析层误报 400 missing_tenant。
        // 仅放行这个精确的匿名 GET；已认证、带 Bearer 或仍有租户 Session 的请求继续执行完整租户校验。
        if (isAnonymousCurrentUserProbe(request, sessionActiveTenantId)
            || isUnscopedAnonymousBusinessRequest(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        if (authenticatedActiveTenantId != null) {
            if (isMismatch(authenticatedActiveTenantId, issuerActiveTenantId)
                    || isMismatch(authenticatedActiveTenantId, sessionActiveTenantId)
                    || isMismatch(authenticatedActiveTenantId, headerActiveTenantId)) {
                rejectTenantMismatch(response);
                return;
            }
            activeTenantId = authenticatedActiveTenantId;
            tenantSource = authenticatedTenant.source();
            freezeActiveTenantIdInSession(request, activeTenantId);
        } else if (bearerTokenActiveTenantId != null) {
            if (isMismatch(bearerTokenActiveTenantId, issuerActiveTenantId)
                    || isMismatch(bearerTokenActiveTenantId, sessionActiveTenantId)
                    || isMismatch(bearerTokenActiveTenantId, headerActiveTenantId)) {
                rejectTenantMismatch(response);
                return;
            }
            activeTenantId = bearerTokenActiveTenantId;
            tenantSource = TenantContext.SOURCE_TOKEN;
            freezeActiveTenantIdInSession(request, activeTenantId);
        } else if (issuerActiveTenantId != null) {
            if (isMismatch(issuerActiveTenantId, sessionActiveTenantId) || isMismatch(issuerActiveTenantId, headerActiveTenantId)) {
                rejectTenantMismatch(response);
                return;
            }
            activeTenantId = issuerActiveTenantId;
            tenantSource = TenantContext.SOURCE_ISSUER;
            freezeActiveTenantIdInSession(request, activeTenantId);
        } else if (sessionActiveTenantId != null) {
            if (isMismatch(sessionActiveTenantId, headerActiveTenantId)) {
                rejectTenantMismatch(response);
                return;
            }
            activeTenantId = sessionActiveTenantId;
            tenantSource = TenantContext.SOURCE_SESSION;
        } else {
            ResolvedTenant unauthenticatedTenant = resolveActiveTenantIdForUnauthenticatedRequest(request, headerActiveTenantId);
            activeTenantId = unauthenticatedTenant.activeTenantId();
            tenantSource = unauthenticatedTenant.source();
        }

        // 单入口：POST /auth/login 且未提交 tenantCode 时视为平台登录尝试，忽略会话/头里残留的活动租户，
        // 否则上次租户登录写入的 SESSION_ACTIVE_TENANT_ID 会串到平台登录并触发「缺少租户信息」等误报。
        if (isPlatformLoginFormAttemptWithoutTenantCode(request)) {
            activeTenantId = null;
            tenantSource = TenantContext.SOURCE_LOGIN_PARAM;
        }

        ScopedAuthResolution scopedAuth = resolvePairedActiveScope(activeTenantId, request);
        if (!scopedAuth.valid()) {
            logger.warn(
                "非法 active scope（成对解析/bearer-session 一致性），受控拒绝: method={}, uri={}, activeTenantId={}, bearerPresent={}, reason={}",
                request.getMethod(),
                request.getRequestURI(),
                activeTenantId,
                scopedAuth.bearerPresent(),
                scopedAuth.failureReason()
            );
            handleInvalidActiveScope(request, response, activeTenantId, scopedAuth.bearerPresent());
            return;
        }
        String scopeType = scopedAuth.scopeType();
        Long scopeId = scopedAuth.scopeId();
        // 单入口登录：未解析出活动租户且未提交有效 tenantCode 参数时，按 PLATFORM 进入认证链，
        // 由后端判定用户是否具备 PLATFORM 赋权；若提交了非空 tenantCode 但无法解析，则 missing_tenant。
        if (loginPostRequest && (activeTenantId == null || activeTenantId <= 0)) {
            String rawTenantCode = request.getParameter(TENANT_CODE_PARAM);
            if (rawTenantCode != null && !rawTenantCode.isBlank()) {
                rejectMissingTenant(request, response);
                return;
            }
            scopeType = TenantContextContract.SCOPE_TYPE_PLATFORM;
            scopeId = null;
        }
        if (TenantContextContract.SCOPE_TYPE_PLATFORM.equals(scopeType)
            && headerActiveTenantId != null
            && isMismatch(headerActiveTenantId, authenticatedActiveTenantId)
            && isMismatch(headerActiveTenantId, bearerTokenActiveTenantId)
            && isMismatch(headerActiveTenantId, issuerActiveTenantId)
            && isMismatch(headerActiveTenantId, sessionActiveTenantId)) {
            rejectTenantMismatch(response);
            return;
        }
        boolean allowPlatformWithoutTenant = TenantContextContract.SCOPE_TYPE_PLATFORM.equals(scopeType);
        if ((activeTenantId == null || activeTenantId <= 0) && !allowPlatformWithoutTenant) {
            logger.warn(
                    "缺少有效活动租户上下文，拒绝请求: method={}, uri={}, authenticatedActiveTenantId={}, bearerActiveTenantId={}, issuerActiveTenantId={}, sessionActiveTenantId={}, headerActiveTenantId={}, paramTenantCode={}",
                    request.getMethod(),
                    request.getRequestURI(),
                    authenticatedActiveTenantId,
                    bearerTokenActiveTenantId,
                    issuerActiveTenantId,
                    sessionActiveTenantId,
                    headerActiveTenantId,
                    request.getParameter(TENANT_CODE_PARAM)
            );
            rejectMissingTenant(request, response);
            return;
        }
        Optional<String> blockedLifecycleStatus = activeTenantId == null || activeTenantId <= 0
            ? Optional.empty()
            : tenantRepository.findLoginBlockedLifecycleStatus(activeTenantId);
        if (blockedLifecycleStatus == null) {
            blockedLifecycleStatus = Optional.empty();
        }
        if (blockedLifecycleStatus.isPresent()) {
            String lifecycleStatus = blockedLifecycleStatus.get();
            if ("FROZEN".equalsIgnoreCase(lifecycleStatus) && loginPostRequest) {
                // keep authentication-chain behavior for a clearer business error
            } else {
                if ("DECOMMISSIONED".equalsIgnoreCase(lifecycleStatus)) {
                    logger.warn(
                            "活动租户已下线，拒绝请求: method={}, uri={}, activeTenantId={}, scopeType={}",
                            request.getMethod(),
                            request.getRequestURI(),
                            activeTenantId,
                            scopeType
                    );
                    rejectDecommissionedTenant(response);
                    return;
                } else if ("FROZEN".equalsIgnoreCase(lifecycleStatus)) {
                    logger.warn(
                            "活动租户已冻结，拒绝请求: method={}, uri={}, activeTenantId={}, scopeType={}",
                            request.getMethod(),
                            request.getRequestURI(),
                            activeTenantId,
                            scopeType
                    );
                    rejectFrozenTenant(response);
                    return;
                }
            }
        }

        // POST /auth/login is the boundary that replaces an old identity snapshot. A stale previous
        // session must not block the new credential submission before Spring Security can re-auth.
        // Token/security revocation is stricter than authorization snapshot drift, so evaluate it first.
        String originalSessionVersion = readOriginalSessionVersion(request,activeTenantId,scopeType,scopeId);
        if (!loginPostRequest && !validateSessionTokenSecurityState(request, response, activeTenantId, scopeType, scopeId)) {
            return;
        }

        if (!loginPostRequest && !validateBearerTokenSecurityState(request, response, activeTenantId, scopeType, scopeId)) {
            return;
        }

        if (!loginPostRequest && !validateBearerPermissionsVersion(request, response, activeTenantId, scopeType, scopeId)) {
            return;
        }

        String normalizedTenantSource = normalizeTenantSource(tenantSource);
        TenantContext.setActiveTenantId(activeTenantId);
        TenantContext.setTenantSource(normalizedTenantSource);
        TenantContext.setActiveScopeType(scopeType);
        TenantContext.setActiveScopeId(scopeId);
        request.setAttribute(TENANT_SOURCE_REQUEST_ATTRIBUTE, normalizedTenantSource);
        try {
            com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot credential;
            try { credential = loginPostRequest ? null : verifiedCredential(request,activeTenantId,scopeType,scopeId,originalSessionVersion); }
            catch (StrongCredentialChanged changed) { rejectTokenRevoked(response,"authenticated strong token state changed before request admission");return; }
            if (credential == null) {
                filterChain.doFilter(request,response);
            } else {
                try (var admitted = com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(credential)) {
                    try { if (!loginPostRequest && !validateSessionPermissionsVersion(request, response, activeTenantId, scopeType, scopeId)) return; }
                    catch(StrongCredentialChanged changed) { rejectTokenRevoked(response,"Original credential changed during authorization refresh");return; }
                    filterChain.doFilter(request,response);
                }
            }
        } finally {
            TenantContext.clear();
        }
    }

    /** Capture the pre-existing authentication stamp, never the first-request compatibility stamp. */
    private String readOriginalSessionVersion(HttpServletRequest request,Long tenant,String scope,Long scopeId) {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        var user=resolveSessionSecurityUser(authentication);var session=request.getSession(false);
        if(user==null || user.getUserId()==null || session==null)return null;
        Long nativeTenant="PLATFORM".equals(scope)?null:tenant;
        Long nativeScope="PLATFORM".equals(scope)?null:scopeId;
        return SessionTokenSecurityState.readVersion(session,new TokenSecurityState(user.getUserId(),nativeTenant,scope,nativeScope,null,null,0,0));
    }

    /** Only verified JWT claims or a pre-existing authenticated session stamp can seed transaction evidence. */
    private com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot verifiedCredential(
            HttpServletRequest request,Long tenant,String scope,Long scopeId,String originalSessionVersion) throws IOException {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null||!authentication.isAuthenticated()||authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken)return null;
        Long nativeTenant="PLATFORM".equals(scope)?null:tenant,nativeScope="PLATFORM".equals(scope)?null:scopeId;
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot original;
        java.time.Instant now=credentialClock.instant();
        try {
            if(authentication instanceof JwtAuthenticationToken token){
                var claims=resolveBearerClaims(token.getToken().getClaims());if(claims==null)throw new StrongCredentialChanged();
                var jwt=token.getToken();Object rawCutoff=jwt.getClaim("tokenNotBefore");if(!(rawCutoff instanceof String text))throw new StrongCredentialChanged();
                java.time.Instant cutoff=java.time.Instant.parse(text);if(!cutoff.toString().equals(text))throw new StrongCredentialChanged();
                var decoded=com.tiny.platform.core.oauth.security.VerifiedJwtFactorClaims.decode(jwt.getClaim("verified_factors"),now,jwt.getIssuedAt());
                var proofAuthorities=com.tiny.platform.core.oauth.security.VerifiedJwtFactorClaims.authorities(decoded,claims.userId());
                var proofs=proofAuthorities.stream().filter(com.tiny.platform.core.oauth.security.RealmVerifiedFactorAuthority.class::isInstance).map(com.tiny.platform.core.oauth.security.RealmVerifiedFactorAuthority.class::cast).map(com.tiny.platform.core.oauth.security.RealmVerifiedFactorAuthority::proof).toList();
                java.time.Instant until=com.tiny.platform.identityaccess.application.model.AuthenticationLifetime.jwt(now,jwt.getIssuedAt(),jwt.getExpiresAt());
                original=new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(claims.userId(),nativeTenant,scope,nativeScope,claims.tokenSecurityVersion(),cutoff,until,until,proofs,com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST);
            }else{
                var user=resolveSessionSecurityUser(authentication);var session=request.getSession(false);if(user==null||originalSessionVersion==null||session==null)throw new StrongCredentialChanged();
                var stored=SessionTokenSecurityState.readOriginal(session,user.getUserId(),scope,nativeTenant,nativeScope);
                if(stored==null||!stored.tokenSecurityVersion().equals(originalSessionVersion))throw new StrongCredentialChanged();
                var authorityProofs=authentication.getAuthorities().stream().filter(com.tiny.platform.core.oauth.security.RealmVerifiedFactorAuthority.class::isInstance).map(com.tiny.platform.core.oauth.security.RealmVerifiedFactorAuthority.class::cast).map(com.tiny.platform.core.oauth.security.RealmVerifiedFactorAuthority::proof).toList();
                if(authorityProofs.size()!=stored.originalFactors().size()||!new java.util.HashSet<>(authorityProofs).equals(new java.util.HashSet<>(stored.originalFactors())))throw new StrongCredentialChanged();
                for(var proof:authorityProofs){if(authentication.getAuthorities().stream().filter(org.springframework.security.core.authority.FactorGrantedAuthority.class::isInstance).map(org.springframework.security.core.authority.FactorGrantedAuthority.class::cast).noneMatch(factor->factor.getAuthority().equals(proof.factorAuthority())&&factor.getIssuedAt().equals(proof.verifiedAt())))throw new StrongCredentialChanged();}
                java.time.Instant idle=com.tiny.platform.core.oauth.security.SessionAuthenticationLifetime.currentDeadline(session,now);
                java.time.Instant until=idle.isBefore(stored.authenticationUntil())?idle:stored.authenticationUntil();
                original=new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(stored.subjectId(),nativeTenant,scope,nativeScope,stored.tokenSecurityVersion(),stored.tokenNotBefore(),stored.authenticationUntil(),until,stored.originalFactors(),stored.kind());
            }
            var current=tokenSecurityStateService.resolveEffectiveState(original.subjectId(),nativeTenant,scope,nativeScope);
            if(current==null||!current.tokenSecurityVersion().equals(original.tokenSecurityVersion())||!current.tokenNotBefore().toInstant(ZoneOffset.UTC).equals(original.tokenNotBefore())||!now.isBefore(original.authorityUntil()))throw new StrongCredentialChanged();
            java.time.Instant materialUntil=credentialAdmission.validateOriginal(original.originalFactors(),original);
            if(materialUntil==null||!now.isBefore(materialUntil))throw new StrongCredentialChanged();
            java.time.Instant effective=materialUntil.isBefore(original.authorityUntil())?materialUntil:original.authorityUntil();
            return new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticationUntil(),effective,original.originalFactors(),original.kind());
        }catch(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected | java.time.DateTimeException | IllegalArgumentException malformed){throw new StrongCredentialChanged();}
    }

    private static final class StrongCredentialChanged extends RuntimeException {}

    private boolean isMismatch(Long left, Long right) {
        return left != null && right != null && !left.equals(right);
    }

    /** Authentication belongs to the actual SecurityFilterChain; this does not create scope or permission. */
    private boolean isUnscopedAnonymousBusinessRequest(HttpServletRequest request) {
        if (isLoginPostRequest(request)
            || IssuerTenantSupport.isAuthorizationServerEndpointPath(resolvePathForTenantMatching(request))
            || request.getHeader(AUTHORIZATION_HEADER) != null
            || request.getHeader(TENANT_ID_HEADER) != null) {
            return false;
        }
        HttpSession session = request.getSession(false);
        if (session != null && (session.getAttribute(SESSION_ACTIVE_TENANT_ID_KEY) != null
            || session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY) != null
            || session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY) != null)) {
            return false;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null || authentication instanceof AnonymousAuthenticationToken;
    }

    private boolean isAnonymousCurrentUserProbe(HttpServletRequest request, Long sessionActiveTenantId) {
        if (!"GET".equalsIgnoreCase(request.getMethod())
            || !"/sys/users/current".equals(resolvePathForTenantMatching(request))
            || sessionActiveTenantId != null
            || resolveBearerToken(request) != null) {
            return false;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null
            || authentication instanceof AnonymousAuthenticationToken
            || !authentication.isAuthenticated();
    }

    /**
     * Bearer 优先的成对解析：{@code activeScopeType} 与 {@code activeScopeId} 必须来自同一来源（JWT 成对或 Session 成对），禁止 bearer type + session id 混拼。
     * <ul>
     *   <li>存在 Bearer 且 JWT 显式携带 {@code activeScopeType}：整对来自 JWT；若 Session 写了 {@code activeScopeType} 或仅写了 {@code activeScopeId}，则必须与 JWT 成对可比一致，否则 {@link ActiveScopeFailureReason#SCOPE_SOURCE_CONFLICT}。</li>
     *   <li>存在 Bearer 但 JWT 未携带 {@code activeScopeType}：整对来自 Session；JWT 单独带 {@code activeScopeId} 而无 type 视为孤儿声明，拒绝。</li>
     *   <li>无 Bearer：仅 Session + 租户推断，与历史 session-only 行为一致。</li>
     * </ul>
     */
    private ScopedAuthResolution resolvePairedActiveScope(Long activeTenantId, HttpServletRequest request) {
        boolean bearerPresent = resolveBearerToken(request) != null;
        String explicitSessionType=normalizeScopeType(resolveScopeTypeFromSession(request));
        if(explicitSessionType!=null&&!isSupportedScopeType(explicitSessionType))return ScopedAuthResolution.invalid(bearerPresent,ActiveScopeFailureReason.UNSUPPORTED_EXPLICIT_SCOPE);
        BearerScopeTypeResolution bearerTypeRes = bearerPresent ? resolveBearerScopeTypeClaim(request) : BearerScopeTypeResolution.absent();

        if (bearerPresent) {
            if (bearerTypeRes.mode() == BearerScopeTypeMode.INVALID) {
                return ScopedAuthResolution.invalid(true, ActiveScopeFailureReason.UNSUPPORTED_EXPLICIT_SCOPE);
            }
            if (bearerHasOrphanActiveScopeIdClaim(request, bearerTypeRes)) {
                return ScopedAuthResolution.invalid(true, ActiveScopeFailureReason.ORPHAN_SCOPE_CLAIM);
            }
        }

        String effectiveScopeType;
        Long effectiveScopeId;

        if (bearerPresent && bearerTypeRes.mode() == BearerScopeTypeMode.SUPPORTED) {
            effectiveScopeType = bearerTypeRes.normalizedType();
            ScopedAuthResolution bearerPair = resolveBearerScopeIdPair(effectiveScopeType, activeTenantId, request);
            if (!bearerPair.valid()) {
                return bearerPair;
            }
            effectiveScopeId = bearerPair.scopeId();
            if (sessionResidualScopeIdConflictsWithBearerPair(
                request, effectiveScopeType, effectiveScopeId, activeTenantId)) {
                return ScopedAuthResolution.invalid(true, ActiveScopeFailureReason.SCOPE_SOURCE_CONFLICT);
            }
            if (sessionAssertsActiveScopeType(request)
                && !sessionMatchesEffectiveScope(request, effectiveScopeType, effectiveScopeId, activeTenantId)) {
                return ScopedAuthResolution.invalid(true, ActiveScopeFailureReason.SCOPE_SOURCE_CONFLICT);
            }
        } else {
            SessionScopePair sessionPair = resolveSessionScopePair(activeTenantId, request);
            effectiveScopeType = sessionPair.scopeType();
            effectiveScopeId = sessionPair.scopeId();
        }

        if (effectiveScopeType == null || !isSupportedScopeType(effectiveScopeType)) {
            effectiveScopeType = inferScopeType(activeTenantId, request);
        }

        return validatePairedScope(effectiveScopeType, effectiveScopeId, activeTenantId, request, bearerPresent);
    }

    private enum BearerScopeTypeMode {
        ABSENT,
        INVALID,
        SUPPORTED
    }

    private record BearerScopeTypeResolution(BearerScopeTypeMode mode, String normalizedType) {
        static BearerScopeTypeResolution absent() {
            return new BearerScopeTypeResolution(BearerScopeTypeMode.ABSENT, null);
        }

        static BearerScopeTypeResolution invalid() {
            return new BearerScopeTypeResolution(BearerScopeTypeMode.INVALID, null);
        }

        static BearerScopeTypeResolution supported(String type) {
            return new BearerScopeTypeResolution(BearerScopeTypeMode.SUPPORTED, type);
        }
    }

    private BearerScopeTypeResolution resolveBearerScopeTypeClaim(HttpServletRequest request) {
        boolean keyPresent = false;
        String normalizedFromJwtAuth = null;
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuthenticationToken) {
            var claims = jwtAuthenticationToken.getToken().getClaims();
            if (claims != null && claims.containsKey(TenantContextContract.ACTIVE_SCOPE_TYPE_CLAIM)) {
                keyPresent = true;
                normalizedFromJwtAuth = normalizeScopeType(parseStringClaim(claims.get(TenantContextContract.ACTIVE_SCOPE_TYPE_CLAIM)));
            }
        }
        if (!keyPresent) {
            JsonNode payload = resolveJwtPayloadNode(request);
            if (payload != null && payload.has(TenantContextContract.ACTIVE_SCOPE_TYPE_CLAIM)) {
                keyPresent = true;
                normalizedFromJwtAuth = normalizeScopeType(parseStringClaim(payload.get(TenantContextContract.ACTIVE_SCOPE_TYPE_CLAIM)));
            }
        }
        if (!keyPresent) {
            return BearerScopeTypeResolution.absent();
        }
        if (normalizedFromJwtAuth == null) {
            return BearerScopeTypeResolution.invalid();
        }
        if (!isSupportedScopeType(normalizedFromJwtAuth)) {
            return BearerScopeTypeResolution.invalid();
        }
        return BearerScopeTypeResolution.supported(normalizedFromJwtAuth);
    }

    private boolean bearerHasOrphanActiveScopeIdClaim(HttpServletRequest request, BearerScopeTypeResolution bearerTypeRes) {
        if (bearerTypeRes.mode() == BearerScopeTypeMode.SUPPORTED) {
            return false;
        }
        Long id = readBearerActiveScopeIdClaim(request);
        return id != null && id > 0;
    }

    private Long readBearerActiveScopeIdClaim(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuthenticationToken) {
            var claims = jwtAuthenticationToken.getToken().getClaims();
            if (claims != null && claims.containsKey(TenantContextContract.ACTIVE_SCOPE_ID_CLAIM)) {
                return parseLongClaim(claims.get(TenantContextContract.ACTIVE_SCOPE_ID_CLAIM));
            }
        }
        JsonNode payload = resolveJwtPayloadNode(request);
        if (payload != null && payload.has(TenantContextContract.ACTIVE_SCOPE_ID_CLAIM)) {
            return parseLongClaim(payload.get(TenantContextContract.ACTIVE_SCOPE_ID_CLAIM));
        }
        return null;
    }

    /**
     * JWT 显式 type 下的 id：TENANT/PLATFORM 不读 session。
     */
    private ScopedAuthResolution resolveBearerScopeIdPair(String scopeType, Long activeTenantId, HttpServletRequest request) {
        Long id=readBearerActiveScopeIdClaim(request);
        if(TenantContextContract.SCOPE_TYPE_PLATFORM.equals(scopeType)){
            if(activeTenantId!=null || id!=null)return ScopedAuthResolution.invalid(true,ActiveScopeFailureReason.SCOPE_SOURCE_CONFLICT);
            return ScopedAuthResolution.ok(scopeType,null,true);
        }
        if(TenantContextContract.SCOPE_TYPE_TENANT.equals(scopeType)){
            if(activeTenantId==null || activeTenantId<=0 || id==null || !activeTenantId.equals(id))return ScopedAuthResolution.invalid(true,ActiveScopeFailureReason.SCOPE_SOURCE_CONFLICT);
            return ScopedAuthResolution.ok(scopeType,id,true);
        }
        return ScopedAuthResolution.invalid(true,ActiveScopeFailureReason.UNSUPPORTED_EXPLICIT_SCOPE);
    }

    private record SessionScopePair(String scopeType, Long scopeId) {}

    private SessionScopePair resolveSessionScopePair(Long activeTenantId, HttpServletRequest request) {
        String sessionType = normalizeScopeType(resolveScopeTypeFromSession(request));
        Long sessionId = resolveScopeIdFromSession(request);
        String effectiveType;
        if (isSupportedScopeType(sessionType)) {
            effectiveType = sessionType;
        } else if (IssuerTenantSupport.isPlatformIssuerPath(resolvePathForTenantMatching(request))) {
            effectiveType = TenantContextContract.SCOPE_TYPE_PLATFORM;
        } else {
            effectiveType = inferScopeType(activeTenantId, request);
        }
        Long effectiveId;
        if (TenantContextContract.SCOPE_TYPE_PLATFORM.equals(effectiveType)) {
            effectiveId = null;
        } else if (TenantContextContract.SCOPE_TYPE_TENANT.equals(effectiveType)) {
            effectiveId = activeTenantId;
        } else {
            effectiveId = sessionId;
        }
        return new SessionScopePair(effectiveType, effectiveId);
    }

    /**
     * Session 在属性里显式写了 {@code activeScopeType}（与 id 成对校验的另一侧入口）。
     */
    private boolean sessionAssertsActiveScopeType(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return false;
        }
        return session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY) != null;
    }

    /**
     * JWT 已显式断言成对作用域时，Session 中若仅有 {@code activeScopeId} 而无 type，不得与 JWT 解析结果不一致（禁止「bearer type + 异源 session id」静默混用）。
     */
    private boolean sessionResidualScopeIdConflictsWithBearerPair(HttpServletRequest request,
                                                                  String effectiveScopeType,
                                                                  Long effectiveScopeId,
                                                                  Long activeTenantId) {
        String sessionType = normalizeScopeType(resolveScopeTypeFromSession(request));
        if (sessionType != null) {
            return false;
        }
        Long sessionId = resolveScopeIdFromSession(request);
        if (sessionId == null || sessionId <= 0) {
            return false;
        }
        Long expectedComparable = comparableScopeId(effectiveScopeType, effectiveScopeId, activeTenantId);
        Long sessionComparable = comparableScopeId(effectiveScopeType, sessionId, activeTenantId);
        return !Objects.equals(expectedComparable, sessionComparable);
    }

    private boolean sessionMatchesEffectiveScope(HttpServletRequest request,
                                                 String effectiveScopeType,
                                                 Long effectiveScopeId,
                                                 Long activeTenantId) {
        String sessionType = normalizeScopeType(resolveScopeTypeFromSession(request));
        Long sessionId = resolveScopeIdFromSession(request);
        if (sessionType == null) {
            if (sessionId == null || sessionId <= 0) {
                return true;
            }
            Long expectedComparable = comparableScopeId(effectiveScopeType, effectiveScopeId, activeTenantId);
            Long sessionComparable = comparableScopeId(effectiveScopeType, sessionId, activeTenantId);
            return Objects.equals(expectedComparable, sessionComparable);
        }
        if (!effectiveScopeType.equals(sessionType)) {
            return false;
        }
        return Objects.equals(comparableScopeId(effectiveScopeType, effectiveScopeId, activeTenantId),
            comparableScopeId(sessionType, sessionId, activeTenantId));
    }

    private static Long comparableScopeId(String scopeType, Long scopeId, Long activeTenantId) {
        if (TenantContextContract.SCOPE_TYPE_TENANT.equals(scopeType)) {
            return activeTenantId;
        }
        return scopeId;
    }

    private ScopedAuthResolution validatePairedScope(String scopeType,Long scopeId,Long activeTenantId,HttpServletRequest request,boolean bearerPresent) {
        if(TenantContextContract.SCOPE_TYPE_PLATFORM.equals(scopeType))return ScopedAuthResolution.ok(TenantContextContract.SCOPE_TYPE_PLATFORM,null,bearerPresent);
        if(TenantContextContract.SCOPE_TYPE_TENANT.equals(scopeType))return ScopedAuthResolution.ok(TenantContextContract.SCOPE_TYPE_TENANT,activeTenantId,bearerPresent);
        return ScopedAuthResolution.invalid(bearerPresent,ActiveScopeFailureReason.UNSUPPORTED_EXPLICIT_SCOPE);
    }

    private void handleInvalidActiveScope(HttpServletRequest request,
                                         HttpServletResponse response,
                                         Long activeTenantId,
                                         boolean bearerDriven) throws IOException {
        if (bearerDriven) {
            if (activeTenantId != null && activeTenantId > 0) {
                resetSessionActiveScopeToTenant(request, activeTenantId);
            }
            clearSecurityContextFromSession(request);
            rejectInvalidActiveScopeBearer(response);
            return;
        }
        rejectInvalidActiveScopeSession(request, response, activeTenantId);
    }

    private void resetSessionActiveScopeToTenant(HttpServletRequest request, Long activeTenantId) {
        if (activeTenantId == null || activeTenantId <= 0) {
            return;
        }
        HttpSession session = request.getSession(false);
        if (session == null) {
            return;
        }
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, TenantContextContract.SCOPE_TYPE_TENANT);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, activeTenantId);
    }

    private void clearSecurityContextFromSession(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        }
    }

    private void rejectInvalidActiveScopeBearer(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("WWW-Authenticate", "Bearer error=\"invalid_token\"");
        response.getWriter().write("{\"error\":\"" + TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE
            + "\",\"error_description\":\"bearer active scope is invalid or not permitted\"}");
    }

    private void rejectInvalidActiveScopeSession(HttpServletRequest request,
                                                 HttpServletResponse response,
                                                 Long activeTenantId) throws IOException {
        resetSessionActiveScopeToTenant(request, activeTenantId);
        clearSecurityContextFromSession(request);
        if (shouldRedirectToLogin(request)) {
            String currentPath = request.getRequestURI();
            String query = request.getQueryString();
            String redirectTarget = currentPath;
            if (query != null && !query.isBlank()) {
                redirectTarget = redirectTarget + "?" + query;
            }
            String encodedRedirect = URLEncoder.encode(redirectTarget, StandardCharsets.UTF_8);
            response.sendRedirect("/login?redirect=" + encodedRedirect + "&error=" + TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
            return;
        }
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"" + TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE
            + "\",\"error_description\":\"session active scope is invalid or not permitted\"}");
    }

    private String inferScopeType(Long activeTenantId, HttpServletRequest request) {
        if (activeTenantId != null && activeTenantId > 0) {
            return TenantContextContract.SCOPE_TYPE_TENANT;
        }
        if (isPlatformScopedRequest(request) || bearerIssuerIndicatesPlatform(request)) {
            return TenantContextContract.SCOPE_TYPE_PLATFORM;
        }
        return TenantContextContract.SCOPE_TYPE_TENANT;
    }

    private boolean isPlatformScopedRequest(HttpServletRequest request) {
        String path = resolvePathForTenantMatching(request);
        if (path == null || path.isBlank()) {
            return false;
        }
        return "/platform".equals(path)
            || path.startsWith("/platform/")
            || IssuerTenantSupport.isPlatformIssuerPath(path);
    }

    private boolean bearerIssuerIndicatesPlatform(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuthenticationToken) {
            if (issuerIndicatesPlatform(jwtAuthenticationToken.getToken().getClaims().get(ISSUER_CLAIM))) {
                return true;
            }
        }
        JsonNode payload = resolveJwtPayloadNode(request);
        return payload != null && issuerIndicatesPlatform(payload.get(ISSUER_CLAIM));
    }

    private boolean issuerIndicatesPlatform(Object issuerClaim) {
        String issuer = parseStringClaim(issuerClaim);
        return IssuerTenantSupport.PLATFORM_ISSUER_KEY.equals(IssuerTenantSupport.extractIssuerKeyFromIssuer(issuer));
    }

    private boolean issuerIndicatesPlatform(JsonNode issuerClaim) {
        String issuer = parseStringClaim(issuerClaim);
        return IssuerTenantSupport.PLATFORM_ISSUER_KEY.equals(IssuerTenantSupport.extractIssuerKeyFromIssuer(issuer));
    }

    private ResolvedTenant resolveActiveTenantIdForUnauthenticatedRequest(HttpServletRequest request, Long headerActiveTenantId) {
        String uri = request.getRequestURI();
        boolean isLoginPost = isLoginPostRequest(request);
        boolean canReadTenantFromParams = isLoginPost;
        if (!canReadTenantFromParams) {
            return new ResolvedTenant(null, null);
        }

        if (headerActiveTenantId != null) {
            if (logger.isDebugEnabled()) {
                logger.debug(
                        "[tenant-login] 解析未认证请求的活动租户: method={}, uri={}, headerActiveTenantId={}, paramTenantCode={}",
                        request.getMethod(),
                        uri,
                        headerActiveTenantId,
                        request.getParameter(TENANT_CODE_PARAM)
                );
            }
            return new ResolvedTenant(headerActiveTenantId, TenantContext.SOURCE_LOGIN_PARAM);
        }

        String rawTenantCode = request.getParameter(TENANT_CODE_PARAM);
        Long activeTenantIdByCode = resolveActiveTenantIdByCode(rawTenantCode);
        if (logger.isDebugEnabled()) {
            logger.debug(
                    "[tenant-login] 解析未认证请求的活动租户: method={}, uri={}, paramTenantCode={}, resolvedActiveTenantId={}",
                    request.getMethod(),
                    uri,
                    rawTenantCode,
                    activeTenantIdByCode
            );
        }
        if (activeTenantIdByCode != null) {
            return new ResolvedTenant(activeTenantIdByCode, TenantContext.SOURCE_LOGIN_PARAM);
        }
        return new ResolvedTenant(null, null);
    }

    private Long resolveActiveTenantIdFromIssuerPath(HttpServletRequest request) {
        String tenantCode = IssuerTenantSupport.extractTenantCodeFromRequestPath(resolvePathForTenantMatching(request));
        if (tenantCode == null) {
            return null;
        }
        return tenantRepository.findByCode(tenantCode)
                .filter(this::isTenantActive)
                .map(Tenant::getId)
                .orElse(null);
    }

    private Long parseActiveTenantId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            logger.warn("非法 activeTenantId: {}", raw);
            return null;
        }
    }

    private Long resolveActiveTenantIdByCode(String rawCode) {
        String normalizedCode = normalizeTenantCode(rawCode);
        if (normalizedCode == null) {
            return null;
        }

        return tenantRepository.findByCode(normalizedCode)
                .filter(this::isTenantActive)
                .map(Tenant::getId)
                .orElseGet(() -> {
                    logger.warn("无效或不可用 tenantCode: {}", normalizedCode);
                    return null;
                });
    }

    private String normalizeTenantCode(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return null;
        }
        String normalized = rawCode.trim().toLowerCase(Locale.ROOT);
        if (!TENANT_CODE_PATTERN.matcher(normalized).matches()) {
            logger.warn("非法 tenantCode: {}", rawCode);
            return null;
        }
        return normalized;
    }

    private Long resolveActiveTenantIdFromSession(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return null;
        }
        Object raw = session.getAttribute(SESSION_ACTIVE_TENANT_ID_KEY);
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String str) {
            return parseActiveTenantId(str);
        }
        return null;
    }

    private Long resolveActiveTenantIdFromAuthorizationHeader(HttpServletRequest request) {
        JsonNode payload = resolveJwtPayloadNode(request);
        return parseTenantIdFromPayload(payload);
    }

    private String resolveScopeTypeFromSession(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return null;
        }
        Object raw = session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY);
        if (raw == null) {
            return null;
        }
        return normalizeScopeType(String.valueOf(raw));
    }

    private Long resolveScopeIdFromSession(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return null;
        }
        Object raw = session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY);
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String text) {
            return parseActiveTenantId(text);
        }
        return null;
    }

    private JsonNode resolveJwtPayloadNode(HttpServletRequest request) {
        String token = resolveBearerToken(request);
        if (token == null) {
            return null;
        }
        try {
            String[] segments = token.split("\\.");
            if (segments.length < 2) {
                return null;
            }
            byte[] payloadBytes = Base64.getUrlDecoder().decode(segments[1]);
            return OBJECT_MAPPER.readTree(payloadBytes);
        } catch (Exception ex) {
            logger.debug("无法从 Bearer Token 解析 payload", ex);
        }
        return null;
    }

    private Long parseTenantIdFromPayload(JsonNode payload) {
        if (payload == null) {
            return null;
        }
        JsonNode tenantNode = payload.get(ACTIVE_TENANT_ID_CLAIM);
        return parseLongClaim(tenantNode);
    }

    private void freezeActiveTenantIdInSession(HttpServletRequest request, Long activeTenantId) {
        if (activeTenantId == null || activeTenantId <= 0) {
            return;
        }
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.setAttribute(SESSION_ACTIVE_TENANT_ID_KEY, activeTenantId);
        }
    }

    private boolean isTenantActive(Tenant tenant) {
        if (tenant == null) {
            return false;
        }
        if (!tenant.isEnabled()) {
            return false;
        }
        if (tenant.getDeletedAt() != null) {
            return false;
        }
        LocalDateTime expiresAt = tenant.getExpiresAt();
        return expiresAt == null || !expiresAt.isBefore(LocalDateTime.now());
    }

    private ResolvedTenant resolveTenantFromAuthentication() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean hasPartialFactors = AuthenticationFactorAuthorities.hasAnyFactor(authentication);
        if (authentication == null || authentication instanceof AnonymousAuthenticationToken) {
            return new ResolvedTenant(null, null);
        }
        if (!authentication.isAuthenticated() && !hasPartialFactors) {
            return new ResolvedTenant(null, null);
        }

        Object principal = authentication.getPrincipal();
        if (principal instanceof SecurityUser securityUser) {
            return new ResolvedTenant(securityUser.getActiveTenantId(), TenantContext.SOURCE_SESSION);
        }
        Object details = authentication.getDetails();
        if (details instanceof SecurityUser securityUser) {
            return new ResolvedTenant(securityUser.getActiveTenantId(), TenantContext.SOURCE_SESSION);
        }
        if (authentication instanceof JwtAuthenticationToken jwtAuthenticationToken) {
            Object claim = resolveTenantClaim(jwtAuthenticationToken);
            if (claim instanceof Number number) {
                return new ResolvedTenant(number.longValue(), TenantContext.SOURCE_TOKEN);
            }
            if (claim instanceof String str) {
                try {
                    return new ResolvedTenant(Long.parseLong(str), TenantContext.SOURCE_TOKEN);
                } catch (NumberFormatException e) {
                    return new ResolvedTenant(null, null);
                }
            }
        }
        return new ResolvedTenant(null, null);
    }

    private Object resolveTenantClaim(JwtAuthenticationToken jwtAuthenticationToken) {
        return jwtAuthenticationToken.getToken().getClaims().get(ACTIVE_TENANT_ID_CLAIM);
    }

    private String normalizeTenantSource(String tenantSource) {
        if (tenantSource == null || tenantSource.isBlank()) {
            return TenantContext.SOURCE_UNKNOWN;
        }
        return tenantSource;
    }

    private String normalizeScopeType(String scopeType) {
        if (scopeType == null || scopeType.isBlank()) {
            return null;
        }
        return scopeType.trim().toUpperCase(Locale.ROOT);
    }

    private boolean isSupportedScopeType(String scopeType) {
        return TenantContextContract.SCOPE_TYPE_PLATFORM.equals(scopeType)
            || TenantContextContract.SCOPE_TYPE_TENANT.equals(scopeType);
    }

    private void rejectMissingTenant(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (shouldRedirectToLogin(request)) {
            String currentPath = request.getRequestURI();
            String query = request.getQueryString();
            String redirectTarget = currentPath;
            if (query != null && !query.isBlank()) {
                redirectTarget = redirectTarget + "?" + query;
            }
            String encodedRedirect = URLEncoder.encode(redirectTarget, StandardCharsets.UTF_8);
            response.sendRedirect("/login?redirect=" + encodedRedirect + "&error=missing_tenant");
            return;
        }

        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"missing_tenant\",\"error_description\":\"valid active tenant is required\"}");
    }

    private boolean shouldRedirectToLogin(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return false;
        }
        boolean isAuthNavigationPath = IssuerTenantSupport.isAuthorizationEndpointPath(uri);
        if (!isAuthNavigationPath) {
            return false;
        }

        String accept = request.getHeader("Accept");
        if (accept != null && accept.contains("text/html")) {
            return true;
        }

        String secFetchMode = request.getHeader("Sec-Fetch-Mode");
        return "navigate".equalsIgnoreCase(secFetchMode);
    }

    private boolean isLoginPostRequest(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return false;
        }
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) {
            path = stripContextPath(request.getRequestURI(), request.getContextPath());
        }
        return "/auth/login".equals(path);
    }

    /**
     * 未带租户编码的表单登录：与前端平台 Tab（不渲染 tenantCode）一致，按平台认证链处理。
     */
    private boolean isPlatformLoginFormAttemptWithoutTenantCode(HttpServletRequest request) {
        if (!isLoginPostRequest(request)) {
            return false;
        }
        String raw = request.getParameter(TENANT_CODE_PARAM);
        return raw == null || raw.isBlank();
    }

    private static String stripContextPath(String requestUri, String contextPath) {
        if (requestUri == null) {
            return "";
        }
        if (contextPath == null || contextPath.isEmpty()) {
            return requestUri;
        }
        return requestUri.startsWith(contextPath) ? requestUri.substring(contextPath.length()) : requestUri;
    }

    private void rejectTenantMismatch(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"tenant_mismatch\",\"error_description\":\"tenant does not match token\"}");
    }

    private void rejectDecommissionedTenant(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"tenant_decommissioned\",\"error_description\":\"tenant has been decommissioned\"}");
    }

    private void rejectFrozenTenant(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"tenant_frozen\",\"error_description\":\"tenant has been frozen\"}");
    }

    private boolean validateBearerTokenSecurityState(HttpServletRequest request,
                                                     HttpServletResponse response,
                                                     Long activeTenantId,
                                                     String scopeType,
                                                     Long scopeId) throws IOException {
        if (tokenSecurityStateService == null) {
            return true;
        }
        ResolvedBearerClaims bearerClaims = resolveBearerClaims(request);
        if (bearerClaims == null) {
            return true;
        }
        if (bearerClaims.userId() == null
            || bearerClaims.tokenSecurityVersion() == null
            || bearerClaims.tokenSecurityVersion().isBlank()
            || bearerClaims.issuedAt() == null) {
            rejectTokenRevoked(response, "token security claims are missing");
            return false;
        }

        TokenSecurityState currentState = tokenSecurityStateService.resolveEffectiveState(
            bearerClaims.userId(),
            activeTenantId,
            scopeType,
            scopeId
        );
        if (currentState == null
            || currentState.tokenSecurityVersion() == null
            || !currentState.tokenSecurityVersion().equals(bearerClaims.tokenSecurityVersion())
            || isIssuedBeforeNotBefore(bearerClaims.issuedAt(), currentState)) {
            rejectTokenRevoked(response, "token security state is outdated");
            return false;
        }
        return true;
    }

    private boolean validateSessionTokenSecurityState(HttpServletRequest request,
                                                      HttpServletResponse response,
                                                      Long activeTenantId,
                                                      String scopeType,
                                                      Long scopeId) throws IOException {
        if (tokenSecurityStateService == null) {
            return true;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        SecurityUser securityUser = resolveSessionSecurityUser(authentication);
        if (securityUser == null || securityUser.getUserId() == null) {
            return true;
        }
        HttpSession session = request.getSession(false);
        if (session == null) {
            return true;
        }

        TokenSecurityState currentState = tokenSecurityStateService.resolveEffectiveState(
            securityUser.getUserId(),
            activeTenantId,
            scopeType,
            scopeId
        );
        var original=SessionTokenSecurityState.readOriginal(session,securityUser.getUserId(),scopeType,activeTenantId,scopeId);
        if(original==null||currentState==null||!original.tokenSecurityVersion().equals(currentState.tokenSecurityVersion())||!original.tokenNotBefore().equals(currentState.tokenNotBefore().toInstant(ZoneOffset.UTC))){
            invalidateAuthenticatedSession(request);rejectTokenRevoked(response,"session original credential evidence is missing or outdated");return false;
        }
        return true;
    }

    private static boolean isIssuedBeforeNotBefore(Instant issuedAt, TokenSecurityState currentState) {
        if (issuedAt == null || currentState == null || currentState.tokenNotBefore() == null) {
            return false;
        }
        Instant notBefore = currentState.tokenNotBefore().toInstant(ZoneOffset.UTC);
        return issuedAt.getEpochSecond()<notBefore.getEpochSecond();
    }

    private boolean validateBearerPermissionsVersion(HttpServletRequest request,
                                                     HttpServletResponse response,
                                                     Long activeTenantId,
                                                     String scopeType,
                                                     Long scopeId) throws IOException {
        if (permissionVersionService == null) {
            return true;
        }
        ResolvedBearerClaims bearerClaims = resolveBearerClaims(request);
        if (bearerClaims == null || bearerClaims.permissionsVersion() == null || bearerClaims.permissionsVersion().isBlank()) {
            return true;
        }
        // 权限快照以 Spring Security 的 JwtAuthenticationConverter 为准；此处仅校验 permissionsVersion 指纹。
        if (bearerClaims.userId() == null) {
            rejectStalePermissions(response);
            return false;
        }

        String currentPermissionsVersion = permissionVersionService.resolvePermissionsVersion(
            bearerClaims.userId(),
            activeTenantId,
            scopeType,
            scopeId
        );
        if (currentPermissionsVersion == null || !currentPermissionsVersion.equals(bearerClaims.permissionsVersion())) {
            rejectStalePermissions(response);
            return false;
        }
        return true;
    }

    private boolean validateSessionPermissionsVersion(HttpServletRequest request,
                                                      HttpServletResponse response,
                                                      Long activeTenantId,
                                                      String scopeType,
                                                      Long scopeId) throws IOException {
        if (permissionVersionService == null) {
            return true;
        }

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        SecurityUser securityUser = resolveSessionSecurityUser(authentication);
        if (securityUser == null) {
            return true;
        }

        String storedPermissionsVersion = securityUser.getPermissionsVersion();
        if (storedPermissionsVersion == null || storedPermissionsVersion.isBlank()) {
            return true;
        }

        Long userId = securityUser.getUserId();
        if (userId == null) {
            invalidateAuthenticatedSession(request);
            rejectStaleSessionPermissions(request, response);
            return false;
        }

        String currentPermissionsVersion = permissionVersionService.resolvePermissionsVersion(
            userId,
            activeTenantId,
            scopeType,
            scopeId
        );
        if (currentPermissionsVersion == null || !currentPermissionsVersion.equals(storedPermissionsVersion)) {
            if (currentPermissionsVersion != null && refreshSessionAuthorization(request,response,authentication,securityUser,
                    activeTenantId,scopeType,scopeId)) return true;
            rejectStaleSessionPermissions(request, response);
            return false;
        }
        return true;
    }

    private boolean refreshSessionAuthorization(HttpServletRequest request,HttpServletResponse response,
            Authentication authentication,SecurityUser previous,Long tenant,String scope,Long scopeId) throws IOException {
        var proof=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        var session=request.getSession(false);
        if(authorizationUsers==null || authorizationContexts==null || session==null || proof==null
                || !(authentication instanceof com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken original)
                || original.getOriginalAuthentication()==null) return false;
        synchronized(org.springframework.web.util.WebUtils.getSessionMutex(session)) {
            var stored=session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
            if(!(stored instanceof org.springframework.security.core.context.SecurityContext context)
                    || !(context.getAuthentication() instanceof com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken latest)
                    || !java.util.Objects.equals(original.getOriginalAuthentication(),latest.getOriginalAuthentication())) return false;
            org.springframework.security.core.userdetails.UserDetails loaded;
            try { loaded=authorizationUsers.loadUserByUsername(previous.getUsername()); }
            catch(org.springframework.security.core.userdetails.UsernameNotFoundException
                    | org.springframework.security.authentication.AccountStatusException unavailable) {
                invalidateAuthenticatedSession(request);throw new StrongCredentialChanged();
            }
            if(!(loaded instanceof SecurityUser current) || !java.util.Objects.equals(current.getUserId(),previous.getUserId())
                    || !java.util.Objects.equals(current.getActiveTenantId(),previous.getActiveTenantId())
                    || !java.util.Objects.equals(current.getUsername(),previous.getUsername())
                    || !current.isEnabled() || !current.isAccountNonExpired() || !current.isAccountNonLocked() || !current.isCredentialsNonExpired()) {
                invalidateAuthenticatedSession(request);throw new StrongCredentialChanged();
            }
            // Never accept a new fingerprint paired with stale authorities, or renew an MFA proof.
            if(!java.util.Objects.equals(current.getPermissionsVersion(),permissionVersionService.resolvePermissionsVersion(
                    current.getUserId(),tenant,scope,scopeId))) return false;
            try { verifiedCredential(request,tenant,scope,scopeId,proof.tokenSecurityVersion()); }
            catch(StrongCredentialChanged revoked) { invalidateAuthenticatedSession(request);throw revoked; }
            var principal=com.tiny.platform.core.oauth.security.NativeAuthenticatedPrincipal.withoutMaterial(current);
            var authorities=com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(principal.getAuthorities(),proof.originalFactors());
            var replacement=new com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken(principal.getUsername(),null,
                    original.getProvider(),original.getCompletedFactors(),authorities);
            replacement.setDetails(principal);
            replacement.setOriginalAuthentication(java.util.Objects.requireNonNull(original.getOriginalAuthentication()));
            var refreshed=SecurityContextHolder.createEmptyContext();refreshed.setAuthentication(replacement);
            SecurityContextHolder.setContext(refreshed);
            authorizationContexts.saveContext(refreshed,request,response);
            response.setHeader("X-Authorization-Refreshed","true");
            return true;
        }
    }

    private ResolvedBearerClaims resolveBearerClaims(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuthenticationToken) {
            return resolveBearerClaims(jwtAuthenticationToken.getToken().getClaims());
        }
        JsonNode payload = resolveJwtPayloadNode(request);
        if (payload == null) {
            return null;
        }
        return resolveBearerClaims(payload);
    }

    private ResolvedBearerClaims resolveBearerClaims(java.util.Map<String, Object> claims) {
        if (claims == null || claims.isEmpty()) {
            return null;
        }
        Long userId = parseLongClaim(claims.get(USER_ID_CLAIM));
        String permissionsVersion = parseStringClaim(claims.get(PERMISSIONS_VERSION_CLAIM));
        String tokenSecurityVersion = parseStringClaim(claims.get(TOKEN_SECURITY_VERSION_CLAIM));
        Instant issuedAt = parseInstantClaim(claims.get(IAT_CLAIM));
        String jti = parseStringClaim(claims.get(JTI_CLAIM));
        return new ResolvedBearerClaims(userId, permissionsVersion, tokenSecurityVersion, issuedAt, jti);
    }

    private ResolvedBearerClaims resolveBearerClaims(JsonNode payload) {
        if (payload == null || payload.isMissingNode()) {
            return null;
        }
        Long userId = parseLongClaim(payload.get(USER_ID_CLAIM));
        String permissionsVersion = parseStringClaim(payload.get(PERMISSIONS_VERSION_CLAIM));
        String tokenSecurityVersion = parseStringClaim(payload.get(TOKEN_SECURITY_VERSION_CLAIM));
        Instant issuedAt = parseInstantClaim(payload.get(IAT_CLAIM));
        String jti = parseStringClaim(payload.get(JTI_CLAIM));
        return new ResolvedBearerClaims(userId, permissionsVersion, tokenSecurityVersion, issuedAt, jti);
    }

    private SecurityUser resolveSessionSecurityUser(Authentication authentication) {
        if (authentication == null || authentication instanceof AnonymousAuthenticationToken) {
            return null;
        }
        if (authentication instanceof JwtAuthenticationToken) {
            return null;
        }
        Object principal = authentication.getPrincipal();
        if (principal instanceof SecurityUser securityUser) {
            return securityUser;
        }
        Object details = authentication.getDetails();
        if (details instanceof SecurityUser securityUser) {
            return securityUser;
        }
        return null;
    }

    private Long parseLongClaim(Object rawClaim) {
        if (rawClaim instanceof Number number) {
            return number.longValue();
        }
        if (rawClaim instanceof String text) {
            return parseActiveTenantId(text);
        }
        return null;
    }

    private Long parseLongClaim(JsonNode rawClaim) {
        if (rawClaim == null || rawClaim.isNull()) {
            return null;
        }
        if (rawClaim.isIntegralNumber()) {
            return rawClaim.longValue();
        }
        if (rawClaim.isTextual()) {
            return parseActiveTenantId(rawClaim.asText());
        }
        return null;
    }

    private String parseStringClaim(Object rawClaim) {
        if (rawClaim instanceof String text) {
            String normalized = text.trim();
            return normalized.isEmpty() ? null : normalized;
        }
        return rawClaim != null ? String.valueOf(rawClaim) : null;
    }

    private String parseStringClaim(JsonNode rawClaim) {
        if (rawClaim == null || rawClaim.isNull()) {
            return null;
        }
        if (rawClaim.isTextual()) {
            String normalized = rawClaim.asText().trim();
            return normalized.isEmpty() ? null : normalized;
        }
        if (rawClaim.isNumber() || rawClaim.isBoolean()) {
            return rawClaim.asText();
        }
        return null;
    }

    private Instant parseInstantClaim(Object rawClaim) {
        if (rawClaim instanceof Instant instant) {
            return instant;
        }
        if (rawClaim instanceof Number number) {
            return Instant.ofEpochSecond(number.longValue());
        }
        if (rawClaim instanceof String text) {
            return parseInstantText(text);
        }
        return null;
    }

    private Instant parseInstantClaim(JsonNode rawClaim) {
        if (rawClaim == null || rawClaim.isNull()) {
            return null;
        }
        if (rawClaim.isNumber()) {
            return Instant.ofEpochSecond(rawClaim.asLong());
        }
        if (rawClaim.isTextual()) {
            return parseInstantText(rawClaim.asText());
        }
        return null;
    }

    private Instant parseInstantText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        try {
            return Instant.ofEpochSecond(Long.parseLong(normalized));
        } catch (NumberFormatException ignored) {
            // fall through
        }
        try {
            return Instant.parse(normalized);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private String resolveBearerToken(HttpServletRequest request) {
        String authorization = request.getHeader(AUTHORIZATION_HEADER);
        if (authorization == null || authorization.isBlank()
            || !authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = authorization.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    private void rejectStalePermissions(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("WWW-Authenticate", "Bearer error=\"invalid_token\"");
        response.getWriter().write("{\"error\":\"stale_permissions\",\"error_description\":\"token permissions are outdated\"}");
    }

    private void rejectTokenRevoked(HttpServletResponse response, String description) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("WWW-Authenticate", "Bearer error=\"invalid_token\"");
        String safeDescription = description == null || description.isBlank()
            ? "token security state is outdated"
            : description.replace("\\", "\\\\").replace("\"", "\\\"");
        response.getWriter().write("{\"error\":\"token_revoked\",\"error_description\":\"" + safeDescription + "\"}");
    }

    private void rejectStaleSessionPermissions(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_CONFLICT);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"authorization_refresh_required\",\"error_description\":\"authorization changed concurrently; reload current permissions before retrying\"}");
    }

    private void invalidateAuthenticatedSession(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            try {
                session.invalidate();
            } catch (IllegalStateException ex) {
                logger.debug("session already invalidated while clearing stale permissions", ex);
            }
        }
    }

    private record ResolvedTenant(Long activeTenantId, String source) {}

    private record ResolvedBearerClaims(
        Long userId,
        String permissionsVersion,
        String tokenSecurityVersion,
        Instant issuedAt,
        String jti
    ) {}

    private enum ActiveScopeFailureReason {
        MISSING_SCOPE_ID,
        REPOS_MISSING,
        NO_TENANT,
        UNIT_NOT_IN_TENANT,
        TYPE_MISMATCH,
        NO_USER_CONTEXT,
        NOT_MEMBER,
        /** Bearer 与 Session 对 active scope 的成对断言不一致 */
        SCOPE_SOURCE_CONFLICT,
        /** JWT 带 activeScopeId 但未带可解析的 activeScopeType（禁止与 Session 拼单） */
        ORPHAN_SCOPE_CLAIM,
        /** JWT activeScopeType 显式出现但值非 PLATFORM/TENANT */
        UNSUPPORTED_EXPLICIT_SCOPE
    }

    private record ScopedAuthResolution(
        String scopeType,
        Long scopeId,
        boolean bearerPresent,
        ActiveScopeFailureReason failureReason
    ) {
        static ScopedAuthResolution ok(String scopeType, Long scopeId, boolean bearerPresent) {
            return new ScopedAuthResolution(scopeType, scopeId, bearerPresent, null);
        }

        static ScopedAuthResolution invalid(boolean bearerPresent, ActiveScopeFailureReason reason) {
            return new ScopedAuthResolution(null, null, bearerPresent, reason);
        }

        boolean valid() {
            return failureReason == null;
        }
    }
}
