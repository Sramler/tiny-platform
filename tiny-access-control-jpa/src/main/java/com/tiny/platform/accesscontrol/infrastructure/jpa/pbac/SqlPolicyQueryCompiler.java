package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** MySQL query subset. Code-owned column bindings only; never accepts SQL from policy authors. */
public final class SqlPolicyQueryCompiler {
    private static final String JAVA_BLANK_PATTERN = javaBlankPattern();
    private static String javaBlankPattern() {
        var pattern = new StringBuilder("\\A[");
        for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            if (Character.isWhitespace(codePoint)) { pattern.append("\\x{").append(Integer.toHexString(codePoint)).append("}"); }
        }
        return pattern.append("]+\\z").toString();
    }
    public record Bindings(String tenantColumn, Map<Attribute, String> columns, AttributeSchema schema) {
        public Bindings {
            identifier(tenantColumn);
            columns = Map.copyOf(columns);
            Objects.requireNonNull(schema);
            columns.forEach((attribute, column) -> {
                if (attribute.namespace() != Namespace.RESOURCE || !schema.attributes().containsKey(attribute)) {
                    throw new IllegalArgumentException("Only registered resource attributes may bind row columns");
                }
                identifier(column);
            });
        }
    }

    /** Contains no cached decision. The caller must also fence the release, grants and business snapshot. */
    public record Plan(String predicate, Map<String, Object> parameters, Instant validUntil) {
        public Plan { parameters = Map.copyOf(parameters); Objects.requireNonNull(validUntil); }
        public void requireFresh(Instant now) {
            if (!now.isBefore(validUntil)) { throw new IllegalStateException("Query authorization snapshot expired"); }
        }
    }

    public Plan compile(Request request, List<Grant> grants, List<Policy> policies,
                        List<PlatformConstraint> constraints, Bindings bindings, Instant snapshotExpiresAt) {
        Objects.requireNonNull(request); Objects.requireNonNull(bindings); Objects.requireNonNull(snapshotExpiresAt);
        if (!request.now().isBefore(snapshotExpiresAt)) { throw new IllegalArgumentException("Fresh snapshot required"); }
        if ((long) grants.size() + policies.size() + constraints.size() > 10_000) {
            throw new IllegalArgumentException("Query rule count exceeds budget");
        }
        unique(grants.stream().map(Grant::id).toList());
        unique(policies.stream().map(Policy::id).toList());
        unique(constraints.stream().map(PlatformConstraint::id).toList());
        var risk = com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.enrich(request,snapshotExpiresAt,
            com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDependencies.applicable(request,grants,policies,constraints));
        request = risk.request();
        snapshotExpiresAt = risk.validUntil();
        bindings.schema().validateFacts(request.facts());
        if (request.facts().keySet().stream().anyMatch(a -> a.namespace() == Namespace.RESOURCE)) {
            throw new IllegalArgumentException("Object facts must come from row bindings, not query-wide constants");
        }
        var builder = new Builder(request.facts(), bindings);
        var terms = new ArrayList<String>();
        terms.add(request.subjectEnabled() && request.subjectScope().equals(request.resourceScope()) ? "TRUE" : "FALSE");
        terms.add(request.resourceScope().kind() == ScopeKind.PLATFORM
            ? bindings.tenantColumn() + " IS NULL"
            : "CAST(" + bindings.tenantColumn() + " AS BINARY) = CAST(" + builder.bind(request.resourceScope().id()) + " AS BINARY)");
        var allowGrants = new ArrayList<String>();
        var allowPolicies = new ArrayList<String>();
        var activatedGrants = new ArrayList<String>();
        boolean publishedAllow = com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.usesPublishedAllow(request, grants);
        Instant validUntil = snapshotExpiresAt;
        for (var constraint : constraints) {
            if (!constraint.action().equals(request.action()) || !constraint.resourceType().equals(request.resourceType())) { continue; }
            // Both TRUE (DENY) and UNKNOWN block the row.
            terms.add("(" + builder.condition(constraint.condition()) + ") IS FALSE");
        }
        for (var grant : grants) {
            if (!grant.subjectId().equals(request.subjectId()) || !grant.scope().equals(request.subjectScope())
                || !grant.action().equals(request.action()) || !grant.resourceType().equals(request.resourceType())) { continue; }
            if (request.now().isBefore(grant.startsAt())) {
                if (grant.startsAt().isBefore(validUntil)) { validUntil = grant.startsAt(); }
                continue;
            }
            if (!request.now().isBefore(grant.endsAt())) { continue; }
            if (grant.endsAt().isBefore(validUntil)) { validUntil = grant.endsAt(); }
            String condition = builder.condition(grant.condition());
            terms.add("(" + condition + ") IS NOT NULL");
            if (grant.authorization() == null) {
                allowGrants.add("(" + condition + ") IS TRUE");
            } else {
                var restrictions = new ArrayList<String>();
                for (var policy : grant.authorization().allowPolicies()) {
                    if (!policy.obligations().isEmpty()) throw new IllegalArgumentException("Query subset cannot execute row-dependent obligations");
                    String restriction = builder.condition(policy.condition());
                    terms.add("(" + restriction + ") IS NOT NULL");
                    restrictions.add("(" + restriction + ") IS TRUE");
                }
                activatedGrants.add("((" + condition + ") IS TRUE AND " + join(restrictions, "OR", "TRUE") + ")");
            }
        }
        for (var policy : policies) {
            if (!policy.scope().equals(request.subjectScope()) || !policy.action().equals(request.action())
                || !policy.resourceType().equals(request.resourceType())) { continue; }
            if (policy.effect() == Effect.ALLOW && !publishedAllow) continue;
            if (!policy.obligations().isEmpty()) {
                throw new IllegalArgumentException("Query subset cannot execute row-dependent obligations");
            }
            String condition = builder.condition(policy.condition());
            if (policy.effect() == Effect.DENY) {
                terms.add("(" + condition + ") IS FALSE");
            } else {
                terms.add("(" + condition + ") IS NOT NULL");
                allowPolicies.add("(" + condition + ") IS TRUE");
            }
        }
        var positive = new ArrayList<>(activatedGrants);
        if (!allowGrants.isEmpty()) positive.add("(" + join(allowGrants, "OR", "FALSE") + " AND " + join(allowPolicies, "OR", "FALSE") + ")");
        terms.add(join(positive, "OR", "FALSE"));
        String sql = join(terms, "AND", "FALSE");
        if (sql.length() > 100_000 || builder.parameters.size() > 10_000) {
            throw new IllegalArgumentException("Query compilation exceeds SQL budget");
        }
        if(!activatedGrants.isEmpty()||(!allowGrants.isEmpty()&&!allowPolicies.isEmpty()))validUntil=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.verifyOperation(request,validUntil);
        return new Plan(sql, builder.parameters, validUntil);
    }

    private static final class Builder {
        private final Map<Attribute, Value> facts;
        private final Bindings bindings;
        private final Map<String, Object> parameters = new LinkedHashMap<>();
        Builder(Map<Attribute, Value> facts, Bindings bindings) { this.facts = facts; this.bindings = bindings; }
        String bind(Object value) {
            if (value instanceof String text && !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(text)) {
                throw new IllegalArgumentException("Malformed Unicode cannot be translated to SQL");
            }
            String name = "pbac" + parameters.size(); parameters.put(name, value); return ":" + name;
        }
        String condition(Condition condition) {
            bindings.schema().validate(condition);
            // Validate every original reference/literal before any partial folding.
            new Builder(facts,bindings).preflight(condition);
            return expression(residual(condition));
        }
        void preflight(Condition condition) {
            switch(condition) {
                case Constant ignored -> {}
                case Equal equal -> {attribute(equal.attribute());literal(equal.expected());}
                case Same same -> {attribute(same.left());attribute(same.right());}
                case Compare compare -> {attribute(compare.attribute());literal(compare.expected());}
                case CompareAttributes compare -> {attribute(compare.left());attribute(compare.right());}
                case Not not -> preflight(not.condition());
                case All all -> all.conditions().forEach(this::preflight);
                case Any any -> any.conditions().forEach(this::preflight);
            }
        }
        Condition residual(Condition condition) {
            Match partial=condition.evaluate(facts);
            if(partial!=Match.UNKNOWN)return new Constant(partial==Match.TRUE);
            if(condition instanceof Not not)return new Not(residual(not.condition()));
            if(condition instanceof All all){var remaining=all.conditions().stream().map(this::residual).filter(c->!(c instanceof Constant k && k.value())).toList();return remaining.size()==1?remaining.getFirst():new All(remaining);}
            if(condition instanceof Any any){var remaining=any.conditions().stream().map(this::residual).filter(c->!(c instanceof Constant k && !k.value())).toList();return remaining.size()==1?remaining.getFirst():new Any(remaining);}
            return condition;
        }
        String finiteEqualityUnion(Any any) {
            if(any.conditions().stream().allMatch(c->c instanceof Equal)){
                var equal=(Equal)any.conditions().getFirst();
                if(any.conditions().stream().map(c->(Equal)c).allMatch(c->c.attribute().equals(equal.attribute()))){
                    String left=attribute(equal.attribute());boolean text=bindings.schema().attributes().get(equal.attribute())==AttributeSchema.Type.TEXT;
                    var values=any.conditions().stream().map(c->literal(((Equal)c).expected())).map(v->text?"CAST("+v+" AS BINARY)":v).toList();
                    return (text?"CAST("+left+" AS BINARY)":left)+" IN ("+String.join(",",values)+")";
                }
            }
            return join(any.conditions().stream().map(this::expression).toList(),"OR","FALSE");
        }
        String expression(Condition condition) {
            // The official three-valued evaluator can close query-wide branches.
            // UNKNOWN always proceeds to row SQL; no unavailable fact becomes FALSE.
            Match partial = condition.evaluate(facts);
            if (partial == Match.TRUE) return "TRUE";
            if (partial == Match.FALSE) return "FALSE";
            return switch (condition) {
                case Constant constant -> constant.value() ? "TRUE" : "FALSE";
                case Equal equal -> compare(attribute(equal.attribute()), literal(equal.expected()), equal.attribute());
                case Same same -> compare(attribute(same.left()), attribute(same.right()), same.left());
                case Compare compare -> ordered(attribute(compare.attribute()),literal(compare.expected()),compare.operator());
                case CompareAttributes compare -> ordered(attribute(compare.left()),attribute(compare.right()),compare.operator());
                case Not not -> "NOT (" + expression(not.condition()) + ")";
                case All all -> join(all.conditions().stream().map(this::expression).toList(), "AND", "FALSE");
                case Any any -> finiteEqualityUnion(any);
            };
        }
        String ordered(String left,String right,Comparison comparison) {
            String operator=switch(comparison){case LT->"<";case LTE->"<=";case GT->">";case GTE->">=";};
            return left+" "+operator+" "+right;
        }
        String compare(String left, String right, Attribute attribute) {
            return bindings.schema().attributes().get(attribute) == AttributeSchema.Type.TEXT
                ? "CAST(" + left + " AS BINARY) = CAST(" + right + " AS BINARY)"
                : left + " = " + right;
        }
        String literal(Value value) {
            return switch (value) { case Text text -> bind(text.value()); case Flag flag -> bind(flag.value()); case IntegerValue integer -> bind(integer.number()); };
        }
        String attribute(Attribute attribute) {
            if (attribute.namespace() != Namespace.RESOURCE) {
                Value value = facts.get(attribute); return value == null ? "NULL" : literal(value);
            }
            String column = bindings.columns().get(attribute);
            if (column == null) { throw new IllegalArgumentException("No query resolver for " + attribute); }
            if (bindings.schema().attributes().get(attribute) == AttributeSchema.Type.FLAG) {
                return "(CASE WHEN " + column + " IN (0,1) THEN " + column + " ELSE NULL END)";
            }
            if (bindings.schema().attributes().get(attribute) == AttributeSchema.Type.INTEGER) {
                String canonical=bind("\\A(?:0|-?[1-9][0-9]{0,18})\\z");
                return "(CASE WHEN REGEXP_LIKE(CAST("+column+" AS CHAR), "+canonical+") AND CAST("+column+" AS DECIMAL(20,0)) BETWEEN "+bind(Long.MIN_VALUE)+" AND "+bind(Long.MAX_VALUE)
                    +" THEN CAST("+column+" AS SIGNED) ELSE NULL END)";
            }
            // Text has Java String.trim() canonicality; malformed persisted values become UNKNOWN.
            String invalidEdges = bind("\\A[\\x{0000}-\\x{0020}]|[\\x{0000}-\\x{0020}]\\z");
            String blank = bind(JAVA_BLANK_PATTERN);
            return "(CASE WHEN CHAR_LENGTH(CAST(" + column + " AS CHAR CHARACTER SET utf8mb4)) > 0 AND NOT REGEXP_LIKE(CAST("
                + column + " AS CHAR CHARACTER SET utf8mb4), " + invalidEdges + ") AND NOT REGEXP_LIKE(CAST(" + column + " AS CHAR CHARACTER SET utf8mb4), " + blank
                + ") THEN CAST(" + column + " AS CHAR CHARACTER SET utf8mb4) ELSE NULL END)";
        }
    }
    private static String join(List<String> parts, String operator, String empty) {
        return parts.isEmpty() ? empty : "(" + String.join(" " + operator + " ", parts.stream().map(p -> "(" + p + ")").toList()) + ")";
    }
    private static void unique(List<String> ids) {
        if (new HashSet<>(ids).size() != ids.size()) { throw new IllegalArgumentException("Duplicate authorization identity"); }
    }
    private static void identifier(String identifier) {
        if (identifier == null || !identifier.matches("[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*")) {
            throw new IllegalArgumentException("Code-owned qualified column identifier required");
        }
    }
}
