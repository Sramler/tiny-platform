package com.tiny.platform.workflow.camunda7.pbac;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/** Persistence-port tests; real MySQL lock/isolation verification remains a separate integration gate. */
class WorkflowQueryRowsTest {
    private static final WorkflowQueryRows.Source TASKS = new WorkflowQueryRows.Source(
        "t.*,t.ASSIGNEE_ AS assignee_id", "ACT_RU_TASK", "t", "", "t.TENANT_ID_ <=> :queryTenant");
    private static final String PREDICATE = "(w.assignee_id=:actor OR w.assignee_id IS NULL)"
        + " AND NOT (w.NAME_=:deniedName) AND LOCATE(:name,w.NAME_)>0";
    private static final Map<String, Object> PARAMETERS = Map.of(
        "queryTenant", "7", "actor", "42", "deniedName", "secret", "name", "review");

    @BeforeEach void beginTransaction() { TransactionSynchronizationManager.setActualTransactionActive(true); }
    @AfterEach void clearTransaction() { TransactionSynchronizationManager.clear(); }

    static Stream<Arguments> emptyPages() {
        return Stream.of(Arguments.of(0L, 0, 20), Arguments.of(25L, Integer.MAX_VALUE, 200));
    }

    @ParameterizedTest @MethodSource("emptyPages")
    void emptyAndLargeOffsetPagesNeverLockBusinessRows(long total, int page, int size) {
        var jdbc = new RecordingJdbc(total, List.of(), List.of());

        var result = read(jdbc, page, size);

        assertEquals(total, result.total());
        assertTrue(result.rows().isEmpty());
        assertEquals(2, jdbc.calls.size());
        assertTrue(jdbc.calls.stream().noneMatch(call -> call.sql().contains("FOR SHARE")));
        assertEquals((long) page * size, jdbc.calls.get(1).parameters().get("offset"));
        assertEquals(size, jdbc.calls.get(1).parameters().get("limit"));
    }

    @Test void largeScopeLocksOnlySelectedIdsAndMapsCurrentRowsInSnapshotOrder() {
        var z = task("task-z");
        var a = task("task-a");
        var jdbc = new RecordingJdbc(500_000L, List.of(z, a), List.of(a, z));

        var result = read(jdbc, 23, 2);

        assertEquals(500_000L, result.total());
        assertEquals(List.of("current:task-z", "current:task-a"), result.rows());
        assertEquals(3, jdbc.calls.size());
        var count = jdbc.calls.get(0);
        var page = jdbc.calls.get(1);
        var locked = jdbc.calls.get(2);
        assertTrue(count.sql().startsWith("SELECT COUNT(*)"));
        assertFalse(count.sql().contains("FOR SHARE"));
        assertFalse(page.sql().contains("FOR SHARE"));
        assertTrue(page.sql().endsWith("LIMIT :limit OFFSET :offset"));
        assertEquals(List.of("task-a", "task-z"), locked.parameters().get("workflowPageIds"));
        assertTrue(locked.sql().contains("ACT_RU_TASK t FORCE INDEX (PRIMARY) WHERE t.ID_ IN (:workflowPageIds) AND t.TENANT_ID_ <=> :queryTenant"));
        assertTrue(locked.sql().contains("ORDER BY t.ID_ ASC LIMIT 18446744073709551615 FOR SHARE) w WHERE " + PREDICATE));
        assertFalse(locked.sql().contains("OFFSET"));
        assertFalse(locked.sql().contains("LIMIT :limit"));
        assertFalse(PARAMETERS.containsKey("workflowPageIds"));
    }

