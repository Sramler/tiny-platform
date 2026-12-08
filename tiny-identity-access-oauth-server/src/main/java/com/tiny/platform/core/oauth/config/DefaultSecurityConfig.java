package com.tiny.platform.core.oauth.config;

import com.tiny.platform.identityaccess.domain.security.TokenSecurityState;
import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager;

import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationDetailsSource;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.web.cors.CorsConfigurationSource;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;

import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationSessionManager;
import com.tiny.platform.core.oauth.security.PermissionVersionService;
import com.tiny.platform.core.oauth.service.SecurityService;
import com.tiny.platform.core.oauth.session.SessionAuditLogoutHandler;
import com.tiny.platform.core.oauth.session.UserSessionActivityFilter;
import com.tiny.platform.core.oauth.session.UserSessionHttpSessionListener;
import com.tiny.platform.core.oauth.session.UserSessionService;
import com.tiny.platform.core.oauth.tenant.TenantContextFilter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.security.web.authentication.logout.LogoutHandler;

@Configuration
@Order(2)
@EnableWebSecurity
@EnableMethodSecurity(jsr250Enabled = true, securedEnabled = true)
public class DefaultSecurityConfig {

    /** Exact infrastructure protocol envelope; business operations still use the persistent binding and final object PEP. */
    private record AuthenticationRoute(String classification, RequestMatcher matcher) {}

    private static AuthenticationRoute authenticationRoute(String kind, HttpMethod method, String path) {
        return new AuthenticationRoute(kind, PathPatternRequestMatcher.withDefaults().matcher(method, path));
    }

    private static final java.util.List<AuthenticationRoute> AUTHENTICATION_ROUTES = java.util.List.of(
            authenticationRoute("AUTHENTICATED_PROJECTION", HttpMethod.GET, "/self/authorization/events"),
            authenticationRoute("PUBLIC_AUTHENTICATION", HttpMethod.GET, "/login"),
            authenticationRoute("PUBLIC_AUTHENTICATION", HttpMethod.GET, "/csrf"),
            authenticationRoute("PUBLIC_AUTHENTICATION", HttpMethod.POST, "/login"),
            authenticationRoute("PUBLIC_AUTHENTICATION", HttpMethod.POST, "/auth/logout"),
            authenticationRoute("PUBLIC_STATIC", HttpMethod.GET, "/favicon.ico"),
            authenticationRoute("PUBLIC_STATIC", HttpMethod.GET, "/error"),
            authenticationRoute("PUBLIC_STATIC", HttpMethod.GET, "/webjars/**"),
            authenticationRoute("PUBLIC_STATIC", HttpMethod.GET, "/assets/**"),
            authenticationRoute("PUBLIC_STATIC", HttpMethod.GET, "/css/**"),
            authenticationRoute("PUBLIC_STATIC", HttpMethod.GET, "/js/**"),
            authenticationRoute("AUTHENTICATED_PROJECTION", HttpMethod.GET, "/"),
            authenticationRoute("AUTHENTICATED_PROJECTION", HttpMethod.GET, "/process/health"),
            authenticationRoute("AUTHENTICATED_PROJECTION", HttpMethod.GET, "/sys/users/current"),
            authenticationRoute("AUTHENTICATED_SESSION_CHALLENGE", HttpMethod.GET, "/self/security/operation-verification"),
            authenticationRoute("AUTHENTICATED_SESSION_CHALLENGE", HttpMethod.POST, "/self/security/operation-verification"),
            authenticationRoute("AUTHENTICATED_SESSION_CHALLENGE", HttpMethod.DELETE, "/self/security/operation-verification"),
            authenticationRoute("AUTHENTICATED_SESSION_CHALLENGE", HttpMethod.GET, "/self/security/status"),
            authenticationRoute("AUTHENTICATED_SESSION_CHALLENGE", HttpMethod.GET, "/self/security/totp-bind"),
            authenticationRoute("AUTHENTICATED_SESSION_CHALLENGE", HttpMethod.GET, "/self/security/totp-verify"),
            authenticationRoute("AUTHENTICATED_SESSION_CHALLENGE", HttpMethod.POST, "/self/security/totp/check"),
            authenticationRoute("AUTHENTICATED_SESSION_CHALLENGE", HttpMethod.POST, "/self/security/totp/check-form"),
            authenticationRoute("AUTHENTICATED_SESSION_CONTROL", HttpMethod.GET, "/self/security/sessions"),
            authenticationRoute("AUTHENTICATED_SESSION_CONTROL", HttpMethod.DELETE, "/self/security/sessions/{sessionId}"),
            authenticationRoute("AUTHENTICATED_SESSION_CONTROL", HttpMethod.POST, "/self/security/sessions/revoke-others"),
            authenticationRoute("AUTHENTICATED_SESSION_CONTROL", HttpMethod.POST, "/sys/users/current/active-scope"),
            authenticationRoute("AUTHENTICATED_SESSION_CONTROL", HttpMethod.POST, "/sys/users/current/active-scope/reauthenticate"));

