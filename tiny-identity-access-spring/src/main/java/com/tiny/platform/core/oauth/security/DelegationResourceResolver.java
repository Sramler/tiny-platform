package com.tiny.platform.core.oauth.security;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Module-owned, transaction-bound current facts. Never resolves from browser or workflow variables. */
public interface DelegationResourceResolver {
    Set<String> actions();

    /** Use the owning JDBC transaction's explicit time limit for execution work. Authority expiry is checked separately. */
    default boolean usesOwningTransactionTimeout() {
        return false;
    }

    /** Ordinary interactive work may follow the admitted credential lifetime, with policy step-up still enforced. */
    default boolean usesAdmittedCredentialLifetime(String workload) {
        return false;
    }

    /** Lock the actual object and verify exact scope, revision and immutable input before returning. */
    Resource resolve(DelegationAuthority.Binding binding, DelegationAuthority.Stage stage);

    /** One invocation-local batch, retaining every owned object lock until the caller commits. */
    default Map<DelegationAuthority.Binding,Resolved> resolveBatch(java.util.List<DelegationAuthority.Binding> bindings,DelegationAuthority.Stage stage) {
        java.util.Objects.requireNonNull(stage);var result=new java.util.LinkedHashMap<DelegationAuthority.Binding,Resolved>();
        for(var binding:bindings){if(binding==null||!actions().contains(binding.action())||result.containsKey(binding))throw new IllegalArgumentException("Unique owner-covered bindings required");result.put(binding,new Resolved(resolve(binding,stage),sourceRanges(binding,stage)));}
        return Map.copyOf(result);
    }
    record Resolved(Resource resource,java.util.List<SourceRange> sourceRanges) {
        public Resolved {Objects.requireNonNull(resource);sourceRanges=java.util.List.copyOf(sourceRanges);}
    }

    /** Only a domain-owned, explicitly bounded automatic activation may issue schedule consent. */
    default boolean supportsScheduleConsent(java.util.List<DelegationAuthority.Binding> bindings,java.time.Instant consentUntil,String workload) {
        return false;
    }

    /** Additional original business ranges needed to issue new grants; resolve only from locked immutable owner input. */
    default java.util.List<SourceRange> sourceRanges(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage) {
        return java.util.List.of();
    }
    /** A locked module-owned invariant shared by every child of these exact immutable parent bindings. */
    default java.util.Optional<SourceRange> fixedPlanRange(java.util.List<DelegationAuthority.Binding> parent) {
        return java.util.Optional.empty();
    }
    record SourceRange(String action,PolicyModel.Condition proposed) {
        public SourceRange { Objects.requireNonNull(action);Objects.requireNonNull(proposed); }
    }

    /** Verify the actual parent definition/graph and child object relationship under locks. */
    default boolean admitsDerived(java.util.List<DelegationAuthority.Binding> parent,
                                  DelegationAuthority.Binding child) { return false; }

    record Resource(String executionPoint, String resourceId, String revision, String inputHash,
                    Map<PolicyModel.Attribute, PolicyModel.Value> facts) {
        public Resource {
            Objects.requireNonNull(executionPoint); Objects.requireNonNull(resourceId);
            Objects.requireNonNull(revision); Objects.requireNonNull(inputHash);
            facts = Map.copyOf(facts);
        }
    }
}
