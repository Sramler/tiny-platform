package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CarrierDependencyQueryTest {
    @Test void reverseLookupFiltersBeforeBudgetAndRetainsPbacPredicate() throws Exception {
        var authorization=mock(CarrierTransaction.class);
        var context=new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1L,null,com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION,false,"list",null,null,null,null,null,null);
        when(authorization.plan(eq(context),any())).thenReturn(new SqlPolicyQueryCompiler.Plan("m.id<>:hidden",Map.of("hidden",99L),Instant.MAX));
        var named=mock(NamedParameterJdbcTemplate.class);
        when(named.queryForList(anyString(),anyMap())).thenReturn(List.of());
        var rows=new CarrierRows(mock(DataSource.class),new ObjectMapper());
        var field=CarrierRows.class.getDeclaredField("named");field.setAccessible(true);field.set(rows,named);
        assertTrue(rows.query(context,new CarrierCommands.Query(null,null,200,0,null),authorization,42L,null).isEmpty());
        var sql=ArgumentCaptor.forClass(String.class);
        verify(named).queryForList(sql.capture(),anyMap());
        for(String query:sql.getAllValues()){
            assertTrue(query.contains("d.api_endpoint_id=:endpoint"));
            assertTrue(query.contains("m.resource_level=:level"));
            assertTrue(query.indexOf("d.api_endpoint_id=:endpoint")<query.indexOf("LIMIT"));
        }
        assertTrue(sql.getValue().contains("m.id<>:hidden"));
        assertFalse(sql.getValue().contains("FOR SHARE"),"Discovery must not lock the complete dependency set before paging");
    }
    @Test void pageTotalUsesExactlyTheSameAuthorizedFilterAsItsContent() throws Exception {
        var authorization=mock(CarrierTransaction.class);
        var context=new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1L,null,com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT,false,"list",null,null,null,null,null,null);
        when(authorization.plan(eq(context),any())).thenReturn(new SqlPolicyQueryCompiler.Plan("m.id<>:hidden",Map.of("hidden",99L),Instant.MAX));
        var named=mock(NamedParameterJdbcTemplate.class);
        when(named.queryForObject(anyString(),anyMap(),eq(Long.class))).thenReturn(43L);
        when(named.queryForList(anyString(),anyMap())).thenReturn(List.of());
        var rows=new CarrierRows(mock(DataSource.class),new ObjectMapper());
        var namedField=CarrierRows.class.getDeclaredField("named");namedField.setAccessible(true);namedField.set(rows,named);
        var jdbcField=CarrierRows.class.getDeclaredField("jdbc");jdbcField.setAccessible(true);jdbcField.set(rows,mock(org.springframework.jdbc.core.JdbcTemplate.class));
        var page=rows.queryPage(context,new CarrierCommands.Query("owned",true,20,20,null,"/sys/%_","GET"),authorization);
        assertEquals(43,page.totalElements());assertTrue(page.content().isEmpty());
        var countSql=ArgumentCaptor.forClass(String.class);
        var contentSql=ArgumentCaptor.forClass(String.class);
        verify(named).queryForObject(countSql.capture(),anyMap(),eq(Long.class));
        verify(named).queryForList(contentSql.capture(),anyMap());
        assertEquals(countSql.getValue().substring("SELECT COUNT(*)".length()),contentSql.getValue().substring("SELECT m.*".length()).replace(" ORDER BY m.id LIMIT :limit OFFSET :offset",""));
        assertTrue(countSql.getValue().contains("m.id<>:hidden"));
        assertTrue(countSql.getValue().contains("LOCATE(LOWER(:keyword),LOWER(m.uri))>0"));
        assertTrue(countSql.getValue().contains("m.method=:method"));
        assertFalse(countSql.getValue().contains("/sys/%_"),"Search values remain bound parameters, not SQL");
        assertFalse(countSql.getValue().contains("LIMIT"));
        verify(authorization).queryAudit(context,"list","query");
    }
}
