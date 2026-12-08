package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.*;

/** Executable implementation and trustworthy fact types. Contains no customer permission or ALLOW rule. */
public record ExecutionContract(String resourceType, Set<String> executionPoints, AttributeSchema attributeSchema, FieldAccess.Capabilities fieldCapabilities,
        Map<String,List<Set<String>>> entryChecks, Map<String,Map<String,ConditionalChecks>> conditionalChecks,
        List<WorkloadDependency> workloadDependencies) {
    public ExecutionContract(String resourceType, Set<String> executionPoints, AttributeSchema attributeSchema,
            FieldAccess.Capabilities fieldCapabilities, Map<String,List<Set<String>>> entryChecks,
            Map<String,Map<String,ConditionalChecks>> conditionalChecks) {
        this(resourceType, executionPoints, attributeSchema, fieldCapabilities, entryChecks, conditionalChecks, List.of());
    }
    public ExecutionContract(String resourceType, Set<String> executionPoints, AttributeSchema attributeSchema) {this(resourceType,executionPoints,attributeSchema,null,Map.of(),Map.of());}
    public ExecutionContract(String resourceType, Set<String> executionPoints, AttributeSchema attributeSchema, FieldAccess.Capabilities fieldCapabilities) {this(resourceType,executionPoints,attributeSchema,fieldCapabilities,Map.of(),Map.of());}
    public ExecutionContract(String resourceType, Set<String> executionPoints, AttributeSchema attributeSchema, FieldAccess.Capabilities fieldCapabilities, Map<String,List<Set<String>>> entryChecks) {this(resourceType,executionPoints,attributeSchema,fieldCapabilities,entryChecks,Map.of());}
    public ExecutionContract {
        PolicyModel.requireText(resourceType, "resource type");
        executionPoints = Set.copyOf(executionPoints);
        if (executionPoints.isEmpty()) throw new IllegalArgumentException("Execution points required");
        executionPoints.forEach(p -> PolicyModel.requireText(p, "execution point"));
        Objects.requireNonNull(attributeSchema, "attributeSchema");
        var ownedPoints=executionPoints;var checks=new HashMap<String,List<Set<String>>>();
        Objects.requireNonNull(entryChecks,"entryChecks").forEach((entry,alternatives)->{
            if(!ownedPoints.contains(entry)||alternatives==null||alternatives.isEmpty()||alternatives.size()>16)
                throw new IllegalArgumentException("Explicit bounded entry checks required");
            var groups=new ArrayList<Set<String>>();
            for(var alternative:alternatives){
                var group=Set.copyOf(alternative);
                if(!group.contains(entry)||group.size()>64)throw new IllegalArgumentException("Each entry alternative must include its own execution point");
                group.forEach(point->PolicyModel.requireText(point,"checked execution point"));groups.add(group);
            }
            checks.put(entry,List.copyOf(groups));
        });
        entryChecks=Map.copyOf(checks);
        var conditions=new HashMap<String,Map<String,ConditionalChecks>>();
        Objects.requireNonNull(conditionalChecks,"conditionalChecks").forEach((point,variants)->{
            if(!ownedPoints.contains(point)||!checks.containsKey(point)||variants==null||variants.isEmpty()||variants.size()>32)
                throw new IllegalArgumentException("Conditional checks require a reviewed entry and bounded named variants");
            var copy=new HashMap<String,ConditionalChecks>();
            variants.forEach((name,variant)->{
                if(name==null||!name.matches("[a-z][a-z0-9-]{0,99}")||variant==null)
                    throw new IllegalArgumentException("Canonical conditional check variant required");
                for(var group:variant.alternatives()) {
                    if(!group.contains(point)||checks.get(point).stream().noneMatch(group::containsAll))
                        throw new IllegalArgumentException("Conditional branch must retain its unconditional entry checks");
                }
                copy.put(name,variant);
            });
            conditions.put(point,Map.copyOf(copy));
        });
        conditionalChecks=Map.copyOf(conditions);
        workloadDependencies = List.copyOf(workloadDependencies);
        var seen = new HashSet<List<String>>();
        for (var dependency : workloadDependencies) {
            if (!ownedPoints.contains(dependency.executionPoint()))
                throw new IllegalArgumentException("Workload dependency must belong to an owned execution point");
            if (!seen.add(List.of(dependency.executionPoint(), dependency.workloadCode(), dependency.phase().name())))
                throw new IllegalArgumentException("Duplicate workload dependency");
        }
    }

    /** Unconditional checks for the requesting subject. Conditional branches are declared separately;
     * object, credential and original-workload checks remain executable code. */
    public ExecutionContract withPrimaryChecks() {
        return withPrimaryChecks(executionPoints.toArray(String[]::new));
    }
    public ExecutionContract withPrimaryChecks(String... reviewedPoints) {
        var checks=new HashMap<String,List<Set<String>>>();
        checks.putAll(entryChecks);
        for(String point:reviewedPoints)checks.put(point,List.of(Set.of(point)));
        return new ExecutionContract(resourceType,executionPoints,attributeSchema,fieldCapabilities,checks,conditionalChecks,workloadDependencies);
    }

    /** OR between alternatives, AND within each alternative. Values are execution points, never permission codes. */
    public ExecutionContract withEntryChecks(String point,List<Set<String>> alternatives) {
        var checks=new HashMap<>(entryChecks);checks.put(point,alternatives);
        return new ExecutionContract(resourceType,executionPoints,attributeSchema,fieldCapabilities,checks,conditionalChecks,workloadDependencies);
    }

    /** A real server-selected branch; never a caller-selected authorization alternative or an automatic grant. */
    public record ConditionalChecks(String when, List<Set<String>> alternatives) {
        public ConditionalChecks {
            PolicyModel.requireText(when,"conditional execution predicate");
            if(when.length()>500||alternatives==null||alternatives.isEmpty()||alternatives.size()>16)
                throw new IllegalArgumentException("Bounded conditional checks required");
            alternatives=alternatives.stream().map(group->{
                var copy=Set.copyOf(group);
                if(copy.isEmpty()||copy.size()>64)throw new IllegalArgumentException("Bounded conditional check group required");
                copy.forEach(point->PolicyModel.requireText(point,"conditional execution point"));return copy;
            }).toList();
        }
    }

    public ExecutionContract withConditionalChecks(String point,String variant,String when,List<Set<String>> alternatives) {
        var result=new HashMap<>(conditionalChecks);
        var branches=new HashMap<>(result.getOrDefault(point,Map.of()));
        if(branches.putIfAbsent(variant,new ConditionalChecks(when,alternatives))!=null)
            throw new IllegalArgumentException("Duplicate conditional check variant");
        result.put(point,Map.copyOf(branches));
        return new ExecutionContract(resourceType,executionPoints,attributeSchema,fieldCapabilities,entryChecks,result,workloadDependencies);
    }

    /** The stage at which an entry requires the named workload identity. */
    public enum WorkloadPhase { SUBMIT }

    /** Module-owned execution metadata. Grants and live workload availability are evaluated separately. */
    public record WorkloadDependency(String executionPoint, String workloadCode, String displayName, WorkloadPhase phase) {
        public WorkloadDependency {
            PolicyModel.requireText(executionPoint, "execution point");
            PolicyModel.requireText(displayName, "workload display name");
            if (workloadCode == null || workloadCode.length() > 64 || !workloadCode.matches("[a-z][a-z0-9]*(?:-[a-z0-9]+)*"))
                throw new IllegalArgumentException("Canonical workload principal id required");
            Objects.requireNonNull(phase, "workload phase");
        }
    }

    public ExecutionContract withWorkloadDependency(WorkloadDependency dependency) {
        var dependencies = new ArrayList<>(workloadDependencies);
        dependencies.add(dependency);
        return new ExecutionContract(resourceType, executionPoints, attributeSchema, fieldCapabilities,
            entryChecks, conditionalChecks, dependencies);
    }

    public record Module(String id, Collection<ExecutionContract> operations) {
        public Module {
            PolicyModel.requireText(id, "module id");
            operations = List.copyOf(operations);
            if (operations.isEmpty()) throw new IllegalArgumentException("Empty execution module");
        }
    }

    public record Registry(Collection<ExecutionContract> operations) {
        public Registry { operations = List.copyOf(operations); }
    }

    /** Actual command dispatch contract, not a customer permission or an authorization rule. */
    public record HttpCommand(String method,String template,String commandKey,String tenantExecutionPoint,String platformExecutionPoint) {
        public HttpCommand {
            if (!Set.of("GET","POST","PUT","PATCH","DELETE").contains(method) || template==null || !template.startsWith("/")
                    || commandKey==null || !commandKey.matches("[A-Za-z][A-Za-z0-9_-]{0,99}"))
                throw new IllegalArgumentException("Explicit HTTP command dispatch required");
            PolicyModel.requireText(tenantExecutionPoint,"tenant command execution point");
            PolicyModel.requireText(platformExecutionPoint,"platform command execution point");
        }
    }

    public static OperationRegistry.Module materialize(Module contract, OperationRegistry configured) {
        return new OperationRegistry.Module(contract.id(), materialize(contract.operations(), configured));
    }

    public static OperationRegistry materialize(Registry contract, OperationRegistry configured) {
        return new OperationRegistry(materialize(contract.operations(), configured));
    }

    private static List<OperationRegistry.Operation> materialize(Collection<ExecutionContract> contracts,
            OperationRegistry configured) {
        var operations = new LinkedHashMap<String, OperationRegistry.Operation>();
        for (var contract : contracts) {
            var operation = configured.requireExecutionPoints(contract.executionPoints());
            if (!operation.resourceType().equals(contract.resourceType())
                    || !operation.attributeSchema().equals(contract.attributeSchema())
                    || !Objects.equals(operation.fieldCapabilities(),contract.fieldCapabilities()))
                throw new IllegalArgumentException("Configured operation disagrees with executable fact contract");
            operations.put(operation.action(), operation);
        }
        return List.copyOf(operations.values());
    }
}
