package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;

/** Server-owned row predicate snapshot. Never leaves a later caller-dependent SELF reference in an artifact. */
public final class ExportRangeSnapshot {
    private ExportRangeSnapshot(){}
    public static PolicyModel.Condition bind(PolicyModel.Condition input,Map<PolicyModel.Attribute,PolicyModel.Value> trustedFacts){
        Objects.requireNonNull(input);trustedFacts=Map.copyOf(trustedFacts);
        return replace(input,trustedFacts,0,new int[]{0});
    }
    private static boolean row(PolicyModel.Attribute attribute){return attribute.namespace()==PolicyModel.Namespace.RESOURCE;}
    private static PolicyModel.Value required(PolicyModel.Attribute attribute,Map<PolicyModel.Attribute,PolicyModel.Value> facts){
        var value=facts.get(attribute);
        if(value==null)throw new IllegalArgumentException("Unresolved trusted export range attribute: "+attribute);
        return value;
    }
    private static PolicyModel.Condition constant(PolicyModel.Match match){
        if(match==PolicyModel.Match.UNKNOWN)throw new IllegalArgumentException("Unknown export range fact cannot be frozen");
        return new PolicyModel.Constant(match==PolicyModel.Match.TRUE);
    }
    private static PolicyModel.Condition replace(PolicyModel.Condition condition,Map<PolicyModel.Attribute,PolicyModel.Value> facts,int depth,int[] nodes){
        if(depth>32 || ++nodes[0]>4096)throw new IllegalArgumentException("Export range expression budget exceeded");
        if(condition instanceof PolicyModel.Constant)return condition;
        if(condition instanceof PolicyModel.Equal equal){
            if(row(equal.attribute()))return equal;
            required(equal.attribute(),facts);return constant(equal.evaluate(facts));
        }
        if(condition instanceof PolicyModel.Compare comparison){
            if(row(comparison.attribute()))return comparison;
            required(comparison.attribute(),facts);return constant(comparison.evaluate(facts));
        }
        if(condition instanceof PolicyModel.Same same){
            boolean left=row(same.left()),right=row(same.right());
            if(left && right)return same;
            if(left)return new PolicyModel.Equal(same.left(),required(same.right(),facts));
            if(right)return new PolicyModel.Equal(same.right(),required(same.left(),facts));
            required(same.left(),facts);required(same.right(),facts);return constant(same.evaluate(facts));
        }
        if(condition instanceof PolicyModel.CompareAttributes comparison){
            boolean left=row(comparison.left()),right=row(comparison.right());
            if(left && right)return comparison;
            if(left){var value=required(comparison.right(),facts);if(!(value instanceof PolicyModel.IntegerValue integer))throw new IllegalArgumentException("Integer export range fact required");return new PolicyModel.Compare(comparison.left(),comparison.operator(),integer);}
            if(right){var value=required(comparison.left(),facts);if(!(value instanceof PolicyModel.IntegerValue integer))throw new IllegalArgumentException("Integer export range fact required");return new PolicyModel.Compare(comparison.right(),reverse(comparison.operator()),integer);}
            required(comparison.left(),facts);required(comparison.right(),facts);return constant(comparison.evaluate(facts));
        }
        if(condition instanceof PolicyModel.All all)return new PolicyModel.All(all.conditions().stream().map(c->replace(c,facts,depth+1,nodes)).toList());
        if(condition instanceof PolicyModel.Any any)return new PolicyModel.Any(any.conditions().stream().map(c->replace(c,facts,depth+1,nodes)).toList());
        if(condition instanceof PolicyModel.Not not)return new PolicyModel.Not(replace(not.condition(),facts,depth+1,nodes));
        throw new IllegalArgumentException("Unsupported native export range expression");
    }
    private static PolicyModel.Comparison reverse(PolicyModel.Comparison comparison){return switch(comparison){case LT->PolicyModel.Comparison.GT;case LTE->PolicyModel.Comparison.GTE;case GT->PolicyModel.Comparison.LT;case GTE->PolicyModel.Comparison.LTE;};}
}
