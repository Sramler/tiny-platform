package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MenuDependencyQueryTest {
    @Test void reverseLookupRestrictsTargetAndScopeBeforeLimitAndRetainsPolicy() throws Exception {
        var authorization=mock(MenuTransaction.class);
        var context=new MenuTransaction.Context(1L,null,"carrier","read",null,null,null,null,null,null,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        when(authorization.plan(eq(context),any())).thenReturn(new SqlPolicyQueryCompiler.Plan("m.id<>:hidden",Map.of("hidden",99L),Instant.MAX));
        var named=mock(NamedParameterJdbcTemplate.class);
        when(named.queryForList(anyString(),anyMap())).thenReturn(List.of());
        when(named.query(anyString(),anyMap(),any(RowMapper.class))).thenReturn(List.of());
        var queries=new MenuQueries(mock(DataSource.class),authorization,new ObjectMapper());
        var field=MenuQueries.class.getDeclaredField("named");field.setAccessible(true);field.set(queries,named);
        assertTrue(queries.apiDependents(context,42).isEmpty());
        var sql=ArgumentCaptor.forClass(String.class);
        verify(named).query(sql.capture(),anyMap(),any(RowMapper.class));
        assertTrue(sql.getValue().contains("d.api_endpoint_id=:endpoint"));
        assertTrue(sql.getValue().contains("m.resource_level=:level"));
        assertTrue(sql.getValue().contains("m.id<>:hidden"));
        assertTrue(sql.getValue().indexOf("d.api_endpoint_id=:endpoint")<sql.getValue().indexOf("LIMIT"));
    }
}
