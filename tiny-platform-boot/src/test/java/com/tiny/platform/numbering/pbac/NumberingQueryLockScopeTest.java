package com.tiny.platform.numbering.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NumberingQueryLockScopeTest {
    private final NumberingRuleTransaction authorization=mock(NumberingRuleTransaction.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
    private final NamedParameterJdbcTemplate named=mock(NamedParameterJdbcTemplate.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
    private final NumberingRuleQueries queries=new NumberingRuleQueries(mock(DataSource.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE)),authorization,new ObjectMapper());
    private final NumberingRuleTransaction.Context context;
    NumberingQueryLockScopeTest(){
        var now=Instant.parse("2026-11-09T00:00:00Z");
        context=new NumberingRuleTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),7L,11L,"rule","read",
            new PolicyRelease(17,List.of(),List.of()),new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"11"),List.of(),Map.of(),now.plusSeconds(60));
        ReflectionTestUtils.setField(queries,"jdbc",jdbc);ReflectionTestUtils.setField(queries,"named",named);
        when(authorization.execute(anyString(),anyString(),any())).thenAnswer(i->i.<Function<NumberingRuleTransaction.Context,Object>>getArgument(2).apply(context));
        when(authorization.plan(eq(context),any())).thenReturn(new SqlPolicyQueryCompiler.Plan("r.code=:allowed",Map.of("allowed","allowed-rule"),now.plusSeconds(60)));
    }
    private Map<String,Object> rule(){var row=new HashMap<String,Object>();row.put("id",9L);row.put("resource_id","rule:allowed-rule");row.put("tenant_id","11");row.put("code","allowed-rule");row.put("status","ENABLED");row.put("rule_status","ENABLED");row.put("lock_version",3L);row.put("row_exists",true);return row;}
    @Test void largeUnrelatedPopulationIsNotScannedOrBudgetedAndOnlyReturnedRowIsLocked(){
        var row=rule();when(named.queryForList(anyString(),anyMap())).thenReturn(List.of(row));
        when(jdbc.queryForList(anyString(),any(Object[].class))).thenReturn(List.of(row));
        assertEquals("allowed-rule",queries.rules(20000,20).getFirst().ruleCode());
        verify(jdbc).queryForList(contains("r.id IN (?)"),eq("11"),eq(9L));
        verifyNoMoreInteractions(jdbc);
        verify(named).queryForList(contains("WHERE r.code=:allowed"),argThat((Map<String,?> args)->args.get("offset").equals(20000)));
        verify(authorization).authorize(eq(context),eq("list"),eq("rule:allowed-rule"),anyMap(),eq(Map.of()));
    }
    @Test void changedRowRejectsWholeProjectionBeforeOutput(){
        var row=rule();var current=new HashMap<>(row);current.put("lock_version",4L);
        when(named.queryForList(anyString(),anyMap())).thenReturn(List.of(row));when(jdbc.queryForList(anyString(),any(Object[].class))).thenReturn(List.of(current));
        assertThrows(OptimisticLockingFailureException.class,()->queries.rules(0,20));
        verify(authorization,never()).authorize(any(),anyString(),anyString(),anyMap(),anyMap());
    }
    @Test void sourceOrObjectDenialStillRejectsAnAccidentallyOverbroadSqlResult(){
        var row=rule();when(named.queryForList(anyString(),anyMap())).thenReturn(List.of(row));when(jdbc.queryForList(anyString(),any(Object[].class))).thenReturn(List.of(row));
        doThrow(new AccessDeniedException("Object revoked")).when(authorization).authorize(any(),anyString(),anyString(),anyMap(),anyMap());
        assertThrows(AccessDeniedException.class,()->queries.rules(0,20));
    }
    @Test void emptyAuthorizedPageTakesNoBusinessRowLocks(){
        when(named.queryForList(anyString(),anyMap())).thenReturn(List.of());assertTrue(queries.rules(0,20).isEmpty());verifyNoInteractions(jdbc);
    }
    @Test void mysqlDatetimeProjectionPreservesJdbcTimestampSemantics(){
        var row=rule();var time=LocalDateTime.of(2026,11,9,12,30);row.put("created_at",time);row.put("updated_at",time);
        when(named.queryForList(anyString(),anyMap())).thenReturn(List.of(row));when(jdbc.queryForList(anyString(),any(Object[].class))).thenReturn(List.of(row));
        assertEquals(java.sql.Timestamp.valueOf(time).toInstant(),queries.rules(0,20).getFirst().createdAt());
    }
    @Test void versionsLockOwningRuleBeforeOnlySelectedVersionAndRejectChangedParentFacts(){
        var row=rule();row.put("rule_id",5L);row.put("version_no",2);row.put("version_lock",1L);
        var changed=new HashMap<>(row);changed.put("lock_version",4L);
        when(named.queryForList(anyString(),anyMap())).thenReturn(List.of(row));
        when(jdbc.queryForList(anyString(),any(Object[].class))).thenReturn(List.of(Map.of("id",5L)),List.of(changed));
        assertThrows(OptimisticLockingFailureException.class,()->queries.versions("allowed-rule"));
        var order=inOrder(jdbc);order.verify(jdbc).queryForList(contains("document_number_rule WHERE"),eq("11"),eq(5L));
        order.verify(jdbc).queryForList(contains("v.id IN (?)"),eq("11"),eq(9L));verifyNoMoreInteractions(jdbc);
    }

}
