package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class NativeDemoSourceRejectionTest {
 @Test void onlyTypedSourceRejectionsBecomeAccessDeniedAndNeverExecuteBusinessCallback(){
  for(var failure:List.of(new JdbcPlatformRoleGrantFence.SourceRejected("No current platform authority source"),new JdbcTenantRoleGrantFence.SourceRejected("No current tenant authority source"))) {
   var actual=attempt(failure);
   assertInstanceOf(AccessDeniedException.class,actual);assertSame(failure,actual.getCause());
  }
 }
 @Test void infrastructureFailureIsNotMisreportedAsMissingPermission(){var failure=new IllegalStateException("Database unavailable");assertSame(failure,attempt(failure));}
 private RuntimeException attempt(RuntimeException failure){
  var now=Instant.parse("2026-10-31T00:00:00Z");var manager=mock(PlatformTransactionManager.class);when(manager.getTransaction(any())).thenThrow(failure);
  var source=mock(DataSource.class);var user=mock(SecurityUser.class);when(user.getUserId()).thenReturn(1481L);
  var auth=mock(Authentication.class);when(auth.isAuthenticated()).thenReturn(true);when(auth.getPrincipal()).thenReturn(user);
  SecurityContextHolder.getContext().setAuthentication(auth);TenantContext.setActiveScopeType("PLATFORM");
  var proof=new CredentialRealmProof(1481,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now.minusSeconds(60),new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));
  var snapshot=new VerifiedCredentialContext.Snapshot(1481,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,now.plusSeconds(1800),now.plusSeconds(1800),List.of(proof),VerifiedCredentialContext.Kind.REQUEST);
  var registry=mock(OperationRegistry.class);var create=mock(OperationRegistry.Operation.class);when(create.action()).thenReturn("platform:demo-usage:create");when(registry.requireExecutionPoints(Set.of("demo.usage.native.platform.create","demo.usage.native.platform.create.commit","demo.usage.native.platform.create.prepare"))).thenReturn(create);
  var authority=new NativeDemoUsageAuthority(AuthenticationFreshnessPolicy.defaults(),source,manager,mock(JdbcPolicyReleaseStore.class),registry,Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC,ignored->{},(r,u)->u);
  var calls=new AtomicInteger();
  try(var binding=VerifiedCredentialContext.bind(snapshot)){
   var result=assertThrows(RuntimeException.class,()->authority.execute(Set.of("create"),context->calls.incrementAndGet()));assertEquals(0,calls.get());verifyNoInteractions(source);return result;
  }finally{SecurityContextHolder.clearContext();TenantContext.clear();}
 }
}
