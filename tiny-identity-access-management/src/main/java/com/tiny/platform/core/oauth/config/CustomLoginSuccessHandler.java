package com.tiny.platform.core.oauth.config;

import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import com.tiny.platform.core.oauth.security.AuthUserResolutionService;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationSessionManager;
import com.tiny.platform.core.oauth.security.RedirectPathSanitizer;
import com.tiny.platform.core.oauth.security.SessionTokenSecurityState;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityState;
import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.core.oauth.service.AuthenticationAuditService;
import com.tiny.platform.core.oauth.service.SecurityService;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.core.oauth.tenant.IssuerTenantSupport;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.infrastructure.core.util.IpUtils;
import com.tiny.platform.infrastructure.core.util.DeviceUtils;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.savedrequest.SavedRequest;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;

public class CustomLoginSuccessHandler implements AuthenticationSuccessHandler {
    
    private static final Logger logger = LoggerFactory.getLogger(CustomLoginSuccessHandler.class);
    private static final String SESSION_ACTIVE_TENANT_ID_KEY = TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY;

    private final SecurityService securityService;
    private final UserRepository userRepository;
    private final AuthUserResolutionService authUserResolutionService;
    private final FrontendProperties frontendProperties;
    private final MultiFactorAuthenticationSessionManager sessionManager;
    private final AuthenticationAuditService auditService;
    private final com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance credentialAdmission;
    private final java.time.Clock clock;
    private final RequestCache requestCache = new AuthorizationNavigationRequestCache();

    public CustomLoginSuccessHandler(SecurityService securityService,
                                    UserRepository userRepository,
                                    FrontendProperties frontendProperties,
                                    MultiFactorAuthenticationSessionManager sessionManager,
                                    AuthUserResolutionService authUserResolutionService,
                                    AuthenticationAuditService auditService,
                                    com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance credentialAdmission,
                                    java.time.Clock clock) {
        this.securityService=java.util.Objects.requireNonNull(securityService);
        this.userRepository=java.util.Objects.requireNonNull(userRepository);
        this.frontendProperties=java.util.Objects.requireNonNull(frontendProperties);
        this.sessionManager=java.util.Objects.requireNonNull(sessionManager);
        this.authUserResolutionService=java.util.Objects.requireNonNull(authUserResolutionService);
        this.auditService=java.util.Objects.requireNonNull(auditService);
        this.credentialAdmission=java.util.Objects.requireNonNull(credentialAdmission);
        this.clock=java.util.Objects.requireNonNull(clock);
    }

