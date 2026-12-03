package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.*;

/** Conservative symbolic limits from the same source activation and prohibitions as the object kernel. */
public final class GrantRangeLimits {
    private GrantRangeLimits(){}

    /** Legacy/workload protocol: a source still needs its independently published positive rule. */
    public static List<PolicyModel.Condition> effective(PolicyModel.Scope scope,String action,String resource,
            List<PolicyModel.Condition> sources,PolicyRelease release) {
        var applicable=applicable(scope,action,resource,release);
        var allow=applicable.stream().filter(p->p.effect()==PolicyModel.Effect.ALLOW).toList();
        if(allow.isEmpty() || allow.stream().anyMatch(p->!p.obligations().isEmpty()))return List.of();
        var known=new ArrayList<PolicyModel.Condition>(sources);
        allow.forEach(p->known.add(p.condition()));
        return sources.stream().map(source->limit(source,allow.stream().map(PolicyModel.Policy::condition).toList(),known,applicable,action,resource,release)).toList();
    }

    /** Callers must retain the complete typed source; dropping activation loses its historical restrictions. */
    public static List<PolicyModel.Condition> effectiveGrants(PolicyModel.Scope scope,String action,String resource,
            List<PolicyModel.Grant> sources,PolicyRelease release) {
        var applicable=applicable(scope,action,resource,release);
        var relevant=sources.stream().filter(g->g.scope().equals(scope)&&g.action().equals(action)&&g.resourceType().equals(resource)).toList();
        var known=new ArrayList<PolicyModel.Condition>();
        boolean legacy=relevant.stream().anyMatch(g->g.authorization()==null);
        var legacyAllow=applicable.stream().filter(p->p.effect()==PolicyModel.Effect.ALLOW).toList();
        var rules=new ArrayList<PolicyModel.Policy>();
        if(legacy)rules.addAll(legacyAllow);
        for(var source:relevant){known.add(source.condition());if(source.authorization()!=null)rules.addAll(source.authorization().allowPolicies());}
        // Symbolic delegation cannot prove that an executor will satisfy these obligations.
        if(rules.stream().anyMatch(p->!p.obligations().isEmpty()))return List.of();
        rules.forEach(p->known.add(p.condition()));
        var result=new ArrayList<PolicyModel.Condition>();
        for(var source:relevant){
            var allow=source.authorization()==null?legacyAllow:source.authorization().allowPolicies();
            if(source.authorization()==null&&allow.isEmpty())continue;
            result.add(limit(source.condition(),allow.stream().map(PolicyModel.Policy::condition).toList(),known,applicable,action,resource,release));
        }
        return List.copyOf(result);
    }

    private static List<PolicyModel.Policy> applicable(PolicyModel.Scope scope,String action,String resource,PolicyRelease release){
        return release.policies().stream().filter(p->p.scope().equals(scope)&&p.action().equals(action)&&p.resourceType().equals(resource)).toList();
    }
    private static PolicyModel.Condition limit(PolicyModel.Condition source,List<PolicyModel.Condition> allow,
            List<PolicyModel.Condition> known,List<PolicyModel.Policy> policies,String action,String resource,PolicyRelease release){
        var conditions=new ArrayList<PolicyModel.Condition>();conditions.add(source);
        if(!allow.isEmpty())conditions.add(new PolicyModel.Any(allow));
        // c OR NOT c is TRUE only for known c, preserving the kernel's non-short-circuit UNKNOWN guard.
        for(var condition:known)conditions.add(new PolicyModel.Any(List.of(condition,new PolicyModel.Not(condition))));
        policies.stream().filter(p->p.effect()==PolicyModel.Effect.DENY).forEach(p->conditions.add(new PolicyModel.Not(p.condition())));
        release.platformConstraints().stream().filter(p->p.action().equals(action)&&p.resourceType().equals(resource)).forEach(p->conditions.add(new PolicyModel.Not(p.condition())));
        return new PolicyModel.All(conditions);
    }
}
