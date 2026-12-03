package com.tiny.platform.core.oauth.controller;

import com.tiny.platform.core.oauth.config.CustomWebAuthenticationDetailsSource;
import com.tiny.platform.core.oauth.config.FrontendProperties;
import com.tiny.platform.core.oauth.tenant.ActiveScope;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.core.oauth.tenant.IssuerTenantSupport;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.core.oauth.security.RedirectPathSanitizer;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationSessionManager;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken;
import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import com.tiny.platform.core.oauth.security.AuthUserResolutionService;
import com.tiny.platform.core.oauth.session.UserSessionService;
import com.tiny.platform.core.oauth.session.UserSessionView;
import com.tiny.platform.core.oauth.service.AuthenticationAuditService;
import com.tiny.platform.core.oauth.service.SecurityService;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.infrastructure.auth.user.service.UserAuthenticationMethodProfileService;
import com.tiny.platform.infrastructure.core.util.IpUtils;
import com.tiny.platform.infrastructure.core.util.DeviceUtils;
import com.tiny.platform.infrastructure.core.util.QrCodeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 用户安全与TOTP相关接口 Controller层，所有业务逻辑由 SecurityService 负责
 *
 * 根据配置区分开发环境和生产环境：
 * - 开发环境：重定向到 Vite dev server (http://localhost:5173)
 * - 生产环境：转发到打包后的静态文件 (/index.html)
 */
@Controller
@RequestMapping("/self/security")
public class SecurityController {
    private final UserRepository userRepository;
    private final SecurityService securityService;
    private final FrontendProperties frontendProperties;
    private final MultiFactorAuthenticationSessionManager sessionManager;
    private final AuthenticationAuditService auditService;
    private final AuthUserResolutionService authUserResolutionService;
    private final UserSessionService userSessionService;

    @Autowired
    public SecurityController(UserRepository userRepository,
                             SecurityService securityService,
                             FrontendProperties frontendProperties,
                             MultiFactorAuthenticationSessionManager sessionManager,
                             AuthUserResolutionService authUserResolutionService,
                             AuthenticationAuditService auditService,
                             UserSessionService userSessionService) {
        this.userRepository = java.util.Objects.requireNonNull(userRepository);
        this.securityService = java.util.Objects.requireNonNull(securityService);
        this.frontendProperties = java.util.Objects.requireNonNull(frontendProperties);
        this.sessionManager = java.util.Objects.requireNonNull(sessionManager);
        this.authUserResolutionService = java.util.Objects.requireNonNull(authUserResolutionService);
        this.auditService = java.util.Objects.requireNonNull(auditService);
        this.userSessionService = java.util.Objects.requireNonNull(userSessionService);
    }

    public record TotpCheck(@tools.jackson.databind.annotation.JsonDeserialize(using=TotpCodeDeserializer.class) String totpCode){
        @com.fasterxml.jackson.annotation.JsonAnySetter public void unknown(String key,Object value){throw new IllegalArgumentException("Strict TOTP verification request required");}
        @Override public String toString(){return "TotpCheck[code=REDACTED]";}
    }
    public static final class TotpCodeDeserializer extends tools.jackson.databind.ValueDeserializer<String>{
        @Override public String deserialize(tools.jackson.core.JsonParser parser,tools.jackson.databind.DeserializationContext context)throws tools.jackson.core.JacksonException{
            if(parser.currentToken()!=tools.jackson.core.JsonToken.VALUE_STRING)return context.reportInputMismatch(String.class,"TOTP code string required");return parser.getString();
        }
    }

    /** 查询当前用户的安全状态 */
    @GetMapping("/status")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> status() {
        User user = getCurrentUser();
        if (user == null) return ResponseEntity.status(401).body(Map.of("success", false, "error", "未登录"));
        Map<String, Object> status = new HashMap<>(securityService.getSecurityStatus(user));
        ActiveScope activeScope = ActiveTenantResponseSupport.resolveActiveScopeFromRequestContext();
        ActiveTenantResponseSupport.putTenantFields(
                status,
                ActiveTenantResponseSupport.resolveActiveTenantId(SecurityContextHolder.getContext().getAuthentication()),
                activeScope
        );
        ActiveTenantResponseSupport.putScopeFields(status, activeScope);
        return ResponseEntity.ok(status);
    }

    @GetMapping("/sessions")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> listSessions(HttpServletRequest request) {
        User user = getCurrentUser();
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "未登录"));
        }
        Long activeTenantId = ActiveTenantResponseSupport.resolveActiveTenantId(
                SecurityContextHolder.getContext().getAuthentication()
        );
        String currentSessionId = request.getSession(false) != null ? request.getSession(false).getId() : null;
        List<UserSessionView> sessions = userSessionService.listCurrentUserSessions(
                user.getId(),
                activeTenantId,
                currentSessionId
        );
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("content", sessions);
        result.put("currentSessionId", currentSessionId);
        ActiveScope activeScope = ActiveTenantResponseSupport.resolveActiveScopeFromRequestContext();
        ActiveTenantResponseSupport.putTenantFields(result, activeTenantId, activeScope);
        ActiveTenantResponseSupport.putScopeFields(result, activeScope);
        return ResponseEntity.ok(result);
    }

    @DeleteMapping("/sessions/{sessionId}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> revokeSession(@PathVariable("sessionId") String sessionId,
                                                             HttpServletRequest request) {
        User user = getCurrentUser();
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "未登录"));
        }
        String currentSessionId = request.getSession(false) != null ? request.getSession(false).getId() : null;
        if (currentSessionId != null && currentSessionId.equals(sessionId)) {
            return ResponseEntity.badRequest().body(withActiveTenant(
                    Map.of("success", false, "error", "当前会话请使用正常退出登录流程"),
                    user
            ));
        }
        Long activeTenantId = ActiveTenantResponseSupport.resolveActiveTenantId(
                SecurityContextHolder.getContext().getAuthentication()
        );
        boolean revoked = userSessionService.revokeSession(
                user.getId(),
                activeTenantId,
                sessionId,
                user.getUsername(),
                request
        );
        if (!revoked) {
            return ResponseEntity.status(404).body(withActiveTenant(
                    Map.of("success", false, "error", "未找到可下线的活跃会话"),
                    user
            ));
        }
        return ResponseEntity.ok(withActiveTenant(
                Map.of("success", true, "message", "会话已强制下线"),
                user
        ));
    }

    @PostMapping("/sessions/revoke-others")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> revokeOtherSessions(HttpServletRequest request) {
        User user = getCurrentUser();
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "未登录"));
        }
        Long activeTenantId = ActiveTenantResponseSupport.resolveActiveTenantId(
                SecurityContextHolder.getContext().getAuthentication()
        );
        String currentSessionId = request.getSession(false) != null ? request.getSession(false).getId() : null;
        int revokedCount = userSessionService.revokeOtherSessions(
                user.getId(),
                activeTenantId,
                currentSessionId,
                user.getUsername(),
                request
        );
        return ResponseEntity.ok(withActiveTenant(
                Map.of(
                        "success", true,
                        "message", revokedCount > 0 ? "其他会话已强制下线" : "当前没有其他活跃会话",
                        "revokedCount", revokedCount
                ),
                user
        ));
    }

    /** step-up、敏感操作TOTP校验 */
    @PostMapping("/totp/check")
    @ResponseBody
    public ResponseEntity<Map<String,Object>> checkTotp(@RequestBody TotpCheck req,HttpServletRequest request,jakarta.servlet.http.HttpServletResponse response){
        User user=getCurrentUser();if(user==null)return ResponseEntity.status(401).cacheControl(org.springframework.http.CacheControl.noStore()).body(Map.of("success",false,"error","未登录"));
        if(req.totpCode()==null||!req.totpCode().matches("[0-9]{6}"))return ResponseEntity.badRequest().body(Map.of("success",false,"error","验证码格式错误"));
        try {
            boolean verified=sessionManager.verifyAndPromoteTotp(user,req.totpCode(),request,response);
            return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(withActiveTenant(Map.of("success",verified),user));
        } catch(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected rejected){
            return ResponseEntity.status(401).cacheControl(org.springframework.http.CacheControl.noStore()).body(Map.of("success",false,"error","真实认证失败，请重新验证或登录"));
        }
    }

    /**
     * GET TOTP绑定页（页面渲染）
     * 支持“已完成密码、等待 TOTP challenge”的已认证会话
     *
     * 根据配置区分开发环境和生产环境：
     * - 开发环境：重定向到 Vite dev server (http://localhost:5173/self/security/totp-bind)
     * - 生产环境：转发到打包后的静态文件 (/index.html)
     */
    @GetMapping("/totp-bind")
    public String totpBindPage(@RequestParam(value="redirect",required=false,defaultValue="/") String redirect,
                               HttpServletRequest request) {
        return buildFrontendUrl(frontendProperties.getTotpBindUrl(), request);
    }

    /**
     * GET 二步验证step-up页面（页面渲染）
     *
     * 根据配置区分开发环境和生产环境：
     * - 开发环境：重定向到 Vite dev server (http://localhost:5173/self/security/totp-verify)
     * - 生产环境：转发到打包后的静态文件 (/index.html)
     */
    @GetMapping("/totp-verify")
    public String totpVerifyPage(@RequestParam(value="redirect",required=false,defaultValue="/") String redirect,
                                 HttpServletRequest request) {
        return buildFrontendUrl(frontendProperties.getTotpVerifyUrl(), request);
    }

    /**
     * POST 二步校验表单（页面表单提交）
     * 使用 -form 后缀以避免与 JSON 接口 /totp/check 冲突
     * 注意：step-up 认证要求用户已建立登录会话；当当前会话仅完成密码时，成功后会补齐 TOTP factor
     */
    @PostMapping("/totp/check-form")
    public String checkTotpForm(@RequestParam("totpCode") String totpCode,
                                @RequestParam("redirect") String redirect,
                                HttpServletRequest request,
                                jakarta.servlet.http.HttpServletResponse response) {
        User user = getCurrentUser();
        String safeRedirect = RedirectPathSanitizer.sanitize(redirect, request);
        if (user == null) {
            String encodedRedirect = URLEncoder.encode(safeRedirect, StandardCharsets.UTF_8);
            String encodedError = URLEncoder.encode("未登录", StandardCharsets.UTF_8);
            return "redirect:/self/security/totp-verify?redirect=" + encodedRedirect + "&error=" + encodedError;
        }

        try {
            if(totpCode==null||!totpCode.matches("[0-9]{6}")||!sessionManager.verifyAndPromoteTotp(user,totpCode,request,response))return buildSessionPromotionFailureRedirect(safeRedirect);
            recordLoginInfo(user,request);
            auditService.recordLoginSuccess(user.getUsername(),user.getId(),"LOCAL","MFA",request);
            return buildBootstrapRedirectUrl(safeRedirect,request);
        } catch (com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected | org.springframework.security.access.AccessDeniedException rejected) {
            String encodedRedirect=URLEncoder.encode(safeRedirect,StandardCharsets.UTF_8);
            return "redirect:/self/security/totp-verify?redirect="+encodedRedirect+"&error="+URLEncoder.encode("验证失败，请重试或重新登录",StandardCharsets.UTF_8);
        }
    }

    // ----- 通用获取用户方法 -----
    private User getCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        if(authentication==null||!authentication.isAuthenticated()||authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken
            ||original==null||original.kind()!=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST
            ||!java.util.Objects.equals(com.tiny.platform.core.oauth.security.CurrentSubjectIdentity.resolveUserId(authentication),original.subjectId()))return null;
        Long activeTenantId = ActiveTenantResponseSupport.resolveActiveTenantId(authentication);
        String activeScopeType = TenantContext.getActiveScopeType();
        if(!java.util.Objects.equals(activeScopeType,original.scopeType())||!java.util.Objects.equals(activeTenantId,original.tenantId())||!java.util.Objects.equals(TenantContext.getActiveScopeId(),original.scopeId()))return null;
        if (activeTenantId == null && !TenantContextContract.SCOPE_TYPE_PLATFORM.equalsIgnoreCase(activeScopeType)) {
            return null;
        }

        return authUserResolutionService.resolveUserRecordByIdInScope(original.subjectId(), activeTenantId, activeScopeType)
                .orElse(null);
    }

    private Map<String, Object> withActiveTenant(Map<String, Object> source, User user) {
        Map<String, Object> result = new HashMap<>(source);
        ActiveScope activeScope = ActiveTenantResponseSupport.resolveActiveScopeFromRequestContext();
        ActiveTenantResponseSupport.putTenantFields(
                result,
                ActiveTenantResponseSupport.resolveActiveTenantId(SecurityContextHolder.getContext().getAuthentication()),
                activeScope
        );
        ActiveTenantResponseSupport.putScopeFields(result, activeScope);
        return result;
    }


    /**
     * 获取当前用户的登录方式
     * <p>
     * 支持当前登录态中的 {@link MultiFactorAuthenticationToken}，
     * 通过已完成的 factor authority 推导登录方式，与 {@link #getCurrentUser()} 保持一致。
     *
     * @return [authenticationProvider, authenticationType]，如果无法确定则返回 [null, null]
     */
    private String[] getCurrentLoginMethod() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return new String[]{null, null};
        }

        // 优先处理 MultiFactorAuthenticationToken
        if (authentication instanceof com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken mfa) {
            String provider = mfa.getAuthenticationProvider();
            String type;
            boolean hasPassword = AuthenticationFactorAuthorities.hasFactor(authentication,
                    MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD);
            boolean hasTotp = AuthenticationFactorAuthorities.hasFactor(authentication,
                    MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP);
            if (hasPassword && hasTotp) {
                type = "MFA";
            } else if (hasTotp) {
                type = "TOTP";
            } else if (hasPassword) {
                type = "PASSWORD";
            } else {
                type = mfa.getAuthenticationType();
            }
            // 如果 provider 为 null 或 type 为 UNKNOWN，表示无法确定登录方式
            if (provider == null || "UNKNOWN".equals(type)) {
                return new String[]{null, null};
            }
            return new String[]{provider, type};
        }

        // 对于其他 Token，确保已认证再返回
        if (!authentication.isAuthenticated()) {
            return new String[]{null, null};
        }

        // 尝试从 Authentication.getDetails() 中获取登录方式
        Object details = authentication.getDetails();
        if (details instanceof CustomWebAuthenticationDetailsSource.CustomWebAuthenticationDetails) {
            CustomWebAuthenticationDetailsSource.CustomWebAuthenticationDetails customDetails =
                    (CustomWebAuthenticationDetailsSource.CustomWebAuthenticationDetails) details;
            String provider = customDetails.getAuthenticationProvider();
            String type = customDetails.getAuthenticationType();
            return new String[]{provider, type};
        }

        // 默认返回 null，表示无法确定登录方式
        // 这种情况下，Service 层会回退到检查数据库中是否存在 LOCAL + PASSWORD 记录
        return new String[]{null, null};
    }

    /**
     * 升级当前会话为完全认证（完成 PASSWORD + TOTP）
     * 委托给 MultiFactorAuthenticationSessionManager，并持久化到 session
     */


    private String buildSessionPromotionFailureRedirect(String safeRedirect) {
        String encodedRedirect = URLEncoder.encode(safeRedirect, StandardCharsets.UTF_8);
        String encodedError = URLEncoder.encode("登录状态更新失败，请重新登录", StandardCharsets.UTF_8);
        return "redirect:/login?redirect=" + encodedRedirect + "&error=" + encodedError;
    }

    /**
     * 构建前端 URL，支持查询参数传递
     * - 如果是 redirect: 前缀，将查询参数附加到重定向 URL
     * - 如果是 forward: 前缀，直接返回（forward 会自动保留查询参数）
     */
    private String buildFrontendUrl(String configuredUrl, HttpServletRequest request) {
        if (configuredUrl.startsWith("redirect:")) {
            String baseUrl = configuredUrl.substring("redirect:".length());
            String queryString = RedirectPathSanitizer.buildSanitizedQueryString(request, java.util.Set.of("redirect"));
            if (queryString != null && !queryString.isEmpty()) {
                return configuredUrl + (baseUrl.contains("?") ? "&" : "?") + queryString;
            }
            return configuredUrl;
        } else {
            // 生产环境：forward 会自动保留查询参数，直接返回
            return configuredUrl;
        }
    }

    /**
     * 构建重定向 URL，根据环境配置处理相对路径
     * - 开发环境：如果是相对路径，转换为前端完整 URL
     * - 生产环境：保持相对路径
     */
    private String buildRedirectUrl(String redirect, HttpServletRequest request) {
        String safeRedirect = RedirectPathSanitizer.sanitize(redirect, request);

        // 如果已经是完整 URL，直接返回
        // 某些路径必须回到后端（如 /oauth2/authorize 等），否则会出现 OIDC state 丢失
        if (isBackendOnlyPath(safeRedirect)) {
            return "redirect:" + safeRedirect;
        }

        // 获取登录页面配置，用于判断环境
        String loginUrl = frontendProperties.getLoginUrl();
        if (loginUrl.startsWith("redirect:")) {
            // 开发环境：重定向到 Vite dev server
            String baseUrl = loginUrl.substring("redirect:".length());
            // 提取基础 URL（去掉路径部分）
            String devServerBase = baseUrl.substring(0, baseUrl.indexOf("/", baseUrl.indexOf("://") + 3));
            String redirectUrl = devServerBase + safeRedirect;
            return "redirect:" + redirectUrl;
        } else {
            // 生产环境：使用相对路径
            return "redirect:" + safeRedirect;
        }
    }

    /**
     * 安全流程完成后回到前端启动编排页，由 /bootstrap 统一恢复认证态、检查安全状态并加载权限。
     * 对 /oauth2/** 等后端续链地址保持原有直跳，避免破坏授权请求中的 state/code challenge。
     */
    private String buildBootstrapRedirectUrl(String redirect, HttpServletRequest request) {
        String safeRedirect = RedirectPathSanitizer.sanitize(redirect, request);
        if (isBackendOnlyPath(safeRedirect)) {
            return buildRedirectUrl(safeRedirect, request);
        }
        String bootstrapRedirect = "/bootstrap?redirect="
                + URLEncoder.encode(safeRedirect, StandardCharsets.UTF_8);
        return buildRedirectUrl(bootstrapRedirect, request);
    }

    private boolean isBackendOnlyPath(String redirect) {
        if (!redirect.startsWith("/")) {
            return false;
        }
        return redirect.startsWith("/oauth2/")
                || redirect.matches("^/[a-z0-9][a-z0-9-]{1,31}/oauth2/.*$")
                || redirect.startsWith("/login")
                || redirect.startsWith("/logout")
                || redirect.startsWith("/error")
                || redirect.startsWith("/actuator")
                || redirect.startsWith("/self/security/status")
                || IssuerTenantSupport.isAuthorizationServerEndpointPath(redirect);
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
            user.setLastLoginAt(java.time.LocalDateTime.now());
            user.setLastLoginDevice(deviceInfo);
            // 登录成功，重置失败登录次数
            user.setFailedLoginCount(0);
            
            userRepository.save(user);
        } catch (Exception e) {
            // 记录登录信息失败不应该影响登录流程，只记录日志
            org.slf4j.LoggerFactory.getLogger(SecurityController.class)
                .warn("记录用户 {} 登录信息失败: {}", user.getUsername(), e.getMessage());
        }
    }

}
