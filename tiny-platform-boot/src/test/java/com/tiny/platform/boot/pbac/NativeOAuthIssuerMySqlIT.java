package com.tiny.platform.boot.pbac;

import com.tiny.platform.core.oauth.config.*;
import com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip;
import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore;
import org.springframework.transaction.support.TransactionTemplate;
import com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider;
import com.tiny.platform.core.oauth.config.jackson.JacksonConfig;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.security.*;import java.security.interfaces.*;import java.time.*;import java.util.*;import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.security.oauth2.server.authorization.authentication.*;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.security.oauth2.server.authorization.context.*;
import org.springframework.security.oauth2.server.authorization.settings.*;
import org.springframework.security.oauth2.server.authorization.token.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real SAS code/refresh issuers, RSA signature and JDBC persistence; current authority projection is an owned SQL test port. */
class NativeOAuthIssuerMySqlIT extends OwnedNativeIdentityCommandFixture {
 static final String ISSUER="https://owned-oauth.example",REDIRECT="https://owned-browser.example/callback";
 JdbcCredentialAuthenticationAcceptance admission;RegisteredClient client;RegisteredClientRepository clients;OAuth2AuthorizationService authorizations;OAuth2TokenGenerator<?> generator;NimbusJwtDecoder decoder;MultiFactorAuthenticationToken login;VerifiedCredentialContext.Snapshot canonical;CredentialRealmProof passwordProof;AtomicBoolean resetAfterAdmission=new AtomicBoolean();
 @BeforeEach @Override void prepare()throws Exception{
  super.prepare();
  jdbc.update("UPDATE user_auth_credential SET authentication_configuration=JSON_OBJECT('password',?) WHERE id=?",
      encoder.encode("original-password"), passwordProof().credentialId());
  requestScope.close();requestScope=null;VerifiedCredentialContext.clear();TenantContext.clear();SecurityContextHolder.clearContext();
  admission=new JdbcCredentialAuthenticationAcceptance(source,clock,ZoneOffset.UTC);
  var verifier=new JdbcCredentialRealmVerifier(source,clock,ZoneOffset.UTC,encoder::matches,3,Duration.ofMinutes(15));
  passwordProof=verifier.verifyFreshPassword(7L,new ActiveScopeCredentialAcceptance.Target("TENANT",11L,11L),"original-password",clock.instant().plusSeconds(300));
  canonical=admission.acceptFresh(List.of(passwordProof),new ActiveScopeCredentialAcceptance.Target("TENANT",11L,11L),clock.instant().plusSeconds(300));
  bind(canonical);login=new MultiFactorAuthenticationToken("owned_actor",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),canonical.originalFactors()));login.setOriginalAuthentication(canonical);login.setDetails(project());SecurityContextHolder.getContext().setAuthentication(login);
  var config=new OAuth2DataConfig();clients=config.defaultRegisteredClientRepository(jdbc);
  client=RegisteredClient.withId(UUID.randomUUID().toString()).clientId("owned-native-issuer").clientSecret("{noop}owned-test-client-secret").clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC).authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN).redirectUri(REDIRECT).scope("native.read").clientSettings(ClientSettings.builder().requireAuthorizationConsent(false).build()).tokenSettings(TokenSettings.builder().accessTokenFormat(OAuth2TokenFormat.SELF_CONTAINED).accessTokenTimeToLive(Duration.ofMinutes(30)).refreshTokenTimeToLive(Duration.ofHours(1)).reuseRefreshTokens(false).build()).build();clients.save(client);
  authorizations=config.defaultOAuth2AuthorizationService(source,clients,new JacksonConfig().authorizationMapper(),raceAdmission(),clock);
  var keyPairGenerator=KeyPairGenerator.getInstance("RSA");keyPairGenerator.initialize(2048);var pair=keyPairGenerator.generateKeyPair();var encoder=NimbusJwtEncoder.withKeyPair((RSAPublicKey)pair.getPublic(),(RSAPrivateKey)pair.getPrivate()).build();decoder=NimbusJwtDecoder.withPublicKey((RSAPublicKey)pair.getPublic()).validateType(false).build();decoder.setJwtValidator(JwtValidators.createDefaultWithValidators(new JwtIssuerValidator(ISSUER),new JwtTypeValidator(NativeAccessTokenAudience.JWT_TYPE)));
  jdbc.update("INSERT INTO oidc_subject_new_issuer(issuer_key,evidence_ref) VALUES(?,?)",ISSUER,"Dedicated new test issuer in this isolated database");
  var users=org.mockito.Mockito.mock(ScopedUserDetailsService.class);
  org.mockito.Mockito.when(users.loadUserById(7L)).thenAnswer(call->project());
  generator=new AuthorizationServerConfig(new com.tiny.platform.core.oauth.config.ClientProperties(), request -> new org.springframework.web.cors.CorsConfiguration()).tokenGenerator(encoder,new JwtTokenCustomizer(users,admission,new JdbcOidcSubjectBindings(source),clock),clock);
  var settings=AuthorizationServerSettings.builder().issuer(ISSUER).build();AuthorizationServerContextHolder.setContext(new AuthorizationServerContext(){public String getIssuer(){return ISSUER;}public AuthorizationServerSettings getAuthorizationServerSettings(){return settings;}});
 }
 @Override VerifiedCredentialContext.Snapshot issueOriginal(Long tenant, Instant until) {
  return OwnedNativeAuthenticationFixture.accountOriginalIssuer(jdbc, 7L, tenant, clock,
      Set.of("FACTOR_PASSWORD", "FACTOR_TOTP"), until);
 }
 @Override void installRoleSource(long rolePermission, OperationRegistry.Operation operation, boolean platform) {
  var scope = new PolicyModel.Scope(platform ? PolicyModel.ScopeKind.PLATFORM : PolicyModel.ScopeKind.TENANT,
      platform ? "platform" : "11");
  var capabilities = operation.fieldCapabilities();
  var fields = capabilities == null ? null : new FieldAccess.Rules(capabilities.readable(), capabilities.writable());
  var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
  tx.executeWithoutResult(status -> {
   super.installRoleSource(rolePermission, operation, platform);
   jdbc.update("""
       INSERT IGNORE INTO pbac_authorization_source_revision(source_kind,source_id,generation)
       VALUES ('ROLE_PERMISSION',?,1),('CONDITION',?,1)
       """, rolePermission, rolePermission);
   long epoch = jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1", Long.class);
   var allowed = new PolicyModel.Policy("oauth-fixture-" + operation.action().replace(':', '-'), scope,
       operation.action(), operation.resourceType(), PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of());
   JdbcSourceAuthorizationStore.activateInherited(jdbc, registry, rolePermission, scope,
       operation.action(), operation.resourceType(), List.of(allowed), UUID.randomUUID().toString(), epoch,
       LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), null, fields);
  });
 }
 @Override OperationRegistry operationRegistry() {
  return new com.tiny.platform.boot.PbacCompositionConfiguration().pbacOperationRegistry(source,
      new DataSourceTransactionManager(source));
 }
 @Override String installationChangeLog() { return "classpath:db/bootstrap/db.changelog-fresh-install.yaml"; }
 @AfterEach void clearOAuthContext(){AuthorizationServerContextHolder.resetContext();}
 @Test void actualCodeAndRotatedRefreshKeepOneOriginalGrantScopeAndProof() {
  var authorization=authorize();var issued=exchange(authorization);assertNotNull(issued.getRefreshToken());var signed=decoder.decode(issued.getAccessToken().getTokenValue());assertEquals(11L,((Number)signed.getClaim("activeTenantId")).longValue());assertEquals("TENANT",signed.getClaimAsString("activeScopeType"));assertEquals(canonical.tokenNotBefore().toString(),signed.getClaimAsString("tokenNotBefore"));assertFalse(signed.getExpiresAt().isAfter(canonical.authenticationUntil()));
  var stored=authorizations.findById(authorization.getId());var original=OriginalAuthenticationGrantCodec.decode(stored.getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE),clock.instant());assertEquals(canonical,original.originalAuthentication());assertEquals(issued.getRefreshToken().getExpiresAt(),original.originalRefreshGrantUntil());
  // A genuinely verified new scope requires a distinct authorization; the old grant stays scoped to 11.
  jdbc.update("INSERT INTO tenant(id,code,name,enabled,lifecycle_status,max_users) VALUES(12,'owned_second_scope','Owned second scope',TRUE,'ACTIVE',5)");
  jdbc.update("INSERT INTO tenant_user(tenant_id,user_id,status,joined_at,is_default) VALUES(12,7,'ACTIVE','2000-01-01',FALSE)");
  jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,revision) VALUES(7,'TENANT',12,'Owned second profile',1)");
  jdbc.update("INSERT INTO user_auth_scope_policy(credential_id,scope_type,scope_id,scope_key,is_method_enabled) VALUES(?,'TENANT',12,'TENANT:12',TRUE)",passwordProof.credentialId());
  var targetB=new ActiveScopeCredentialAcceptance.Target("TENANT",12L,12L);
  var freshB=new JdbcCredentialRealmVerifier(source,clock,ZoneOffset.UTC,encoder::matches,3,Duration.ofMinutes(15)).verifyPassword(7L,targetB,"original-password");
  var snapshotB=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcActiveScopeCredentialAcceptance(source,clock,ZoneOffset.UTC).accept(targetB,List.of(freshB)).snapshot();bind(snapshotB);
  var loginB=new MultiFactorAuthenticationToken("owned_actor",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),snapshotB.originalFactors()));loginB.setOriginalAuthentication(snapshotB);loginB.setDetails(project());login=loginB;SecurityContextHolder.getContext().setAuthentication(loginB);
  var newAuthorization=authorize();var newIssued=exchange(newAuthorization);assertNotEquals(authorization.getId(),newAuthorization.getId());assertEquals(12L,((Number)decoder.decode(newIssued.getAccessToken().getTokenValue()).getClaim("activeTenantId")).longValue());
  // Isolate refresh actor lookup with a still-valid original grant. A production rename invalidates the old security state.
  jdbc.update("UPDATE `user` SET username=? WHERE id=?", "renamed_actor", 7L);
  var refreshed=refresh(issued.getRefreshToken().getTokenValue());var rotated=decoder.decode(refreshed.getAccessToken().getTokenValue());assertEquals(11L,((Number)rotated.getClaim("activeTenantId")).longValue());assertEquals((Object)signed.getClaim("verified_factors"),(Object)rotated.getClaim("verified_factors"));assertNotEquals(issued.getRefreshToken().getTokenValue(),refreshed.getRefreshToken().getTokenValue());assertFalse(refreshed.getRefreshToken().getExpiresAt().isAfter(original.originalRefreshGrantUntil()));assertEquals(12L,TenantContext.getActiveTenantId());
  assertNotEquals("owned_actor",signed.getSubject());assertEquals(signed.getSubject(),rotated.getSubject());
  assertEquals("renamed_actor",rotated.getClaimAsString("username"));assertEquals(7L,((Number)rotated.getClaim("userId")).longValue());
  var next=OriginalAuthenticationGrantCodec.decode(authorizations.findById(authorization.getId()).getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE),clock.instant());assertEquals(original,next);
  assertThrows(OAuth2AuthenticationException.class,()->refresh(issued.getRefreshToken().getTokenValue()));
 }
 @Test void formalRenameRevokesRefreshAndKeepsIssuerSubjectAndConsent() {
  var consents = new StableOAuth2AuthorizationConsentService(jdbc, new JacksonConfig().authorizationMapper(), admission,
      new DataSourceTransactionManager(source), clock);
  consents.save(OAuth2AuthorizationConsent.withId(client.getId(), login.getName()).scope("native.read").build());
  var issued = exchange(authorize());
  var refreshedBeforeRename = refresh(issued.getRefreshToken().getTokenValue());
  var before = decoder.decode(refreshedBeforeRename.getAccessToken().getTokenValue());
  assertNotEquals(issued.getRefreshToken().getTokenValue(), refreshedBeforeRename.getRefreshToken().getTokenValue());

  original(null);
  var riskFacts = new NativeOriginalAuthenticationRiskProvider(AuthenticationFreshnessPolicy.defaults(),
      new JdbcOriginalCredentialTransactionFence(source, clock, ZoneOffset.UTC), clock);
  try (var risk = TrustedRiskFactsPip.bind(riskFacts)) {
   var current = commands.readGlobalIdentity(7L);
   var previous = current.definition();
   var renamed = commands.updateGlobalIdentity(new NativeIdentityCommands.GlobalUpdate(UUID.randomUUID(), 7L,
       current.revision(), new NativeIdentityCommands.Definition("renamed_actor", previous.userCode(),
           previous.enabled(), previous.accountNonExpired(), previous.accountNonLocked(), previous.credentialsNonExpired())));
   assertEquals("renamed_actor", renamed.definition().username());
  }
  var revoked = assertThrows(OAuth2AuthenticationException.class,
      () -> refresh(refreshedBeforeRename.getRefreshToken().getTokenValue()));
  assertEquals("invalid_grant", revoked.getError().getErrorCode());

  requestScope.close();
  requestScope = null;
  TenantContext.clear();
  SecurityContextHolder.clearContext();
  var target = new ActiveScopeCredentialAcceptance.Target("TENANT", 11L, 11L);
  var verifier = new JdbcCredentialRealmVerifier(source, clock, ZoneOffset.UTC, encoder::matches, 3, Duration.ofMinutes(15));
  var until = clock.instant().plusSeconds(300);
  var verified = verifier.verifyFreshPassword(7L, target, "original-password", until);
  var fresh = admission.acceptFresh(List.of(verified), target, until);
  bind(fresh);
  login = new MultiFactorAuthenticationToken("renamed_actor", null,
      MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
      Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),
      AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(), fresh.originalFactors()));
  login.setOriginalAuthentication(fresh);
  login.setDetails(project());
  SecurityContextHolder.getContext().setAuthentication(login);

  var consent = consents.findById(client.getId(), login.getName());
  assertNotNull(consent);
  assertEquals("renamed_actor", consent.getPrincipalName());
  assertEquals(Set.of("native.read"), consent.getScopes());
  assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM oauth2_issuer_subject_consent WHERE registered_client_id=?",
      Integer.class, client.getId()));
  var after = decoder.decode(exchange(authorize()).getAccessToken().getTokenValue());
  assertEquals(before.getSubject(), after.getSubject());
  assertEquals("renamed_actor", after.getClaimAsString("username"));
 }
 @Test void resetBetweenAdmissionAndPersistenceCannotCreateGrant() {
  var candidate=authorization();resetAfterAdmission.set(true);var rejected=assertThrows(OAuth2AuthenticationException.class,()->authorizations.save(candidate));assertEquals("invalid_grant",rejected.getError().getErrorCode());assertNull(authorizations.findById(candidate.getId()));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM oauth2_authorization WHERE id=?",Integer.class,candidate.getId()));
 }
 @Test void withdrawnOriginalMaterialCannotIssueRefreshOrChangeSavedGrant() {
  var authorization=authorize();var issued=exchange(authorization);var before=OriginalAuthenticationGrantCodec.decode(authorizations.findById(authorization.getId()).getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE),clock.instant());jdbc.update("UPDATE user_auth_credential SET credential_generation=credential_generation+1 WHERE id=?",passwordProof.credentialId());var rejected=assertThrows(OAuth2AuthenticationException.class,()->refresh(issued.getRefreshToken().getTokenValue()));assertEquals("invalid_grant",rejected.getError().getErrorCode());assertEquals(before,OriginalAuthenticationGrantCodec.decode(authorizations.findById(authorization.getId()).getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE),clock.instant()));
 }
 private OAuth2Authorization authorize(){var authorization=authorization();authorizations.save(authorization);return authorizations.findById(authorization.getId());}
 private OAuth2Authorization authorization(){var request=OAuth2AuthorizationRequest.authorizationCode().clientId(client.getClientId()).authorizationUri(ISSUER+"/oauth2/authorize").redirectUri(REDIRECT).scopes(Set.of("native.read")).state(UUID.randomUUID().toString()).build();var code=new OAuth2AuthorizationCode(UUID.randomUUID().toString(),clock.instant(),clock.instant().plusSeconds(120));return OAuth2Authorization.withRegisteredClient(client).principalName(login.getName()).authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizedScopes(Set.of("native.read")).attribute(java.security.Principal.class.getName(),login).attribute(OAuth2AuthorizationRequest.class.getName(),request).token(code).build();}
 private OAuth2ClientAuthenticationToken clientAuthentication(){return new OAuth2ClientAuthenticationToken(client,ClientAuthenticationMethod.CLIENT_SECRET_BASIC,null);}
 private OAuth2AccessTokenAuthenticationToken exchange(OAuth2Authorization authorization){return (OAuth2AccessTokenAuthenticationToken)new OAuth2AuthorizationCodeAuthenticationProvider(authorizations,generator).authenticate(new OAuth2AuthorizationCodeAuthenticationToken(authorization.getToken(OAuth2AuthorizationCode.class).getToken().getTokenValue(),clientAuthentication(),REDIRECT,Map.of()));}
 private OAuth2AccessTokenAuthenticationToken refresh(String token){return (OAuth2AccessTokenAuthenticationToken)new OAuth2RefreshTokenAuthenticationProvider(authorizations,generator).authenticate(new OAuth2RefreshTokenAuthenticationToken(token,clientAuthentication(),Set.of("native.read"),Map.of()));}
 private void bind(VerifiedCredentialContext.Snapshot value){if(requestScope!=null)requestScope.close();requestScope=VerifiedCredentialContext.bind(value);TenantContext.setActiveTenantId(value.tenantId());TenantContext.setActiveScopeType(value.scopeType());TenantContext.setActiveScopeId(value.scopeId());}
 private SecurityUser project(){Long tenant=TenantContext.getActiveTenantId();String scope=TenantContext.getActiveScopeType();Long scopeId=TenantContext.getActiveScopeId();if(!"TENANT".equals(scope)||tenant==null||!tenant.equals(scopeId))throw new IllegalStateException("Exact owned projection scope required");if(jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_profile WHERE user_id=7 AND scope_key=?",Integer.class,"TENANT:"+tenant)!=1)throw new IllegalStateException("Owned profile missing");var actions=jdbc.queryForList("SELECT DISTINCT p.permission_code FROM role_assignment a JOIN role_permission rp ON rp.role_id=a.role_id JOIN permission p ON p.id=rp.permission_id WHERE a.principal_type='USER' AND a.principal_id=7 AND a.status='ACTIVE' AND a.tenant_id=? AND rp.tenant_id=? AND p.tenant_id=? AND p.enabled=TRUE ORDER BY p.permission_code",String.class,tenant,tenant,tenant);var authorities=actions.stream().map(org.springframework.security.core.authority.SimpleGrantedAuthority::new).toList();return new SecurityUser(7L,tenant,jdbc.queryForObject("SELECT username FROM `user` WHERE id=7",String.class),null,authorities,Set.of("owned-native-role"),true,true,true,true,"owned-projection-"+Integer.toHexString(actions.hashCode()));}
 private CredentialAuthenticationAcceptance raceAdmission(){return new CredentialAuthenticationAcceptance(){public VerifiedCredentialContext.Snapshot acceptFresh(List<CredentialRealmProof> factors,ActiveScopeCredentialAcceptance.Target target,Instant until){return admission.acceptFresh(factors,target,until);}public Instant validateOriginal(List<CredentialRealmProof> factors,VerifiedCredentialContext.Snapshot original){var until=admission.validateOriginal(factors,original);if(resetAfterAdmission.compareAndSet(true,false))jdbc.update("UPDATE user_token_security_state SET token_version=token_version+1,token_not_before=? WHERE user_id=7 AND scope_type='TENANT' AND normalized_tenant_id=11",LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));return until;}public Instant validateRefresh(VerifiedCredentialContext.Snapshot original,Instant until){return admission.validateRefresh(original,until);}public Instant lockOriginalWithinTransaction(VerifiedCredentialContext.Snapshot held){return admission.lockOriginalWithinTransaction(held);}};}
}
