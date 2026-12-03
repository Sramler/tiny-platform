package com.tiny.platform.accesscontrol.domain.navigation;

import java.util.*;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;

/** Relation semantics never disable the endpoint's final authorization. */
public final class ApiDependencyRules {
    private ApiDependencyRules() {}
    public enum Purpose { EXECUTE, AUXILIARY_READ, REFERENCE_QUERY, VALIDATION, REFRESH, LEGACY }
    public enum AuthorizationRelation { CURRENT_ACTION, INDEPENDENT_ACTION }

    /** A rejected user configuration, distinct from a broken deployment contract or repository failure. */
    public static final class InvalidConfiguration extends IllegalArgumentException {
        public InvalidConfiguration(String message) { super(message); }
    }

    public static boolean permitsMethod(Purpose purpose, String method) {
        return !Set.of(Purpose.AUXILIARY_READ, Purpose.REFERENCE_QUERY, Purpose.REFRESH).contains(purpose)
            || Set.of("GET", "HEAD").contains(method);
    }

    /** A permission is reusable only if it is a positive requirement in every alternative. */
    public static Set<Long> mandatoryPositivePermissions(List<Requirement> requirements) {
        var groups = new TreeMap<Integer, Set<Long>>();
        for (var requirement : requirements) {
            var group = groups.computeIfAbsent(requirement.group(), ignored -> new HashSet<>());
            if (!requirement.negated()) group.add(requirement.permissionId());
        }
        if (groups.isEmpty()) return Set.of();
        var common = new HashSet<>(groups.firstEntry().getValue());
        groups.values().forEach(common::retainAll);
        return Set.copyOf(common);
    }

    public static String issue(Purpose purpose, AuthorizationRelation relation, String configuredAction,
            String actualAction, boolean mandatoryOwnerAction) {
        if (actualAction == null || actualAction.isBlank()) return "接口缺少当前作用域的唯一业务执行映射";
        if (configuredAction == null || configuredAction.isBlank()) return "存量关联尚未确认业务动作";
        if (!actualAction.equals(configuredAction)) return "关联业务动作与接口实际执行动作不一致";
        if (relation == AuthorizationRelation.CURRENT_ACTION && !mandatoryOwnerAction)
            return "当前业务动作必须在资源每组业务权限中正向要求";
        return null;
    }

    public record ActionRequirement(int group,String action,boolean negated) {
        public ActionRequirement {
            if(group<0||group>15)throw new IllegalArgumentException("Bounded requirement group required");
            if(action==null||!action.matches("[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}"))throw new IllegalArgumentException("Exact configured business action required");
        }
    }

    /** Compare complete action expressions only. This never proves object scope, grants, or business eligibility. */
    public static boolean matchesExecutionChecks(String primary,List<Set<String>> checks,List<ActionRequirement> requirements) {
        if(checks.isEmpty()||checks.size()>16)throw new IllegalArgumentException("Bounded execution requirements required");
        if(requirements.size()>64)throw new InvalidConfiguration("接口补充访问要求超过允许的配置数量");
        var expected=new ArrayList<Map<String,Boolean>>();
        for(var check:checks){
            if(!check.contains(primary)||check.size()>64)throw new IllegalArgumentException("Execution checks must contain the current action");
            var term=new HashMap<String,Boolean>();check.forEach(action->term.put(action,true));expected.add(Map.copyOf(term));
        }
        var declared=new ArrayList<Map<String,Boolean>>();
        var groups=new TreeMap<Integer,List<ActionRequirement>>();requirements.forEach(r->groups.computeIfAbsent(r.group(),ignored->new ArrayList<>()).add(r));
        if(groups.isEmpty())declared.add(Map.of(primary,true));
        for(var group:groups.values()){
            var term=new HashMap<String,Boolean>();term.put(primary,true);boolean conflict=false;
            for(var atom:group){var previous=term.putIfAbsent(atom.action(),!atom.negated());if(previous!=null&&previous!=!atom.negated()){conflict=true;break;}}
            if(!conflict)declared.add(Map.copyOf(term));
        }
        var budget=new int[]{20000};
        return implies(expected,declared,budget)&&implies(declared,expected,budget);
    }
    private static boolean implies(List<Map<String,Boolean>> left,List<Map<String,Boolean>> right,int[] budget) {
        for(var term:left)if(!covered(right,term,budget))return false;
        return true;
    }
    private static boolean covered(List<Map<String,Boolean>> terms,Map<String,Boolean> known,int[] budget) {
        if(--budget[0]<0)throw new InvalidConfiguration("接口补充访问要求组合过于复杂，请简化配置");
        var remaining=new ArrayList<Map<String,Boolean>>();var counts=new TreeMap<String,Integer>();
        for(var term:terms){
            if(term.entrySet().stream().anyMatch(atom->known.containsKey(atom.getKey())&&!known.get(atom.getKey()).equals(atom.getValue())))continue;
            var pending=new HashMap<String,Boolean>(term);known.keySet().forEach(pending::remove);
            if(pending.isEmpty())return true;
            remaining.add(pending);pending.keySet().forEach(action->counts.merge(action,1,Integer::sum));
        }
        if(remaining.isEmpty())return false;
        String action=counts.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        // Shannon expansion preserves negations and disjunctive alternatives; no permission union approximation.
        return covered(remaining,Map.of(action,true),budget)&&covered(remaining,Map.of(action,false),budget);
    }
}
