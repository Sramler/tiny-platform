package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CarrierPageLockScopeTest {
    @Test void locksOnlyReturnedObjectAndReauthorizesCurrentFacts()throws Exception{
        var fixture=new Fixture(false);var page=fixture.read();assertEquals(1,page.content().size());assertEquals(20001,page.totalElements());
        var mapper=new ObjectMapper();
        assertFalse(mapper.readTree(mapper.writeValueAsBytes(page.content().getFirst())).has("functionReference"));
        assertEquals(Set.of(7L),fixture.db.targets);assertTrue(fixture.db.statements.stream().noneMatch(sql->sql.contains("LIMIT 10001")));
        verify(fixture.authorization).authorize(eq(fixture.context),eq("list"),eq("7"),argThat(facts->facts.get("title").equals("API")),eq(Map.of()));
    }
    @Test void concurrentObjectChangeRejectsInsteadOfReturningStalePage()throws Exception{
        var fixture=new Fixture(true);assertEquals(409,assertThrows(ResponseStatusException.class,fixture::read).getStatusCode().value());
        verify(fixture.authorization,never()).authorize(any(),anyString(),anyString(),anyMap(),anyMap());
    }
    private static class Fixture{
        final CarrierTransaction authorization=mock(CarrierTransaction.class);
        final CarrierTransaction.Context context=new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1,null,com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT,false,"list",null,null,null,null,null,null);
        final Rows db;final CarrierRows rows;
        Fixture(boolean drift)throws Exception{
            db=new Rows(drift);rows=new CarrierRows(mock(DataSource.class),new ObjectMapper());var named=mock(NamedParameterJdbcTemplate.class);
            when(authorization.plan(eq(context),any())).thenReturn(new SqlPolicyQueryCompiler.Plan("TRUE",Map.of(),Instant.MAX));
            when(named.queryForObject(anyString(),anyMap(),eq(Long.class))).thenReturn(20001L);
            when(named.queryForList(anyString(),anyMap())).thenReturn(List.of(raw(false)));
            var field=CarrierRows.class.getDeclaredField("named");field.setAccessible(true);field.set(rows,named);
            field=CarrierRows.class.getDeclaredField("jdbc");field.setAccessible(true);field.set(rows,db);
        }
        com.tiny.platform.accesscontrol.adapter.web.dto.CarrierPage read(){return rows.queryPage(context,new CarrierCommands.Query(null,null,20,0,null),authorization);}
    }
    static Map<String,Object>raw(boolean changed){var row=new HashMap<String,Object>();row.put("id",7L);row.put("resource_level","PLATFORM");row.put("name","test-api");row.put("title",changed?"changed":"API");row.put("uri","/test");row.put("method","GET");row.put("enabled",true);row.put("requirement_count",0L);row.put("group_count",0L);row.put("has_negated",false);return row;}
    private static class Rows extends JdbcTemplate{
        final boolean drift;final Set<Long>targets=new HashSet<>();final List<String>statements=new ArrayList<>();Rows(boolean drift){this.drift=drift;}
        @Override public List<Map<String,Object>>queryForList(String sql,Object...args){statements.add(sql);assertTrue(sql.endsWith("FOR SHARE"));
            if(sql.startsWith("SELECT * FROM api_endpoint")){assertEquals(7L,args[0]);targets.add(7L);return List.of(raw(drift));}
            if(sql.startsWith("SELECT permission,required_permission_id"))return List.of(new HashMap<>());
            assertTrue(sql.contains("api_endpoint_permission_requirement"));return List.of();
        }
    }
}
