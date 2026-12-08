package com.tiny.platform.core.oauth.config;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.token.DefaultOAuth2TokenContext;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
/** Immutable native proof and current exact-scope authorization projection; actual RSA/code/refresh/JDBC issuance has its own IT. */
class JwtTokenCustomizerTest {
 private final Instant now=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);private final Clock clock=Clock.fixed(now,ZoneOffset.UTC);
 private final ScopedUserDetailsService users=mock(ScopedUserDetailsService.class);private final CredentialAuthenticationAcceptance admission=mock(CredentialAuthenticationAcceptance.class);
 private final OidcSubjectBindings subjects=mock(OidcSubjectBindings.class);
 private final JwtTokenCustomizer customizer=new JwtTokenCustomizer(users,admission,subjects,clock);
 private final RegisteredClient client=RegisteredClient.withId("owned-client").clientId("owned-client").redirectUri("https://owned.example/callback").authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN).build();
 private VerifiedCredentialContext.Snapshot original=snapshot(11L, "FACTOR_PASSWORD");
 @BeforeEach void setup(){when(subjects.resolve("https://issuer.example/tenant",7L)).thenReturn("permanent-subject");when(admission.validateOriginal(any(),any())).thenReturn(original.authorityUntil());when(admission.validateRefresh(any(),any())).thenAnswer(call->call.getArgument(1));when(users.loadUserById(7L)).thenReturn(current(7L,11L,"native-pv"));}
 @AfterEach void clear(){TenantContext.clear();VerifiedCredentialContext.clear();}
 @Test void signedClaimsUseOneCurrentAuthorizationSnapshotAndOriginalProof(){var claims=claims(now.plusSeconds(900));customizer.customize(context(AuthorizationGrantType.AUTHORIZATION_CODE,claims,null,principal()));var signed=claims.build().getClaims();assertThat(signed).containsEntry("userId",7L).containsEntry("activeTenantId",11L).containsEntry("activeScopeId",11L).containsEntry("activeScopeType","TENANT").containsEntry("permissionsVersion","native-pv").containsEntry("tokenSecurityVersion",original.tokenSecurityVersion()).containsEntry("tokenNotBefore",Instant.EPOCH.toString());assertThat(signed).doesNotContainKeys("permissions", "roleCodes");assertThat(signed.get("amr")).isEqualTo(List.of("pwd"));assertThat(signed.get("authorities")).isEqualTo(List.of("system:user:profile:read"));assertThat(signed.get("roles")).isEqualTo(List.of("native-current"));assertThat(claims.build().getExpiresAt()).isEqualTo(original.authenticationUntil());var factors=(List<?>)signed.get("verified_factors");var pw=(Map<?,?>)factors.getFirst();assertThat(pw.get("verifiedAt")).isEqualTo(original.originalFactors().getFirst().verifiedAt().toString());assertThat(pw.get("credentialGeneration")).isEqualTo("3");assertThat(pw.get("verificationOrigin")).isEqualTo(VerifiedJwtFactorClaims.encodeOrigin(original.originalFactors().getFirst().verificationOrigin()));assertThat(signed).doesNotContainKeys("email","phone","nickname","password");}

 @Test
 void authorizationCodeIssuesDistinctSignedIdAndAccessTokens() throws Exception {
     String issuer = "https://issuer.example/tenant";
     var server = mock(AuthorizationServerContext.class);
     when(server.getIssuer()).thenReturn(issuer);
     var request = OAuth2AuthorizationRequest.authorizationCode().authorizationUri(issuer + "/oauth2/authorize")
             .clientId(client.getClientId()).additionalParameters(Map.of("nonce", "client-nonce")).build();
     var authorization = OAuth2Authorization.withRegisteredClient(client).principalName("actor7")
             .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
             .attribute(OAuth2AuthorizationRequest.class.getName(), request).build();
     var rsa = new RSAKeyGenerator(2048).keyID("test").generate();
     var generator = new JwtGenerator(new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsa))));
     generator.setJwtCustomizer(customizer);
     generator.setClock(clock);
     var decoder = new AuthorizationServerConfig(null, null).jwtDecoder(new ImmutableJWKSet<>(new JWKSet(rsa)));
     var context = DefaultOAuth2TokenContext.builder().registeredClient(client).principal(principal())
             .authorizationServerContext(server).authorizedScopes(Set.of("openid")).authorization(authorization)
             .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE);

     var id = decoder.decode(generator.generate(context.tokenType(new OAuth2TokenType(OidcParameterNames.ID_TOKEN))
             .build()).getTokenValue());
     var access = decoder.decode(generator.generate(context.tokenType(OAuth2TokenType.ACCESS_TOKEN).build()).getTokenValue());

     assertThat(id.getSubject()).isEqualTo("permanent-subject");
     assertThat(access.getSubject()).isEqualTo(id.getSubject());
     assertThat(id.getClaimAsString("iss")).isEqualTo(issuer);
     assertThat(access.getClaimAsString("iss")).isEqualTo(issuer);
     assertThat(id.getAudience()).containsExactly(client.getClientId());
     assertThat(access.getAudience()).containsExactly(NativeAccessTokenAudience.PLATFORM);
     assertThat(access.getHeaders()).containsEntry("typ", NativeAccessTokenAudience.JWT_TYPE);
     assertThat(id.getHeaders()).doesNotContainKey("typ");
     assertThat(id.getIssuedAt()).isEqualTo(now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
     assertThat(id.getClaims()).containsEntry("nonce", "client-nonce").containsEntry("azp", client.getClientId())
             .containsEntry("amr", List.of("pwd")).containsKey("auth_time")
             .doesNotContainKeys("authorities", "roles", "verified_factors", "permissionsVersion", "tokenSecurityVersion",
                     "tokenNotBefore", "activeScopeId", "activeTenantId", "activeScopeType", "client_id", "userId", "username");
     assertThat(id.getExpiresAt()).isEqualTo(original.authenticationUntil().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
     var numberingRequest = OAuth2AuthorizationRequest.from(request)
             .additionalParameters(Map.of(NativeAccessTokenAudience.RESOURCE_PARAMETER, NativeAccessTokenAudience.NUMBERING)).build();
     var numberingGrant = OAuth2Authorization.from(authorization)
             .attribute(OAuth2AuthorizationRequest.class.getName(), numberingRequest).build();
     var numbering = decoder.decode(generator.generate(context.authorization(numberingGrant)
             .tokenType(OAuth2TokenType.ACCESS_TOKEN).build()).getTokenValue());
     assertThat(numbering.getAudience()).containsExactly(NativeAccessTokenAudience.NUMBERING);
     var unknownRequest = OAuth2AuthorizationRequest.from(request)
             .additionalParameters(Map.of(NativeAccessTokenAudience.RESOURCE_PARAMETER, "urn:unknown")).build();
     var unknownGrant = OAuth2Authorization.from(authorization)
             .attribute(OAuth2AuthorizationRequest.class.getName(), unknownRequest).build();
     assertThatThrownBy(() -> generator.generate(context.authorization(unknownGrant)
             .tokenType(OAuth2TokenType.ACCESS_TOKEN).build()))
             .isInstanceOfSatisfying(org.springframework.security.oauth2.core.OAuth2AuthenticationException.class,
                     error -> assertThat(error.getError().getErrorCode()).isEqualTo("invalid_target"));
     assertThat(access.getClaims()).containsEntry("amr", List.of("pwd")).containsEntry("client_id", client.getClientId())
             .containsKeys("authorities", "roles", "verified_factors", "permissionsVersion", "tokenSecurityVersion");
 }

 @Test void refreshesIdTokensWithLegacyOrJdbcAuthenticationTimesWithoutChangingTheStoredEvidence() throws Exception {
     var time = original.originalFactors().getFirst().verifiedAt().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
     var jdbcMapper = new com.tiny.platform.core.oauth.config.jackson.JacksonConfig().authorizationMapper();
     var dateClaims = new LinkedHashMap<String, Object>();
     dateClaims.put("auth_time", Date.from(time));
     Map<String, Object> restored = jdbcMapper.readValue(jdbcMapper.writeValueAsString(dateClaims),
             new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
     var delegate = mock(OAuth2AuthorizationService.class);
     var store = new OriginalCredentialOAuth2AuthorizationService(mock(javax.sql.DataSource.class), delegate, admission, clock);
     var issuer = mock(AuthorizationServerContext.class);
     when(issuer.getIssuer()).thenReturn("https://issuer.example/tenant");
     var rsa = new RSAKeyGenerator(2048).keyID("refresh-test").generate();
     var generator = new JwtGenerator(new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsa))));
     generator.setJwtCustomizer(customizer);
     generator.setClock(clock);
     var verifier = NimbusJwtDecoder.withPublicKey(rsa.toRSAPublicKey()).build();

     for (Object storedTime : List.of(time.getEpochSecond(), Long.toString(time.getEpochSecond()),
             time.toString(), restored.get("auth_time"))) {
         var previous = new OidcIdToken("previous-signed-token", now, now.plusSeconds(300),
                 Map.of("auth_time", storedTime, "sid", "original-session", "iss", issuer.getIssuer(), "sub", "permanent-subject"));
         var stored = OAuth2Authorization.from(refreshGrant(now.plusSeconds(300)))
                 .token(previous, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, previous.getClaims()))
                 .build();
         when(delegate.findByToken("refresh", OAuth2TokenType.REFRESH_TOKEN)).thenReturn(stored);
         var loaded = store.findByToken("refresh", OAuth2TokenType.REFRESH_TOKEN);
         var priorToken = loaded.getToken(OidcIdToken.class);
         assertThat(priorToken.getToken().getTokenValue()).isEqualTo(previous.getTokenValue());
         assertThat(priorToken.getMetadata()).isEqualTo(stored.getToken(OidcIdToken.class).getMetadata());
         assertThat(priorToken.getToken().getClaims()).containsEntry("auth_time", Date.from(time));
         assertThat(stored.getToken(OidcIdToken.class).getToken().getClaims()).containsEntry("auth_time", storedTime);
         var context = DefaultOAuth2TokenContext.builder().registeredClient(client).principal(principal())
                 .authorizationServerContext(issuer).authorizedScopes(Set.of("openid")).authorization(loaded)
                 .tokenType(new OAuth2TokenType(OidcParameterNames.ID_TOKEN))
                 .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN).build();
         var refreshed = generator.generate(context);
         assertThat(refreshed.getClaims()).containsEntry("auth_time", Date.from(time)).containsEntry("sid", "original-session");
         var jwt = verifier.decode(refreshed.getTokenValue());
         assertThat(jwt.getClaimAsInstant("auth_time")).isEqualTo(time);
         assertThat(jwt.getSubject()).isEqualTo("permanent-subject");
         assertThat(com.nimbusds.jwt.SignedJWT.parse(refreshed.getTokenValue()).getPayload().toJSONObject().get("auth_time"))
                 .isInstanceOfSatisfying(Number.class, seconds -> assertThat(seconds.longValue()).isEqualTo(time.getEpochSecond()));
     }
     verify(delegate, never()).save(any());
 }

 @Test void malformedStoredIdTokenTimeRejectsRefresh() {
     var delegate = mock(OAuth2AuthorizationService.class);
     var store = new OriginalCredentialOAuth2AuthorizationService(mock(javax.sql.DataSource.class), delegate, admission, clock);
     for (Object invalidTime : List.of("invalid-date", now.toEpochMilli(), 1.5, Date.from(now.plusSeconds(60)))) {
         var idToken = new OidcIdToken("previous-signed-token", now, now.plusSeconds(300), Map.of("auth_time", invalidTime));
         var authorization = OAuth2Authorization.from(refreshGrant(now.plusSeconds(300))).token(idToken).build();
         when(delegate.findByToken("refresh", OAuth2TokenType.REFRESH_TOKEN)).thenReturn(authorization);
         assertThatThrownBy(() -> store.findByToken("refresh", OAuth2TokenType.REFRESH_TOKEN))
                 .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                         ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.INVALID_GRANT));
     }
     verify(delegate, never()).save(any());
 }

 @Test void refreshCannotReplaceAnAlreadyIssuedIdentity() {
     for (var previous : List.of(
             Map.of("iss", "https://other.example", "sub", "permanent-subject"),
             Map.of("iss", "https://issuer.example/tenant", "sub", "different-subject"))) {
         var prior = new OidcIdToken("previous-id", now, now.plusSeconds(300), new HashMap<>(previous));
         var grant = OAuth2Authorization.from(refreshGrant(now.plusSeconds(300))).token(prior).build();
         assertInvalid(context(AuthorizationGrantType.REFRESH_TOKEN, claims(now.plusSeconds(300)), grant, principal()));
     }
     var priorAccess = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "previous-access", now, now.plusSeconds(300));
     var missingClaims = OAuth2Authorization.from(refreshGrant(now.plusSeconds(300))).accessToken(priorAccess).build();
     assertInvalid(context(AuthorizationGrantType.REFRESH_TOKEN, claims(now.plusSeconds(300)), missingClaims, principal()));
 }

 @Test void platformCodeAndRefreshProduceUsableSignedTokensWithoutTenantIdentifiers() throws Exception {
     original = snapshot(null, "FACTOR_PASSWORD", "FACTOR_TOTP");
     when(users.loadUserById(7L)).thenReturn(current(7L, null, "platform-pv", "renamed-user"));
     var key = new RSAKeyGenerator(2048).keyID("test").generate();
     var encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
     var decoder = new AuthorizationServerConfig(null, null).jwtDecoder(new ImmutableJWKSet<>(new JWKSet(key)));
     for (var type : List.of(AuthorizationGrantType.AUTHORIZATION_CODE, AuthorizationGrantType.REFRESH_TOKEN)) {
         var builder = claims(now.plusSeconds(900));
         var grant = AuthorizationGrantType.REFRESH_TOKEN.equals(type) ? refreshGrant(now.plusSeconds(300)) : null;
         var encoding = context(type, builder, grant, principal());
         customizer.customize(encoding);
         var jwt = decoder.decode(encoder.encode(JwtEncoderParameters.from(encoding.getJwsHeader().build(), builder.build())).getTokenValue());
         assertThat(jwt.getHeaders()).containsEntry("typ", NativeAccessTokenAudience.JWT_TYPE);
         assertThat(jwt.getClaims()).containsEntry("activeScopeType", "PLATFORM")
                 .containsEntry("permissionsVersion", "platform-pv")
                 .containsEntry("sub", "permanent-subject").containsEntry("username", "renamed-user")
                 .containsEntry("amr", List.of("otp", "pwd"))
                 .doesNotContainKeys("activeScopeId", "activeTenantId");
         var factors = VerifiedJwtFactorClaims.decode(jwt.getClaim(JwtVerifiedFactors.CLAIM), now, jwt.getIssuedAt());
         assertThat(factors).extracting(factor -> factor.get("authority")).containsExactly("FACTOR_PASSWORD", "FACTOR_TOTP");
         assertThat(factors).allSatisfy(factor -> {
             assertThat(factor).containsEntry("realmKey", "PLATFORM");
             assertThat(VerifiedJwtFactorClaims.origin(factor.get("verificationOrigin")))
                     .isEqualTo(original.originalFactors().getFirst().verificationOrigin());
         });
     }
 }
 @Test void genericEvidenceDoesNotImplyAnyRegisteredAuthenticationMethod() {
     original = snapshot(11L, "FACTOR_EMAIL", "FACTOR_OAUTH2", "FACTOR_MFA");
     var builder = claims(now.plusSeconds(300));
     customizer.customize(context(AuthorizationGrantType.AUTHORIZATION_CODE, builder, null, principal()));
     var signed = builder.build().getClaims();
     assertThat(signed).doesNotContainKey("amr");
     assertThat((List<?>) signed.get(JwtVerifiedFactors.CLAIM)).hasSize(3);
 }
 @Test void producersUsePortableArrayListAndLinkedHashMapForOfficialJdbcJackson(){var claims=claims(now.plusSeconds(900));customizer.customize(context(AuthorizationGrantType.AUTHORIZATION_CODE,claims,null,principal()));for(String field:List.of("authorities","roles","verified_factors","amr"))assertThat(claims.build().getClaims().get(field)).isExactlyInstanceOf(ArrayList.class);var factor=((List<?>)claims.build().getClaims().get("verified_factors")).getFirst();assertThat(factor).isExactlyInstanceOf(LinkedHashMap.class);assertThat(((Map<?,?>)factor).get("verificationOrigin")).isExactlyInstanceOf(LinkedHashMap.class);}
 @Test void refreshStaysInOriginalScopeAAndRestoresCurrentScopeB(){TenantContext.setActiveTenantId(22L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(22L);TenantContext.setTenantSource("scope-b");when(users.loadUserById(7L)).thenAnswer(call->{assertThat(TenantContext.getActiveTenantId()).isEqualTo(11L);assertThat(VerifiedCredentialContext.current().kind()).isEqualTo(VerifiedCredentialContext.Kind.DELEGATION);return current(7L,11L,"current-a-pv");});var claims=claims(now.plusSeconds(1200));customizer.customize(context(AuthorizationGrantType.REFRESH_TOKEN,claims,refreshGrant(now.plusSeconds(900)),principal()));assertThat(claims.build().getClaims()).containsEntry("activeTenantId",11L).containsEntry("permissionsVersion","current-a-pv");assertThat(claims.build().getExpiresAt()).isEqualTo(now.plusSeconds(900));assertThat(TenantContext.getActiveTenantId()).isEqualTo(22L);assertThat(TenantContext.getTenantSource()).isEqualTo("scope-b");assertThat(VerifiedCredentialContext.current()).isNull();verify(admission).validateRefresh(original,now.plusSeconds(900));}
 @Test void refreshPreservesOriginalVerifiedAtCredentialGenerationAndCutoff(){var claims=claims(now.plusSeconds(1200));customizer.customize(context(AuthorizationGrantType.REFRESH_TOKEN,claims,refreshGrant(now.plusSeconds(900)),principal()));var factors=(List<?>)claims.build().getClaims().get("verified_factors");var pw=(Map<?,?>)factors.getFirst();assertThat(pw.get("verifiedAt")).isEqualTo(now.minusSeconds(20).toString());assertThat(pw.get("credentialId")).isEqualTo("71");assertThat(pw.get("credentialGeneration")).isEqualTo("3");assertThat(claims.build().getClaims().get("auth_time")).isEqualTo(now.minusSeconds(20).getEpochSecond());verify(admission,never()).acceptFresh(any(),any(),any());}
 @Test void missingOriginalPrincipalProofCannotMintNativeUserClaims(){var bare=org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("actor7",null,List.of());assertInvalid(context(AuthorizationGrantType.AUTHORIZATION_CODE,claims(now.plusSeconds(300)),null,bare));verifyNoInteractions(users);}
 @Test void missingOrInvalidRefreshOriginalGrantIsProtocolInvalidGrant(){var invalid=OAuth2Authorization.withRegisteredClient(client).id("grant-a").principalName("actor7").authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).refreshToken(new OAuth2RefreshToken("refresh",now.minusSeconds(30),now.plusSeconds(900))).attribute(Principal.class.getName(),principal()).build();assertInvalid(context(AuthorizationGrantType.REFRESH_TOKEN,claims(now.plusSeconds(900)),invalid,principal()));verifyNoInteractions(users);}
 @Test void revokedOriginalCredentialIsProtocolInvalidGrant(){when(admission.validateOriginal(any(),any())).thenThrow(new VerifiedCredentialContext.Rejected("revoked"));assertInvalid(context(AuthorizationGrantType.AUTHORIZATION_CODE,claims(now.plusSeconds(300)),null,principal()));verifyNoInteractions(users);}
 @Test void wrongCurrentActorOrScopeOrMissingPermissionsVersionRejectsIssuance(){for(var user:List.of(current(8L,11L,"pv"),current(7L,22L,"pv"),current(7L,11L,""))){when(users.loadUserById(7L)).thenReturn(user);assertInvalid(context(AuthorizationGrantType.AUTHORIZATION_CODE,claims(now.plusSeconds(300)),null,principal()));}assertThat(VerifiedCredentialContext.current()).isNull();}
 @Test void proposedExpiredTokenAndExpiredAuthorityBoundaryRejectIssuance(){assertInvalid(context(AuthorizationGrantType.AUTHORIZATION_CODE,claims(now),null,principal()));when(admission.validateOriginal(any(),any())).thenReturn(now);assertInvalid(context(AuthorizationGrantType.AUTHORIZATION_CODE,claims(now.plusSeconds(300)),null,principal()));}
 @Test void currentMaterialDeadlineFurtherCapsAccessExpiry(){when(admission.validateOriginal(any(),any())).thenReturn(now.plusSeconds(40));var claims=claims(now.plusSeconds(300));customizer.customize(context(AuthorizationGrantType.AUTHORIZATION_CODE,claims,null,principal()));assertThat(claims.build().getExpiresAt()).isEqualTo(now.plusSeconds(40));}
 @Test void serviceClientCredentialsNeverBorrowUserAuthenticationProof() {
     var claims = claims(now.plusSeconds(300)).subject("registered-service");
     customizer.customize(context(AuthorizationGrantType.CLIENT_CREDENTIALS, claims, null, null));
     verifyNoInteractions(users, admission, subjects);
     assertThat(claims.build().getClaims()).containsEntry("sub", "registered-service")
             .doesNotContainKeys("userId", "username", "verified_factors", "tokenSecurityVersion");
 }
 @Test void databaseOrAuditInfrastructureFailureRemainsInfrastructureAndRestoresContext(){TenantContext.setActiveTenantId(22L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(22L);when(users.loadUserById(7L)).thenThrow(new IllegalStateException("database unavailable"));assertThatThrownBy(()->customizer.customize(context(AuthorizationGrantType.AUTHORIZATION_CODE,claims(now.plusSeconds(300)),null,principal()))).isInstanceOf(IllegalStateException.class).hasMessage("database unavailable");assertThat(TenantContext.getActiveTenantId()).isEqualTo(22L);assertThat(VerifiedCredentialContext.current()).isNull();}
 private void assertInvalid(JwtEncodingContext context){assertThatThrownBy(()->customizer.customize(context)).isInstanceOfSatisfying(OAuth2AuthenticationException.class,error->assertThat(error.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.INVALID_GRANT));}
 private JwtClaimsSet.Builder claims(Instant exp){return JwtClaimsSet.builder().issuedAt(now).expiresAt(exp);}
 private JwtEncodingContext context(AuthorizationGrantType type,JwtClaimsSet.Builder claims,OAuth2Authorization authz,Authentication principal){var context=mock(JwtEncodingContext.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));when(context.getTokenType()).thenReturn(OAuth2TokenType.ACCESS_TOKEN);when(context.getAuthorizationGrantType()).thenReturn(type);when(context.getClaims()).thenReturn(claims);when(context.getJwsHeader()).thenReturn(JwsHeader.with(SignatureAlgorithm.RS256));when(context.getAuthorization()).thenReturn(authz);when(context.getPrincipal()).thenReturn(principal);when(context.getRegisteredClient()).thenReturn(client);var server=mock(AuthorizationServerContext.class);when(server.getIssuer()).thenReturn("https://issuer.example/tenant");when(context.getAuthorizationServerContext()).thenReturn(server);return context;}
 private MultiFactorAuthenticationToken principal(){var token=new MultiFactorAuthenticationToken("actor7",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors()));token.setOriginalAuthentication(original);return token;}
 private SecurityUser current(long id,Long tenant,String pv){return current(id,tenant,pv,"actor7");}
 private SecurityUser current(long id,Long tenant,String pv,String username){return new SecurityUser(id,tenant,username,null,List.of(new SimpleGrantedAuthority("system:user:profile:read"),new SimpleGrantedAuthority("ROLE_LEGACY"),new SimpleGrantedAuthority("FACTOR_TOTP"),new SimpleGrantedAuthority("VERIFIED_CREDENTIAL:FACTOR_TOTP")),Set.of("native-current"),true,true,true,true,pv);}
 private VerifiedCredentialContext.Snapshot snapshot(Long tenantId, String... factorAuthorities) {
     var kind = tenantId == null ? CredentialRealmProof.Kind.PLATFORM : CredentialRealmProof.Kind.TENANT;
     var origin = new CredentialRealmProof.VerificationOrigin("2", Instant.EPOCH, kind.name(), tenantId, tenantId, "5", Instant.EPOCH);
     var proofs = new ArrayList<CredentialRealmProof>();
     for (String factorAuthority : factorAuthorities) {
         proofs.add(new CredentialRealmProof(7L, 71L + proofs.size(), 3L, new CredentialRealmProof.Realm(kind, tenantId),
                 factorAuthority, now.minusSeconds(20), origin));
     }
     return new VerifiedCredentialContext.Snapshot(7L, tenantId, kind.name(), tenantId, "a".repeat(64), Instant.EPOCH,
             now.plusSeconds(300), now.plusSeconds(300), proofs, VerifiedCredentialContext.Kind.REQUEST);
 }
 private OAuth2Authorization refreshGrant(Instant until){var grant=new OriginalAuthenticationGrant("grant-a",original,now.minusSeconds(30),until);return OAuth2Authorization.withRegisteredClient(client).id("grant-a").principalName("actor7").authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).refreshToken(new OAuth2RefreshToken("refresh",now.minusSeconds(30),until)).attribute(Principal.class.getName(),principal()).attribute(OriginalAuthenticationGrantCodec.ATTRIBUTE,OriginalAuthenticationGrantCodec.encode(grant)).build();}

 @Test void refreshPreservesOriginalResourceAndRejectsSwitch() {
     var request = OAuth2AuthorizationRequest.authorizationCode()
         .authorizationUri("https://issuer.example/tenant/oauth2/authorize").clientId(client.getClientId())
         .additionalParameters(Map.of("resource", NativeAccessTokenAudience.NUMBERING)).build();
     var saved = OAuth2Authorization.from(refreshGrant(now.plusSeconds(300)))
         .attribute(OAuth2AuthorizationRequest.class.getName(), request).build();
     var builder = claims(now.plusSeconds(300));
     var refresh = context(AuthorizationGrantType.REFRESH_TOKEN, builder, saved, principal());

     customizer.customize(refresh);
     assertThat(builder.build().getAudience()).containsExactly(NativeAccessTokenAudience.NUMBERING);

     var grant = mock(org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationGrantAuthenticationToken.class);
     when(grant.getAdditionalParameters()).thenReturn(Map.of("resource", NativeAccessTokenAudience.PLATFORM));
     when(refresh.getAuthorizationGrant()).thenReturn(grant);
     assertThatThrownBy(() -> customizer.customize(refresh))
         .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
             failure -> assertThat(failure.getError().getErrorCode()).isEqualTo("invalid_target"));
 }

 @Test void jdbcAuthorizationMapperRestoresPreviouslyStoredSingletonAudience() {
     var mapper = new com.tiny.platform.core.oauth.config.jackson.JacksonConfig().authorizationMapper();
     var claims = new LinkedHashMap<String, Object>();
     claims.put("aud", List.of(NativeAccessTokenAudience.PLATFORM));
     Map<String, Object> restored = mapper.readValue(mapper.writeValueAsString(claims),
         new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
     assertThat(restored.get("aud")).isEqualTo(List.of(NativeAccessTokenAudience.PLATFORM));
 }
}
