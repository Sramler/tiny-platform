package com.tiny.platform.testsupport;

import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;

/** Test configurations only. The default follows the fresh-install catalog and later operation migrations. */
public final class OperationConfigurationFixture {
    private static final Pattern DEFINITION = Pattern.compile(
        "\\('([^']+)','([^']+)','([^']+)',([01]),\\d+,(?:NULL|'([^']+)')\\)[,;]");
    private static final Pattern BINDING = Pattern.compile("\\('([^']+)','([^']+)',\\d+\\)[,;]");
    private static final Set<String> EXPORT_QUERY_POINTS = Set.of("platform.export.task.list",
        "platform.export.task.read", "tenant.export.task.list", "tenant.export.task.read");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private OperationConfigurationFixture() {}

    public static OperationRegistry load() {
        return Current.REGISTRY;
    }

    public static OperationRegistry historicalOwnership() {
        return Historical.REGISTRY;
    }

    public static OperationRegistry compose(Collection<OperationRegistry.Module> extensions) {
        var current = load();
        var definitions = new ArrayList<>(current.operations());
        extensions.forEach(module -> definitions.addAll(module.operations()));
        return new OperationRegistry(definitions, current.configurationVersion(), current.tenantTemplateActions());
    }

    private static final class Current {
        private static final OperationRegistry REGISTRY = readConfiguration(true);
    }

    private static final class Historical {
        private static final OperationRegistry REGISTRY = HistoricalOwnershipConfiguration.load();
    }

    private record Fact(PolicyModel.Namespace namespace, String name, AttributeSchema.Type type) {}

    static List<String> resourceLines(String name) {
        var input = OperationConfigurationFixture.class.getResourceAsStream(name);
        if (input == null) throw new IllegalStateException("Missing operation test resource " + name);
        try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            return reader.lines().toList();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public static OperationRegistry historicalCrud() {
        return readConfiguration(false);
    }

    private static OperationRegistry readConfiguration(boolean includeTaskId) {
        var lines = resourceLines("contracts-v614.sql");
        var bindings = new HashMap<String, Set<String>>();
        for (var row : rows(lines, "operation_execution_binding", BINDING)) {
            String point = row.group(1), action = row.group(2);
            if (!bindings.computeIfAbsent(action, ignored -> new HashSet<>()).add(point))
                throw new IllegalStateException("Duplicate baseline execution point " + point);
        }
        var operations = new ArrayList<OperationRegistry.Operation>();
        var templateActions = new HashSet<String>();
        var ownerPoints = new HashSet<String>();
        for (var row : rows(lines, "operation_definition", DEFINITION)) {
            String action = row.group(1), resource = row.group(2);
            var points = bindings.remove(action);
            if (points == null) throw new IllegalStateException("Unbound baseline action " + action);
            var attributes = new HashMap<PolicyModel.Attribute, AttributeSchema.Type>();
            for (var fact : JSON.readValue(json(row.group(3)), Fact[].class)) {
                var key = new PolicyModel.Attribute(fact.namespace(), fact.name());
                if (attributes.put(key, fact.type()) != null) throw new IllegalStateException("Duplicate fact for " + action);
            }
            // Migration 622 extends only the four independent export task queries.
            if (!java.util.Collections.disjoint(points, EXPORT_QUERY_POINTS)) {
                if (points.size() != 1 || !"export-task".equals(resource)) throw new IllegalStateException("Unexpected export binding " + action);
                attributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "ownerId"), AttributeSchema.Type.TEXT);
                ownerPoints.addAll(points);
            }
            if (includeTaskId && "workflow-task".equals(resource)) {
                attributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "taskId"), AttributeSchema.Type.TEXT);
            }
            var capabilities = row.group(5) == null ? null : JSON.readValue(json(row.group(5)), FieldAccess.Capabilities.class);
            operations.add(new OperationRegistry.Operation(action, resource, points, new AttributeSchema(attributes), capabilities));
            if ("1".equals(row.group(4))) templateActions.add(action);
        }
        if (!bindings.isEmpty() || !ownerPoints.equals(EXPORT_QUERY_POINTS))
            throw new IllegalStateException("Incomplete fresh-install operation configuration");
        // The historical CRUD fixture stops before both the taskId and release migrations.
        if (!includeTaskId) {
            return new OperationRegistry(operations, "test-614+622", templateActions);
        }
        // Migration 632 registers an independent release action after the frozen snapshot.
        // Its trusted facts are copied from the claim action, which already carries the 628 taskId.
        var claim = operations.stream().filter(operation -> "workflow:task:claim".equals(operation.action()))
            .findFirst().orElseThrow();
        operations.add(new OperationRegistry.Operation("workflow:task:release", claim.resourceType(),
            Set.of("workflow-task.release"), claim.attributeSchema(), claim.fieldCapabilities()));
        return new OperationRegistry(operations, "test-fresh-install-614+622+628+632", templateActions);
    }

    // The versioned dump writes one tuple per line. Refuse an unexpected tuple shape instead of skipping it.
    private static List<MatchResult> rows(List<String> lines, String table, Pattern pattern) {
        String insert = "INSERT INTO `" + table + "` ";
        boolean reading = false;
        var result = new ArrayList<MatchResult>();
        for (String line : lines) {
            if (!reading) {
                reading = line.startsWith(insert);
                continue;
            }
            var row = pattern.matcher(line.strip());
            if (!row.matches()) throw new IllegalStateException("Unexpected fixture row in " + table);
            result.add(row.toMatchResult());
            if (line.endsWith(";")) return result;
        }
        throw new IllegalStateException("Missing or incomplete fixture table " + table);
    }

    private static String json(String sqlString) {
        return sqlString.replace("\\\"", "\"");
    }
}
