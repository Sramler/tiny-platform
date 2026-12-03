package com.tiny.platform.workflow.api;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Native domain adapters must execute under original user AND registered workflow workload authority. */
public interface WorkflowBusinessDomainCommands {

    enum Phase { START, APPROVE, MANAGE }

    /** A concrete business process family resolved from the current deployed operation configuration. */
    record Family(String processKey) {
        public Family { java.util.Objects.requireNonNull(processKey); }
        public String point(Phase phase) { return "workflow-business." + processKey + "." + phase.name().toLowerCase(java.util.Locale.ROOT); }
        public String action(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry, Phase phase) {
            return registry.requireExecutionPoint(point(phase)).action();
        }
        public String start(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) { return action(registry, Phase.START); }
        public String approve(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) { return action(registry, Phase.APPROVE); }
        public String manage(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) { return action(registry, Phase.MANAGE); }
    }

    /** No Java process-key allowlist: every supported phase must exist in the current validated catalog. */
    static java.util.Optional<Family> family(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry, String processKey) {
        java.util.Objects.requireNonNull(registry);
        if (processKey == null || processKey.isBlank()) return java.util.Optional.empty();
        var family = new Family(processKey);
        var configured = registry.operations().stream().flatMap(operation -> operation.executionPoints().stream())
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        boolean any = java.util.Arrays.stream(Phase.values()).anyMatch(phase -> configured.contains(family.point(phase)));
        if (!any) return java.util.Optional.empty();
        String resource = null;
        for (var phase : Phase.values()) {
            var operation = registry.requireExecutionPoint(family.point(phase));
            if (resource != null && !resource.equals(operation.resourceType()))
                throw new IllegalArgumentException("Workflow phases require one business resource type");
            resource = operation.resourceType();
        }
        return java.util.Optional.of(family);
    }

    record Submission(long actorId,String scopeType,Long scopeId,long requestId,String processKey,String definitionId,
                      String inputHash,Map<String,Object> submittedInput) {
        public Submission { submittedInput=java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(submittedInput)); }
    }
    /** Resolve actual native target revision under locks and return every required mutation action. */
    List<DelegationAuthority.Binding> bindings(Submission submission);
    record Command(long requestId,String processKey,String definitionId,String instanceId,String revision,
                   String inputHash,Map<String,Object> submittedInput,UUID delegationId,List<DelegationAuthority.Binding> bindings) {
        public Command {
            if(requestId<=0 || definitionId==null || definitionId.isBlank() || instanceId==null || instanceId.isBlank())
                throw new IllegalArgumentException("Persisted workflow identity required");
            submittedInput=java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(submittedInput));
            bindings=DelegationAuthority.checkedBindings(bindings);
            java.util.Objects.requireNonNull(delegationId);
        }
    }
    /** Must lock exact target revision, revalidate at FINAL_COMMIT and save business result/receipt atomically. */
    Map<String,Object> execute(Command command);
}