    public static java.util.Optional<String> classifyAuthenticationProtocol(HttpServletRequest request) {
        var matches = AUTHENTICATION_ROUTES.stream().filter(route -> route.matcher().matches(request)).toList();
        if (matches.size() > 1) throw new IllegalStateException("Ambiguous authentication protocol");
        return matches.isEmpty() ? java.util.Optional.empty()
                : java.util.Optional.of(matches.getFirst().classification());
    }

    private static boolean isPublicAuthenticationProtocol(HttpServletRequest request) {
        return classifyAuthenticationProtocol(request).filter(kind -> kind.startsWith("PUBLIC_")).isPresent();
    }

    private static boolean isAuthenticatedProtocol(HttpServletRequest request) {
        return classifyAuthenticationProtocol(request).filter(kind -> kind.startsWith("AUTHENTICATED_")).isPresent();
    }

    static final RequestMatcher CSRF_PROTECTED_PATHS = new OrRequestMatcher(
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/**"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.PUT, "/**"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.PATCH, "/**"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.DELETE, "/**")
    );

    private final CorsConfigurationSource corsConfigurationSource;

    public DefaultSecurityConfig(@Qualifier("corsConfigurationSource")CorsConfigurationSource corsConfigurationSource) {
        this.corsConfigurationSource = corsConfigurationSource;
    }

    @Bean
    @Order(2)
    public SecurityFilterChain defaultSecurityFilterChain(HttpSecurity http,
                                                          AuthenticationProvider authenticationProvider,
                                                          CustomLoginSuccessHandler customLoginSuccessHandler,
                                                          CustomLoginFailureHandler customLoginFailureHandler,
                                                          TenantContextFilter tenantContextFilter,
                                                          UserSessionActivityFilter userSessionActivityFilter,
                                                          LogoutHandler sessionAuditLogoutHandler,
                                                          @org.springframework.beans.factory.annotation.Qualifier("tinyPlatformJwtAuthenticationConverter") JwtAuthenticationConverter jwtAuthenticationConverter,
                                                          @org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock") java.time.Clock nativeCredentialClock,
                                                          com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort riskFacts,
                                                          TinyAuthorizationManager tinyAuthorizationManager)
            throws Exception {
        http
                .requestCache(cache -> cache.requestCache(new AuthorizationNavigationRequestCache()))
                .authorizeHttpRequests(authorize -> authorize
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                        .requestMatchers(request -> isPublicAuthenticationProtocol(request))
                        .permitAll()
                        .requestMatchers(request -> isAuthenticatedProtocol(request))
                        .authenticated()
                        // One persistent deployed API attribute source for HTTP authorization and carrier ownership.
                        // Unknown or ambiguous bindings deny; final object PBAC remains in application PEPs.
                        .anyRequest().access(tinyAuthorizationManager)
                )
                .logout(logout -> logout
                        .logoutUrl("/auth/logout")
                        .addLogoutHandler(sessionAuditLogoutHandler)
                        .deleteCookies("JSESSIONID", "XSRF-TOKEN")
                )
                .addFilterBefore(new com.tiny.platform.core.oauth.security.NativeLoginScopeFilter(tenantContextFilter), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(tenantContextFilter, org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new com.tiny.platform.core.oauth.security.TrustedRiskRequestFilter(riskFacts), TenantContextFilter.class)
                .addFilterAfter(userSessionActivityFilter, com.tiny.platform.core.oauth.security.TrustedRiskRequestFilter.class)
                .formLogin(formLogin -> formLogin
                        .loginPage("/login")
                        .loginProcessingUrl("/login")
                        .successHandler(customLoginSuccessHandler)
                        .failureHandler(customLoginFailureHandler)
                        .authenticationDetailsSource(customAuthenticationDetailsSource())
                        .permitAll()
                )
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository())
                        .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                        .requireCsrfProtectionMatcher(CSRF_PROTECTED_PATHS)
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .protectedResourceMetadata(metadata -> metadata.protectedResourceMetadataCustomizer(
                                claims -> claims.tlsClientCertificateBoundAccessTokens(false))))
                .authenticationProvider(authenticationProvider);
        return http.build();
    }

    @Bean
    public org.springframework.boot.web.servlet.FilterRegistrationBean<TenantContextFilter> tenantContextSecurityChainRegistration(TenantContextFilter filter) { return securityChainOnly(filter); }
    @Bean
    public org.springframework.boot.web.servlet.FilterRegistrationBean<UserSessionActivityFilter> sessionActivitySecurityChainRegistration(UserSessionActivityFilter filter) { return securityChainOnly(filter); }
    private static <T extends jakarta.servlet.Filter> org.springframework.boot.web.servlet.FilterRegistrationBean<T> securityChainOnly(T filter) {
        var registration=new org.springframework.boot.web.servlet.FilterRegistrationBean<T>(filter);registration.setEnabled(false);return registration;
    }

@Bean
    public JwtAuthenticationConverter tinyPlatformJwtAuthenticationConverter(
            @org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock") java.time.Clock clock) {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new TinyPlatformJwtGrantedAuthoritiesConverter(clock));
        return converter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public CookieCsrfTokenRepository csrfTokenRepository() {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookiePath("/");
        repository.setCookieName("XSRF-TOKEN");
        repository.setHeaderName("X-XSRF-TOKEN");
        repository.setParameterName("_csrf");
        return repository;
    }

    @Bean
    public AuthenticationDetailsSource<HttpServletRequest, WebAuthenticationDetails> customAuthenticationDetailsSource() {
        return new CustomWebAuthenticationDetailsSource();
    }

    /**
     * 配置 SecurityContextRepository
     * <p>
     * Spring Boot 默认不会自动创建 SecurityContextRepository bean，
     * 需要手动创建。使用 HttpSessionSecurityContextRepository 作为默认实现。
     *
     * @return SecurityContextRepository bean
     */
    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    public TenantContextFilter tenantContextFilter(TenantRepository tenantRepository,
                                                   ObjectProvider<PermissionVersionService> permissionVersionServiceProvider,
                                                   com.tiny.platform.core.oauth.security.TokenSecurityStateService tokenSecurityStateService,
                                                   @org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock") java.time.Clock nativeCredentialClock,
                                                   com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance credentialAcceptance) {
        return new TenantContextFilter(tenantRepository,
                permissionVersionServiceProvider.getIfAvailable(),
                tokenSecurityStateService,
                nativeCredentialClock, credentialAcceptance);
    }

    @Bean
    public LogoutHandler sessionAuditLogoutHandler(UserSessionService userSessionService,
                                                   com.tiny.platform.core.oauth.service.AuthenticationAuditService authenticationAuditService) {
        return new SessionAuditLogoutHandler(userSessionService, authenticationAuditService);
    }

    @Bean
    public ServletListenerRegistrationBean<jakarta.servlet.http.HttpSessionListener> userSessionHttpSessionListener(
            UserSessionService userSessionService) {
        return new ServletListenerRegistrationBean<>(new UserSessionHttpSessionListener(userSessionService));
    }

    @Bean
    public CustomLoginSuccessHandler customLoginSuccessHandler(SecurityService securityService,
                                                               UserRepository userRepository,
                                                               FrontendProperties frontendProperties,
                                                               MultiFactorAuthenticationSessionManager sessionManager,
                                                               com.tiny.platform.core.oauth.security.AuthUserResolutionService authUserResolutionService,
                                                               com.tiny.platform.core.oauth.service.AuthenticationAuditService auditService,
                                                               com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance credentialAdmission,
                                                               @org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock") java.time.Clock credentialClock) {
        return new CustomLoginSuccessHandler(
                securityService,
                userRepository,
                frontendProperties,
                sessionManager,
                authUserResolutionService,
                auditService,
                credentialAdmission,
                credentialClock
        );
    }

    @Bean
    public CustomLoginFailureHandler customLoginFailureHandler(
            com.tiny.platform.core.oauth.service.AuthenticationAuditService auditService) {
        return new CustomLoginFailureHandler(auditService);
    }

    public static boolean hasChallengeFlowAccess(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated();
    }

    public static boolean hasSensitiveSecurityAccess(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated();
    }

    public static boolean hasTotpSensitiveAccess(Authentication authentication) {
        return hasSensitiveSecurityAccess(authentication)
                && AuthenticationFactorAuthorities.hasFactor(
                authentication,
                com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP
        );
    }

}