    @Test void snapshotAndCurrentReadKeepTheSamePolicyDenyAndIntentPredicate() {
        var jdbc = new RecordingJdbc(1, List.of(task("task-1")), List.of(task("task-1")));

        read(jdbc, 0, 20);

        for (var call : jdbc.calls) {
            assertTrue(call.sql().contains(") w WHERE " + PREDICATE), call.sql());
            PARAMETERS.forEach((key, value) -> assertEquals(value, call.parameters().get(key)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"TENANT_ID_", "assignee_id", "PROC_DEF_ID_", "SUSPENSION_STATE_", "NAME_", "CREATE_TIME_"})
    void changedAuthorizationIntentOrOutputFactRejectsTheWholePage(String field) {
        var candidate = task("task-1");
        var changed = new LinkedHashMap<>(candidate);
        changed.put(field, "changed");
        var jdbc = new RecordingJdbc(1, List.of(candidate), List.of(changed));

        var error = assertThrows(ResponseStatusException.class, () -> read(jdbc, 0, 20));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
    }

    @Test void deletedRowOrCurrentPolicyDenialCannotSilentlyShortenThePage() {
        var jdbc = new RecordingJdbc(2, List.of(task("task-1"), task("task-2")), List.of(task("task-1")));

        var error = assertThrows(ResponseStatusException.class, () -> read(jdbc, 0, 20));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(jdbc.calls.get(2).sql().contains(PREDICATE));
    }

    static Stream<Arguments> equivalentIntegralRepresentations() {
        return Stream.of(Arguments.of(0L, 0), Arguments.of(1L, 1), Arguments.of((byte) 1, (short) 1),
            Arguments.of(new java.math.BigInteger("9007199254740993"), 9007199254740993L));
    }

    @ParameterizedTest @MethodSource("equivalentIntegralRepresentations")
    void materializedSqlIntegerTypesCompareByExactValue(Object snapshotValue, Object currentValue) {
        var snapshot = new LinkedHashMap<>(task("task-1"));
        var current = new LinkedHashMap<>(snapshot);
        snapshot.put("suspended", snapshotValue);
        current.put("suspended", currentValue);

        var result = read(new RecordingJdbc(1, List.of(snapshot), List.of(current)), 0, 20);

        assertEquals(List.of("current:task-1"), result.rows());
    }

    static Stream<Arguments> differentOrUnrelatedRepresentations() {
        return Stream.of(Arguments.of(0L, 1), Arguments.of(1L, 0),
            Arguments.of(9007199254740992L, new java.math.BigInteger("9007199254740993")),
            Arguments.of(1L, "1"), Arguments.of(1L, true), Arguments.of(1L, 1.0),
            Arguments.of(1L, new java.math.BigDecimal("1.00")), Arguments.of(1L, new java.math.BigDecimal("1.01")));
    }

    @ParameterizedTest @MethodSource("differentOrUnrelatedRepresentations")
    void normalizationDoesNotHideChangedValuesOrCoerceOtherTypes(Object snapshotValue, Object currentValue) {
        var snapshot = new LinkedHashMap<>(task("task-1"));
        var current = new LinkedHashMap<>(snapshot);
        snapshot.put("suspended", snapshotValue);
        current.put("suspended", currentValue);

        var error = assertThrows(ResponseStatusException.class,
            () -> read(new RecordingJdbc(1, List.of(snapshot), List.of(current)), 0, 20));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
    }

    @Test void unexpectedCurrentIdAndDuplicateCurrentIdFailClosed() {
        var selected = List.of(task("task-1"), task("task-2"));
        for (var current : List.of(List.of(task("task-1"), task("task-foreign")),
                List.of(task("task-1"), task("task-1")))) {
            var error = assertThrows(ResponseStatusException.class,
                () -> read(new RecordingJdbc(2, selected, current), 0, 20));
            assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        }
    }

    @Test void duplicateCandidateIdsNeverStartALockingQuery() {
        var jdbc = new RecordingJdbc(2, List.of(task("task-1"), task("task-1")), List.of());

        assertThrows(ResponseStatusException.class, () -> read(jdbc, 0, 20));

        assertEquals(2, jdbc.calls.size());
    }

    @Test void currentRelatedDefinitionFactsAreComparedBeforeReturningInstanceRows() {
        var source = new WorkflowQueryRows.Source("t.ID_,d.KEY_ AS process_key,d.NAME_ AS definition_name",
            "ACT_RU_EXECUTION", "t", " STRAIGHT_JOIN ACT_RE_PROCDEF d FORCE INDEX (PRIMARY) ON d.ID_=t.PROC_DEF_ID_",
            "t.TENANT_ID_ <=> :queryTenant AND t.ID_=t.PROC_INST_ID_ AND t.PARENT_ID_ IS NULL");
        var jdbc = new RecordingJdbc(1,
            List.of(Map.of("ID_", "instance-1", "process_key", "review", "definition_name", "before")),
            List.of(Map.of("ID_", "instance-1", "process_key", "review", "definition_name", "after")));

        assertThrows(ResponseStatusException.class, () -> WorkflowQueryRows.read(jdbc, source, "w.process_key=:name",
            PARAMETERS, "w.ID_ ASC", 0, 20, "w.ID_", (rs, row) -> rs.getString("ID_")));

        assertTrue(jdbc.calls.get(2).sql().contains("ACT_RU_EXECUTION t FORCE INDEX (PRIMARY) STRAIGHT_JOIN ACT_RE_PROCDEF d FORCE INDEX (PRIMARY)"));
        assertTrue(jdbc.calls.get(2).sql().contains("WHERE t.ID_ IN (:workflowPageIds) AND t.TENANT_ID_ <=> :queryTenant"));
    }

    @Test void aTransactionIsRequiredBeforeAnyQuery() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
        var jdbc = new RecordingJdbc(0, List.of(), List.of());

        assertThrows(IllegalStateException.class, () -> read(jdbc, 0, 20));

        assertTrue(jdbc.calls.isEmpty());
    }

    private static WorkflowQueryRows.Page<String> read(RecordingJdbc jdbc, int page, int size) {
        return WorkflowQueryRows.read(jdbc, TASKS, PREDICATE, PARAMETERS, "w.CREATE_TIME_ DESC,w.ID_ ASC",
            page, size, "w.ID_", (rs, row) -> "current:" + rs.getString("ID_"));
    }

    private static Map<String, Object> task(String id) {
        var row = new LinkedHashMap<String, Object>();
        row.put("ID_", id);
        row.put("TENANT_ID_", "7");
        row.put("assignee_id", null);
        row.put("PROC_DEF_ID_", "definition-1");
        row.put("SUSPENSION_STATE_", 1);
        row.put("NAME_", "review");
        row.put("CREATE_TIME_", java.sql.Timestamp.valueOf("2026-01-01 00:00:00"));
        return row;
    }

    private record Call(String sql, Map<String, ?> parameters) {}

    private static final class RecordingJdbc extends NamedParameterJdbcTemplate {
        final List<Call> calls = new ArrayList<>();
        final long total;
        final List<Map<String, Object>> candidates;
        final List<Map<String, Object>> current;

        RecordingJdbc(long total, List<Map<String, Object>> candidates, List<Map<String, Object>> current) {
            super(mock(DataSource.class));
            this.total = total;
            this.candidates = candidates;
            this.current = current;
        }

        @Override public <T> T queryForObject(String sql, Map<String, ?> values, Class<T> requiredType) {
            calls.add(new Call(sql, new HashMap<>(values)));
            return requiredType.cast(total);
        }

        @Override public List<Map<String, Object>> queryForList(String sql, Map<String, ?> values) {
            calls.add(new Call(sql, new HashMap<>(values)));
            return candidates;
        }

        @Override public <T> List<T> query(String sql, Map<String, ?> values, RowMapper<T> mapper) {
            calls.add(new Call(sql, new HashMap<>(values)));
            var result = new ArrayList<T>();
            try {
                for (var row : current) result.add(mapper.mapRow(resultSet(row), result.size()));
            } catch (SQLException exception) {
                throw new AssertionError(exception);
            }
            return result;
        }

        private static ResultSet resultSet(Map<String, Object> row) throws SQLException {
            var rs = mock(ResultSet.class);
            var metadata = mock(ResultSetMetaData.class);
            when(rs.getMetaData()).thenReturn(metadata);
            when(metadata.getColumnCount()).thenReturn(row.size());
            int index = 0;
            for (var entry : row.entrySet()) {
                ++index;
                when(metadata.getColumnLabel(index)).thenReturn(entry.getKey());
                when(rs.getObject(index)).thenReturn(entry.getValue());
                when(rs.getString(entry.getKey())).thenReturn(entry.getValue() == null ? null : entry.getValue().toString());
            }
            return rs;
        }
    }
}
