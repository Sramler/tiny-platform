package com.tiny.platform.core.oauth.security;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class UserDetailsServiceImplTest {
 @AfterEach void clear(){com.tiny.platform.core.oauth.tenant.TenantContext.clear();org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();}
 @Test void dependenciesAreMandatoryAndNoCredentialLookupCanBeInstalled(){
  var resolver=mock(AuthUserResolutionService.class);var version=mock(PermissionVersionService.class);var roles=mock(SecurityUserAuthorityService.class);var data=mock(javax.sql.DataSource.class);
  assertThrows(NullPointerException.class,()->new UserDetailsServiceImpl(null,version,roles,data,java.time.Clock.systemUTC(),"UTC"));
  assertThrows(NullPointerException.class,()->new UserDetailsServiceImpl(resolver,null,roles,data,java.time.Clock.systemUTC(),"UTC"));
  assertThrows(NullPointerException.class,()->new UserDetailsServiceImpl(resolver,version,null,data,java.time.Clock.systemUTC(),"UTC"));
  assertThrows(NullPointerException.class,()->new UserDetailsServiceImpl(resolver,version,roles,null,java.time.Clock.systemUTC(),"UTC"));
  assertEquals(1,UserDetailsServiceImpl.class.getConstructors().length);
 }
 @Test void missingOrMismatchedNativeScopeRejectsBeforeIdentityOrDatabase(){
  var resolver=mock(AuthUserResolutionService.class);var version=mock(PermissionVersionService.class);var roles=mock(SecurityUserAuthorityService.class);var data=mock(javax.sql.DataSource.class);
  var service=new UserDetailsServiceImpl(resolver,version,roles,data,java.time.Clock.systemUTC(),"UTC");
  assertThrows(org.springframework.security.core.userdetails.UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));
  assertThrows(org.springframework.security.core.userdetails.UsernameNotFoundException.class,()->service.loadUserById(7L));
  com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType("TENANT");com.tiny.platform.core.oauth.tenant.TenantContext.setActiveTenantId(2L);com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeId(3L);
  assertThrows(org.springframework.security.core.userdetails.UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));
  assertThrows(org.springframework.security.core.userdetails.UsernameNotFoundException.class,()->service.loadUserById(7L));
  verifyNoInteractions(resolver,version,roles,data);
 }
}
