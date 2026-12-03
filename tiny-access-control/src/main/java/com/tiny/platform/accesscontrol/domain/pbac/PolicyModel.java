package com.tiny.platform.accesscontrol.domain.pbac;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Immutable PBAC input contracts. Only trusted application adapters may supply facts and grants. */
public final class PolicyModel {
    private static final Pattern BUSINESS_ACTION = Pattern.compile("[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}");

    private PolicyModel() {}

    public enum Effect { ALLOW, DENY }
    public enum Outcome { ALLOW, DENY, INDETERMINATE, NOT_APPLICABLE }
    public enum Match { TRUE, FALSE, UNKNOWN }
    public enum Namespace { SUBJECT, RESOURCE, ENVIRONMENT }
    public enum ScopeKind { PLATFORM, TENANT }

    public record Scope(ScopeKind kind, String id) {
        public Scope {
            Objects.requireNonNull(kind, "kind");
            requireText(id, "scope id");
            if (kind == ScopeKind.PLATFORM && !"platform".equals(id)) {
                throw new IllegalArgumentException("Platform scope has the single id 'platform'");
            }
        }
    }

    public sealed interface Value permits Text, Flag, IntegerValue {}
    public record Text(String value) implements Value {
        public Text { requireText(value, "text value"); }
    }
    public record Flag(boolean value) implements Value {}
    /** Canonical signed 64-bit integer; JSON keeps a decimal string to avoid browser precision loss. */
    public record IntegerValue(String value) implements Value {
        public IntegerValue {
            if(value==null||!value.matches("0|-?[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical integer required");
            Long.parseLong(value);
        }
        public IntegerValue(long value){this(Long.toString(value));}
        public long number(){return Long.parseLong(value);}
    }
    public enum Comparison {
        LT,LTE,GT,GTE;
        public boolean matches(long left,long right){int compared=Long.compare(left,right);return switch(this){case LT->compared<0;case LTE->compared<=0;case GT->compared>0;case GTE->compared>=0;};}
    }

    public record Attribute(Namespace namespace, String name) {
        public Attribute {
            Objects.requireNonNull(namespace, "namespace");
            requireText(name, "attribute name");
        }
    }

