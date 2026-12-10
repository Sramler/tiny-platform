package com.tiny.platform.testsupport;

import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.Operation;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Attribute;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Namespace;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Compatibility configuration used by tests of the historical ownership mappings. */
final class HistoricalOwnershipConfiguration {
    private static final Set<String> RETIRED_ACTIONS = Set.of(
        "system:user:credential:read", "system:user:credential:replace");
    private static final Pattern ATTRIBUTE = Pattern.compile(
        "Attribute\\[namespace=([A-Z]+), name=([^]]+)\\]=([A-Z]+)");

    private HistoricalOwnershipConfiguration() {}

    static OperationRegistry load() {
        var definitions = readHistoricalOperations();
        // Later membership, recovery and workload registrations all have tenant_template_allowed=FALSE.
        var tenantTemplateActions = definitions.stream()
            .map(Operation::action)
            .filter(action -> !action.startsWith("platform:") && !action.startsWith("workflow:platform:")
                && !action.equals("scheduling:result:discard"))
            .collect(Collectors.toSet());

        addMembershipOperations(definitions);
        addRetryOperations(definitions);
        addWorkloadOperations(definitions);
        addReleaseOperation(definitions);
        return new OperationRegistry(definitions, "frozen-test-configuration", tenantTemplateActions);
    }

    private static List<Operation> readHistoricalOperations() {
        var capabilitiesByAction = readFieldCapabilities();
        var bindingsByAction = new HashMap<String, Set<String>>();
        var bindings = OperationConfigurationFixture.resourceLines("test-execution-bindings.tsv");
        for (String line : bindings.subList(1, bindings.size())) {
            String[] binding = line.split("\t", -1);
            bindingsByAction.computeIfAbsent(binding[1], action -> new TreeSet<>()).add(binding[0]);
        }

        var lines = new ArrayList<>(OperationConfigurationFixture.resourceLines("before-runtime-operation-contracts.tsv"));
        lines.addAll(OperationConfigurationFixture.resourceLines("test-result-discard-operations.tsv"));
        var definitions = new ArrayList<Operation>();
        for (String line : lines) {
            String[] columns = line.split("\t", -1);
            String action = columns[0];
            if (RETIRED_ACTIONS.contains(action)) continue;

            String resource = columns[1];
            String pointList = columns[2];
            var points = new TreeSet<>(List.of(pointList.substring(1, pointList.length() - 1).split(", ")));
            points.addAll(bindingsByAction.getOrDefault(action, Set.of()));
            definitions.add(new Operation(action, resource, points, readAttributes(resource, columns[3]),
                capabilitiesByAction.get(action)));
        }
        return definitions;
    }

    private static Map<String, FieldAccess.Capabilities> readFieldCapabilities() {
        var lines = OperationConfigurationFixture.resourceLines("test-operation-field-capabilities.tsv");
        var capabilities = new HashMap<String, FieldAccess.Capabilities>();
        for (String line : lines.subList(1, lines.size())) {
            String[] columns = line.split("\t", -1);
            if (columns.length != 3) throw new IllegalArgumentException("Exact test field configuration required");
            Set<String> readable = columns[1].isEmpty() ? Set.of() : Set.of(columns[1].split(","));
            Set<String> writable = columns[2].isEmpty() ? Set.of() : Set.of(columns[2].split(","));
            capabilities.put(columns[0], new FieldAccess.Capabilities(readable, writable));
        }
        return capabilities;
    }

    private static AttributeSchema readAttributes(String resource, String column) {
        var attributes = new HashMap<Attribute, AttributeSchema.Type>();
        var matcher = ATTRIBUTE.matcher(column);
        while (matcher.find()) {
            var attribute = new Attribute(Namespace.valueOf(matcher.group(1)), matcher.group(2));
            attributes.put(attribute, AttributeSchema.Type.valueOf(matcher.group(3)));
        }
        // 622 extends the four task queries recorded in the historical contract input.
        if (resource.equals("export-task")) {
            attributes.put(new Attribute(Namespace.RESOURCE, "ownerId"), AttributeSchema.Type.TEXT);
        }
        if (resource.equals("workflow-task")) {
            attributes.put(new Attribute(Namespace.RESOURCE, "taskId"), AttributeSchema.Type.TEXT);
        }
        return new AttributeSchema(attributes);
    }

    private static void addMembershipOperations(List<Operation> definitions) {
        var resume = findByPoint(definitions, "tenant-membership.resume");
        var commands = Map.of("join", "join", "invite", "invite", "accept", "invitation.accept");
        commands.forEach((verb, point) -> definitions.add(new Operation("identity:membership:" + verb,
            resume.resourceType(), Set.of("tenant-membership." + point), resume.attributeSchema())));

        // Migration 538 copies the corresponding tenant command's facts into each platform-only action.
        for (String verb : List.of("join", "remove")) {
            var tenantCommand = findByPoint(definitions, "tenant-membership." + verb);
            definitions.add(new Operation("platform:tenant:membership:" + verb, tenantCommand.resourceType(),
                Set.of("platform-tenant-membership." + verb), tenantCommand.attributeSchema()));
        }
    }

    private static void addReleaseOperation(List<Operation> definitions) {
        // Migration 632 registers an independent task-release action with the claim action's facts.
        var claim = findByPoint(definitions, "workflow-task.claim");
        definitions.add(new Operation("workflow:task:release", claim.resourceType(),
            Set.of("workflow-task.release"), claim.attributeSchema()));
    }

    private static Operation findByPoint(List<Operation> definitions, String point) {
        return definitions.stream().filter(operation -> operation.executionPoints().contains(point))
            .findFirst().orElseThrow();
    }

    private static void addRetryOperations(List<Operation> definitions) {
        // Migration 525 registers independent recovery permissions for the two scopes.
        var facts = new HashMap<Attribute, AttributeSchema.Type>();
        facts.put(new Attribute(Namespace.SUBJECT, "id"), AttributeSchema.Type.TEXT);
        facts.put(new Attribute(Namespace.ENVIRONMENT, "recentTotp"), AttributeSchema.Type.TEXT);
        for (String field : List.of("id", "tenantId", "revision", "dispatchRevision", "status", "inputHash", "productCode")) {
            facts.put(new Attribute(Namespace.RESOURCE, field), AttributeSchema.Type.TEXT);
        }
        facts.put(new Attribute(Namespace.RESOURCE, "selectedCount"), AttributeSchema.Type.INTEGER);
        var schema = new AttributeSchema(facts);
        definitions.add(new Operation("demo:generation:retry", "native-demo-generation-control",
            Set.of("demo.generation.retry.tenant"), schema));
        definitions.add(new Operation("platform:demo:generation:retry", "native-demo-generation-control",
            Set.of("demo.generation.retry.platform"), schema));
    }

    private static void addWorkloadOperations(List<Operation> definitions) {
        var facts = new HashMap<Attribute, AttributeSchema.Type>();
        facts.put(new Attribute(Namespace.SUBJECT, "id"), AttributeSchema.Type.TEXT);
        for (String field : List.of("id", "principalId", "targetAction", "targetResourceType", "targetScopeType", "targetScopeId")) {
            facts.put(new Attribute(Namespace.RESOURCE, field), AttributeSchema.Type.TEXT);
        }
        facts.put(new Attribute(Namespace.RESOURCE, "generation"), AttributeSchema.Type.INTEGER);
        var schema = new AttributeSchema(facts);
        for (String verb : List.of("read", "propose", "approve", "revoke")) {
            definitions.add(new Operation("platform:workload-source:" + verb, "workload-source",
                Set.of("workload-source." + verb), schema));
        }
    }
}
