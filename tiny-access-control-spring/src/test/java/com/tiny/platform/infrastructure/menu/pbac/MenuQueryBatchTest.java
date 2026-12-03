package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.*;
import java.util.stream.LongStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MenuQueryBatchTest {
    private final MenuTransaction authorization = mock(MenuTransaction.class);
    private final MenuQueries queries = new MenuQueries(mock(DataSource.class), authorization, new ObjectMapper());
    private final MenuTransaction.Context context = new MenuTransaction.Context(7, null, "navigation", "read",
        null, null, null, null, null, null, null);
    private final NamedParameterJdbcTemplate named = mock(NamedParameterJdbcTemplate.class);

    private void setup(List<Map<String,Object>> requirements) {
        ReflectionTestUtils.setField(queries, "named", named);
        when(named.queryForList(contains("FROM menu m FORCE INDEX (PRIMARY)"), anyMap())).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            assertTrue(sql.contains("m.tenant_id <=> :owner"));
            assertTrue(sql.contains("ORDER BY m.id FOR SHARE"));
            Map<String,?> parameters = invocation.getArgument(1);
            @SuppressWarnings("unchecked") var ids = (List<Long>) parameters.get("ids");
            assertEquals(ids.stream().sorted().toList(), ids);
            return ids.stream().map(id -> MenuGraphLockScopeTest.raw(id, null)).toList();
        });
        when(named.queryForList(contains("FROM menu_permission_requirement FORCE INDEX"), anyMap()))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0);
                assertTrue(sql.contains("WHERE menu_id IN (:ids) ORDER BY menu_id,id LIMIT :rowLimit FOR SHARE"));
                return requirements;
            });
    }

    private static MenuView page(long id) {
        return new MenuView(id, null, "PLATFORM", "menu-" + id, null, null, null, true, 1, null, null,
            false, false, 1, null, true, null, true, List.of(), MenuView.ProjectionKind.MENU, "PAGE");
    }

    @Test void twoQueriesPerBatchKeepEveryObjectDecisionAndBoundLargeSelections() {
        setup(List.of());
        var pages = LongStream.rangeClosed(1, 65).mapToObj(MenuQueryBatchTest::page).toList().reversed();
        var expected = new HashMap<Long,List<Long>>();
        pages.forEach(page -> expected.put(page.id(), List.of(0L, 0L, 0L)));
        queries.authorizeRows(context, "tree", pages, expected, (row, definition) -> {});
        verify(named, times(4)).queryForList(anyString(), anyMap());
        for (var page : pages) verify(authorization).authorize(eq(context), eq("tree"),
            eq(Long.toString(page.id())), argThat(facts -> Integer.valueOf(0).equals(facts.get("requirementCount"))), eq(Map.of()));
    }

    @Test void navigationCarriesDeclaredPermissionsAndLinksFromTheAuthorizedDefinitionRead() throws Exception {
        setup(List.of());
        when(authorization.plan(eq(context), any())).thenReturn(
            new SqlPolicyQueryCompiler.Plan(
                "TRUE", Map.of(), Instant.MAX));
        when(named.query(anyString(), anyMap(), ArgumentMatchers.<RowMapper<MenuView>>any()))
            .thenAnswer(call -> {
                RowMapper<MenuView> mapper = call.getArgument(2);
                var pages = new ArrayList<MenuView>();
                for (int i = 1; i <= 3; i++) {
                    var rs = mock(ResultSet.class);
                    when(rs.getLong("id")).thenReturn((long) i);
                    when(rs.getString("name")).thenReturn("menu-" + i);
                    when(rs.getString("resource_level")).thenReturn("PLATFORM");
                    when(rs.getString("presentation")).thenReturn("PAGE");
                    when(rs.getInt("type")).thenReturn(1);
                    when(rs.getInt("sort")).thenReturn(1);
                    when(rs.getObject(anyString())).thenReturn(false);
                    when(rs.getObject("show_icon")).thenReturn(true);
                    when(rs.getObject("enabled")).thenReturn(true);
                    when(rs.wasNull()).thenReturn(true);
                    pages.add(mapper.mapRow(rs, i-1));
                }
                return pages;
            });
        var first = MenuGraphLockScopeTest.raw(1L, null);
        first.put("content_page_id", 3L);
        first.put("required_permission_id", 8L);
        var second = MenuGraphLockScopeTest.raw(2L, null);
        second.put("permission", "system:role:list");
        var third = MenuGraphLockScopeTest.raw(3L, null);
        third.put("permission", " \t\n");
        when(named.queryForList(contains("FROM menu m FORCE INDEX (PRIMARY)"), anyMap()))
            .thenAnswer(call -> {
                String sql = call.getArgument(0);
                assertTrue(sql.contains("m.content_page_id,m.required_permission_id,m.permission"));
                return List.of(first, second, third);
            });
        var held = queries.navigationRows(context);
        assertEquals(List.of(1L, 2L, 3L), held.pages().stream().map(MenuView::id).toList());
        assertEquals(Map.of(1L, 3L), held.contentLinks());
        assertEquals(Set.of(1L, 2L), held.declaredRequirements());
        verify(named, times(2)).queryForList(anyString(), anyMap());
    }

    @Test void foreignOwnerRequirementRejectsBeforeObjectAllow() {
        setup(List.of(Map.of("menu_id", 1L, "tenant_id", 8L, "requirement_group", 0, "negated", false)));
        assertThrows(AccessDeniedException.class, () -> queries.authorizeRows(context, "tree",
            List.of(page(1)), Map.of(1L, List.of(0L, 0L, 0L)), (row, definition) -> fail("Foreign facts escaped")));
        verifyNoInteractions(authorization);
    }

    @Test void changedAggregateAndOverBudgetEntriesFailClosed() {
        Map<String,Object> requirement = Map.of("menu_id", 1L, "requirement_group", 0, "negated", false);
        setup(List.of(requirement));
        var selected = List.of(page(1));
        var expected = Map.of(1L, List.of(0L, 0L, 0L));
        assertThrows(ResponseStatusException.class, () -> queries.authorizeRows(context, "tree", selected, expected, (row, definition) -> fail("Invalid facts escaped")));
        when(named.queryForList(contains("FROM menu_permission_requirement FORCE INDEX"), anyMap()))
            .thenReturn(Collections.nCopies(65, requirement));
        assertThrows(AccessDeniedException.class, () -> queries.authorizeRows(context, "tree", selected, expected, (row, definition) -> fail("Invalid facts escaped")));
        verifyNoInteractions(authorization);
    }
}
