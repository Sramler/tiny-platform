package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.tenantmanagement.application.TenantProfileCommands;
import com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantRetainedStorageUsage;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real profile snapshot/PEP over controlled JDBC facts; database concurrency is a separate acceptance. */
class TenantProfileEditReadBoundaryTest {
    @AfterEach void clear(){TenantContext.clear();SecurityContextHolder.clearContext();}
    @Test void editReadAndSaveShareUpdateScopeWhileOutOfScopeReadAndSaveFail() {
        var now=Instant.parse("2026-11-09T00:00:00Z");var until=now.plusSeconds(60);
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        String action=registry.requireExecutionPoints(Set.of("platform-tenant.profile.update")).action();
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var release=new PolicyRelease(1,List.of(new PolicyModel.Policy("test-edit",scope,action,"tenant-profile",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of())),List.of());
        var policies=mock(JdbcPolicyReleaseStore.class);when(policies.readActiveForExecution()).thenReturn(release);
        String condition=new String(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId"),new PolicyModel.Text("21"))),java.nio.charset.StandardCharsets.UTF_8);
        var grant=new PlatformRoleGrantReader.GrantView(1,2,3,action,now.minusSeconds(1),until,4,condition);
        var row=new LinkedHashMap<String,Object>();row.put("profile_revision",4L);row.put("code","test");row.put("name","Current");row.put("enabled",true);row.put("lifecycle_status","ACTIVE");
        var records=new ArrayList<PbacExecutionService.AuditRecord>();var mutations=new ArrayList<JdbcTenantProfileCommands.Mutation>();
        TenantContext.setActiveScopeType("PLATFORM");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(7L,null,"actor","",List.of(),true,true,true,true),null,List.of()));
        var risk=mock(TrustedRiskFactsPort.class);when(risk.verifyOperation(any(),any())).thenReturn(until);
        try(var sql=mockConstruction(JdbcTemplate.class,(jdbc,construction)->{
                when(jdbc.queryForList(contains("FROM tenant WHERE id=? FOR UPDATE"),anyLong())).thenReturn(List.of(row));
                when(jdbc.update(startsWith("UPDATE tenant SET "),any(Object[].class))).thenReturn(1);
                when(jdbc.queryForObject(startsWith("SELECT COUNT(*) FROM tenant_user FORCE INDEX"),eq(Long.class),anyLong())).thenReturn(0L);
            });
            var fences=mockConstruction(JdbcPlatformRoleGrantFence.class,(fence,construction)->{
                when(fence.execute(eq(7L),eq(action),any())).thenAnswer(call->((Function<JdbcPlatformRoleGrantFence.Sources,?>)call.getArgument(2)).apply(new JdbcPlatformRoleGrantFence.Sources(List.of(grant),now,until)));
            });
            var txs=mockConstruction(TransactionTemplate.class,(tx,construction)->{
                when(tx.execute(any())).thenAnswer(call->{
                    TransactionSynchronizationManager.initSynchronization();
                    try {Object result=((org.springframework.transaction.support.TransactionCallback<?>)call.getArgument(0)).doInTransaction(new SimpleTransactionStatus());
                        TransactionSynchronizationManager.getSynchronizations().forEach(sync->sync.beforeCommit(false));return result;
                    }finally{TransactionSynchronizationManager.clearSynchronization();}
                });
            });var bound=TrustedRiskFactsPip.bind(risk)) {
            var commands=new JdbcTenantProfileCommands(mock(DataSource.class),mock(PlatformTransactionManager.class),policies,registry,Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),records::add,mutations::add,mock(TenantRetainedStorageUsage.class));
            assertEquals("Current",commands.readForEdit(21L).getName());
            assertEquals("platform-tenant.profile.edit-read",records.getFirst().invocation().executionPoint());
            assertTrue(mutations.isEmpty());
            assertThrows(PbacExecutionService.AuthorizationRejected.class,()->commands.readForEdit(22L));
            assertThrows(PbacExecutionService.AuthorizationRejected.class,()->commands.update(22L,new TenantProfileCommands.Update("4",Map.of("name","Denied"))));
            verify(sql.constructed().getFirst(),never()).update(anyString(),any(Object[].class));
            commands.update(21L,new TenantProfileCommands.Update("4",Map.of("name","Saved")));
            assertEquals(1,mutations.size());assertEquals("Saved",mutations.getFirst().after().get("name"));
            verify(fences.constructed().getFirst(),times(4)).execute(eq(7L),eq(action),any());
            for(var mutationFact:List.<PolicyModel.Condition>of(
                    new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"afterName"),new PolicyModel.Text("Current")),
                    new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"changedName"),new PolicyModel.Flag(false)))){
                String mutationCondition=new String(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(mutationFact),java.nio.charset.StandardCharsets.UTF_8);
                var mutationGrant=new PlatformRoleGrantReader.GrantView(1,2,3,action,now.minusSeconds(1),until,4,mutationCondition);
                when(fences.constructed().getFirst().execute(eq(7L),eq(action),any())).thenAnswer(call->((Function<JdbcPlatformRoleGrantFence.Sources,?>)call.getArgument(2)).apply(new JdbcPlatformRoleGrantFence.Sources(List.of(mutationGrant),now,until)));
                assertThrows(PbacExecutionService.AuthorizationRejected.class,()->commands.readForEdit(21L),"Unread command facts remain UNKNOWN rather than pretending an unchanged update");
            }
        }
    }
}
