package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UiActionIdentifierSearchTest {
    private static final String CODE="platform:role:approval:submit";
    private static final long TENANT=12;
    private final CarrierTransaction auth=mock(CarrierTransaction.class);
    private final CarrierTransaction.Context list=context(false), requirements=context(true);
    private final NamedParameterJdbcTemplate named=mock(NamedParameterJdbcTemplate.class);
    private final CarrierRows rows=new CarrierRows(mock(DataSource.class),new ObjectMapper());
    private final Map<Long,Map<String,Object>> actions=new LinkedHashMap<>();
    private final Map<Long,List<Map<String,Object>>> entries=new HashMap<>();
    private final Set<Long> crossTenantPermissions=new HashSet<>();
    private final Set<Long> lockedActions=new HashSet<>(), lockedPermissions=new HashSet<>();
    private boolean replacedMatchingPermission;

    UiActionIdentifierSearchTest() {
        ReflectionTestUtils.setField(rows,"named",named);
        ReflectionTestUtils.setField(rows,"jdbc",new CurrentRows());
        when(auth.plan(eq(list),any())).thenReturn(new SqlPolicyQueryCompiler.Plan("m.id<>:hidden",Map.of("hidden",999L),Instant.MAX));
        when(auth.requirementsReadForSearch(list)).thenReturn(Optional.of(requirements));
        when(named.queryForList(anyString(),anyMap())).thenAnswer(call->{
            Map<String,Object> params=call.getArgument(1);
            if (params.containsKey("ids")) {
                assertEquals(Set.of(999L),params.get("ids"));
                assertEquals(TENANT,params.get("owner"));
                return List.of(); // The fixed reference targets a button outside the readable scope.
            }
            long cursor=(long)params.get("afterId");
            assertEquals(TENANT,params.get("owner"));
            return actions.entrySet().stream().filter(entry->entry.getKey()>cursor).limit(64).map(Map.Entry::getValue).toList();
        });
    }

    @Test void completeSummaryAndCarrierMustBeReadableBeforeCountingOrPaging() {
        // IDs 3 and 7 have readable summaries, despite a different carrier name.
        for(long id=1;id<=7;id++) add(id,false);
        when(named.query(contains("ui_action_function_reference"),eq(Map.of("ownerScope",TENANT,"pageIds",List.of(7L))),
            org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<CarrierRows.ReferenceState>>any()))
            .thenReturn(List.of(new CarrierRows.ReferenceState(7L,999L,false)));
        crossTenantPermissions.add(105L);
        doThrow(new AccessDeniedException("read denied")).when(auth).authorize(eq(list),eq("list"),eq("1"),anyMap(),anyMap());
        doThrow(new AccessDeniedException("set denied")).when(auth).authorize(eq(requirements),eq("view"),eq("2"),
            argThat(f->"REQUIREMENT_SET".equals(f.get("projectionKind"))),anyMap());
        doThrow(new AccessDeniedException("another atom denied")).when(auth).authorize(eq(requirements),eq("view"),eq("4"),
            argThat(f->"another:permission:view".equals(f.get("permissionCode"))),anyMap());
        doThrow(new OperationVerification.Required(OperationVerification.Requirement.absent("access:ui-action:requirements:view")))
            .when(auth).authorize(eq(requirements),eq("view"),eq("6"),anyMap(),anyMap());
        var found=rows.findUiActions(list,new CarrierCommands.Query(null,true,1,1,21L),CODE,true,auth);
        assertEquals(2,found.totalElements());
        assertEquals(List.of(7L),found.content().stream().map(row->row.id()).toList());
        assertEquals(Boolean.TRUE,found.content().getFirst().functionReference());
        assertNull(found.content().getFirst().referenceTarget());
        assertEquals(Set.of(7L),lockedActions);
        assertEquals(Set.of(1L,107L),lockedPermissions);
        var sql=ArgumentCaptor.forClass(String.class);
        verify(named).queryForList(sql.capture(),argThat((Map<String,?> args) -> args.containsKey("afterId")));
        for(String fence:List.of("m.id<>:hidden","m.tenant_id <=> :owner","m.resource_level=:level","m.parent_menu_id=:parent",
                "r.tenant_id <=> :owner","p.normalized_tenant_id=COALESCE(:owner,0)","r.ui_action_id=m.id","BINARY p.permission_code=BINARY :identifier"))
            assertTrue(sql.getValue().contains(fence),fence);
        assertFalse(sql.getValue().contains(CODE));
        verify(auth,never()).authorize(eq(requirements),eq("view"),eq("1"),anyMap(),anyMap());
    }

    @Test void exactNameNeedsOnlyCarrierListAndKeepsTheExistingNameCollation() {
        add(9,true);
        when(auth.requirementsReadForSearch(list)).thenReturn(Optional.empty());
        var result=rows.findUiActions(list,new CarrierCommands.Query(null,null,5,0,null),"ACTION-9",true,auth);
        assertEquals(1,result.totalElements());
        assertEquals("action-9",result.content().getFirst().name());
        assertEquals(Boolean.FALSE,result.content().getFirst().functionReference());
        var sql=ArgumentCaptor.forClass(String.class);
        verify(named).queryForList(sql.capture(),anyMap());
        assertFalse(sql.getValue().contains("JOIN ui_action_permission_requirement r"));
        verify(auth,never()).authorize(eq(requirements),anyString(),anyString(),anyMap(),anyMap());
    }

    @Test void traversesNarrowCandidatesByIdWithoutApplyingOffsetBeforeAuthorization() {
        for(long id=1;id<=66;id++) add(id,false);
        var found=rows.findUiActions(list,new CarrierCommands.Query(null,null,1,64,null),CODE,true,auth);
        assertEquals(66,found.totalElements());
        assertEquals(65L,found.content().getFirst().id());
        assertEquals(Set.of(65L),lockedActions);
        assertEquals(Set.of(1L,165L),lockedPermissions);
        verify(named,times(2)).queryForList(contains("m.id>:afterId ORDER BY m.id LIMIT 64"),anyMap());
    }

    @Test void aPermissionReplacedAfterDiscoveryCannotReturnAStaleMatch() {
        add(9,false);
        replacedMatchingPermission=true;
        var error=assertThrows(org.springframework.web.server.ResponseStatusException.class,
            ()->rows.findUiActions(list,new CarrierCommands.Query(null,null,5,0,null),CODE,true,auth));
        assertEquals(409,error.getStatusCode().value());
    }

    @Test void carrierVerificationForANameMatchStillChallengesTheListOperation() {
        add(9,true);
        doThrow(new OperationVerification.Required(OperationVerification.Requirement.absent("access:ui-action:list")))
            .when(auth).authorize(eq(list),eq("list"),eq("9"),anyMap(),anyMap());
        assertThrows(OperationVerification.Required.class,
            ()->rows.findUiActions(list,new CarrierCommands.Query(null,null,5,0,null),"action-9",true,auth));
        verify(auth,never()).authorize(eq(requirements),anyString(),anyString(),anyMap(),anyMap());
    }

    private static CarrierTransaction.Context context(boolean requirements) {
        return new CarrierTransaction.Context(null,5L,TENANT,CarrierKind.UI_ACTION,requirements,
            requirements?"view":"list",null,null,null,null,null,null);
    }
    private void add(long id,boolean byName) {
        entries.put(id,List.of(Map.of("permission_id",1L,"requirement_group",0,"negated",false),
            Map.of("permission_id",100L+id,"requirement_group",0,"negated",true)));
        var row=new HashMap<String,Object>();
        row.put("id",id);row.put("resource_level","TENANT");row.put("name","action-"+id);
        row.put("title","提交");row.put("enabled",true);row.put("parent_menu_id",21L);
        row.put("matched_name",byName);row.put("requirement_count",2);row.put("group_count",1);row.put("has_negated",true);
        actions.put(id,row);
    }
    private class CurrentRows extends JdbcTemplate {
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args) {
            boolean locked=sql.endsWith("FOR SHARE");
            if(sql.startsWith("SELECT * FROM ui_action")) {
                assertTrue(locked);lockedActions.add((long)args[0]);
                assertEquals(TENANT,args[1]);return List.of(actions.get((long)args[0]));
            }
            if(sql.startsWith("SELECT id FROM ui_action_permission_requirement")) {
                assertEquals(TENANT,args[1]);return List.of();
            }
            if(sql.startsWith("SELECT permission_id,requirement_group")) {
                assertEquals(TENANT,args[0]);return entries.get((long)args[1]);
            }
            assertTrue(sql.contains("FROM permission WHERE id=? AND normalized_tenant_id=?"));
            assertEquals(TENANT,args[1]);
            long permission=(long)args[0];
            if(locked) lockedPermissions.add(permission);
            if(crossTenantPermissions.contains(permission)) return List.of();
            boolean match=permission==1 && !(locked && replacedMatchingPermission);
            return List.of(Map.of("permission_code",match?CODE:"another:permission:view","permission_name","显示名称","enabled",true));
        }
    }
}
