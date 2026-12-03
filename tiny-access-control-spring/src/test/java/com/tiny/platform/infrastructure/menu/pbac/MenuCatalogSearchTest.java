package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuQuery;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MenuCatalogSearchTest {
    private String statement;
    private Map<String,?> bindings;

    @ParameterizedTest
    @ValueSource(strings = {"title", "name", "path"})
    void searchesAuthorizedPagesAtEveryDepthBeforePagination(String column) {
        String keyword = switch (column) {
            case "title" -> "租户用户代管";
            case "name" -> "tenant-stewardship";
            default -> "/platform/users/tenant-stewardship";
        };
        search(null, new MenuQuery(column.equals("name") ? keyword : null, column.equals("title") ? keyword : null,
            column.equals("path") ? keyword : null, null, true, 25, 5));
        assertFalse(statement.contains("m.parent_id IS NULL"));
        assertFalse(statement.contains("m.parent_id=:parent"));
        assertTrue(statement.contains("m." + column + " LIKE :" + column));
        assertEquals("%" + keyword + "%", bindings.get(column));
        assertTrue(statement.contains("m.tenant_id <=> :owner"));
        assertTrue(statement.contains("m.resource_level=:level"));
        assertEquals("PLATFORM", bindings.get("level"));
        assertTrue(statement.contains("m.id<>:restricted"));
        assertEquals(17L, bindings.get("restricted"));
        assertTrue(statement.endsWith("LIMIT :limit OFFSET :offset"));
        assertEquals(25, bindings.get("limit"));
        assertEquals(5, bindings.get("offset"));
    }

    @Test
    void statusOnlyAndBlankTextBrowseRoots() {
        search(3L, new MenuQuery(" ", null, null, null, true, 10, 0));
        assertTrue(statement.contains("m.parent_id IS NULL"));
        assertTrue(statement.contains("m.enabled=:enabled"));
        assertFalse(statement.contains(" LIKE "));
        assertEquals(3L, bindings.get("owner"));
        assertEquals("TENANT", bindings.get("level"));
    }

    @Test
    void explicitParentAndKeywordBothRestrictTheResult() {
        search(3L, new MenuQuery(null, "成员", null, 42L, null, 10, 0));
        assertTrue(statement.contains("m.parent_id=:parent"));
        assertFalse(statement.contains("m.parent_id IS NULL"));
        assertTrue(statement.contains("m.title LIKE :title"));
        assertEquals(42L, bindings.get("parent"));
        assertEquals(3L, bindings.get("owner"));
    }

    private void search(Long tenant, MenuQuery query) {
        var named = new NamedParameterJdbcTemplate(mock(DataSource.class)) {
            @Override public <T> List<T> query(String sql, Map<String,?> parameters, RowMapper<T> mapper) {
                statement = sql;
                bindings = parameters;
                return List.of();
            }
        };
        var authorization = mock(MenuTransaction.class);
        var context = new MenuTransaction.Context(1L, tenant, "carrier", "list", null, null, null, null, null, null,
            com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        when(authorization.execute(eq("carrier"), eq("list"), any())).thenAnswer(invocation ->
            invocation.<Function<MenuTransaction.Context,?>>getArgument(2).apply(context));
        when(authorization.plan(eq(context), any())).thenReturn(new SqlPolicyQueryCompiler.Plan(
            "m.id<>:restricted", Map.of("restricted",17L), Instant.MAX));
        var queries = new MenuQueries(mock(DataSource.class), authorization, new ObjectMapper());
        ReflectionTestUtils.setField(queries, "named", named);
        queries.list(query, "list");
    }
}
