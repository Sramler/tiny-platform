package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TenantRoleAssignmentQueryTest {
    private static final Instant NOW=Instant.parse("2026-10-31T00:00:00Z");
    @ParameterizedTest @CsvSource({"true,true","true,false","false,true","false,false"})
    @SuppressWarnings("unchecked") void bothViewsRetainTargetAndRowPolicyPredicates(boolean byRole,boolean candidates) {
        var jdbc=mock(JdbcTemplate.class);var named=mock(NamedParameterJdbcTemplate.class);
        when(jdbc.queryForList(anyString(),eq(Long.class),any(Object[].class))).thenReturn(List.of(9L));
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var target=mock(TenantRoleAssignmentQueries.class,CALLS_REAL_METHODS);
        var records=new ArrayList<PbacExecutionService.AuditRecord>();
        for(var entry:Map.<String,Object>of("jdbc",jdbc,"named",named,"registry",registry,"clock",Clock.fixed(NOW,ZoneOffset.UTC),"zone",ZoneOffset.UTC,"recentAge",Duration.ofMinutes(5),"audit",(Consumer<PbacExecutionService.AuditRecord>)records::add).entrySet())
            ReflectionTestUtils.setField(target,entry.getKey(),entry.getValue());
        String action=registry.requireExecutionPoint(candidates?"role.members.candidates":"role.members.read").action();
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"7");
        var allow=new PolicyModel.Policy("fixture-allow",scope,action,"role-member",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of());
        var grants=List.of(new PolicyModel.Grant("g","s","1",scope,action,"role-member",new PolicyModel.Constant(true),NOW.minusSeconds(60),NOW.plusSeconds(300),
            new PolicyModel.SourceAuthorization("proof",scope,action,"role-member",List.of(allow))));
        when(named.queryForList(anyString(),anyMap())).thenAnswer(i->{
            String sql=i.getArgument(0);Map<String,Object> params=i.getArgument(1);
            assertEquals(9L,params.get("target"));assertEquals(7L,params.get("scopeTenant"));
            assertTrue(sql.contains(byRole?(candidates?"r.id=:target":"WHERE r.id=:target"):"a.principal_id=:target") || !byRole&&candidates&&sql.contains("m.user_id=:target"));
            assertTrue(sql.contains(byRole?"b.username=:search":"b.role_code=:search"));
            assertTrue(sql.contains("scopeTenant"));assertFalse(sql.contains("WHERE TRUE ORDER BY"));
            return List.of();
        });
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertDoesNotThrow(()->ReflectionTestUtils.invokeMethod(target,"query",byRole,9L,1L,7L,scope,new PolicyRelease(17,List.of(),List.of()),grants,NOW.plusSeconds(300),candidates,"fixture",20));
            assertEquals(byRole?(candidates?"role.members.candidates":"role.members.read"):(candidates?"user.roles.candidates":"user.roles.read"),records.getFirst().invocation().executionPoint());
            assertEquals("9",records.getFirst().invocation().resourceId());
            reset(named);
            assertThrows(AccessDeniedException.class,()->ReflectionTestUtils.invokeMethod(target,"query",byRole,9L,1L,7L,scope,new PolicyRelease(17,List.of(),List.of()),List.of(),NOW.plusSeconds(300),candidates,null,20));
            verifyNoInteractions(named);
        } finally {TransactionSynchronizationManager.clear();}
    }
}
