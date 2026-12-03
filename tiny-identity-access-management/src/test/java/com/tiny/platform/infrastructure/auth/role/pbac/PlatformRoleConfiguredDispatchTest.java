package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Actual delta dispatch with controlled source/JDBC ports; no database or account mutations. */
class PlatformRoleConfiguredDispatchTest {
    private static final Instant NOW=Instant.parse("2026-11-09T00:00:00Z");
    @ParameterizedTest @CsvSource({"false,grant,grant","true,grant,grant","false,revoke,revoke","true,revoke,revoke","false,mixed,grant","true,mixed,grant","false,mixed,revoke","true,mixed,revoke"})
    @SuppressWarnings("unchecked")
    void eachServerSelectedBranchUsesConfiguredActionAndDenialNeverCallsMutation(boolean precheck,String deltaKind,String deniedVerb) {
        var original=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var points=List.of("platform-user.roles.change","role-delegation.grant","role-delegation.revoke");
        var operations=points.stream().map(p->{var old=original.requireExecutionPoint(p);return new OperationRegistry.Operation(
            "customer:governance:"+p.replace('.','-'),old.resourceType(),old.executionPoints(),old.attributeSchema(),old.fieldCapabilities());}).toList();
        var registry=new OperationRegistry(operations);var jdbc=mock(JdbcTemplate.class);var sources=mock(JdbcPlatformRoleGrantFence.class);
        var releases=mock(JdbcPolicyReleaseStore.class);var release=new PolicyRelease(17,List.of(),List.of());
        when(releases.readActiveForExecution()).thenReturn(release);
        var tx=mock(TransactionTemplate.class);doAnswer(i->{TransactionSynchronizationManager.setActualTransactionActive(true);try{i.<Consumer<TransactionStatus>>getArgument(0).accept(mock(TransactionStatus.class));return null;}finally{TransactionSynchronizationManager.setActualTransactionActive(false);}}).when(tx).executeWithoutResult(any());
        var sourceActions=new ArrayList<String>();
        doAnswer(i->{sourceActions.add(i.getArgument(1));return i.<Function<JdbcPlatformRoleGrantFence.Sources,Object>>getArgument(2).apply(new JdbcPlatformRoleGrantFence.Sources(List.of(),NOW,NOW.plusSeconds(600)));})
            .when(sources).execute(anyLong(),anyString(),any());
        when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(i->{String sql=i.getArgument(0);
            if(sql.contains("JOIN platform_user_profile"))return List.of(Map.<String,Object>of("status","ACTIVE","enabled",1,"account_non_expired",1,"account_non_locked",1,"credentials_non_expired",1));
            if(sql.contains("FROM role WHERE")){var role=new HashMap<String,Object>();role.put("tenant_id",null);role.put("role_level","PLATFORM");role.put("enabled",1);role.put("approval_mode","NONE");return List.of(role);}
            return List.of();
        });
        var service=new JdbcPlatformRoleChanges(mock(DataSource.class),mock(PlatformTransactionManager.class),releases,registry,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),a->{},m->fail("Denied branch must not emit mutation"));
        ReflectionTestUtils.setField(service,"jdbc",jdbc);ReflectionTestUtils.setField(service,"sources",sources);ReflectionTestUtils.setField(service,"transaction",tx);
        var executed=new ArrayList<String>();var write=new AtomicBoolean();
        try(var actors=mockStatic(CurrentActorResolver.class);var tenants=mockStatic(TenantContext.class);
            var peps=mockConstruction(PbacExecutionService.class,(pep,construction)->{
                var snapshots=(PbacExecutionService.SnapshotSource)construction.arguments().get(1);
                when(pep.execute(any(),any())).thenAnswer(i->{var invocation=i.<PbacExecutionService.Invocation>getArgument(0);executed.add(invocation.executionPoint());
                    var snapshot=snapshots.load(invocation);assertEquals(registry.requireExecutionPoint(invocation.executionPoint()).action(),snapshot.request().action());
                    assertEquals(snapshot.request().action(),sourceActions.getLast());
                    if(invocation.executionPoint().equals("role-delegation."+deniedVerb))throw new AccessDeniedException("Fixture selected branch denied");
                    return i.<Supplier<Object>>getArgument(1).get();
                });
            })) {
            actors.when(()->CurrentActorResolver.resolveUserId(any())).thenReturn(1L);actors.when(()->CurrentActorResolver.resolveActiveTenantId(any())).thenReturn(null);
            tenants.when(TenantContext::getActiveScopeType).thenReturn("PLATFORM");tenants.when(TenantContext::getActiveTenantId).thenReturn(null);tenants.when(TenantContext::getActiveScopeId).thenReturn(null);
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("fixture","unused",List.of()));TransactionSynchronizationManager.initSynchronization();
            var delta=new PlatformRoleDelta("revoke".equals(deltaKind)?List.of():List.of(9L),"grant".equals(deltaKind)?List.of():List.of(10L));
            var error=assertThrows(AccessDeniedException.class,()->service.execute(42,delta,precheck,t->write.set(true)));
            assertEquals("Fixture selected branch denied",error.getMessage());assertFalse(write.get());
            assertEquals(precheck?"platform-user.roles.precheck":"platform-user.roles.change",executed.getFirst());assertEquals("role-delegation."+deniedVerb,executed.getLast());
            if("revoke".equals(deltaKind))assertFalse(executed.contains("role-delegation.grant"));
            if("mixed".equals(deltaKind)&&"revoke".equals(deniedVerb))assertEquals(List.of(executed.getFirst(),"role-delegation.grant","role-delegation.revoke"),executed);
            verify(jdbc,never()).update(anyString(),any(Object[].class));
        }finally{TransactionSynchronizationManager.clear();SecurityContextHolder.clearContext();}
    }
}
