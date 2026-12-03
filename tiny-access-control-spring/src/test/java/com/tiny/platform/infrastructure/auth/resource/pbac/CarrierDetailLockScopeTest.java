package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CarrierDetailLockScopeTest {
    @ParameterizedTest @EnumSource(CarrierKind.class)
    void editingReadUsesEditingExecutionAndRejectsObjectDenialWithoutIndependentView(CarrierKind kind) throws Exception {
        var context = new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1L,null,kind,false,"edit-read",null,null,null,null,null,null);
        var db = new TargetRows(kind);
        var rows = scopedRows(db);
        var auth = mock(CarrierTransaction.class);
        when(auth.execute(eq(kind),eq(false),eq("edit-read"),any())).thenAnswer(inv ->
            ((Function<CarrierTransaction.Context,?>)inv.getArgument(3)).apply(context));
        var service = mock(PbacCarrierAdministration.class,CALLS_REAL_METHODS);
        set(service,"rows",rows);set(service,"authorization",auth);
        set(service,"httpBindings",(CarrierHttpBindingOwnership)(method,uri,scope)->{});
        assertEquals(42,service.editDetail(kind,42).id());
        verify(auth).authorize(eq(context),eq("edit-read"),eq("42"),argThat(facts -> "42".equals(facts.get("id"))),eq(Map.of()));
        verify(auth,never()).execute(eq(kind),eq(false),eq("view"),any());
        doThrow(new AccessDeniedException("outside edit data scope")).when(auth)
            .authorize(eq(context),eq("edit-read"),eq("42"),anyMap(),eq(Map.of()));
        assertThrows(AccessDeniedException.class,()->service.editDetail(kind,42));
        assertTrue(db.queries.stream().allMatch(sql -> sql.contains("id=?") || sql.contains("_id=?")));
    }
    @ParameterizedTest @EnumSource(CarrierKind.class)
    void detailLocksTargetAndRequirementsAndStillExecutesFinalObjectCheck(CarrierKind kind) throws Exception {
        var context = new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1L, null, kind, false, "view", null,null,null,null,null,null);
        var db = new TargetRows(kind);
        var rows = scopedRows(db);
        var auth = mock(CarrierTransaction.class);
        when(auth.execute(eq(kind),eq(false),eq("view"),any())).thenAnswer(inv ->
            ((Function<CarrierTransaction.Context,?>)inv.getArgument(3)).apply(context));
        var service = mock(PbacCarrierAdministration.class, CALLS_REAL_METHODS);
        set(service,"rows",rows); set(service,"authorization",auth);
        set(service,"httpBindings",(CarrierHttpBindingOwnership)(method,uri,scope)->{});
        var result = service.detail(kind,42);
        assertEquals(42,result.id());
        verify(auth).authorize(eq(context),eq("view"),eq("42"),anyMap(),eq(Map.of()));
        assertTrue(db.queries.stream().allMatch(s -> s.contains("id=?") || s.contains("_id=?")),
            "An unrelated 10k carrier scope must never be read or locked for a detail request");
        doThrow(new AccessDeniedException("explicit object deny")).when(auth)
            .authorize(eq(context),eq("view"),eq("42"),anyMap(),eq(Map.of()));
        assertThrows(AccessDeniedException.class, () -> service.detail(kind,42));
    }
    private static CarrierRows scopedRows(TargetRows db) throws Exception {
        var rows = new CarrierRows(mock(DataSource.class),new ObjectMapper());
        set(rows,"jdbc",db);
        var named=mock(org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate.class);
        when(named.query(anyString(),anyMap(),org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<CarrierRows.ReferenceState>>any()))
            .thenAnswer(call -> {
                String sql=call.getArgument(0);
                assertTrue(sql.contains("u.id IN (:pageIds)"));
                assertTrue(sql.endsWith("FOR SHARE\n"));
                assertEquals(Map.of("ownerScope",0L,"pageIds",List.of(42L)),call.getArgument(1));
                return List.of(new CarrierRows.ReferenceState(42,null,false));
            });
        set(rows,"named",named);
        return rows;
    }
    private static void set(Object target,String name,Object value) throws Exception {
        var field=target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target,value);
    }
    private static class TargetRows extends JdbcTemplate {
        final CarrierKind kind; final List<String> queries=new ArrayList<>();
        TargetRows(CarrierKind kind){this.kind=kind;}
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args){
            queries.add(sql);
            if(sql.startsWith("SELECT * FROM ")) {
                assertEquals(42L,args[0]);assertNull(args[1]);assertTrue(sql.endsWith("FOR UPDATE"));
                return List.of(Map.of("id",42L,"resource_level","PLATFORM","enabled",true,"name","target"));
            }
            if(sql.startsWith("SELECT permission,required_permission_id")) return List.of(new HashMap<>());
            if(sql.contains("permission_requirement")) {
                assertTrue(sql.contains(CarrierRows.foreignKey(kind)+"=?"));
                assertTrue(sql.endsWith("FOR SHARE")||sql.endsWith("FOR UPDATE"));return List.of();
            }
            throw new AssertionError("Unexpected scope scan: "+sql);
        }
    }
}
