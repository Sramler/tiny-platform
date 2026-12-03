package com.tiny.platform.accesscontrol.domain.navigation;

import java.util.*;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;

/** AND across dependencies, OR between each dependency's complete requirement groups. */
public final class NavigationRequirementGroups {
    private NavigationRequirementGroups() {}
    public static List<Requirement> conjunction(List<List<Requirement>> dependencies) {
        List<List<Requirement>> combinations=new ArrayList<>();combinations.add(List.of());
        for(var dependency:dependencies) {
            if(dependency.isEmpty())continue;
            var groups=new TreeMap<Integer,List<Requirement>>();
            dependency.forEach(r->groups.computeIfAbsent(r.group(),ignored->new ArrayList<>()).add(r));
            var next=new ArrayList<List<Requirement>>();
            for(var prior:combinations)for(var group:groups.values()) {
                var combined=new TreeMap<Long,Requirement>();boolean conflict=false;
                var atoms=new ArrayList<Requirement>(prior);atoms.addAll(group);
                for(var r:atoms){
                    var old=combined.get(r.permissionId());
                    if(old!=null && (old.negated()!=r.negated() || old.fixedGrantCondition()!=null && r.fixedGrantCondition()!=null && !old.fixedGrantCondition().equals(r.fixedGrantCondition()))){conflict=true;break;}
                    if(old==null || old.fixedGrantCondition()==null)combined.put(r.permissionId(),r);
                }
                if(conflict)continue;
                var candidate=combined.values().stream().map(r->new Requirement(0,r.permissionId(),r.negated(),r.fixedGrantCondition())).toList();
                // A OR (A AND B) = A. Do not present B as another prerequisite or grant it just
                // because a shared API declares alternative commands. Fixed conditions remain atoms.
                if(next.stream().noneMatch(candidate::containsAll)) {
                    next.removeIf(existing->existing.containsAll(candidate));
                    next.add(candidate);
                }
                if(next.size()>256)throw new IllegalArgumentException("Business dependency alternatives exceed budget");
            }
            combinations=next;
        }
        var result=new ArrayList<Requirement>();int group=0;
        for(var combination:combinations){for(var r:combination)result.add(new Requirement(group,r.permissionId(),r.negated(),r.fixedGrantCondition()));group++;}
        return List.copyOf(result);
    }
}
