package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MenuFunctionModuleProjectionTest {
    private final NamedParameterJdbcTemplate named = mock(NamedParameterJdbcTemplate.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final MenuQueries queries = new MenuQueries(mock(DataSource.class), mock(MenuTransaction.class), mapper);

    MenuFunctionModuleProjectionTest() {
        ReflectionTestUtils.setField(queries, "named", named);
    }

    @Test
    void returnsOnlyModulesForAuthorizedPagesAndKeepsTheRelationshipInATree() {
        String route = "/platform/users/tenant-stewardship";
        var reference = menu(null, 1, route, MenuView.ProjectionKind.MENU);
        var directory = menu(null, 0, "/platform/users", MenuView.ProjectionKind.MENU);
        var masked = menu(null, 0, route, MenuView.ProjectionKind.STRUCTURAL_ANCESTOR);
        var unbound = menu(null, 1, "/another-page", MenuView.ProjectionKind.MENU);
        var parameters = Map.of("level", "PLATFORM", "paths", Set.of(route, unbound.url()));
        when(named.queryForList(contains("b.resource_level=:level AND b.route_path IN (:paths)"), eq(parameters)))
            .thenReturn(List.of(binding(route, "REFERENCE")));

        var rows = queries.withFunctionModules(context(null), List.of(reference, directory, masked, unbound));

        var module = rows.getFirst().functionModule();
        assertEquals(new MenuView.FunctionModule("tenant-user-management", "租户用户管理", true), module);
        assertEquals(module, rows.getFirst().withChildren(List.of()).functionModule());
        assertNull(rows.get(1).functionModule());
        assertFalse(mapper.writeValueAsString(rows.get(2)).contains("functionModule"));
        assertNull(rows.get(3).functionModule());
        verify(named, only()).queryForList(anyString(), eq(parameters));
    }

    @Test
    void newTenantsResolveTheDirectEntryWithoutAnotherTenantMenu() {
        String route = "/system/user";
        var parameters = Map.of("level", "TENANT", "paths", Set.of(route));
        when(named.queryForList(anyString(), eq(parameters))).thenReturn(List.of(binding(route, "DIRECT")));
        for (long tenant : List.of(1L, 98765L)) {
            var rows = queries.withFunctionModules(context(tenant), List.of(menu(tenant, 1, route, MenuView.ProjectionKind.MENU)));
            assertEquals(new MenuView.FunctionModule("tenant-user-management", "租户用户管理", false),
                rows.getFirst().functionModule());
        }
        verify(named, times(2)).queryForList(anyString(), eq(parameters));
    }

    @Test
    void crossScopeRowsAreRejectedBeforeQueryingCatalogAndDirectoriesHaveNoModule() {
        var tenantPage = menu(7L, 1, "/system/user", MenuView.ProjectionKind.MENU);
        assertThrows(AccessDeniedException.class, () -> queries.withFunctionModules(context(null), List.of(tenantPage)));
        assertThrows(AccessDeniedException.class, () -> queries.withFunctionModules(context(1L), List.of(tenantPage)));
        var directory = menu(null, 0, "/system/user", MenuView.ProjectionKind.STRUCTURAL_ANCESTOR);
        assertNull(queries.withFunctionModules(context(null), List.of(directory)).getFirst().functionModule());
        verifyNoInteractions(named);
    }

    @Test
    void maskedRelatedPagesNeverExposeTheirIdTitleOrRouteInEitherDirection() {
        var context = context(7L);
        var authorization = mock(MenuTransaction.class);
        var projection = spy(new MenuQueries(mock(DataSource.class), authorization, mapper));
        var jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var statements = new java.util.ArrayList<String>();
        var limitedQuery = new NamedParameterJdbcTemplate(mock(DataSource.class)) {
            @Override public <T> List<T> query(String sql,Map<String,?> params,org.springframework.jdbc.core.RowMapper<T> mapper) {
                assertEquals(7L, params.get("owner"));
                assertEquals("TENANT", params.get("level"));
                assertTrue(sql.contains("m.id=:allowed"));
                assertEquals(1L,params.get("allowed"));
                statements.add(sql);
                return List.of();
            }
        };
        ReflectionTestUtils.setField(projection,"jdbc",jdbc);
        ReflectionTestUtils.setField(projection,"named",limitedQuery);
        var entry = menu(7L,1,"/host/alias",MenuView.ProjectionKind.MENU);
        doReturn(List.of(entry)).when(projection).withFunctionModules(context,List.of(entry));
        doReturn(Map.of(1L,42L)).when(projection).contentLinks(context,List.of(1L));
        when(jdbc.queryForList(contains("content_page_id=?"),eq(7L),eq(1L))).thenReturn(List.of(Map.of("id",99L)));
        when(authorization.plan(eq(context),any())).thenReturn(
            new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler.Plan(
                "m.id=:allowed",Map.of("allowed",1L),java.time.Instant.MAX));
        var result = projection.withPageContents(context,List.of(entry),"api-dependents",true).getFirst();
        assertEquals(MenuView.PageLink.unavailable(),result.contentPage());
        assertEquals("{}",mapper.writeValueAsString(result.contentPage()));
        assertEquals(List.of(),result.referencedBy());
        assertNull(result.functionModule());
        assertEquals(2,statements.size());
        assertTrue(statements.getFirst().contains("m.id IN(:ids)"));
        assertTrue(statements.getLast().contains("m.content_page_id=:referencing"));
    }

    private static Map<String,Object> binding(String path, String kind) {
        return Map.of("route_path", path, "module_code", "tenant-user-management", "module_name", "租户用户管理", "entry_kind", kind);
    }

    private static MenuTransaction.Context context(Long tenant) {
        return new MenuTransaction.Context(1L, tenant, "carrier", "list", null, null, null, null, null, null, null);
    }

    private static MenuView menu(Long tenant, int type, String path, MenuView.ProjectionKind projection) {
        return new MenuView(1L, tenant, tenant == null ? "PLATFORM" : "TENANT", "name", "title", path, "",
            false, 0, "", "", false, false, type, null, true, null, true, List.of(), projection);
    }
}