    @Override
    /**
     * 登录成功后处理流程：
     * 1. 获取当前登录用户名，查对应用户实例。
     * 2. 解析原意图跳转 URL（优先 SavedRequest，其次 redirect 参数，且统一经 RedirectPathSanitizer 收口）。
     * 3. 拉取用户当前 MFA 状态（是否已绑定、激活、本次会话是否要求 TOTP、是否强制 MFA）。
     * 5. 跳转策略：
     *    - 完全关闭 MFA：直接跳原意图页面。
     *    - 已建立登录会话但仅具备 PASSWORD factor authority、同时 requireTotp=true：跳转到 TOTP 验证页面。
     *    - 强制 MFA 且未激活：跳转至 totp-bind 继续绑定流程。
     *    - 强制 MFA 且未绑定：跳转至 totp-bind。
     *    - 已完成所需因子或本次无需 TOTP：跳回原意图页面。
     * 6. 只有本次会话确实 requireTotp 时，才升级为 fully authenticated 会话，避免把 OPTIONAL/NONE 场景错误补成 MFA。
     */
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication) throws IOException, ServletException {
        String username = authentication.getName();
        Long activeTenantId = ActiveTenantResponseSupport.resolveActiveTenantId(authentication);
        String activeScopeType = resolveActiveScopeType();
        User user = resolveUserByScope(username, activeTenantId, activeScopeType);
        if (user == null) {
            response.sendRedirect("/");
            return;
        }

        stampSessionTokenSecurityState(request, authentication, user.getId(), activeTenantId, activeScopeType);
        freezeActiveContext(request, activeTenantId, activeScopeType);
        
        Map<String,Object> status;
        try(var scope=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(((com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken)authentication).getOriginalAuthentication())){
            status=securityService.getSecurityStatus(user);
        }
        boolean totpBound = Boolean.TRUE.equals(status.get("totpBound"));
        boolean totpActivated = Boolean.TRUE.equals(status.get("totpActivated"));
        boolean disableMfa = Boolean.TRUE.equals(status.get("disableMfa"));
        boolean forceMfa = Boolean.TRUE.equals(status.get("forceMfa"));
        boolean requireTotp = Boolean.TRUE.equals(status.get("requireTotp"));

        // 解析原意图跳转 URL。这里只允许站内相对路径或内部授权端点路径，
        // 外部 redirect_uri 只能由后续 /oauth2/authorize 标准流程决定。
        String intendedUrl = extractIntendedUrl(request, response);
        if (intendedUrl == null || intendedUrl.isBlank()) intendedUrl = "/";
        if ("/login".equals(intendedUrl) || intendedUrl.startsWith("/login?")) {
            intendedUrl = "/";
        }
        String encodedUrl = URLEncoder.encode(intendedUrl, StandardCharsets.UTF_8);

        // 提取认证提供者和因子类型
        String authProvider = extractAuthenticationProvider(authentication);
        String authFactor = extractAuthenticationFactor(authentication);

        // 1️⃣ 完全关闭 MFA，直接跳转
        if (disableMfa) {
            logger.info("用户 {} 登录成功（MFA 已关闭），将跳转 {}", user.getUsername(), intendedUrl);
            // 记录登录IP和登录时间
            recordLoginInfo(user, request);
            // 记录登录成功审计
            auditService.recordLoginSuccess(user.getUsername(), user.getId(), authProvider, authFactor, request);
            // mode=NONE 时不应人为补全 TOTP 因子，保留 PASSWORD-only 认证结果，
            // 以确保 JWT amr 与实际认证流程一致（仅 pwd）。
            redirectToIntendedUrl(intendedUrl, request, response);
            return;
        }

        // 2️⃣ 检查是否仅具备 PASSWORD factor authority、仍需继续 TOTP challenge
        if (authentication instanceof MultiFactorAuthenticationToken) {
            if (AuthenticationFactorAuthorities.hasFactor(authentication, MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD) &&
                !AuthenticationFactorAuthorities.hasFactor(authentication, MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP) &&
                totpActivated &&
                requireTotp) {
                logger.info("用户 {} 已完成密码验证，但还需 TOTP 验证，跳转 TOTP 验证页", user.getUsername());
                String totpVerifyUrl = buildFrontendUrl(frontendProperties.getTotpVerifyUrl(), "/self/security/totp-verify", "redirect", encodedUrl);
                redirectToFrontend(totpVerifyUrl, request, response);
                return;
            }
        }

        // 3️⃣ 已绑定但未激活 TOTP → 跳转绑定页面
        if (forceMfa && totpBound && !totpActivated) {
            logger.info("用户 {} 已绑定 TOTP 但未激活，跳转 TOTP 绑定页", user.getUsername());
            String totpBindUrl = buildFrontendUrl(frontendProperties.getTotpBindUrl(), "/self/security/totp-bind", "redirect", encodedUrl);
            redirectToFrontend(totpBindUrl, request, response);
            return;
        }

        // 4️⃣ 强制 MFA 且未绑定 TOTP → 跳转绑定页面
        if (!totpBound && forceMfa) {
            logger.info("用户 {} 未绑定 TOTP，强制 MFA 要求绑定", user.getUsername());
            String totpBindUrl = buildFrontendUrl(frontendProperties.getTotpBindUrl(), "/self/security/totp-bind", "redirect", encodedUrl);
            redirectToFrontend(totpBindUrl, request, response);
            return;
        }

        // 5️⃣ 已完成所有认证或无需 MFA → 升级为完全认证并跳转目标页面
        // 记录登录IP和登录时间
        recordLoginInfo(user, request);
        // 记录登录成功审计
        auditService.recordLoginSuccess(user.getUsername(), user.getId(), authProvider, authFactor, request);
        logger.info("用户 {} 登录成功（MFA 校验完成或不需要 MFA），将跳转 {}", user.getUsername(), intendedUrl);

        // 仅在本次会话确实要求 TOTP 时，才升级为“完整 MFA 认证”状态。
        // OPTIONAL / NONE 下不应无条件补上 TOTP 因子，否则 amr 会错误包含 otp。
        if (requireTotp) {
            try (var scope = com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(
                    ((MultiFactorAuthenticationToken) authentication).getOriginalAuthentication())) {
                sessionManager.promoteToFullyAuthenticated(user, request, response);
            }
        }
        redirectToIntendedUrl(intendedUrl, request, response);
    }

    private void stampSessionTokenSecurityState(HttpServletRequest request,Authentication authentication,
            Long userId,Long tenant,String scopeType) {
        if(!(authentication instanceof com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken token))
            throw new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected("Native original provider evidence required");
        var original=token.getOriginalAuthentication();
        if(original==null||userId==null||original.subjectId()!=userId||!original.scopeType().equals(scopeType)
                ||!java.util.Objects.equals(original.tenantId(),tenant))
            throw new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected("Original login scope mismatch");
        credentialAdmission.validateOriginal(original.originalFactors(),original);
        var session=request.getSession(true);
        // This is a new actually verified login. Its immutable provider deadline is retained, even when the Session ID rotates.
        com.tiny.platform.core.oauth.security.SessionTokenSecurityState.clear(session);
        com.tiny.platform.core.oauth.security.SessionAuthenticationLifetime.clear(session);
        java.time.Instant verifiedAt=original.originalFactors().stream().map(p->p.verifiedAt()).min(java.time.Instant::compareTo).orElseThrow();
        com.tiny.platform.core.oauth.security.SessionAuthenticationLifetime.installVerifiedLogin(session,verifiedAt,original.authenticationUntil(),clock.instant());
        com.tiny.platform.core.oauth.security.SessionTokenSecurityState.stampAcceptedScope(session,original);
    }

    private void redirectToIntendedUrl(String intendedUrl, HttpServletRequest request, HttpServletResponse response)
            throws IOException, ServletException {
        if (isBackendOnlyPath(intendedUrl)) {
            response.sendRedirect(intendedUrl);
            return;
        }

        if (intendedUrl.startsWith("/") && !intendedUrl.startsWith("/api/") && !intendedUrl.startsWith("/oauth2/")) {
            // 前端路由处理
            String loginUrl = frontendProperties.getLoginUrl();
            if (loginUrl.startsWith("redirect:http://") || loginUrl.startsWith("redirect:https://")) {
                String baseUrl = loginUrl.substring("redirect:".length());
                String devServerBase = baseUrl.substring(0, baseUrl.indexOf("/", baseUrl.indexOf("://") + 3));
                String redirectUrl = devServerBase + intendedUrl;
                logger.info("开发环境重定向前端路由: {}", redirectUrl);
                response.sendRedirect(redirectUrl);
                return;
            }
        }

        // 默认重定向
        response.sendRedirect(intendedUrl);
    }

    private boolean isBackendOnlyPath(String path) {
        if (path == null || path.isBlank() || !path.startsWith("/")) {
            return false;
        }
        return path.startsWith("/oauth2/")
                || path.matches("^/[a-z0-9][a-z0-9-]{1,31}/oauth2/.*$")
                || path.startsWith("/login")
                || path.startsWith("/logout")
                || path.startsWith("/error")
                || path.startsWith("/actuator")
                || path.startsWith("/self/security/")
                || IssuerTenantSupport.isAuthorizationServerEndpointPath(path);
    }

    private String extractIntendedUrl(HttpServletRequest request, HttpServletResponse response) {
        SavedRequest savedRequest = requestCache.getRequest(request, response);
        if (savedRequest != null && savedRequest.getRedirectUrl() != null) {
            String intended = RedirectPathSanitizer.sanitize(savedRequest.getRedirectUrl(), request);
            String path = intended == null ? null : intended.split("\\?", 2)[0];
            if ("GET".equals(savedRequest.getMethod())
                    && AuthorizationNavigationRequestCache.isAuthorizationPath(path)) {
                return intended;
            }
            // Clear API requests cached by older sessions or another security chain.
            requestCache.removeRequest(request, response);
        }
        String redirect = request.getParameter("redirect");
        return RedirectPathSanitizer.sanitize(redirect, request);
    }

    private String buildFrontendUrl(String configuredUrl, String pagePath, String paramName, String paramValue) {
        // GET controllers may forward to the SPA, but a successful login POST
        // must navigate to the logical page with a new GET request.
        String target = configuredUrl.startsWith("forward:") ? pagePath : configuredUrl;
        return target + (target.contains("?") ? "&" : "?") + paramName + "=" + paramValue;
    }

    private void redirectToFrontend(String url, HttpServletRequest request, HttpServletResponse response) throws IOException, ServletException {
        if (url.startsWith("redirect:")) {
            response.sendRedirect(url.substring("redirect:".length()));
        } else {
            response.sendRedirect(url);
        }
    }

    /**
     * 从 Authentication 对象中提取认证提供者
     */
    private String extractAuthenticationProvider(Authentication authentication) {
        if (authentication instanceof MultiFactorAuthenticationToken mfaToken) {
            MultiFactorAuthenticationToken.AuthenticationProviderType provider = mfaToken.getProvider();
            return provider != null && provider != MultiFactorAuthenticationToken.AuthenticationProviderType.UNKNOWN
                ? provider.name() 
                : "LOCAL";
        } else if (authentication.getDetails() instanceof com.tiny.platform.core.oauth.config.CustomWebAuthenticationDetailsSource.CustomWebAuthenticationDetails details) {
            return details.getAuthenticationProvider() != null ? details.getAuthenticationProvider() : "LOCAL";
        }
        return "LOCAL"; // 默认值
    }

    /**
     * 从 Authentication 对象中提取认证因子类型
     */
    private String extractAuthenticationFactor(Authentication authentication) {
        if (authentication instanceof MultiFactorAuthenticationToken mfaToken) {
            boolean hasPassword = AuthenticationFactorAuthorities.hasFactor(authentication,
                    MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD);
            boolean hasTotp = AuthenticationFactorAuthorities.hasFactor(authentication,
                    MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP);
            if (hasPassword && hasTotp) {
                return "MFA";
            } else if (hasTotp) {
                return "TOTP";
            } else if (hasPassword) {
                return "PASSWORD";
            }
            return mfaToken.getAuthenticationType() != null ? mfaToken.getAuthenticationType() : "PASSWORD";
        } else if (authentication.getDetails() instanceof com.tiny.platform.core.oauth.config.CustomWebAuthenticationDetailsSource.CustomWebAuthenticationDetails details) {
            return details.getAuthenticationType() != null ? details.getAuthenticationType() : "PASSWORD";
        }
        return "PASSWORD"; // 默认值
    }

    /**
     * 记录用户登录信息（IP地址、登录时间、设备信息）
     * 登录成功时重置失败登录次数
     */
    private void recordLoginInfo(User user, HttpServletRequest request) {
        try {
            String clientIp = IpUtils.getClientIp(request);
            String deviceInfo = DeviceUtils.getDeviceInfo(request);
            
            user.setLastLoginIp(clientIp);
            user.setLastLoginAt(LocalDateTime.now());
            user.setLastLoginDevice(deviceInfo);
            // 登录成功，重置失败登录次数
            user.setFailedLoginCount(0);
            
            userRepository.save(user);
            logger.debug("用户 {} 登录信息已记录: IP={}, Device={}, Time={}", 
                    user.getUsername(), clientIp, deviceInfo, user.getLastLoginAt());
        } catch (Exception e) {
            // 记录登录信息失败不应该影响登录流程，只记录日志
            logger.warn("记录用户 {} 登录信息失败: {}", user.getUsername(), e.getMessage(), e);
        }
    }

    private void freezeActiveContext(HttpServletRequest request, Long activeTenantId, String activeScopeType) {
        if (request == null) {
            return;
        }
        var session = request.getSession(true);
        if (activeTenantId != null && activeTenantId > 0) {
            session.setAttribute(SESSION_ACTIVE_TENANT_ID_KEY, activeTenantId);
        } else {
            session.removeAttribute(SESSION_ACTIVE_TENANT_ID_KEY);
        }
        String normalizedScopeType = activeScopeType == null || activeScopeType.isBlank()
            ? TenantContextContract.SCOPE_TYPE_TENANT
            : activeScopeType.trim().toUpperCase(java.util.Locale.ROOT);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, normalizedScopeType);
        if (TenantContextContract.SCOPE_TYPE_PLATFORM.equals(normalizedScopeType)) {
            session.removeAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY);
        } else if (activeTenantId != null && activeTenantId > 0) {
            session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, activeTenantId);
        } else {
            session.removeAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY);
        }
    }

    private User resolveUserByScope(String username, Long activeTenantId, String activeScopeType) {
        if (username == null || username.isBlank()) {
            return null;
        }
        if (TenantContextContract.SCOPE_TYPE_PLATFORM.equalsIgnoreCase(activeScopeType)) {
            return requireAuthUserResolutionService().resolveUserRecordInPlatform(username).orElse(null);
        }
        if (activeTenantId == null) {
            return null;
        }
        return requireAuthUserResolutionService().resolveUserRecordInActiveTenant(username, activeTenantId).orElse(null);
    }

    private String resolveActiveScopeType() {
        String scopeType = TenantContext.getActiveScopeType();
        if (scopeType == null || scopeType.isBlank()) {
            scopeType = TenantContextContract.SCOPE_TYPE_TENANT;
        }
        return scopeType.trim().toUpperCase(java.util.Locale.ROOT);
    }

    private AuthUserResolutionService requireAuthUserResolutionService() {
        if (authUserResolutionService == null) {
            throw new IllegalStateException("AuthUserResolutionService 未配置");
        }
        return authUserResolutionService;
    }
}
