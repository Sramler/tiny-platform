package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

/** Conservative implication proof. Unsupported implications reject; no optimistic SAT shortcuts. */
public final class GrantConditionContainment {
    private GrantConditionContainment() {}
    /** Symbolic condition containment without substituting a particular issuer identity. */
    public static boolean conditionContained(Condition proposed, Condition limit) {
        Objects.requireNonNull(proposed); Objects.requireNonNull(limit);
        try { return implies(proposed, limit, 0); }
        catch (IllegalArgumentException unknown) { return false; }
    }
    public static boolean covered(Condition proposed,List<Condition> associatedLimits,Map<Attribute,Value> issuerFacts) {
        Objects.requireNonNull(proposed);Objects.requireNonNull(associatedLimits);Objects.requireNonNull(issuerFacts);
        if(associatedLimits.isEmpty()) return false;
        for(var limit:associatedLimits) {
            try {if(implies(proposed,bindSubject(limit,issuerFacts,0),0)) return true;}
            catch(IllegalArgumentException unknown) { /* Missing issuer facts are not proof. */ }
        }
        return false;
    }
    /** Conservative object-range classification for grant governance, not an implication proof.
     * Subject/environment conditions alone do not restrict the granted object range.
     * Unsupported expressions require the policy's unrestricted-grant authority.
     */
    public static boolean mayBeUnrestricted(Condition proposed) {
        return !restrictsObjects(Objects.requireNonNull(proposed),0);
    }
    private static boolean restrictsObjects(Condition condition,int depth) {
        if(depth>32) return false;
        if(condition instanceof Constant c) return !c.value();
        if(condition instanceof Equal c) return objectAttribute(c.attribute());
        if(condition instanceof Same c) return !c.left().equals(c.right())
            && ((objectAttribute(c.left()) && c.right().namespace()==Namespace.SUBJECT)
                || (objectAttribute(c.right()) && c.left().namespace()==Namespace.SUBJECT));
        if(condition instanceof All c) return c.conditions().stream().anyMatch(v->restrictsObjects(v,depth+1));
        if(condition instanceof Any c) return !c.conditions().isEmpty()
            && c.conditions().stream().allMatch(v->v.equals(c.conditions().getFirst()))
            && restrictsObjects(c.conditions().getFirst(),depth+1);
        return false;
    }
    private static boolean objectAttribute(Attribute attribute) {
        return attribute.namespace()==Namespace.RESOURCE
            && !java.util.Set.of("scopeType","scopeId","tenantId").contains(attribute.name());
    }
    private static boolean implies(Condition proposed,Condition limit,int depth) {
        if(depth>32) throw new IllegalArgumentException("Condition implication depth exceeded");
        if(proposed instanceof Constant p && !p.value()) return true;
        if(limit instanceof Constant l) return l.value();
        if(proposed.equals(limit)) return true;
        if(limit instanceof All all) return all.conditions().stream().allMatch(c->implies(proposed,c,depth+1));
        if(proposed instanceof Any any) return any.conditions().stream().allMatch(c->implies(c,limit,depth+1));
        if(proposed instanceof All all && all.conditions().stream().anyMatch(c->implies(c,limit,depth+1))) return true;
        if(limit instanceof Any any) return any.conditions().stream().anyMatch(c->implies(proposed,c,depth+1));
        return numericImplication(proposed,limit,depth);
    }
    /** Proves TRUE-set containment only. Known integer facts are required, even under negation. */
    private static boolean numericImplication(Condition proposed,Condition limit,int depth) {
        Attribute attribute;
        if(limit instanceof Compare value)attribute=value.attribute();
        else if(limit instanceof Equal value && value.expected() instanceof IntegerValue)attribute=value.attribute();
        else if(limit instanceof Not not && not.condition() instanceof Compare value)attribute=value.attribute();
        else if(limit instanceof Not not && not.condition() instanceof Equal value && value.expected() instanceof IntegerValue)attribute=value.attribute();
        else return false;
        var interval=new IntegerInterval();
        collectIntegers(proposed,attribute,interval,depth);
        if(!interval.known)return false;
        if(interval.low.compareTo(interval.high)>0)return true;
        if(limit instanceof Equal equal){var n=integer(((IntegerValue)equal.expected()).number());return interval.low.equals(n)&&interval.high.equals(n);}
        if(limit instanceof Not not && not.condition() instanceof Equal equal){var n=integer(((IntegerValue)equal.expected()).number());return interval.high.compareTo(n)<0||interval.low.compareTo(n)>0;}
        Compare comparison=limit instanceof Compare value?value:(Compare)((Not)limit).condition();
        Comparison operator=limit instanceof Not?opposite(comparison.operator()):comparison.operator();
        var n=integer(comparison.expected().number());
        return switch(operator){case LT->interval.high.compareTo(n)<0;case LTE->interval.high.compareTo(n)<=0;case GT->interval.low.compareTo(n)>0;case GTE->interval.low.compareTo(n)>=0;};
    }
    private static void collectIntegers(Condition condition,Attribute attribute,IntegerInterval interval,int depth){
        if(depth>32)throw new IllegalArgumentException("Condition implication depth exceeded");
        if(condition instanceof All all){for(var child:all.conditions())collectIntegers(child,attribute,interval,depth+1);return;}
        if(condition instanceof Equal equal && equal.attribute().equals(attribute) && equal.expected() instanceof IntegerValue value){interval.known=true;var n=integer(value.number());interval.low=interval.low.max(n);interval.high=interval.high.min(n);return;}
        Compare comparison=condition instanceof Compare value?value:condition instanceof Not not && not.condition() instanceof Compare value?value:null;
        if(comparison==null||!comparison.attribute().equals(attribute))return;
        interval.known=true;var n=integer(comparison.expected().number());var operator=condition instanceof Not?opposite(comparison.operator()):comparison.operator();
        switch(operator){case LT->interval.high=interval.high.min(n.subtract(java.math.BigInteger.ONE));case LTE->interval.high=interval.high.min(n);case GT->interval.low=interval.low.max(n.add(java.math.BigInteger.ONE));case GTE->interval.low=interval.low.max(n);}
    }
    private static Comparison opposite(Comparison operator){return switch(operator){case LT->Comparison.GTE;case LTE->Comparison.GT;case GT->Comparison.LTE;case GTE->Comparison.LT;};}
    private static java.math.BigInteger integer(long value){return java.math.BigInteger.valueOf(value);}
    private static final class IntegerInterval {
        boolean known;
        java.math.BigInteger low=integer(Long.MIN_VALUE),high=integer(Long.MAX_VALUE);
    }
    private static Condition bindSubject(Condition condition,Map<Attribute,Value> facts,int depth) {
        if(depth>32) throw new IllegalArgumentException("Condition binding depth exceeded");
        if(condition instanceof Constant) return condition;
        if(condition instanceof Equal equal) return equal.attribute().namespace()==Namespace.SUBJECT
            ? new Constant(value(facts,equal.attribute()).equals(equal.expected())):equal;
        if(condition instanceof Same same) {
            boolean left=same.left().namespace()==Namespace.SUBJECT,right=same.right().namespace()==Namespace.SUBJECT;
            if(left&&right) return new Constant(value(facts,same.left()).equals(value(facts,same.right())));
            if(left) return new Equal(same.right(),value(facts,same.left()));
            if(right) return new Equal(same.left(),value(facts,same.right()));
            return same;
        }
        if(condition instanceof Compare compare) {
            if(compare.attribute().namespace()!=Namespace.SUBJECT) return compare;
            if(!(value(facts,compare.attribute()) instanceof IntegerValue actual)) throw new IllegalArgumentException("Issuer comparison type unknown");
            return new Constant(compare.operator().matches(actual.number(),compare.expected().number()));
        }
        if(condition instanceof CompareAttributes compare) {
            boolean left=compare.left().namespace()==Namespace.SUBJECT,right=compare.right().namespace()==Namespace.SUBJECT;
            if(left&&right) {
                if(!(value(facts,compare.left()) instanceof IntegerValue a) || !(value(facts,compare.right()) instanceof IntegerValue b)) throw new IllegalArgumentException("Issuer comparison type unknown");
                return new Constant(compare.operator().matches(a.number(),b.number()));
            }
            if(right) {
                if(!(value(facts,compare.right()) instanceof IntegerValue expected)) throw new IllegalArgumentException("Issuer comparison type unknown");
                return new Compare(compare.left(),compare.operator(),expected);
            }
            if(left) {
                if(!(value(facts,compare.left()) instanceof IntegerValue expected)) throw new IllegalArgumentException("Issuer comparison type unknown");
                Comparison reverse=switch(compare.operator()){case LT->Comparison.GT;case LTE->Comparison.GTE;case GT->Comparison.LT;case GTE->Comparison.LTE;};
                return new Compare(compare.right(),reverse,expected);
            }
            return compare;
        }
        if(condition instanceof All all) return simplify(all.conditions().stream().map(c->bindSubject(c,facts,depth+1)).toList(),true);
        if(condition instanceof Any any) return simplify(any.conditions().stream().map(c->bindSubject(c,facts,depth+1)).toList(),false);
        if(condition instanceof Not not) {var bound=bindSubject(not.condition(),facts,depth+1);return bound instanceof Constant c?new Constant(!c.value()):new Not(bound);}
        throw new IllegalArgumentException("Unsupported source condition");
    }
    private static Condition simplify(List<Condition> conditions,boolean conjunction) {
        if(conditions.stream().anyMatch(c->c instanceof Constant value && value.value()!=conjunction)) return new Constant(!conjunction);
        var remaining=conditions.stream().filter(c->!(c instanceof Constant)).toList();
        return remaining.isEmpty()?new Constant(conjunction):remaining.size()==1?remaining.getFirst():conjunction?new All(remaining):new Any(remaining);
    }
    private static Value value(Map<Attribute,Value> facts,Attribute key) {
        var value=facts.get(key);if(value==null) throw new IllegalArgumentException("Unknown issuer fact");return value;
    }
}
