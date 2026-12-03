package com.tiny.platform.core.oauth.config;
import com.tiny.platform.core.oauth.testing.NativeAuthenticationUnitFixture;


import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tiny.platform.core.oauth.config.jackson.JacksonConfig;
import com.tiny.platform.core.oauth.security.AuthUserResolutionService;
import com.tiny.platform.core.oauth.security.PermissionVersionService;
import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.core.oauth.service.SecurityService;
import com.tiny.platform.core.oauth.tenant.TenantContextFilter;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import com.tiny.platform.core.oauth.security.OidcSubjectBindings;
import com.tiny.platform.core.oauth.security.ScopedUserDetailsService;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.model.SecurityUser;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.token.DefaultOAuth2TokenContext;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@SpringBootTest(
    webEnvironment = WebEnvironment.MOCK,
    classes = AuthorizationServerUserInfoIntegrationTest.AuthorizationServerUserInfoTestApp.class
)
@AutoConfigureMockMvc
class AuthorizationServerUserInfoIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;
    @Autowired private JwtTokenCustomizer customizer;
    @Autowired private ScopedUserDetailsService users;
    @Autowired private OidcSubjectDatabaseFixture database;
    @Autowired private com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance originalAdmission;

    @Autowired
    @Qualifier("oauth2AuthorizationService")
    private OAuth2AuthorizationService oauth2AuthorizationService;

    @Autowired
    @Qualifier("registeredClientRepository")
    private RegisteredClientRepository registeredClientRepository;

    @Test
    void signedTokensAndUserInfoKeepTheSameSubjectWhenAnOldUsernameIsReassigned() throws Exception {
        RegisteredClient client = RegisteredClient.withId("rc-id")
            .clientId("vue-client")
            .clientSecret("{noop}secret")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("http://localhost:5173/callback")
            .scope("openid")
            .scope("profile")
            .clientSettings(ClientSettings.builder().requireAuthorizationConsent(false).build())
            .tokenSettings(TokenSettings.builder().build())
            .build();
        Mockito.when(registeredClientRepository.findById("rc-id")).thenReturn(client);
        Mockito.when(registeredClientRepository.findByClientId("vue-client")).thenReturn(client);

        String issuer = "http://localhost:9000/platform";
        database.jdbc.update("INSERT INTO `user` (id,username) VALUES (?,?)", 1481L, "former-name");
        Mockito.when(users.loadUserById(Mockito.anyLong())).thenAnswer(call -> {
            long id = call.getArgument(0);
            String username = database.jdbc.queryForObject("SELECT username FROM `user` WHERE id=?", String.class, id);
            return new SecurityUser(id, null, username, null, List.of(new SimpleGrantedAuthority("system:tenant:list")),
                    Set.of("ROLE_PLATFORM_ADMIN"), true, true, true, true, "perm-plat-v1");
        });

        var before = issue(client, issuer, 1481L, "former-name");
        assertThat(before.getClaimAsString("username")).isEqualTo("former-name");
        assertThat(before.getSubject()).isNotBlank().isNotEqualTo("former-name");
        assertUserInfo(before);

        assertThat(database.jdbc.update("UPDATE `user` SET username=? WHERE id=?", "current-name", 1481L)).isOne();
        database.jdbc.update("INSERT INTO `user` (id,username) VALUES (?,?)", 1482L, "former-name");
        var after = issue(client, issuer, 1481L, "current-name");
        var successor = issue(client, issuer, 1482L, "former-name");
        assertThat(after.getClaimAsString("username")).isEqualTo("current-name");
        assertThat(after.getSubject()).isEqualTo(before.getSubject());
        assertThat(successor.getClaimAsString("username")).isEqualTo("former-name");
        assertThat(successor.getSubject()).isNotEqualTo(before.getSubject());
        assertThat(database.jdbc.queryForObject("SELECT COUNT(*) FROM oidc_subject_binding", Integer.class)).isEqualTo(2);
        assertUserInfo(successor);
        Mockito.clearInvocations(originalAdmission);
        assertUserInfo(after);
        Mockito.verify(originalAdmission).validateOriginal(
                Mockito.argThat(proofs -> proofs.size() == 1 && proofs.getFirst().subjectId() == 1481L), Mockito.any());

        String tokenValue = after.getTokenValue();
        Mockito.doThrow(new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected("Owned original material generation revoked")).when(originalAdmission).validateOriginal(Mockito.anyList(),Mockito.any());
        mockMvc.perform(get("/platform/userinfo").header("Authorization","Bearer "+tokenValue).accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized()).andExpect(content().string(org.hamcrest.Matchers.containsString("token_revoked")));
        Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("Owned infrastructure unavailable")).when(originalAdmission).validateOriginal(Mockito.anyList(),Mockito.any());
        org.assertj.core.api.Assertions.assertThatThrownBy(()->mockMvc.perform(get("/platform/userinfo").header("Authorization","Bearer "+tokenValue))).isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
    }

    private org.springframework.security.oauth2.jwt.Jwt issue(RegisteredClient client, String issuer, long userId, String username) {
        var actor = NativeAuthenticationUnitFixture.authentication(userId, null, username, Set.of(AuthenticationFactorType.PASSWORD));
        var server = Mockito.mock(AuthorizationServerContext.class);
        Mockito.when(server.getIssuer()).thenReturn(issuer);
        var request = OAuth2AuthorizationRequest.authorizationCode().authorizationUri(issuer + "/oauth2/authorize")
                .clientId(client.getClientId()).build();
        var grant = OAuth2Authorization.withRegisteredClient(client).principalName(actor.getName())
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizedScopes(Set.of("openid", "profile"))
                .attribute(OAuth2AuthorizationRequest.class.getName(), request).build();
        var context = DefaultOAuth2TokenContext.builder().registeredClient(client).principal(actor)
                .authorizationServerContext(server).authorizedScopes(grant.getAuthorizedScopes())
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorization(grant);
        var generator = new JwtGenerator(jwtEncoder);
        generator.setJwtCustomizer(customizer);
        var access = generator.generate(context.tokenType(OAuth2TokenType.ACCESS_TOKEN).build());
        var id = generator.generate(context.tokenType(new OAuth2TokenType(OidcParameterNames.ID_TOKEN)).build());
        assertThat(id.getSubject()).isEqualTo(access.getSubject());
        OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, access.getTokenValue(),
                access.getIssuedAt(), access.getExpiresAt(), grant.getAuthorizedScopes());
        var idToken = new OidcIdToken(id.getTokenValue(), id.getIssuedAt(), id.getExpiresAt(), id.getClaims());
        oauth2AuthorizationService.save(OAuth2Authorization.from(grant)
                .token(accessToken, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, access.getClaims()))
                .token(idToken, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, id.getClaims()))
                .build());
        return access;
    }

    private void assertUserInfo(org.springframework.security.oauth2.jwt.Jwt access) throws Exception {
        mockMvc.perform(get("/platform/userinfo")
                .header("Authorization", "Bearer " + access.getTokenValue())
                .header("Origin", "http://localhost:5173")
                .accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.sub").value(access.getSubject()));
    }

    @SpringBootConfiguration
    @Import({
        AuthorizationServerConfig.class,
        JacksonConfig.class,
        HttpMessageConvertersAutoConfiguration.class,
        WebMvcAutoConfiguration.class
    })
    static class AuthorizationServerUserInfoTestApp {

        @Bean("corsConfigurationSource")
        CorsConfigurationSource corsConfigurationSource() {
            CorsConfiguration configuration = new CorsConfiguration();
            configuration.addAllowedOriginPattern("*");
            configuration.addAllowedHeader("*");
            configuration.addAllowedMethod("*");
            configuration.setAllowCredentials(true);
            UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
            source.registerCorsConfiguration("/**", configuration);
            return source;
        }

        @Bean
        ClientProperties clientProperties() throws Exception {
            KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
            keyPairGenerator.initialize(2048);
            KeyPair keyPair = keyPairGenerator.generateKeyPair();

            Path publicPem = Files.createTempFile("auth-public-", ".pem");
            Path privatePem = Files.createTempFile("auth-private-", ".pem");
            Files.writeString(publicPem, toPem("PUBLIC KEY", ((RSAPublicKey) keyPair.getPublic()).getEncoded()));
            Files.writeString(privatePem, toPem("PRIVATE KEY", ((RSAPrivateKey) keyPair.getPrivate()).getEncoded()));

            ClientProperties clientProperties = new ClientProperties();
            ClientProperties.Jwt jwt = new ClientProperties.Jwt();
            jwt.setPublicKeyPath(publicPem.toString());
            jwt.setPrivateKeyPath(privatePem.toString());
            clientProperties.setJwt(jwt);
            return clientProperties;
        }

        @Bean
        SecurityService securityService() {
            return Mockito.mock(SecurityService.class);
        }

        @Bean
        AuthUserResolutionService authUserResolutionService() {
            return Mockito.mock(AuthUserResolutionService.class);
        }

        @Bean
        FrontendProperties frontendProperties() {
            FrontendProperties frontendProperties = new FrontendProperties();
            frontendProperties.setTotpBindUrl("/totp-bind");
            frontendProperties.setTotpVerifyUrl("/totp-verify");
            return frontendProperties;
        }

        @Bean
        UserRepository userRepository() {
            return Mockito.mock(UserRepository.class);
        }

        @Bean
        PermissionVersionService permissionVersionService() {
            return Mockito.mock(PermissionVersionService.class);
        }

        @Bean
        TokenSecurityStateService tokenSecurityStateService() {
            return NativeAuthenticationUnitFixture.strongStates();
        }

        @Bean("nativeCredentialClock") java.time.Clock nativeCredentialClock(){return NativeAuthenticationUnitFixture.CLOCK;}
        @Bean com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance credentialAdmission(){return NativeAuthenticationUnitFixture.admission();}

        @Bean
        SecurityContextRepository securityContextRepository() {
            return new HttpSessionSecurityContextRepository();
        }

        @Bean
        ScopedUserDetailsService userDetailsService() {
            return Mockito.mock(ScopedUserDetailsService.class);
        }

        @Bean
        OidcSubjectDatabaseFixture subjectDatabase() throws Exception {
            var database = new OidcSubjectDatabaseFixture();
            database.migrate();
            return database;
        }

        @Bean
        OidcSubjectBindings subjects(OidcSubjectDatabaseFixture database) {
            return new com.tiny.platform.core.oauth.security.JdbcOidcSubjectBindings(database.source);
        }

        @Bean
        TenantRepository tenantRepository() {
            return Mockito.mock(TenantRepository.class);
        }

        @Bean
        TenantContextFilter tenantContextFilter(TenantRepository tenantRepository,TokenSecurityStateService states,com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance admission) {
            return new TenantContextFilter(tenantRepository,null,states,NativeAuthenticationUnitFixture.CLOCK, admission);
        }

        @Bean
        org.springframework.boot.web.servlet.FilterRegistrationBean<TenantContextFilter> tenantRegistration(TenantContextFilter filter,@Qualifier("corsConfigurationSource") CorsConfigurationSource cors){return new DefaultSecurityConfig(cors).tenantContextSecurityChainRegistration(filter);}

        @Bean
        JwtAuthenticationConverter tinyPlatformJwtAuthenticationConverter() {
            JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
            converter.setJwtGrantedAuthoritiesConverter(new TinyPlatformJwtGrantedAuthoritiesConverter(NativeAuthenticationUnitFixture.CLOCK));
            return converter;
        }

        @Bean(name = "registeredClientRepository")
        RegisteredClientRepository registeredClientRepository() {
            return Mockito.mock(RegisteredClientRepository.class);
        }

        @Bean(name = "oauth2AuthorizationService")
        OAuth2AuthorizationService oauth2AuthorizationService() {
            return new org.springframework.security.oauth2.server.authorization.InMemoryOAuth2AuthorizationService();
        }

        @Bean(name = "customOAuth2AuthorizationConsentService")
        OAuth2AuthorizationConsentService oauth2AuthorizationConsentService() {
            return Mockito.mock(OAuth2AuthorizationConsentService.class);
        }

        private static String toPem(String type, byte[] encoded) {
            String base64 = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(encoded);
            return "-----BEGIN " + type + "-----\n" + base64 + "\n-----END " + type + "-----\n";
        }
    }
}
