package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.*;

/** Explicit configuration replacement inside an independently approved policy publication. */
public record ConfigurationChanges(List<OperationChange> operations, List<BaselineChange> baselines) {
    public ConfigurationChanges {
        operations=List.copyOf(operations);baselines=List.copyOf(baselines);
        if(operations.size()>1 || baselines.size()>4 || operations.isEmpty() && baselines.isEmpty())
            throw new IllegalArgumentException("Explicit bounded configuration change required");
        var groups=new HashSet<String>();
        for(var baseline:baselines)if(!groups.add(baseline.family()+":"+baseline.scopeType()))throw new IllegalArgumentException("Duplicate baseline change");
    }
    public record AttributeDefinition(PolicyModel.Namespace namespace,String name,AttributeSchema.Type type) {
        public AttributeDefinition {Objects.requireNonNull(namespace);Objects.requireNonNull(type);new PolicyModel.Attribute(namespace,name);}
    }
    public record Definition(String action,String resourceType,List<AttributeDefinition> attributes,boolean tenantTemplateAllowed,FieldAccess.Capabilities fieldCapabilities) {
        public Definition(String action,String resourceType,List<AttributeDefinition> attributes,boolean tenantTemplateAllowed){this(action,resourceType,attributes,tenantTemplateAllowed,null);}
        public Definition {PolicyModel.requireAction(action);PolicyModel.requireText(resourceType,"resource type");attributes=List.copyOf(attributes);if(attributes.size()>512)throw new IllegalArgumentException("Attribute budget exceeded");}
        public AttributeSchema schema(){var values=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();for(var a:attributes)if(values.putIfAbsent(new PolicyModel.Attribute(a.namespace(),a.name()),a.type())!=null)throw new IllegalArgumentException("Duplicate configured attribute");return new AttributeSchema(values);}
    }
    public record Binding(String executionPoint,String action) {
        public Binding {PolicyModel.requireText(executionPoint,"execution point");PolicyModel.requireAction(action);}
    }
    public record OperationChange(long baseRevision,String baseDigest,List<Definition> definitions,List<Binding> bindings) {
        public OperationChange {base(baseRevision,baseDigest);definitions=List.copyOf(definitions);bindings=List.copyOf(bindings);if(definitions.isEmpty()||definitions.size()>10000||bindings.isEmpty()||bindings.size()>20000)throw new IllegalArgumentException("Complete bounded operation configuration required");}
        public OperationRegistry registry(){
            var grouped=new HashMap<String,Set<String>>();var points=new HashSet<String>();
            for(var binding:bindings){if(!points.add(binding.executionPoint()))throw new IllegalArgumentException("Duplicate configured execution point");grouped.computeIfAbsent(binding.action(),ignored->new HashSet<>()).add(binding.executionPoint());}
            var result=new ArrayList<OperationRegistry.Operation>();for(var definition:definitions){var linked=grouped.remove(definition.action());if(linked==null)throw new IllegalArgumentException("Unbound configured definition");result.add(new OperationRegistry.Operation(definition.action(),definition.resourceType(),linked,definition.schema(),definition.fieldCapabilities()));}
            if(!grouped.isEmpty())throw new IllegalArgumentException("Execution binding refers to unknown definition");return new OperationRegistry(result,"candidate-configuration",definitions.stream().filter(Definition::tenantTemplateAllowed).map(Definition::action).collect(java.util.stream.Collectors.toSet()));
        }
    }
    public record BaselineRule(String action,String resourceType,PolicyModel.Condition condition) {
        public BaselineRule {PolicyModel.requireAction(action);PolicyModel.requireText(resourceType,"resource type");Objects.requireNonNull(condition);}
    }
    public record BaselineChange(String family,String scopeType,long baseRevision,String baseDigest,boolean enabled,List<BaselineRule> rules) {
        public BaselineChange {base(baseRevision,baseDigest);if(!Set.of("SELF_SERVICE","NAVIGATION").contains(family)||!Set.of("PLATFORM","TENANT").contains(scopeType))throw new IllegalArgumentException("Unknown baseline source");rules=List.copyOf(rules);if(rules.size()>256||enabled&&rules.isEmpty())throw new IllegalArgumentException("Explicit bounded baseline rules required");var actions=new HashSet<String>();for(var rule:rules)if(!actions.add(rule.action()))throw new IllegalArgumentException("Duplicate baseline action");}
    }
    private static void base(long revision,String digest){if(revision<1||revision==Long.MAX_VALUE||digest==null||!digest.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Current configuration revision and digest required");}
    public OperationRegistry candidateRegistry(OperationRegistry current){
        var candidate=operations.isEmpty()?current:operations.getFirst().registry();
        for(var baseline:baselines)for(var rule:baseline.rules()){
            var operation=candidate.requireAction(rule.action());if(!operation.resourceType().equals(rule.resourceType()))throw new IllegalArgumentException("Baseline operation resource mismatch");operation.attributeSchema().validate(rule.condition());
        }
        return candidate;
    }
}