    /** Missing facts remain UNKNOWN, including under negation. No implicit SELF or anchor fallback. */
    public sealed interface Condition permits Constant, Equal, Same, Compare, CompareAttributes, All, Any, Not {
        Match evaluate(Map<Attribute, Value> facts);
    }
    public record Constant(boolean value) implements Condition {
        @Override public Match evaluate(Map<Attribute, Value> facts) {
            return value ? Match.TRUE : Match.FALSE;
        }
    }
    public record Equal(Attribute attribute, Value expected) implements Condition {
        public Equal {
            Objects.requireNonNull(attribute, "attribute");
            Objects.requireNonNull(expected, "expected");
        }
        @Override public Match evaluate(Map<Attribute, Value> facts) {
            Value actual = facts.get(attribute);
            if (actual == null || actual.getClass() != expected.getClass()) {
                return Match.UNKNOWN;
            }
            return actual.equals(expected) ? Match.TRUE : Match.FALSE;
        }
    }
    /** Compares two trusted facts without embedding a subject or object identifier in policy. */
    public record Same(Attribute left, Attribute right) implements Condition {
        public Same {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
        @Override public Match evaluate(Map<Attribute, Value> facts) {
            Value a = facts.get(left);
            Value b = facts.get(right);
            if (a == null || b == null || a.getClass() != b.getClass()) {
                return Match.UNKNOWN;
            }
            return a.equals(b) ? Match.TRUE : Match.FALSE;
        }
    }
    public record Compare(Attribute attribute,Comparison operator,IntegerValue expected) implements Condition {
        public Compare {Objects.requireNonNull(attribute);Objects.requireNonNull(operator);Objects.requireNonNull(expected);}
        @Override public Match evaluate(Map<Attribute,Value> facts) {
            if(!(facts.get(attribute) instanceof IntegerValue actual))return Match.UNKNOWN;
            return operator.matches(actual.number(),expected.number())?Match.TRUE:Match.FALSE;
        }
    }
    public record CompareAttributes(Attribute left,Comparison operator,Attribute right) implements Condition {
        public CompareAttributes {Objects.requireNonNull(left);Objects.requireNonNull(operator);Objects.requireNonNull(right);}
        @Override public Match evaluate(Map<Attribute,Value> facts) {
            if(!(facts.get(left) instanceof IntegerValue a)||!(facts.get(right) instanceof IntegerValue b))return Match.UNKNOWN;
            return operator.matches(a.number(),b.number())?Match.TRUE:Match.FALSE;
        }
    }
    public record All(List<Condition> conditions) implements Condition {
        public All { conditions = nonEmpty(conditions); }
        @Override public Match evaluate(Map<Attribute, Value> facts) {
            boolean unknown = false;
            for (Condition condition : conditions) {
                Match match = condition.evaluate(facts);
                if (match == Match.FALSE) { return Match.FALSE; }
                unknown |= match == Match.UNKNOWN;
            }
            return unknown ? Match.UNKNOWN : Match.TRUE;
        }
    }
    public record Any(List<Condition> conditions) implements Condition {
        public Any { conditions = nonEmpty(conditions); }
        @Override public Match evaluate(Map<Attribute, Value> facts) {
            boolean unknown = false;
            for (Condition condition : conditions) {
                Match match = condition.evaluate(facts);
                if (match == Match.TRUE) { return Match.TRUE; }
                unknown |= match == Match.UNKNOWN;
            }
            return unknown ? Match.UNKNOWN : Match.FALSE;
        }
    }
    public record Not(Condition condition) implements Condition {
        public Not { Objects.requireNonNull(condition, "condition"); }
        @Override public Match evaluate(Map<Attribute, Value> facts) {
            return switch (condition.evaluate(facts)) {
                case TRUE -> Match.FALSE;
                case FALSE -> Match.TRUE;
                case UNKNOWN -> Match.UNKNOWN;
            };
        }
    }

