package com.tiny.platform.accesscontrol.domain.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Attribute;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Condition;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Value;
import java.util.Map;
import java.util.Objects;

/** Code-owned fact contract. Policy authors cannot introduce attributes or coerce their types. */
public record AttributeSchema(Map<Attribute, Type> attributes) {
    public enum Type { TEXT, FLAG, INTEGER }
    private static final int MAX_DEPTH = 24;
    private static final int MAX_NODES = 512;

    public AttributeSchema {
        var registered = new java.util.HashMap<>(attributes);
        TrustedRiskAttributes.TYPES.forEach((attribute,type)->{
            if(registered.containsKey(attribute)&&registered.get(attribute)!=type)throw new IllegalArgumentException("Trusted risk attribute type cannot be overridden");
            registered.put(attribute,type);
        });
        attributes = Map.copyOf(registered);
    }

    public void validate(Condition condition) {
        validate(Objects.requireNonNull(condition, "condition"), 1, new int[1]);
    }

    /** Unknown facts are rejected, missing facts stay absent for three-valued evaluation. */
    public void validateFacts(Map<Attribute, Value> facts) {
        facts.forEach((attribute, value) -> {
            if (require(attribute) != type(value)) {
                throw new IllegalArgumentException("Fact type disagrees with schema: " + attribute);
            }
        });
    }

    /** Types of an existing object's prefixed facts; this does not define writable fields. */
    public Map<String, Type> fields(PolicyModel.Namespace namespace, String prefix) {
        if (prefix == null || prefix.isEmpty()) throw new IllegalArgumentException("Fact prefix required");
        var result = new java.util.HashMap<String, Type>();
        attributes.forEach((attribute, type) -> {
            String name = attribute.name();
            if (attribute.namespace() == namespace && name.startsWith(prefix) && name.length() > prefix.length()) {
                // Paired presence flags describe a value; they are not additional business fields.
                if (type == Type.FLAG && name.endsWith("Present")
                        && attributes.containsKey(new Attribute(namespace, name.substring(0, name.length() - "Present".length())))) return;
                String field = name.substring(prefix.length());
                result.put(Character.toLowerCase(field.charAt(0)) + field.substring(1), type);
            }
        });
        return Map.copyOf(result);
    }

    private void validate(Condition condition, int depth, int[] nodes) {
        if (depth > MAX_DEPTH || ++nodes[0] > MAX_NODES) {
            throw new IllegalArgumentException("Condition complexity exceeds budget");
        }
        switch (condition) {
            case PolicyModel.Constant ignored -> { }
            case PolicyModel.Equal equal -> {
                if (require(equal.attribute()) != type(equal.expected())) {
                    throw new IllegalArgumentException("Literal type disagrees with schema");
                }
            }
            case PolicyModel.Same same -> {
                if (require(same.left()) != require(same.right())) {
                    throw new IllegalArgumentException("Relationship operands have different types");
                }
            }
            case PolicyModel.Compare compare -> {
                if(require(compare.attribute())!=Type.INTEGER)throw new IllegalArgumentException("Numeric comparison requires an integer attribute");
            }
            case PolicyModel.CompareAttributes compare -> {
                if(require(compare.left())!=Type.INTEGER||require(compare.right())!=Type.INTEGER)throw new IllegalArgumentException("Numeric relationship requires integer attributes");
            }
            case PolicyModel.Not not -> validate(not.condition(), depth + 1, nodes);
            case PolicyModel.All all -> all.conditions().forEach(c -> validate(c, depth + 1, nodes));
            case PolicyModel.Any any -> any.conditions().forEach(c -> validate(c, depth + 1, nodes));
        }
    }

    private Type require(Attribute attribute) {
        Type result = attributes.get(attribute);
        if (result == null) { throw new IllegalArgumentException("Unregistered attribute: " + attribute); }
        return result;
    }

    private static Type type(Value value) {
        return switch (value) {
            case PolicyModel.Text ignored -> Type.TEXT;
            case PolicyModel.Flag ignored -> Type.FLAG;
            case PolicyModel.IntegerValue ignored -> Type.INTEGER;
        };
    }
}
