package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.*;

/** Field capabilities are executable schema; rules belong to the same source as its row predicate. */
public final class FieldAccess {
    private FieldAccess() {}
    public record Capabilities(Set<String> readable, Set<String> writable) {
        public Capabilities { readable=names(readable); writable=names(writable); }
        public Set<String> fields() { var result=new TreeSet<>(readable);result.addAll(writable);return Set.copyOf(result); }
        public void validate(Rules rules) {
            Objects.requireNonNull(rules,"Explicit field rules required");
            if(!readable.containsAll(rules.readable()) || !writable.containsAll(rules.writable()))
                throw new IllegalArgumentException("Field rule exceeds executable capabilities");
        }
    }
    public record Rules(Set<String> readable, Set<String> writable) {
        public Rules { readable=names(readable); writable=names(writable); }
    }
    public record Effective(Set<String> readable, Set<String> writable) {
        public Effective { readable=Set.copyOf(readable);writable=Set.copyOf(writable); }
        public Map<String,Object> project(Map<String,Object> values) {
            var result=new LinkedHashMap<String,Object>();values.forEach((key,value)->{if(readable.contains(key))result.put(key,value);});
            return Collections.unmodifiableMap(result);
        }
        /** Missing fields preserve server values. Unknown fields and changed non-writable values reject. */
        public Map<String,Object> merge(Map<String,Object> before,Map<String,Object> supplied) {
            if(!before.keySet().containsAll(supplied.keySet()))throw new IllegalArgumentException("Unknown business field");
            requireSuppliedFields(supplied.keySet());
            return mergeActual(before,supplied);
        }
        public void requireWritableFields(Set<String> fields) {
            if(!writable.containsAll(fields))throw new Denied("Creation field is not writable");
        }
        public void requireSuppliedFields(Set<String> fields) {
            for(String field:fields)if(!readable.contains(field)&&!writable.contains(field))throw new Denied("Field is not accessible: "+field);
        }
        /** Server-owned complete snapshots: only actual changes require write capability. */
        public Map<String,Object> mergeActual(Map<String,Object> before,Map<String,Object> supplied) {
            if(!before.keySet().containsAll(supplied.keySet()))throw new IllegalArgumentException("Unknown business field");
            var result=new LinkedHashMap<>(before);
            supplied.forEach((key,value)->{
                if(!Objects.deepEquals(before.get(key),value)&&!writable.contains(key))throw new Denied("Field is not writable: "+key);
                result.put(key,value);
            });
            return Collections.unmodifiableMap(result);
        }
    }
    public static final class Denied extends SecurityException { public Denied(String message){super(message);} }

    /** Each contributing source must authorize every phase itself; partial PDP evidence is insufficient. */
    public static Effective resolve(Capabilities capabilities,List<PolicyModel.Request> phases,List<PolicyModel.Grant> grants,
            List<PolicyModel.Policy> policies,List<PolicyModel.PlatformConstraint> constraints) {
        Objects.requireNonNull(capabilities,"Executable field capability required");
        if(phases.isEmpty())throw new IllegalArgumentException("Object phases required");
        var first=phases.getFirst();
        for(var request:phases)if(!request.subjectId().equals(first.subjectId())||!request.subjectScope().equals(first.subjectScope())
                ||!request.action().equals(first.action())||!request.resourceType().equals(first.resourceType()))
            throw new IllegalArgumentException("Field phases must use one subject, scope and action");
        var pdp=new PolicyDecisionPoint();
        for(var request:phases)if(pdp.evaluate(request,grants,policies,constraints,Set.of()).outcome()!=PolicyModel.Outcome.ALLOW)
            throw new Denied("Object authorization required before field access");
        var read=new TreeSet<String>();var write=new TreeSet<String>();
        for(var grant:grants){
            if(grant.fieldRules()==null)continue;
            boolean matches=phases.stream().allMatch(request->pdp.evaluate(request,List.of(grant),policies,constraints,Set.of()).outcome()==PolicyModel.Outcome.ALLOW);
            if(!matches)continue;
            capabilities.validate(grant.fieldRules());
            read.addAll(grant.fieldRules().readable());write.addAll(grant.fieldRules().writable());
        }
        return new Effective(read,write);
    }
    private static Set<String> names(Set<String> names) {
        Objects.requireNonNull(names);if(names.size()>1024)throw new IllegalArgumentException("Field capability budget exceeded");
        for(String name:names)if(name==null||!name.matches("[a-zA-Z][a-zA-Z0-9_]{0,99}"))throw new IllegalArgumentException("Stable field key required");
        return Set.copyOf(names);
    }
}
