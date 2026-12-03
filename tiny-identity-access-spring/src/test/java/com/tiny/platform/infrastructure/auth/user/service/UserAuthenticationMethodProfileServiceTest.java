package com.tiny.platform.infrastructure.auth.user.service;
import com.tiny.platform.infrastructure.auth.user.domain.*;
import com.tiny.platform.infrastructure.auth.user.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
class UserAuthenticationMethodProfileServiceTest{
 @Test void accountPasswordIgnoresScopePoliciesAndUsesSameMaterial(){
  var policies=mock(UserAuthScopePolicyRepository.class);var materials=mock(UserAuthCredentialRepository.class);var global=material("GLOBAL",2L);
  when(materials.findByUserIdAndAuthenticationProviderAndAuthenticationTypeAndRealmKey(7L,"LOCAL","PASSWORD","GLOBAL")).thenReturn(Optional.of(global));
  var service=new UserAuthenticationMethodProfileService(policies,materials);
  for(String scope:List.of("PLATFORM","TENANT")){
   var result=service.findEffectiveMethodProfile(7L,scope,scope.equals("TENANT")?9L:null,"LOCAL","PASSWORD").orElseThrow();
   assertThat(result.storageRecord().getCredentialId()).isEqualTo(2L);assertThat(result.storageRecord().getCredentialRealm().key()).isEqualTo("GLOBAL");assertThat(result.isMethodEnabled()).isTrue();
  }
 }
 @Test void scopedPasswordIsNeverSelectedAsFallback(){
  var policies=mock(UserAuthScopePolicyRepository.class);var materials=mock(UserAuthCredentialRepository.class);var scoped=material("TENANT:9",1L);
  when(materials.selectNativeRealmRows(7L,"TENANT:9")).thenReturn(List.of(scoped));when(policies.findByUserIdAndScopeKey(7L,"TENANT:9")).thenReturn(List.of(policy(scoped,true)));
  assertThat(new UserAuthenticationMethodProfileService(policies,materials).findEffectiveMethodProfile(7L,"TENANT",9L,"LOCAL","PASSWORD")).isEmpty();
 }
 @Test void nonCanonicalScopeNeverDefaultsOrUsesAdministrativeRelationships(){
  var policies=mock(UserAuthScopePolicyRepository.class);var materials=mock(UserAuthCredentialRepository.class);var service=new UserAuthenticationMethodProfileService(policies,materials);
  for(String scope:new String[]{null,"ORG","DEPT","tenant"," TENANT"})assertThatThrownBy(()->service.loadEnabledMethodProfiles(7L,scope,9L)).isInstanceOf(IllegalArgumentException.class);
  assertThatThrownBy(()->service.loadEnabledMethodProfiles(7L,"PLATFORM",9L)).isInstanceOf(IllegalArgumentException.class);verifyNoInteractions(policies,materials);
 }
 @Test void exactRealmWithoutAnyExplicitPolicyIsNotActive(){
  var policies=mock(UserAuthScopePolicyRepository.class);var materials=mock(UserAuthCredentialRepository.class);when(materials.selectNativeRealmRows(7L,"TENANT:9")).thenReturn(List.of(material("TENANT:9",1L)));when(policies.findByUserIdAndScopeKey(7L,"TENANT:9")).thenReturn(List.of());
  assertThat(new UserAuthenticationMethodProfileService(policies,materials).loadEnabledMethodProfiles(7L,"TENANT",9L)).isEmpty();
 }
@Test void sameAccountTotpIsAvailableWithoutTenantOrPlatformMethodPolicies(){
 var policies=mock(UserAuthScopePolicyRepository.class);var materials=mock(UserAuthCredentialRepository.class);
 var totp=material("GLOBAL",3L);totp.setAuthenticationType("TOTP");totp.setAuthenticationConfiguration(Map.of("activated",true));
 when(materials.findByUserIdAndAuthenticationProviderAndAuthenticationTypeAndRealmKey(7L,"LOCAL","TOTP","GLOBAL")).thenReturn(Optional.of(totp));
 var service=new UserAuthenticationMethodProfileService(policies,materials);
 var platform=service.findEffectiveMethodProfile(7L,"PLATFORM",null,"LOCAL","TOTP").orElseThrow();
 var tenant=service.findEffectiveMethodProfile(7L,"TENANT",9L,"LOCAL","TOTP").orElseThrow();
 assertThat(platform.storageRecord().getCredentialId()).isEqualTo(tenant.storageRecord().getCredentialId()).isEqualTo(3L);
 assertThat(platform.isMethodEnabled()).isTrue();assertThat(tenant.isMethodEnabled()).isTrue();
 assertThat(platform.storageRecord().getCredentialRealm().key()).isEqualTo("GLOBAL");
}
 private static UserAuthCredential material(String realm,Long id){var c=new UserAuthCredential();c.setId(id);c.setUserId(7L);c.setAuthenticationProvider("LOCAL");c.setAuthenticationType("PASSWORD");c.setAuthenticationConfiguration(Map.of("password","fixture-only-redacted-material"));c.setCredentialGeneration(1L);c.setRealmType(realm.startsWith("TENANT:")?"TENANT":realm);c.setRealmScopeId(realm.startsWith("TENANT:")?Long.parseLong(realm.substring(7)):null);ReflectionTestUtils.setField(c,"realmKey",realm);return c;}
 private static UserAuthScopePolicy policy(UserAuthCredential c,boolean enabled){var p=new UserAuthScopePolicy();p.setCredential(c);p.setScopeType("TENANT");p.setScopeId(9L);p.setScopeKey("TENANT:9");p.setIsMethodEnabled(enabled);p.setIsPrimaryMethod(true);p.setAuthenticationPriority(0);return p;}
}
