package com.tiny.platform.accesscontrol.domain.pbac;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AttributeSchemaTest {
    private static final PolicyModel.Attribute SUBJECT = new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "id");
    private static final PolicyModel.Attribute OWNER = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "owner");
    private static final PolicyModel.Attribute ENABLED = new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "enabled");
    private final AttributeSchema schema = new AttributeSchema(Map.of(SUBJECT, AttributeSchema.Type.TEXT,
        OWNER, AttributeSchema.Type.TEXT, ENABLED, AttributeSchema.Type.FLAG));

    @Test
    void rejectsUnregisteredAttributesAndTypeCoercionAtPublication() {
        var registry = new OperationRegistry(List.of(new OperationRegistry.Operation("task:item:read", "task",
            Set.of("task.read"), schema)));
        for (PolicyModel.Condition condition : List.of(new PolicyModel.Equal(OWNER, new PolicyModel.Flag(true)),
            new PolicyModel.Same(OWNER, ENABLED), new PolicyModel.Equal(
                new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "misspelled"), new PolicyModel.Text("x")))) {
            var policy = new PolicyModel.Policy("p", new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, "1"),
                "task:item:read", "task", PolicyModel.Effect.ALLOW, condition, Set.of());
            assertThrows(IllegalArgumentException.class, () -> new PolicyBundle(1, List.of(policy), registry,
                Set.of(), List.of()));
            var constraint = new PolicyModel.PlatformConstraint("ban", "task:item:read", "task", condition);
            assertThrows(IllegalArgumentException.class, () -> new PolicyBundle(1, List.of(), registry,
                Set.of(), List.of(constraint)));
        }
        assertDoesNotThrow(() -> schema.validate(new PolicyModel.Same(SUBJECT, OWNER)));
    }

    @Test
    void rejectsOversizedExpressionsEvenWithoutSerialization() {
        PolicyModel.Condition nested = new PolicyModel.Constant(true);
        for (int i = 0; i < 24; i++) { nested = new PolicyModel.Not(nested); }
        PolicyModel.Condition excessiveDepth = nested;
        assertThrows(IllegalArgumentException.class, () -> schema.validate(excessiveDepth));
        assertThrows(IllegalArgumentException.class, () -> schema.validate(new PolicyModel.All(
            Collections.nCopies(512, new PolicyModel.Constant(true)))));
    }

    @Test
    void neverAcceptsWrongFactTypesButLeavesMissingFactsUnknown() {
        assertThrows(IllegalArgumentException.class,
            () -> schema.validateFacts(Map.of(SUBJECT, new PolicyModel.Flag(true))));
        assertDoesNotThrow(() -> schema.validateFacts(Map.of()));
    }
}
