package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

/** Explicit grant authority ceilings, independent of the issuer's business-use permissions. */
public record GrantAuthorityLimits(Mode mode,List<Entry> limits) {
    public enum Mode { UNRESTRICTED, BOUNDED }
    public record Entry(String action,String resourceType,Condition condition,FieldAccess.Rules fieldRules){
        public Entry(String action,String resourceType,Condition condition){this(action,resourceType,condition,null);}
        public Entry {Objects.requireNonNull(action);Objects.requireNonNull(resourceType);Objects.requireNonNull(condition);if(!action.matches("[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}")||resourceType.isBlank())throw new IllegalArgumentException("Exact grant target required");}
    }
    public GrantAuthorityLimits {
        Objects.requireNonNull(mode);limits=List.copyOf(limits);
        if(limits.size()>64||mode==Mode.UNRESTRICTED&&!limits.isEmpty()||limits.stream().map(Entry::action).distinct().count()!=limits.size())throw new IllegalArgumentException("Unique bounded grant ceilings required");
        limits=limits.stream().sorted(Comparator.comparing(Entry::action)).toList();
    }
    public static GrantAuthorityLimits unrestricted(){return new GrantAuthorityLimits(Mode.UNRESTRICTED,List.of());}
    public boolean covers(String action,String resourceType,Condition proposed,Map<Attribute,Value> issuerFacts,boolean grantingAuthority){
        return covers(action,resourceType,proposed,issuerFacts,grantingAuthority,null);
    }
    public boolean covers(String action,String resourceType,Condition proposed,Map<Attribute,Value> issuerFacts,boolean grantingAuthority,FieldAccess.Rules proposedFields){
        Objects.requireNonNull(action);Objects.requireNonNull(resourceType);Objects.requireNonNull(proposed);Objects.requireNonNull(issuerFacts);
        if(mode==Mode.UNRESTRICTED)return true;
        // A bounded issuer cannot manufacture another grant administrator or change ceilings.
        if(grantingAuthority)return false;
        return limits.stream().filter(e->e.action().equals(action)&&e.resourceType().equals(resourceType))
            .anyMatch(e->GrantConditionContainment.covered(proposed,List.of(e.condition()),issuerFacts)
                && (proposedFields==null || e.fieldRules()!=null && e.fieldRules().readable().containsAll(proposedFields.readable()) && e.fieldRules().writable().containsAll(proposedFields.writable())));
    }
}
