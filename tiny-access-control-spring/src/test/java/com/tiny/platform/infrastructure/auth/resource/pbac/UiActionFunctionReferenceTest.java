package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import java.util.Set;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UiActionFunctionReferenceTest {
    private final Map<Long,String> pageTitles = new HashMap<>();
    private final CarrierRows rows = new CarrierRows(mock(DataSource.class), new ObjectMapper(), ids -> {
        assertEquals(Set.of(111L),ids);
        return pageTitles;
    });
    private final CarrierTransaction auth = mock(CarrierTransaction.class);
    private final CarrierTransaction.Context context = mock(CarrierTransaction.Context.class);
    private final NamedParameterJdbcTemplate queries = mock(NamedParameterJdbcTemplate.class);
    private final long anchor = 7;
    private final long other = 9;
    private final long tenant = 3;

    UiActionFunctionReferenceTest() {
        when(context.kind()).thenReturn(CarrierKind.UI_ACTION);
        when(context.verb()).thenReturn("list");
        when(context.tenant()).thenReturn(tenant);
        when(auth.plan(eq(context),any())).thenReturn(new SqlPolicyQueryCompiler.Plan(
            "m.id IN (:allowed)", Map.of("allowed",List.of(anchor,other)), Instant.MAX));
        ReflectionTestUtils.setField(rows,"named",queries);
        ReflectionTestUtils.setField(rows,"jdbc",new JdbcTemplate() {
            @Override public List<Map<String,Object>> queryForList(String sql,Object... args) {
                assertTrue(sql.endsWith("FOR SHARE"));
                if (sql.startsWith("SELECT * FROM ui_action")) {
                    assertEquals(tenant,args[1]);
                    return List.of(record((Long)args[0]));
                }
                if (sql.startsWith("SELECT permission,required_permission_id")) return List.of(Map.of());
                return List.of();
            }
        });
        when(queries.queryForObject(anyString(),anyMap(),eq(Long.class))).thenReturn(1L);
        when(queries.queryForList(anyString(),anyMap())).thenReturn(List.of(record(other)));
        when(queries.queryForList(anyString(),anyMap(),eq(Long.class))).thenReturn(List.of(other));
    }

    private Map<String,Object> record(long id) {
        var fields = new HashMap<String,Object>();
        fields.put("resource_level","TENANT");
        fields.put("id",id);
        fields.put("name","action-"+id);
        fields.put("title","按钮"+id);
        fields.put("parent_menu_id",111L);
        fields.put("enabled",true);
        fields.put("has_negated",false);
        fields.put("requirement_count",0L);
        fields.put("group_count",0L);
        return fields;
    }

    private CarrierCommands.Query query(boolean outgoing) {
        return new CarrierCommands.Query(null,true,5,0,null,null,null,
            outgoing ? anchor : null, outgoing ? null : anchor);
    }

    @Test void defaultListReturnsBothReferenceStatesInOneOwnerScopedPageLookup() {
        when(queries.queryForList(anyString(),anyMap())).thenReturn(List.of(record(anchor),record(other)));
        when(queries.queryForObject(anyString(),anyMap(),eq(Long.class))).thenReturn(2L);
        when(queries.query(anyString(),anyMap(),org.mockito.ArgumentMatchers.<RowMapper<CarrierRows.ReferenceState>>any()))
            .thenReturn(List.of(new CarrierRows.ReferenceState(anchor,other,false), new CarrierRows.ReferenceState(other,null,true)));
        pageTitles.put(111L,"审批页面");

        var page = rows.queryPage(context,new CarrierCommands.Query(null,null,20,0,null),auth);
        assertEquals(2,page.totalElements());
        var source=page.content().getFirst();
        assertTrue(source.functionReference());
        assertTrue(source.functionReferenceFixed());
        assertEquals(new com.tiny.platform.accesscontrol.adapter.web.dto.CarrierView.ReferenceTarget(other,"action-9","按钮9","审批页面"),source.referenceTarget());
        var provider=page.content().getLast();
        assertFalse(provider.functionReference());
        assertTrue(provider.functionReferenceFixed());
        assertNull(provider.referenceTarget());
        var sql = ArgumentCaptor.forClass(String.class);
        verify(queries).query(sql.capture(),eq(Map.of("ownerScope",tenant,"pageIds",List.of(anchor,other))),
            org.mockito.ArgumentMatchers.<RowMapper<CarrierRows.ReferenceState>>any());
        assertTrue(sql.getValue().contains("u.tenant_id <=> NULLIF(:ownerScope,0)"));
        assertTrue(sql.getValue().contains("outgoing.owner_scope_id=:ownerScope"));
        assertTrue(sql.getValue().contains("incoming.owner_scope_id=:ownerScope"));
    }

    @Test void listShowsReadableTargetOutsidePageButOmitsUnreadablePageTitle() {
        when(queries.queryForList(anyString(),anyMap())).thenReturn(List.of(record(anchor)),List.of(record(other)));
        when(queries.query(anyString(),anyMap(),org.mockito.ArgumentMatchers.<RowMapper<CarrierRows.ReferenceState>>any()))
            .thenReturn(List.of(new CarrierRows.ReferenceState(anchor,other,false)));
        var page=rows.queryPage(context,new CarrierCommands.Query(null,null,1,0,null),auth);
        assertEquals(other,page.content().getFirst().referenceTarget().id());
        assertNull(page.content().getFirst().referenceTarget().pageTitle());
        verify(auth).authorize(eq(context),eq("list"),eq("9"),anyMap(),anyMap());
    }

    @Test void editReadWithNoTargetListAuthorityReturnsOnlyFixedReferenceFlag() {
        when(context.verb()).thenReturn("edit-read");
        when(queries.query(anyString(),anyMap(),org.mockito.ArgumentMatchers.<RowMapper<CarrierRows.ReferenceState>>any()))
            .thenReturn(List.of(new CarrierRows.ReferenceState(anchor,other,false)));
        var source=rows.withFunctionReferences(context,auth,List.of(CarrierRows.view(context,CarrierRows.facts(context,record(anchor))))).getFirst();
        assertTrue(source.functionReferenceFixed());
        assertTrue(source.functionReference());
        assertNull(source.referenceTarget());
        verify(auth).optionalReferenceList(context);
        verify(queries,never()).queryForList(anyString(),anyMap());
    }

    @Test void objectDeniedTargetIsOmittedFromListWithoutDisclosingItsIdOrName() {
        when(queries.queryForList(anyString(),anyMap())).thenReturn(List.of(record(anchor)),List.of());
        when(queries.query(anyString(),anyMap(),org.mockito.ArgumentMatchers.<RowMapper<CarrierRows.ReferenceState>>any()))
            .thenReturn(List.of(new CarrierRows.ReferenceState(anchor,other,false)));
        var page=rows.queryPage(context,new CarrierCommands.Query(null,null,1,0,null),auth);
        assertTrue(page.content().getFirst().functionReference());
        assertNull(page.content().getFirst().referenceTarget());
        verify(queries).queryForList(contains("m.id IN(:ids)"),argThat((Map<String,?> parameters)->
            Set.of(other).equals(parameters.get("ids")) && Long.valueOf(tenant).equals(parameters.get("owner"))));
    }

    @ParameterizedTest @ValueSource(strings={"name","pagePath","actionKey","parentMenuId","parentUiActionId","presentationKind"})
    void fixedFunctionIdentityChecksBothEndsEvenWithoutNavigationGrants(String field) {
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(),eq(Long.class),eq(tenant),eq(anchor),eq(anchor))).thenReturn(List.of(other));
        var denial=assertThrows(ResponseStatusException.class,()->PbacCarrierAdministration.requireFixedFunctionIdentity(
            jdbc,tenant,anchor,Map.of(field,"old"),Map.of(field,"new")));
        assertEquals(409,denial.getStatusCode().value());
        verify(jdbc).queryForList(contains("(source_ui_action_id=? OR target_ui_action_id=?)"),eq(Long.class),eq(tenant),eq(anchor),eq(anchor));
    }

    @Test void fixedReferenceStillAllowsPresentationChanges() {
        var jdbc=mock(JdbcTemplate.class);
        PbacCarrierAdministration.requireFixedFunctionIdentity(jdbc,tenant,anchor,Map.of("name","submit","sortOrder",1),
            Map.of("name","submit","sortOrder",2,"title","发起申请","enabled",false));
        verifyNoInteractions(jdbc);
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void bothDirectionsFilterCountAndRowsByTheVisibleCounterpart(boolean outgoing) {
        var page = rows.queryPage(context,query(outgoing),auth);
        assertEquals(1,page.totalElements());
        assertEquals(other,page.content().getFirst().id());
        var countSql = ArgumentCaptor.forClass(String.class);
        var rowSql = ArgumentCaptor.forClass(String.class);
        verify(queries).queryForObject(countSql.capture(),argThat((Map<String,?> p)->
            Long.valueOf(anchor).equals(p.get("referenceAnchor")) && Long.valueOf(tenant).equals(p.get("owner"))),eq(Long.class));
        verify(queries).queryForList(rowSql.capture(),anyMap());
        String filter = outgoing ? "ref.source_ui_action_id=:referenceAnchor AND ref.target_ui_action_id=m.id"
            : "ref.target_ui_action_id=:referenceAnchor AND ref.source_ui_action_id=m.id";
        for (String sql : List.of(countSql.getValue(),rowSql.getValue())) {
            assertTrue(sql.contains(filter));
            assertTrue(sql.contains("ref.owner_scope_id=COALESCE(:owner,0)"));
            assertTrue(sql.contains("m.tenant_id <=> :owner"));
            assertTrue(sql.contains("m.id IN (:allowed)"));
        }
        verify(auth).authorize(eq(context),eq("list"),eq("7"),anyMap(),eq(Map.of()));
        verify(auth).authorize(eq(context),eq("list"),eq("9"),anyMap(),eq(Map.of()));
    }

    @Test void hiddenAnchorNeverReachesRelationCountOrLookup() {
        doThrow(new AccessDeniedException("anchor denied")).when(auth)
            .authorize(eq(context),eq("list"),eq("7"),anyMap(),anyMap());
        assertThrows(AccessDeniedException.class,()->rows.queryPage(context,query(false),auth));
        verifyNoInteractions(queries);
    }

    @Test void detachedOrRedirectedEdgeRejectsSnapshotResult() {
        when(queries.queryForList(anyString(),anyMap(),eq(Long.class))).thenReturn(List.of());
        var failure = assertThrows(ResponseStatusException.class,()->rows.queryPage(context,query(true),auth));
        assertEquals(409,failure.getStatusCode().value());
    }

    @Test void apiEndpointCannotBeUsedAsUiActionOfTheSameId() {
        when(context.kind()).thenReturn(CarrierKind.API_ENDPOINT);
        assertThrows(IllegalArgumentException.class,()->rows.queryPage(context,query(false),auth));
        verifyNoInteractions(queries);
    }
}
