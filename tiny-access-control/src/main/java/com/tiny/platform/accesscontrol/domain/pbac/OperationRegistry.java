package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Immutable module-owned action registry. It contains no legacy aliases or inferred actions. */
public final class OperationRegistry {
    private final Map<String, Operation> operations;
    private final Map<String, String> executionBindings;
    private final java.util.function.Supplier<OperationRegistry> configuration;
    private final String configurationVersion;
    private final Set<String> tenantTemplateAllowed;

    public record Operation(String action, String resourceType, Set<String> executionPoints, AttributeSchema attributeSchema, FieldAccess.Capabilities fieldCapabilities) {
        public Operation(String action,String resourceType,Set<String> executionPoints,AttributeSchema attributeSchema) {
            this(action,resourceType,executionPoints,attributeSchema,null);
        }
        public Operation {
            Objects.requireNonNull(attributeSchema, "attributeSchema");
            PolicyModel.requireAction(action);
            PolicyModel.requireText(resourceType, "resource type");
            executionPoints = Set.copyOf(executionPoints);
            if (executionPoints.isEmpty()) {
                throw new IllegalArgumentException("An operation requires a final execution point");
            }
            executionPoints.forEach(point -> PolicyModel.requireText(point, "execution point"));
        }
    }

    public OperationRegistry(Collection<Operation> definitions) {
        this(definitions, "UNVERSIONED");
    }

    public OperationRegistry(Collection<Operation> definitions, String configurationVersion) {
        this(definitions, configurationVersion, Set.of());
    }

    public OperationRegistry(Collection<Operation> definitions, String configurationVersion, Set<String> tenantTemplateAllowed) {
        this.configuration = null;
        this.configurationVersion = Objects.requireNonNull(configurationVersion);
        this.tenantTemplateAllowed = Set.copyOf(tenantTemplateAllowed);
        Objects.requireNonNull(definitions, "definitions");
        Map<String, Operation> actions = new HashMap<>();
        Map<String, String> bindings = new HashMap<>();
        for (Operation operation : definitions) {
            if (actions.putIfAbsent(operation.action(), operation) != null) {
                throw new IllegalArgumentException("Duplicate action: " + operation.action());
            }
            for (String point : operation.executionPoints()) {
                if (bindings.putIfAbsent(point, operation.action()) != null) {
                    throw new IllegalArgumentException("Ambiguous execution point: " + point);
                }
            }
        }
        operations = Map.copyOf(actions);
        executionBindings = Map.copyOf(bindings);
        if (!operations.keySet().containsAll(this.tenantTemplateAllowed))
            throw new IllegalArgumentException("Tenant template allowance references unknown action");
    }

    private OperationRegistry(java.util.function.Supplier<OperationRegistry> configuration) {
        this.configuration = Objects.requireNonNull(configuration);
        this.configurationVersion = null;
        this.operations = Map.of();
        this.executionBindings = Map.of();
        this.tenantTemplateAllowed = Set.of();
    }

    /** Live configuration read from the authoritative store; no code declaration fallback. */
    public static OperationRegistry configured(java.util.function.Supplier<OperationRegistry> configuration) {
        return new OperationRegistry(configuration);
    }

    /** Resolve one immutable catalog, including its current execution bindings, for a single inspection. */
    public OperationRegistry snapshot() {
        return configuration == null ? this : current();
    }

    public String configurationVersion() {
        return configuration == null ? configurationVersion : current().configurationVersion();
    }

    public boolean allowsTenantTemplate(String action) {
        if (configuration != null) return current().allowsTenantTemplate(action);
        requireAction(action);
        return tenantTemplateAllowed.contains(action);
    }

    public Set<String> tenantTemplateActions() {
        return configuration == null ? tenantTemplateAllowed : current().tenantTemplateActions();
    }

    private OperationRegistry current() {
        var current = Objects.requireNonNull(configuration.get(), "operation configuration");
        if (current == this || current.configuration != null)
            throw new IllegalStateException("Concrete operation configuration snapshot required");
        return current;
    }

    /** Code-owned module contributions; duplicate modules/actions/bindings are startup errors. */
    public record Module(String id, Collection<Operation> operations) {
        public Module {
            PolicyModel.requireText(id, "module id");
            operations = java.util.List.copyOf(operations);
            if (operations.isEmpty()) { throw new IllegalArgumentException("Empty security metadata module"); }
        }
    }

    public static OperationRegistry aggregate(Collection<Module> modules) {
        Set<String> ids = new java.util.HashSet<>();
        java.util.List<Operation> definitions = new java.util.ArrayList<>();
        for (Module module : modules) {
            if (!ids.add(module.id())) { throw new IllegalArgumentException("Duplicate metadata module"); }
            definitions.addAll(module.operations());
        }
        if (definitions.isEmpty()) { throw new IllegalArgumentException("No security metadata modules"); }
        return new OperationRegistry(definitions);
    }

    public java.util.List<Operation> operations() {
        if (configuration != null) return current().operations();
        return operations.values().stream().sorted(java.util.Comparator.comparing(Operation::action)).toList();
    }

    public Operation requireAction(String action) {
        if (configuration != null) return current().requireAction(action);
        Operation operation = operations.get(action);
        if (operation == null) { throw new IllegalArgumentException("Unregistered action"); }
        return operation;
    }

    public Operation requireExecutionPoint(String point) {
        if (configuration != null) return current().requireExecutionPoint(point);
        String action = executionBindings.get(point);
        if (action == null) { throw new IllegalArgumentException("Unregistered execution point"); }
        return operations.get(action);
    }

    /** A business execution group cannot silently split into unrelated permissions. */
    public Operation requireExecutionPoints(Set<String> points) {
        if (configuration != null) return current().requireExecutionPoints(points);
        if (points.isEmpty()) throw new IllegalArgumentException("Execution group required");
        Operation result = null;
        for (String point : points) {
            Operation operation = requireExecutionPoint(point);
            if (result != null && !result.action().equals(operation.action()))
                throw new IllegalArgumentException("Execution group has conflicting permission mappings");
            result = operation;
        }
        return result;
    }
}
