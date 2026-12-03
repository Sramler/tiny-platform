package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.*;
import com.tiny.platform.identityaccess.application.service.RoleConstraintService;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Runs both public command paths with controlled persistence/source ports, without changing local accounts. */
class TenantRoleRevocationApprovalTest {
    private static final Instant NOW=Instant.parse("2026-10-30T00:00:00Z");
    @ParameterizedTest @ValueSource(booleans={false,true})
    void approvalRolePureRevokeReachesIndependentAuthorizationAndDeletes(boolean userCentric) { run(userCentric,false,false); }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void deniedRevokeNeverWrites(boolean userCentric) { run(userCentric,false,true); }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void mixedAdditionCannotBypassApprovalOrPartiallyRevoke(boolean userCentric) { run(userCentric,true,false); }

    @ParameterizedTest @CsvSource({"false,false,grant","true,false,grant","false,true,grant","true,true,grant","false,true,revoke","true,true,revoke"})
    void nonApprovalDeltaDispatchesOnlySelectedIndependentChecksAndDenialIsAtomic(boolean userCentric,boolean mixed,String deniedVerb) {
        runDelta(userCentric,mixed,false,"NONE",deniedVerb,true);
    }

    private void run(boolean userCentric,boolean mixed,boolean denyRevoke) {
        runDelta(userCentric,mixed,denyRevoke,"ONE_STEP",denyRevoke?"revoke":null,false);
    }
    @SuppressWarnings("unchecked")
    private void runDelta(boolean userCentric,boolean mixed,boolean denyRevoke,String approvalMode,String deniedVerb,boolean additions) {
        var jdbc=mock(JdbcTemplate.class);var sources=mock(JdbcTenantRoleGrantFence.class);
        var releases=mock(JdbcPolicyReleaseStore.class);var release=mock(PolicyRelease.class);
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();var bundle=new PolicyBundle(14,List.of(),registry,Set.of(),List.of());
        when(releases.readActiveForExecution()).thenReturn(release);
        when(release.compile(eq(registry),anySet())).thenReturn(bundle);
        when(release.epoch()).thenReturn(14L);
        var tx=mock(TransactionTemplate.class);
        doAnswer(i->{i.<Consumer<TransactionStatus>>getArgument(0).accept(mock(TransactionStatus.class));return null;}).when(tx).executeWithoutResult(any());
        doAnswer(i->i.<Function<JdbcTenantRoleGrantFence.Sources,Object>>getArgument(3).apply(new JdbcTenantRoleGrantFence.Sources(List.of(),NOW,NOW.plusSeconds(600))))
            .when(sources).execute(anyLong(),anyLong(),anyString(),any());
        var role=Map.<String,Object>of("id",9L,"enabled",1,"builtin",0,"risk_level","HIGH","approval_mode",approvalMode);
        var person=Map.<String,Object>of("username","fixture-user","enabled",1,"status","ACTIVE","joined_at",LocalDateTime.ofInstant(NOW.minusSeconds(60),ZoneOffset.UTC));
        var assignment=Map.<String,Object>of("id",99L,"role_id",9L,"principal_id",42L,"status","ACTIVE");
        when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(i->{String sql=i.getArgument(0);
            if(sql.contains("FROM role WHERE"))return List.of(role);
            if(sql.contains("FROM `user` u JOIN"))return List.of(person);
            if(sql.contains("FROM role_assignment"))return List.of(assignment);
            return List.of();
        });
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        var commands=new ArrayList<String>();
        try(var actors=mockStatic(CurrentActorResolver.class);var tenants=mockStatic(TenantContext.class);
            var peps=mockConstruction(PbacExecutionService.class,(pep,context)->{
                when(pep.execute(any(),any())).thenAnswer(i->{var invocation=i.<PbacExecutionService.Invocation>getArgument(0);
                    commands.add(invocation.executionPoint());
                    if(deniedVerb!=null&&invocation.executionPoint().equals("role.members."+deniedVerb))throw new AccessDeniedException("Fixture object revoke denied");
                    return i.<Supplier<Object>>getArgument(1).get();
                });
            })) {
            actors.when(()->CurrentActorResolver.resolveUserId(any())).thenReturn(1L);
            actors.when(()->CurrentActorResolver.resolveActiveTenantId(any())).thenReturn(7L);
            tenants.when(TenantContext::getActiveTenantId).thenReturn(7L);
            tenants.when(TenantContext::getActiveScopeId).thenReturn(7L);
            tenants.when(TenantContext::getActiveScopeType).thenReturn("TENANT");
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("fixture-actor","unused",List.of()));
            TransactionSynchronizationManager.initSynchronization();
            Object target=userCentric?mock(JdbcUserRoleAssignments.class,CALLS_REAL_METHODS):mock(JdbcRoleMemberChanges.class,CALLS_REAL_METHODS);
            for(var entry:Map.<String,Object>of("jdbc",jdbc,"sources",sources,"releases",releases,"registry",registry,"transaction",tx,"clock",Clock.fixed(NOW,ZoneOffset.UTC),"zone",ZoneOffset.UTC,"recentAge",Duration.ofMinutes(5),"constraints",mock(RoleConstraintService.class),"mutations",(Consumer<Object>)ignored->{}).entrySet())
                ReflectionTestUtils.setField(target,entry.getKey(),entry.getValue());
            ReflectionTestUtils.setField(target,"audit",(Consumer<PbacExecutionService.AuditRecord>)ignored->{});
            Runnable invoke=()->{
                if(userCentric)((JdbcUserRoleAssignments)target).change(42,new UserRoleDelta(mixed||additions?List.of(10L):List.of(),!additions||mixed?List.of(99L):List.of()));
                else ((JdbcRoleMemberChanges)target).change(9,new RoleMemberDelta(mixed||additions?List.of(43L):List.of(),!additions||mixed?List.of(99L):List.of()));
            };
            if(additions) {
                var error=assertThrows(AccessDeniedException.class,invoke::run);
                assertEquals("Fixture object revoke denied",error.getMessage());
                assertTrue(commands.contains("role.members."+deniedVerb));
                if(!mixed)assertFalse(commands.contains("role.members.revoke"));
                verify(jdbc,never()).update(anyString(),any(Object[].class));
            } else {
                if(mixed||denyRevoke)assertThrows(AccessDeniedException.class,invoke::run);else assertDoesNotThrow(invoke::run);
                if(mixed)assertFalse(commands.contains("role.members.revoke"));else assertTrue(commands.contains("role.members.revoke"));
                assertFalse(commands.contains("role.members.grant"));
                if(mixed||denyRevoke)verify(jdbc,never()).update(anyString(),any(Object[].class));
                else verify(jdbc).update(startsWith("DELETE FROM role_assignment"),any(Object[].class));
            }
        } finally {TransactionSynchronizationManager.clear();SecurityContextHolder.clearContext();}
    }
}
