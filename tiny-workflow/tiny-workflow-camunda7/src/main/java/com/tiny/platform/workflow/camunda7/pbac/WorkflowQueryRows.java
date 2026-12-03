package com.tiny.platform.workflow.camunda7.pbac;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ColumnMapRowMapper;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/** Snapshot pagination followed by current, primary-key-bounded output validation. */
final class WorkflowQueryRows {
    private static final System.Logger LOG = System.getLogger(WorkflowQueryRows.class.getName());
    private WorkflowQueryRows() {}

    /** All SQL fragments are server-owned declarations, never request-selected identifiers. */
    record Source(String columns, String table, String alias, String joins, String boundary) {
        String snapshot() {
            return " FROM (SELECT " + columns + " FROM " + table + " " + alias + joins
                + " WHERE " + boundary + ") w WHERE ";
        }

        String locked() {
            // FORCE INDEX and the ID predicate are in the base query block: an outer filter
            // cannot restrict locks already taken by a tenant-wide derived-table query.
            // LIMIT prevents derived-table merging; FOR SHARE is inside that same block,
            // so both the base row and its explicitly joined relations are current reads.
            return " FROM (SELECT " + columns + " FROM " + table + " " + alias
                + " FORCE INDEX (PRIMARY)" + joins + " WHERE " + alias + ".ID_ IN (:workflowPageIds) AND "
                + boundary + " ORDER BY " + alias + ".ID_ ASC LIMIT 18446744073709551615 FOR SHARE) w WHERE ";
        }
    }

    record Page<T>(List<T> rows, long total) {}
    private record CurrentRow<T>(Map<String, Object> facts, T output) {}

    static <T> Page<T> read(NamedParameterJdbcTemplate jdbc, Source source, String predicate,
            Map<String, Object> parameters, String order, int page, int size, String columns, RowMapper<T> mapper) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Workflow page validation requires its owning transaction");
        }
        var values = new HashMap<>(parameters);
        long total = Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*)" + source.snapshot() + predicate, values, Long.class));
        values.put("limit", size);
        values.put("offset", (long) page * size);
        var candidates = jdbc.queryForList("SELECT w.*" + source.snapshot() + predicate
            + " ORDER BY " + order + " LIMIT :limit OFFSET :offset", values);
        // An empty or out-of-range page must not acquire any business-object locks.
        if (candidates.isEmpty()) return new Page<>(List.of(), total);

        var expected = new LinkedHashMap<String, Map<String, Object>>();
        for (var candidate : candidates) {
            Object id = candidate.get("ID_");
            if (!(id instanceof String key) || key.isBlank() || expected.put(key, candidate) != null) throw drift();
        }
        values.put("workflowPageIds", expected.keySet().stream().sorted().toList());
        var maps = new ColumnMapRowMapper();
        var current = jdbc.query("SELECT " + columns + ",w.*" + source.locked() + predicate
            + " ORDER BY " + order, values,
            (rs, row) -> new CurrentRow<>(maps.mapRow(rs, row), mapper.mapRow(rs, row)));

        if (current.size() != candidates.size()) throw drift();
        var outputs = new HashMap<String, T>();
        for (var row : current) {
            Object id = row.facts().get("ID_");
            if (!(id instanceof String key)) throw drift();
            if (!sameFacts(expected.get(key), row.facts())) {
                logFactDrift(expected.get(key), row.facts());
                throw drift();
            }
            if (outputs.put(key, row.output()) != null) throw drift();
        }
        // Preserve snapshot ordering only after every selected row has passed the current
        // policy/intent predicate and every output, ordering and authorization fact agrees.
        var rows = new ArrayList<T>(expected.size());
        for (String id : expected.keySet()) rows.add(outputs.get(id));
        return new Page<>(List.copyOf(rows), total);
    }

    private static boolean sameFacts(Map<String, Object> expected, Map<String, Object> current) {
        return expected != null && expected.keySet().equals(current.keySet())
            && expected.entrySet().stream().allMatch(entry -> sameFact(entry.getValue(), current.get(entry.getKey())));
    }

    private static boolean sameFact(Object expected, Object current) {
        if (Objects.deepEquals(expected, current)) return true;
        // MySQL exposes CASE/IS NULL expressions as Long in the merged snapshot but
        // Integer after materializing the locking derived table. Compare their exact
        // integral values, never strings, flags, floating-point values or timestamps.
        return integral(expected) && integral(current)
            && new BigInteger(expected.toString()).equals(new BigInteger(current.toString()));
    }

    private static boolean integral(Object value) {
        return value instanceof Byte || value instanceof Short || value instanceof Integer
            || value instanceof Long || value instanceof BigInteger;
    }

    private static void logFactDrift(Map<String, Object> expected, Map<String, Object> current) {
        // Never log IDs, field values, query parameters or payloads. These code-owned
        // column names and JDBC types distinguish actual drift from driver conversion.
        var types = new ArrayList<String>();
        var keys = new java.util.TreeSet<>(current.keySet());
        if (expected != null) keys.addAll(expected.keySet());
        for (String key : keys) {
            Object before = expected == null ? null : expected.get(key), after = current.get(key);
            if (expected == null || !expected.containsKey(key) || !current.containsKey(key)
                    || !sameFact(before, after)) {
                types.add(key + ":" + factType(expected, key) + "->" + factType(current, key));
            }
        }
        LOG.log(System.Logger.Level.WARNING, "Workflow query fact drift (column/JDBC types only): {0}", types);
    }

    private static String factType(Map<String, Object> row, String key) {
        if (row == null || !row.containsKey(key)) return "MISSING";
        return row.get(key) == null ? "NULL" : row.get(key).getClass().getName();
    }

    private static ResponseStatusException drift() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Workflow query changed during authorization; query again");
    }
}
