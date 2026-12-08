package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcNativeExportBudgetCountsTest {
    private static final Instant NOW = Instant.parse("2026-12-06T14:10:29Z");
    private static final String PLATFORM_ROWS = "r.tenant_id IS NULL";
    private static final String PRODUCT = "sample-a";

    private final DataSource source = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);
    private final PreparedStatement statement = mock(PreparedStatement.class);
    private final JdbcNativeExportRows reader = new JdbcNativeExportRows(source, Clock.fixed(NOW, ZoneOffset.UTC), ZoneOffset.UTC);
    private final NativeExportDatasetCatalog.Definition definition = new NativeExportDatasetCatalog().require("demo_export_usage", true);
    private final TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(source));

    @BeforeEach
    void configureJdbc() throws SQLException {
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        when(source.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenAnswer(invocation -> singleCount(25L));
    }

    @Test
    void samePlatformPopulationCountsOnceWhileEachSheetKeepsItsOwnPageSelection() throws SQLException {
        transaction.executeWithoutResult(status -> {
            var counts = reader.budgetCounts();
            var current = plan(PLATFORM_ROWS);

            assertEquals(10L, counts.countForSheet(definition, page(PRODUCT, 1), null, current, 10));
            assertEquals(5L, counts.countForSheet(definition, page(PRODUCT, 3), null, current, 10));
            assertEquals(0L, counts.countForSheet(definition, page(PRODUCT, 4), null, current, 10));
            assertEquals(25L, counts.countForSheet(definition, sheet(Map.of("productCode", PRODUCT)), null, current, 10));
        });

        verify(statement).executeQuery();
    }

    @Test
    void differentBoundValuesWithoutSqlChangesAndDifferentPredicatesCountIndependently() throws SQLException {
        transaction.executeWithoutResult(status -> {
            var counts = reader.budgetCounts();
            assertEquals(10L, counts.countForSheet(definition, page(PRODUCT, 1), null, plan(PLATFORM_ROWS), 10));
            assertEquals(10L, counts.countForSheet(definition, page("sample-b", 1), null, plan(PLATFORM_ROWS), 10));
            assertEquals(10L, counts.countForSheet(definition, page(PRODUCT, 1), null, plan("r.tenant_id IS NOT NULL"), 10));
        });

        verify(statement, times(3)).executeQuery();
    }

    @Test
    void cachedResultsDoNotBypassPolicyFreshnessOrSheetValidation() throws SQLException {
        transaction.executeWithoutResult(status -> {
            var counts = reader.budgetCounts();
            assertEquals(10L, counts.countForSheet(definition, page(PRODUCT, 1), null, plan(PLATFORM_ROWS), 10));
            var expired = new SqlPolicyQueryCompiler.Plan(PLATFORM_ROWS, Map.of(), NOW);
            assertThrows(IllegalStateException.class,
                    () -> counts.countForSheet(definition, page(PRODUCT, 2), null, expired, 10));
            var invalid = sheet(Map.of("productCode", PRODUCT, "__mode", "page", "__page", 2, "__pageSize", 10001));
            assertThrows(IllegalArgumentException.class,
                    () -> counts.countForSheet(definition, invalid, null, plan(PLATFORM_ROWS), 10));
        });

        verify(statement).executeQuery();
    }

    @Test
    void separateTransactionsCannotUseTheEarlierCount() throws SQLException {
        var earlier = transaction.execute(status -> {
            var counts = reader.budgetCounts();
            assertEquals(10L, counts.countForSheet(definition, page(PRODUCT, 1), null, plan(PLATFORM_ROWS), 10));
            return counts;
        });
        assertThrows(IllegalStateException.class,
                () -> earlier.countForSheet(definition, page(PRODUCT, 1), null, plan(PLATFORM_ROWS), 10));

        transaction.executeWithoutResult(status -> {
            assertThrows(IllegalStateException.class,
                    () -> earlier.countForSheet(definition, page(PRODUCT, 1), null, plan(PLATFORM_ROWS), 10));
            var current = reader.budgetCounts();
            assertEquals(10L, current.countForSheet(definition, page(PRODUCT, 1), null, plan(PLATFORM_ROWS), 10));
        });

        verify(statement, times(2)).executeQuery();
    }

    private static ResultSet singleCount(long count) throws SQLException {
        var rows = mock(ResultSet.class);
        var columns = mock(ResultSetMetaData.class);
        when(rows.getMetaData()).thenReturn(columns);
        when(columns.getColumnCount()).thenReturn(1);
        when(rows.next()).thenReturn(true, false);
        when(rows.getLong(1)).thenReturn(count);
        return rows;
    }

    private static SqlPolicyQueryCompiler.Plan plan(String predicate) {
        return new SqlPolicyQueryCompiler.Plan(predicate, Map.of(), NOW.plusSeconds(60));
    }

    private static NativeExportRequest.Sheet page(String product, int page) {
        return sheet(Map.of("productCode", product, "__mode", "page", "__page", page, "__pageSize", 10));
    }

    private static NativeExportRequest.Sheet sheet(Map<String, Object> filters) {
        return new NativeExportRequest.Sheet("Usage", "demo_export_usage", filters,
                List.of(new NativeExportRequest.Column("ID", "id", List.of(), Map.of())), null, Map.of());
    }
}
