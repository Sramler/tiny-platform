package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.*;

/** Installed executable implementation contracts. Customer permissions are supplied by persistence. */
public final class OperationContracts {
    private OperationContracts() {}
    public static List<ExecutionContract.Module> modules() { return modules(contextLoader()); }
    public static List<ExecutionContract.Module> modules(ClassLoader loader) {
        var result = new ArrayList<ExecutionContract.Module>();
        ServiceLoader.load(ExecutionContractProvider.class, Objects.requireNonNull(loader))
            .forEach(provider -> result.addAll(Objects.requireNonNull(provider.modules())));
        var ids = new HashSet<String>();
        var points = new HashSet<String>();
        for (var module : result) {
            if (!ids.add(module.id())) throw new IllegalArgumentException("Duplicate execution module");
            for (var contract : module.operations()) for (String point : contract.executionPoints())
                if (!points.add(point)) throw new IllegalArgumentException("Duplicate executable point: " + point);
        }
        if (points.isEmpty()) throw new IllegalArgumentException("No executable contracts installed");
        return List.copyOf(result);
    }
    public static void validate(OperationRegistry configured) {
        var installed=modules();validateEntryChecks(installed);
        for (var module : installed) ExecutionContract.materialize(module, configured);
    }
    public static List<ExecutionContract.HttpCommand> httpCommands() {
        var result=new ArrayList<ExecutionContract.HttpCommand>();
        ServiceLoader.load(ExecutionContractProvider.class,contextLoader()).forEach(provider->result.addAll(provider.httpCommands()));
        var keys=new HashSet<String>();
        for(var command:result)if(!keys.add(command.method()+" "+command.template()+" "+command.commandKey()))
            throw new IllegalArgumentException("Duplicate HTTP command implementation");
        return List.copyOf(result);
    }
    /** Installed implementation types only; permissions and grants still come from persistence. */
    public static ExecutionContract requireExecutionPoint(String point) {
        return Installed.MODULES.stream().flatMap(m -> m.operations().stream())
            .filter(c -> c.executionPoints().contains(point)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown implementation execution point"));
    }
    public static ExecutionContract.Module requireModule(String id) {
        return Installed.MODULES.stream().filter(m -> m.id().equals(id)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown implementation module"));
    }
    /** Exact entry lookup for read-only resource descriptions. Empty means no installed declaration. */
    public static List<ExecutionContract.WorkloadDependency> workloadDependencies(String executionPoint) {
        return Installed.WORKLOAD_DEPENDENCIES.getOrDefault(executionPoint, List.of());
    }
    /** Empty means not reviewed, never an implicit claim that only the primary action is checked. */
    public static Optional<List<Set<String>>> entryChecks(String point,OperationRegistry configured) {
        return entryChecks(Installed.MODULES,point,configured);
    }
    public static Optional<List<Set<String>>> entryChecks(Collection<ExecutionContract.Module> modules,String point,OperationRegistry configured) {
        var matching=modules.stream().flatMap(module->module.operations().stream()).filter(contract->contract.executionPoints().contains(point)).toList();
        if(matching.size()!=1)throw new IllegalArgumentException("Unique installed entry contract required: "+point);
        var checks=matching.getFirst().entryChecks().get(point);
        if(checks==null)return Optional.empty();
        return Optional.of(checks.stream().map(group->group.stream().map(dependency->configured.requireExecutionPoint(dependency).action())
            .collect(java.util.stream.Collectors.toUnmodifiableSet())).toList());
    }
    /** Resolve each server-selected branch independently. Never combine branches into a permissive OR. */
    public static Map<String,ExecutionContract.ConditionalChecks> conditionalChecks(String point,OperationRegistry configured) {
        return conditionalChecks(Installed.MODULES,point,configured);
    }
    public static Map<String,ExecutionContract.ConditionalChecks> conditionalChecks(Collection<ExecutionContract.Module> modules,String point,OperationRegistry configured) {
        var matching=modules.stream().flatMap(module->module.operations().stream()).filter(contract->contract.executionPoints().contains(point)).toList();
        if(matching.size()!=1)throw new IllegalArgumentException("Unique installed entry contract required: "+point);
        var result=new TreeMap<String,ExecutionContract.ConditionalChecks>();
        matching.getFirst().conditionalChecks().getOrDefault(point,Map.of()).forEach((variant,checks)->result.put(variant,
            new ExecutionContract.ConditionalChecks(checks.when(),checks.alternatives().stream().map(group->group.stream()
                .map(dependency->configured.requireExecutionPoint(dependency).action()).collect(java.util.stream.Collectors.toUnmodifiableSet())).toList())));
        return Map.copyOf(result);
    }
    public static void validateEntryChecks(Collection<ExecutionContract.Module> modules) {
        var points=new HashSet<String>();modules.forEach(module->module.operations().forEach(contract->points.addAll(contract.executionPoints())));
        modules.forEach(module->module.operations().forEach(contract->contract.entryChecks().values().forEach(alternatives->alternatives.forEach(group->{
            if(!points.containsAll(group))throw new IllegalArgumentException("Entry checks reference an uninstalled execution point");
        }))));
        modules.forEach(module->module.operations().forEach(contract->contract.conditionalChecks().values().forEach(variants->variants.values().forEach(checks->checks.alternatives().forEach(group->{
            if(!points.containsAll(group))throw new IllegalArgumentException("Conditional checks reference an uninstalled execution point");
        })))));
    }
    public static ExecutionContract.Registry forExecutionPoints(Set<String> points) {
        var contracts = Installed.MODULES.stream().flatMap(m -> m.operations().stream())
            .filter(c -> c.executionPoints().stream().anyMatch(points::contains)).toList();
        var actual = new HashSet<String>();
        contracts.forEach(c -> actual.addAll(c.executionPoints()));
        if (!actual.equals(points)) throw new IllegalArgumentException("Incomplete implementation execution group");
        return new ExecutionContract.Registry(contracts);
    }
    private static final class Installed {
        private static final List<ExecutionContract.Module> MODULES = modules();
        private static final Map<String, List<ExecutionContract.WorkloadDependency>> WORKLOAD_DEPENDENCIES =
            MODULES.stream().flatMap(module -> module.operations().stream())
                .flatMap(contract -> contract.workloadDependencies().stream())
                .collect(java.util.stream.Collectors.groupingBy(ExecutionContract.WorkloadDependency::executionPoint,
                    java.util.stream.Collectors.toUnmodifiableList()));
    }
    private static ClassLoader contextLoader() {
        var loader = Thread.currentThread().getContextClassLoader();
        return loader == null ? OperationContracts.class.getClassLoader() : loader;
    }
}
