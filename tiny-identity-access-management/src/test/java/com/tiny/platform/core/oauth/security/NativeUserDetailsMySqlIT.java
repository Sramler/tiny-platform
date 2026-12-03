package com.tiny.platform.core.oauth.security;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.role.domain.Role;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
/** Real owned MySQL read contract; minimal tables are diagnostic fixtures, not migration/startup evidence. */
class NativeUserDetailsMySqlIT {
 JdbcTemplate admin,jdbc;String database;UserDetailsServiceImpl service;AuthUserResolutionService resolver;PermissionVersionService versions;SecurityUserAuthorityService authorities;User user;Role role;
 @BeforeEach void setup(){
  String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
  String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/",options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";String name=env("DB_USER","root");
  admin=new JdbcTemplate(new DriverManagerDataSource(base+options,name,password));database="tp_pbac_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");
  var source=new DriverManagerDataSource(base+database+options,name,password);jdbc=new JdbcTemplate(source);
  jdbc.execute("CREATE TABLE user_scope_profile(user_id BIGINT NOT NULL,scope_key VARCHAR(100) NOT NULL,UNIQUE(user_id,scope_key))");
  jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(20),expires_at DATETIME(6))");
  jdbc.execute("CREATE TABLE tenant_user(id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(20),joined_at DATETIME(6),left_at DATETIME(6))");
  jdbc.execute("CREATE TABLE platform_user_profile(user_id BIGINT UNIQUE,status VARCHAR(20))");
  jdbc.update("INSERT INTO tenant VALUES(2,TRUE,'ACTIVE',NULL)");jdbc.update("INSERT INTO tenant_user VALUES(9,7,2,'ACTIVE',UTC_TIMESTAMP(6)-INTERVAL 1 DAY,NULL)");jdbc.update("INSERT INTO user_scope_profile VALUES(7,'TENANT:2')");
  resolver=mock(AuthUserResolutionService.class);versions=mock(PermissionVersionService.class);authorities=mock(SecurityUserAuthorityService.class);
  user=new User();user.setId(7L);user.setUsername("alice");user.setEnabled(true);user.setAccountNonExpired(true);user.setAccountNonLocked(true);user.setCredentialsNonExpired(true);user.setNickname("shared private name");user.setEmail("shared@example.invalid");
  role=new Role();role.setId(11L);role.setCode("native-operator");when(resolver.resolveUserInActiveTenant("alice",2L)).thenReturn(Optional.of(new AuthResolvedUser(user,2L,Set.of(role))));
  when(resolver.resolveUserInScope("alice",null,"PLATFORM")).thenReturn(Optional.of(new AuthResolvedUser(user,null,Set.of(role))));
  doReturn(List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("system:self:profile:read"))).when(authorities).buildAuthorities(anyLong(),nullable(Long.class),anyString(),nullable(Long.class),anySet());
  when(versions.resolvePermissionsVersion(anyLong(),nullable(Long.class),anyString(),nullable(Long.class))).thenReturn("current-version");
  service=new UserDetailsServiceImpl(resolver,versions,authorities,source,java.time.Clock.systemUTC(),"UTC");TenantContext.setActiveTenantId(2L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(2L);
 }
 @AfterEach void cleanup(){TenantContext.clear();org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();if(admin!=null&&database!=null)admin.execute("DROP DATABASE `"+database+"`");}
 @Test void reloadReturnsOneExactScopeAuthoritySnapshotWithoutMaterialOrLoginMutation(){var result=(SecurityUser)service.loadUserByUsername("alice");assertEquals(7L,result.getUserId());assertEquals(2L,result.getActiveTenantId());assertNull(result.getPassword());assertEquals(Set.of("native-operator"),result.getRoleCodes());assertEquals("current-version",result.getPermissionsVersion());assertEquals(List.of("system:self:profile:read"),result.getAuthorities().stream().map(a->a.getAuthority()).toList());assertNull(user.getLastLoginAt());verify(versions).resolvePermissionsVersion(7L,2L,"TENANT",2L);}
 @Test void missingExactProfileDoesNotUseSharedIdentity(){jdbc.update("DELETE FROM user_scope_profile");assertThrows(UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));verifyNoInteractions(authorities,versions);}
 @Test void membershipStatusAndTimeAndTenantLifecycleAreEnforced(){for(String mutation:List.of("UPDATE tenant_user SET status='SUSPENDED'","UPDATE tenant_user SET status='ACTIVE',joined_at=UTC_TIMESTAMP(6)+INTERVAL 1 DAY","UPDATE tenant_user SET joined_at=UTC_TIMESTAMP(6)-INTERVAL 1 DAY,left_at=UTC_TIMESTAMP(6)-INTERVAL 1 SECOND","UPDATE tenant_user SET left_at=NULL;")){if(mutation.endsWith(";"))continue;jdbc.update(mutation);assertThrows(UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));}jdbc.update("UPDATE tenant_user SET left_at=NULL");jdbc.update("UPDATE tenant SET lifecycle_status='SUSPENDED'");assertThrows(UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));}
 @Test void platformRequiresExactProfileAndActiveNativePlatformIdentity(){TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeId(null);assertThrows(UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));jdbc.update("INSERT INTO user_scope_profile VALUES(7,'PLATFORM')");assertThrows(UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));jdbc.update("INSERT INTO platform_user_profile VALUES(7,'ACTIVE')");var result=(SecurityUser)service.loadUserByUsername("alice");assertNull(result.getActiveTenantId());assertNull(result.getPassword());verify(versions).resolvePermissionsVersion(7L,null,"PLATFORM",null);jdbc.update("UPDATE platform_user_profile SET status='SUSPENDED'");assertThrows(UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));}
 @Test void mismatchedResolvedMembershipOrMissingVersionFailClosed(){when(resolver.resolveUserInActiveTenant("alice",2L)).thenReturn(Optional.of(new AuthResolvedUser(user,3L,Set.of(role))));assertThrows(UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));when(resolver.resolveUserInActiveTenant("alice",2L)).thenReturn(Optional.of(new AuthResolvedUser(user,2L,Set.of(role))));when(versions.resolvePermissionsVersion(7L,2L,"TENANT",2L)).thenReturn(null);assertThrows(UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));}
 @Test void storedBusinessZoneControlsExactMembershipAndTenantExpiryBoundary(){var instant=java.time.Instant.parse("2026-10-08T10:00:00Z");var clock=java.time.Clock.fixed(instant,java.time.ZoneOffset.UTC);var zone=java.time.ZoneId.of("Asia/Shanghai");service=new UserDetailsServiceImpl(resolver,versions,authorities,jdbc.getDataSource(),clock,zone.getId());var now=java.time.LocalDateTime.ofInstant(instant,zone);jdbc.update("UPDATE tenant_user SET joined_at=?,left_at=?",now.minusSeconds(1),now.plusSeconds(1));jdbc.update("UPDATE tenant SET expires_at=?",now.plusSeconds(1));assertEquals(7L,((SecurityUser)service.loadUserByUsername("alice")).getUserId());jdbc.update("UPDATE tenant SET expires_at=?",now.minusSeconds(1));assertThrows(UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));jdbc.update("UPDATE tenant SET expires_at=?",now.plusSeconds(1));jdbc.update("UPDATE tenant_user SET left_at=?",now);assertThrows(UsernameNotFoundException.class,()->service.loadUserByUsername("alice"));}
 private static String env(String key,String fallback){String value=System.getenv(key);return value==null||value.isBlank()?fallback:value;}
}
