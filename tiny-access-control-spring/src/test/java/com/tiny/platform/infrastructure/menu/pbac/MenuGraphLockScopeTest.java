package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MenuGraphLockScopeTest {
    @Test void editingLocksTargetAncestorsAndDirectChildrenInsteadOfOwnerCatalog()throws Exception{
        var db=new Rows(false);var held=topology(db);assertEquals(Set.of(1L,2L,3L),held.keySet());assertEquals(List.of(1L,2L,3L),db.locks);
        assertTrue(db.statements.stream().noneMatch(sql->sql.contains("LIMIT 10001")));
    }
    @Test void newChildDuringDiscoveryRejectsBeforeWriting()throws Exception{
        var error=assertThrows(java.lang.reflect.InvocationTargetException.class,()->topology(new Rows(true)));
        assertInstanceOf(ResponseStatusException.class,error.getCause());assertEquals(409,((ResponseStatusException)error.getCause()).getStatusCode().value());
    }
    @SuppressWarnings("unchecked") private Map<Long,Map<String,Object>>topology(Rows db)throws Exception{
        var service=new PbacMenuAdministration(mock(DataSource.class),mock(PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),mock(OperationRegistry.class),Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),new ObjectMapper(),record->{},(a,b,c,d,e,f)->{},(a,b,c)->{},mock(PbacCarrierAdministration.class));
        var field=PbacMenuAdministration.class.getDeclaredField("jdbc");field.setAccessible(true);field.set(service,db);
        var method=PbacMenuAdministration.class.getDeclaredMethod("lockTopology",MenuTransaction.Context.class,Long.class,Long.class,Long.class);method.setAccessible(true);
        return (Map<Long,Map<String,Object>>)method.invoke(service,new MenuTransaction.Context(1,null,"carrier","update",null,null,null,null,null,null,com.tiny.platform.testsupport.OperationConfigurationFixture.load()),2L,1L,null);
    }
    static Map<String,Object>raw(long id,Long parent){var row=new HashMap<String,Object>();row.put("id",id);row.put("parent_id",parent);row.put("resource_level","PLATFORM");row.put("name","menu-"+id);row.put("type",1);row.put("sort",1);row.put("presentation","PAGE");row.put("enabled",true);row.put("show_icon",true);row.put("hidden",false);row.put("keep_alive",false);return row;}
    private static class Rows extends JdbcTemplate{
        final boolean drift;final List<Long>locks=new ArrayList<>();final List<String>statements=new ArrayList<>();Rows(boolean drift){this.drift=drift;}
        @Override public List<Map<String,Object>>queryForList(String sql,Object...args){statements.add(sql);
            if(sql.contains("menu_permission_requirement"))return List.of();
            if(sql.contains("parent_id=?")){assertEquals(2L,args[1]);var result=new ArrayList<Map<String,Object>>();result.add(raw(3,2L));if(drift&&sql.endsWith("FOR UPDATE"))result.add(raw(4,2L));return result;}
            assertTrue(sql.contains("WHERE id=?"));long id=((Number)args[0]).longValue();if(sql.endsWith("FOR UPDATE"))locks.add(id);return List.of(raw(id,id==1?null:id==2?1L:2L));
        }
    }
}