    /** One source, action and object predicate are inseparable. No wildcard action matching. */
    public record Grant(String id, String sourceId, String subjectId, Scope scope, String action,
                        String resourceType, Condition condition, Instant startsAt, Instant endsAt, SourceAuthorization authorization, FieldAccess.Rules fieldRules) {
        public Grant(String id, String sourceId, String subjectId, Scope scope, String action,
                     String resourceType, Condition condition, Instant startsAt, Instant endsAt, SourceAuthorization authorization) {
            this(id,sourceId,subjectId,scope,action,resourceType,condition,startsAt,endsAt,authorization,authorization==null?null:authorization.fieldRules());
        }
        public Grant(String id, String sourceId, String subjectId, Scope scope, String action,
                     String resourceType, Condition condition, Instant startsAt, Instant endsAt) {
            this(id, sourceId, subjectId, scope, action, resourceType, condition, startsAt, endsAt, null);
        }
        public Grant {
            requireText(id, "grant id"); requireText(sourceId, "source id");
            requireText(subjectId, "subject id"); Objects.requireNonNull(scope, "scope");
            requireAction(action); requireText(resourceType, "resource type");
            Objects.requireNonNull(condition, "condition"); validateWindow(startsAt, endsAt);
            if (!Objects.equals(fieldRules, authorization == null ? null : authorization.fieldRules()))
                throw new IllegalArgumentException("Field rules must match the verified source authorization");
            if (authorization != null && (!authorization.scope().equals(scope) || !authorization.action().equals(action)
                || !authorization.resourceType().equals(resourceType))) {
                throw new IllegalArgumentException("Source authorization target mismatch");
            }
        }
    }
    /** Trusted persisted activation proof; only supplied after source revision/generation/digest fencing. */
    public record SourceAuthorization(String id, Scope scope, String action, String resourceType, List<Policy> allowPolicies, FieldAccess.Rules fieldRules) {
        public SourceAuthorization(String id, Scope scope, String action, String resourceType, List<Policy> allowPolicies) {
            this(id,scope,action,resourceType,allowPolicies,null);
        }
        public SourceAuthorization {
            requireText(id, "source authorization id");
            Objects.requireNonNull(scope, "source authorization scope");
            requireAction(action); requireText(resourceType, "source authorization resource type");
            allowPolicies = List.copyOf(allowPolicies);
            if (allowPolicies.size() > 10000 || allowPolicies.stream().anyMatch(p -> p.effect() != Effect.ALLOW || !p.scope().equals(scope)
                    || !p.action().equals(action) || !p.resourceType().equals(resourceType))
                || allowPolicies.stream().map(Policy::id).distinct().count() != allowPolicies.size()) {
                throw new IllegalArgumentException("Invalid source authorization restrictions");
            }
        }
    }
    public record Policy(String id, Scope scope, String action, String resourceType, Effect effect,
                         Condition condition, Set<String> obligations) {
        public Policy {
            requireText(id, "policy id"); Objects.requireNonNull(scope, "scope");
            requireAction(action); requireText(resourceType, "resource type");
            Objects.requireNonNull(effect, "effect"); Objects.requireNonNull(condition, "condition");
            obligations = Set.copyOf(obligations);
            obligations.forEach(value -> requireText(value, "obligation"));
            if (effect == Effect.DENY && !obligations.isEmpty()) {
                throw new IllegalArgumentException("Deny policies cannot carry allow obligations");
            }
        }
    }
    /** Platform-owned prohibitions, evaluated for every tenant; tenant policy writers cannot supply these. */
    public record PlatformConstraint(String id, String action, String resourceType, Condition condition) {
        public PlatformConstraint {
            requireText(id, "constraint id"); requireAction(action);
            requireText(resourceType, "resource type"); Objects.requireNonNull(condition, "condition");
        }
    }
    public record Request(String subjectId, Scope subjectScope, Scope resourceScope,
                          String action, String resourceType, boolean subjectEnabled,
                          Map<Attribute, Value> facts, Instant now) {
        public Request {
            requireText(subjectId, "subject id"); Objects.requireNonNull(subjectScope, "subject scope");
            Objects.requireNonNull(resourceScope, "resource scope"); requireAction(action);
            requireText(resourceType, "resource type"); facts = Map.copyOf(facts);
            Objects.requireNonNull(now, "now");
        }
    }
    public record Decision(Outcome outcome, String reason, Set<String> grantIds,
                           Set<String> policyIds, Set<String> obligations) {
        public Decision {
            Objects.requireNonNull(outcome, "outcome"); requireText(reason, "reason");
            grantIds = Set.copyOf(grantIds); policyIds = Set.copyOf(policyIds);
            obligations = Set.copyOf(obligations);
        }
    }

    /** True for an exact business action identifier accepted by the policy engine. */
    public static boolean isCanonicalAction(String action) {
        return action != null && BUSINESS_ACTION.matcher(action).matches();
    }

    static void requireAction(String action) {
        requireText(action, "action");
        if (!isCanonicalAction(action)) {
            throw new IllegalArgumentException("Action must be an exact canonical business identifier");
        }
    }
    static void requireText(String text, String field) {
        if (text == null || text.isBlank() || !text.equals(text.trim())) {
            throw new IllegalArgumentException(field + " must be nonblank without surrounding whitespace");
        }
    }
    private static List<Condition> nonEmpty(List<Condition> values) {
        List<Condition> result = List.copyOf(values);
        if (result.isEmpty()) { throw new IllegalArgumentException("Empty boolean expression"); }
        return result;
    }
    private static void validateWindow(Instant start, Instant end) {
        Objects.requireNonNull(start, "startsAt"); Objects.requireNonNull(end, "endsAt");
        if (!start.isBefore(end)) { throw new IllegalArgumentException("Invalid grant validity window"); }
    }
}
