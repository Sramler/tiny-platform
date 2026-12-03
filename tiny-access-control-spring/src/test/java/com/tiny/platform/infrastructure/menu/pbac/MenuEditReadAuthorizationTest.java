package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MenuEditReadAuthorizationTest {
    @Test void readsOnlyCurrentTargetThroughEditingPointWithoutInventingProposedValues() throws Exception {
        verifyDetail("edit-read", "edit-read");
    }
    @Test void independentViewChecksTargetsBeforeReadingReferenceMetadata() throws Exception {
        verifyDetail("view", "api-dependents");
    }
    private void verifyDetail(String access, String point) throws Exception {
        var context=new MenuTransaction.Context(1,null,"carrier",access,null,null,null,null,null,null,
            com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var authorization=mock(MenuTransaction.class);
        when(authorization.execute(eq("carrier"),eq(access),any())).thenAnswer(invocation ->
            ((Function<MenuTransaction.Context,?>)invocation.getArgument(2)).apply(context));
        var jdbc=new JdbcTemplate(){
            @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
                if(sql.contains("menu_permission_requirement")){assertTrue(sql.contains("menu_id=?"));return List.of();}
                assertTrue(sql.contains("WHERE id=? AND tenant_id <=> ?"));assertEquals(42L,args[0]);assertNull(args[1]);
                var row=MenuGraphLockScopeTest.raw(42,9L);row.put("title","Current target");row.put("path","/current");return List.of(row);
            }
        };
        var service=mock(PbacMenuAdministration.class,CALLS_REAL_METHODS);
        var queries=mock(MenuQueries.class);
        when(queries.withPageContents(eq(context),anyList(),eq(point),eq(true))).thenAnswer(call->call.getArgument(1));
        set(service,"jdbc",jdbc);set(service,"authorization",authorization);set(service,"queries",queries);
        java.util.function.LongFunction<MenuView> load="edit-read".equals(access) ? service::editDetail : service::detail;
        MenuView value=load.apply(42);
        assertEquals("Current target",value.title());assertEquals(9L,value.parentId());assertEquals(MenuView.ProjectionKind.MENU,value.projectionKind());
        verify(authorization).authorize(eq(context),eq(point),eq("42"),argThat(facts -> "42".equals(facts.get("id"))),eq(Map.of()));
        verify(authorization,never()).execute(eq("carrier"),eq("edit-read".equals(access) ? "view" : "edit-read"),any());
        doThrow(new AccessDeniedException("outside editing scope")).when(authorization).authorize(eq(context),eq(point),eq("42"),anyMap(),eq(Map.of()));
        assertThrows(AccessDeniedException.class,()->load.apply(42));
        verify(queries, times(1)).withPageContents(eq(context), anyList(), eq(point), eq(true));
    }
    private static void set(Object object,String name,Object value)throws Exception{
        var field=PbacMenuAdministration.class.getDeclaredField(name);field.setAccessible(true);field.set(object,value);
    }
}
